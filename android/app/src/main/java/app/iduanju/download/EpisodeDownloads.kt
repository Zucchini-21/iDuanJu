@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.download

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.hongguo.HGStreamKind
import app.iduanju.ui.player.DecoderCaps
import app.iduanju.ui.player.EpisodeCache
import app.iduanju.ui.player.MediaKind
import app.iduanju.ui.player.MediaKinds
import app.iduanju.ui.player.Playable
import app.iduanju.ui.player.PlayerSources
import app.iduanju.ui.player.RoUdUnwrappingDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 整部剧批量下载 + App 内离线看（Media3 官方 offline 组件）。
 *
 * - 媒体字节进 App 私有目录 `filesDir/downloads` 的 [SimpleCache]（NoOpCacheEvictor，永不自动淘汰，
 *   只能在下载管理页手动删除）；DownloadManager 最多 2 集并行，整部入队时逐集解析、逐集排队。
 * - 每集的元数据（剧名/集号/vid/原始地址/headers/画质）存 `filesDir/downloads-meta.json`。
 *   签名地址会过期，所以缓存键固定用 `md5(seriesId|vid)`（[Entry.id]），离线播放时用原始地址 +
 *   customCacheKey 命中本地缓存，不依赖新解析出的地址。
 * - 下载请求带与播放器相同的 headers：按 cacheKey / 地址 / host 三级查注册表（HLS 分片地址与
 *   播放列表不同 host 时靠 host 兜底，同 host 的 Referer/UA 一般一致）。
 * - CENC 加密流、直播、插件内嵌 playlist（hlsManifest）、HLS 密钥流不支持下载，入队时跳过并计数。
 */
object EpisodeDownloads {

    data class Entry(
        val id: String,
        val seriesId: String,
        val title: String,
        val cover: String,
        val ep: Int,
        val epTitle: String,
        val vid: String,
        val uri: String,
        val mime: String?,
        val quality: String?,
        val codec: String,
        val headers: Map<String, String>,
        val lan: Boolean,
        val addedAt: Long,
    )

    data class EnqueueResult(val queued: Int, val skipped: Int, val unsupported: Int, val failed: Int, val lastError: String? = null)

    private val lock = Any()
    @Volatile private var cacheRef: SimpleCache? = null
    @Volatile private var managerRef: DownloadManager? = null
    @Volatile private var metaLoaded = false
    private val entries = ConcurrentHashMap<String, Entry>()
    /** 已完成下载的 id（内存镜像，peek 在主线程查，不能碰 DownloadIndex 的数据库）。 */
    private val completedIds = ConcurrentHashMap.newKeySet<String>()

    fun idFor(seriesId: String, vid: String): String = EpisodeCache.md5("$seriesId|$vid")

    // ── 基础设施 ────────────────────────────────────────────────────────────────────────────────

    /** 下载缓存（播放器离线读同一份）。 */
    fun cache(context: Context): SimpleCache = cacheRef ?: synchronized(lock) {
        cacheRef ?: SimpleCache(
            File(context.applicationContext.filesDir, "downloads"),
            NoOpCacheEvictor(),
            StandaloneDatabaseProvider(context.applicationContext),
        ).also { cacheRef = it }
    }

    fun manager(context: Context): DownloadManager = managerRef ?: synchronized(lock) {
        managerRef ?: run {
            val app = context.applicationContext
            loadMeta(app)
            val executor = Executors.newFixedThreadPool(4)
            val dm = DownloadManager(
                app,
                StandaloneDatabaseProvider(app),
                cache(app),
                DownloadDataSourceFactory(),
                executor,
            )
            dm.maxParallelDownloads = 2
            dm.addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) {
                    if (download.state == Download.STATE_COMPLETED) completedIds.add(download.request.id)
                }
                override fun onDownloadRemoved(manager: DownloadManager, download: Download) {
                    completedIds.remove(download.request.id)
                }
            })
            // 已完成集合的初始镜像（DownloadIndex 走数据库，放 IO 线程）。
            Thread {
                runCatching {
                    dm.downloadIndex.getDownloads(Download.STATE_COMPLETED).use { cursor ->
                        while (cursor.moveToNext()) completedIds.add(cursor.download.request.id)
                    }
                }
            }.start()
            dm.also { managerRef = it }
        }
    }

    /** 带 headers 的下载数据源：与播放器同一套 OkHttp 客户端/UA/安全过滤，再套 PNG 伪装 playlist 解包。 */
    private class DownloadDataSourceFactory : DataSource.Factory {
        override fun createDataSource(): DataSource = object : DataSource {
            private val listeners = ArrayList<TransferListener>(2)
            private var delegate: DataSource? = null
            override fun addTransferListener(transferListener: TransferListener) { listeners.add(transferListener) }
            override fun open(dataSpec: DataSpec): Long {
                val entry = entryFor(dataSpec)
                val http = PlayerSources.http(entry?.headers.orEmpty(), entry?.lan ?: true, dataSpec.uri.toString())
                val ds = RoUdUnwrappingDataSource(http.createDataSource())
                listeners.forEach(ds::addTransferListener)
                delegate = ds
                return ds.open(dataSpec)
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                checkNotNull(delegate).read(buffer, offset, length)
            override fun getUri(): Uri? = delegate?.uri
            override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()
            override fun close() { try { delegate?.close() } finally { delegate = null } }
        }

        private fun entryFor(spec: DataSpec): Entry? {
            spec.key?.let { entries[it]?.let { e -> return e } }
            val uri = spec.uri.toString()
            entries.values.firstOrNull { it.uri == uri }?.let { return it }
            val host = spec.uri.host ?: return null
            return entries.values.firstOrNull { runCatching { Uri.parse(it.uri).host == host }.getOrDefault(false) }
        }
    }

    // ── 元数据 ──────────────────────────────────────────────────────────────────────────────────

    private fun metaFile(context: Context) = File(context.applicationContext.filesDir, "downloads-meta.json")

    private fun loadMeta(context: Context) {
        if (metaLoaded) return
        metaLoaded = true
        runCatching {
            val f = metaFile(context)
            if (!f.isFile) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val headers = LinkedHashMap<String, String>()
                o.optJSONObject("headers")?.let { h ->
                    h.keys().forEach { k -> headers[k] = h.optString(k) }
                }
                val e = Entry(
                    id = o.getString("id"), seriesId = o.optString("seriesId"), title = o.optString("title"),
                    cover = o.optString("cover"), ep = o.optInt("ep"), epTitle = o.optString("epTitle"),
                    vid = o.optString("vid"), uri = o.optString("uri"),
                    mime = o.optString("mime").ifBlank { null }, quality = o.optString("quality").ifBlank { null },
                    codec = o.optString("codec"), headers = headers, lan = o.optBoolean("lan", true),
                    addedAt = o.optLong("addedAt"),
                )
                entries[e.id] = e
            }
        }.onFailure { android.util.Log.w("IDJ", "downloads meta load failed", it) }
    }

    private fun saveMeta(context: Context) {
        runCatching {
            val arr = JSONArray()
            entries.values.sortedBy { it.addedAt }.forEach { e ->
                arr.put(JSONObject().apply {
                    put("id", e.id); put("seriesId", e.seriesId); put("title", e.title); put("cover", e.cover)
                    put("ep", e.ep); put("epTitle", e.epTitle); put("vid", e.vid); put("uri", e.uri)
                    put("mime", e.mime ?: ""); put("quality", e.quality ?: ""); put("codec", e.codec)
                    put("headers", JSONObject(e.headers)); put("lan", e.lan); put("addedAt", e.addedAt)
                })
            }
            val f = metaFile(context)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(f)) { f.writeText(arr.toString()); tmp.delete() }
        }.onFailure { android.util.Log.w("IDJ", "downloads meta save failed", it) }
    }

    /** 全部下载条目（按剧名、集号排序），下载管理页用。 */
    fun allEntries(context: Context): List<Entry> {
        loadMeta(context)
        return entries.values.sortedWith(compareBy({ it.title }, { it.ep }, { it.addedAt }))
    }

    fun entry(id: String): Entry? = entries[id]

    fun isCompleted(id: String): Boolean = id in completedIds

    /** 某集已下载完成时的离线 [Playable]（原始地址 + 固定缓存键）；没下完返回 null。 */
    fun completedPlayable(context: Context, vid: String): Playable? {
        loadMeta(context)
        val e = entries.values.firstOrNull { it.vid == vid } ?: return null
        if (e.id !in completedIds) return null
        val kind = when (e.mime) {
            MimeTypes.APPLICATION_M3U8 -> MediaKind.Hls
            MimeTypes.APPLICATION_MPD -> MediaKind.Dash
            else -> MediaKind.Progressive
        }
        return Playable(
            uri = e.uri, quality = e.quality, codec = e.codec, encrypted = false,
            hls = kind == MediaKind.Hls, headers = e.headers, kind = kind, lan = e.lan, cacheKey = if (kind == MediaKind.Progressive) e.id else null,
        )
    }

    /** 断网时用下载元数据拼一份详情（只有已下载的集），让播放器能直接离线播。 */
    fun offlineDetail(context: Context, seriesId: String): HGSeriesDetail? {
        loadMeta(context)
        val list = entries.values.filter { it.seriesId == seriesId && it.id in completedIds }.sortedBy { it.ep }
        if (list.isEmpty()) return null
        return HGSeriesDetail(
            seriesId = seriesId,
            title = list.first().title,
            cover = list.first().cover,
            totalEps = list.size,
            episodes = list.map { HGEpisode(it.ep, it.vid, 0, it.epTitle) },
            source = "离线下载",
        )
    }

    // ── 入队 ────────────────────────────────────────────────────────────────────────────────────

    /**
     * 整部入队：逐集解析（顺序进行，不并发打源站）、选与播放器相同的流、跳过已排队/已完成与
     * 不支持的流（CENC/直播/内嵌 playlist/HLS 密钥）。下载本身由 DownloadManager 限 2 集并行。
     */
    suspend fun enqueueSeries(
        context: Context,
        seriesId: String,
        detail: HGSeriesDetail,
        episodes: List<HGEpisode>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): EnqueueResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        loadMeta(app)
        val dm = manager(app)
        val prefer = IdjApp.instance.library.preferredQuality(seriesId)
        var queued = 0; var skipped = 0; var unsupported = 0; var failed = 0; var lastError: String? = null
        episodes.forEachIndexed { index, ep ->
            onProgress(index, episodes.size)
            val id = idFor(seriesId, ep.vid)
            val existing = runCatching { dm.downloadIndex.getDownload(id) }.getOrNull()
            if (existing != null && existing.state != Download.STATE_FAILED) { skipped++; return@forEachIndexed }
            try {
                var resolvedOrNull: app.iduanju.core.hongguo.HGResolvedVideo? = null
                var lastErr: Exception? = null
                for (attempt in 0..2) {
                    try { resolvedOrNull = EpisodeCache.resolve(ep, force = attempt > 0).await(); break }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { lastErr = e; if (attempt < 2) kotlinx.coroutines.delay(1_500L * (attempt + 1)) }
                }
                val resolved = resolvedOrNull ?: throw (lastErr ?: IllegalStateException("解析失败"))
                val s = DecoderCaps.pick(resolved.streams, prefer)
                when {
                    s == null -> failed++
                    detail.isLive || !s.url.startsWith("http", true) ||
                        (s.key.isNotEmpty() && s.kind == HGStreamKind.mp4Cenc) ||
                        (s.key.isNotEmpty() && s.kind == HGStreamKind.hls) ||
                        !s.hlsManifest.isNullOrBlank() -> unsupported++
                    else -> {
                        val kind = MediaKinds.guess(s.url, s.format, s.kind)
                            ?: runCatching { MediaKinds.sniff(s.url, s.headers, s.lan, 4_000) }.getOrDefault(MediaKind.Progressive)
                        val mime = kind.mime
                        val entry = Entry(
                            id = id, seriesId = seriesId, title = detail.title, cover = detail.cover,
                            ep = ep.ep, epTitle = ep.title, vid = ep.vid, uri = s.url, mime = mime,
                            quality = s.quality, codec = s.codec, headers = s.headers, lan = s.lan,
                            addedAt = System.currentTimeMillis(),
                        )
                        entries[id] = entry
                        saveMeta(app)
                        val request = DownloadRequest.Builder(id, Uri.parse(s.url))
                            .setMimeType(mime)
                            .apply { if (kind == MediaKind.Progressive) setCustomCacheKey(id) }
                            .setData("${detail.title} 第${ep.ep}集".toByteArray(Charsets.UTF_8))
                            .build()
                        DownloadService.sendAddDownload(app, EpisodeDownloadService::class.java, request, false)
                        queued++
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("IDJ", "download enqueue failed ep=${ep.ep}", e)
                lastError = e.message ?: e.javaClass.simpleName
                failed++
            }
        }
        onProgress(episodes.size, episodes.size)
        EnqueueResult(queued, skipped, unsupported, failed, lastError)
    }

    // ── 控制 ────────────────────────────────────────────────────────────────────────────────────

    fun pause(context: Context, id: String) =
        DownloadService.sendSetStopReason(context, EpisodeDownloadService::class.java, id, 1, false)

    fun resume(context: Context, id: String) =
        DownloadService.sendSetStopReason(context, EpisodeDownloadService::class.java, id, Download.STOP_REASON_NONE, false)

    fun remove(context: Context, id: String) {
        entries.remove(id)
        completedIds.remove(id)
        saveMeta(context)
        DownloadService.sendRemoveDownload(context, EpisodeDownloadService::class.java, id, false)
    }

    /** 当前全部 Download 状态（id → Download），下载管理页轮询用。 */
    fun states(context: Context): Map<String, Download> {
        val dm = manager(context)
        val out = HashMap<String, Download>()
        runCatching {
            dm.downloadIndex.getDownloads().use { cursor ->
                while (cursor.moveToNext()) out[cursor.download.request.id] = cursor.download
            }
        }
        dm.currentDownloads.forEach { out[it.request.id] = it }
        return out
    }
}

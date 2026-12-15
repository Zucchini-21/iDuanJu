package app.iduanju.data

import android.content.Context
import android.util.Base64
import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSCategory
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.manga.MangaItem
import app.iduanju.core.novel.LegadoCookies
import app.iduanju.core.novel.LegadoLogin
import app.iduanju.core.novel.LegadoReplaceStore
import app.iduanju.core.novel.NovelCache
import app.iduanju.core.novel.NovelChapter
import app.iduanju.core.novel.NovelHit
import app.iduanju.core.plugin.DomainRule
import app.iduanju.core.plugin.PluginBundle
import app.iduanju.core.plugin.PluginSubscription
import app.iduanju.core.tvbox.LenientJson
import app.iduanju.core.tvbox.TVBoxState
import app.iduanju.manga.MangaStore
import app.iduanju.novel.NovelProgressStore
import app.iduanju.novel.NovelSyncBus
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.home.BoardCache
import app.iduanju.ui.home.HomeCacheRevision
import app.iduanju.ui.home.HomeFingerprint
import app.iduanju.ui.home.HomeStateSnapshot
import app.iduanju.ui.home.PluginEditorialCache
import app.iduanju.ui.home.applyRestore
import app.iduanju.ui.home.homeRefreshGate
import app.iduanju.ui.home.toFingerprint
import app.iduanju.ui.search.clearSearchHotCache
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.Inflater


/**
 * Full-fidelity local backup & smart-merge restore (`.idjbackup`).
 *
 * Binary framing (`IDJB\x01` + raw deflate RFC 1951) and JSON schema are 100% compatible with iOS `AppBackup.swift`,
 * including the `portable` cross-platform payload (watch progress, favorites, installed plugins, subscriptions,
 * MacCMS sites, TVBox configs, Legado book sources, manga). 已移除功能的旧字段（portable.music / tgChannels）
 * 以原始 JSON 透传保留，旧备份恢复不崩、再导出不丢。
 */
object AppBackup {
    const val FILE_EXTENSION = "idjbackup"
    const val MAGIC_STRING = "idjbackup-v1"
    private val BINARY_HEADER = byteArrayOf(0x49, 0x44, 0x4A, 0x42, 0x01) // "IDJB" + v1

    data class RestoreSummary(
        val plugins: Int = 0,
        val cmsSites: Int = 0,
        val favorites: Int = 0,
        val history: Int = 0,
        val bookSources: Int = 0,
        val books: Int = 0,
    ) {
        val toastText: String
            get() {
                val parts = ArrayList<String>()
                if (plugins > 0) parts += "插件 $plugins 个"
                if (cmsSites > 0) parts += "采集站 $cmsSites 个"
                if (favorites > 0) parts += "收藏 $favorites 部"
                if (history > 0) parts += "历史 $history 条"
                if (bookSources > 0) parts += "书源 $bookSources 个"
                if (books > 0) parts += "书籍 $books 本"
                return if (parts.isEmpty()) "已恢复备份设置" else "已恢复：" + parts.joinToString(" · ")
            }
    }

    internal val gson = Gson()

    class BackupException(message: String) : Exception(message)

    fun isBackupData(data: ByteArray): Boolean {
        if (data.size >= BINARY_HEADER.size && BINARY_HEADER.indices.all { data[it] == BINARY_HEADER[it] }) return true
        if (data.isNotEmpty() && data[0] == '{'.code.toByte()) {
            val head = String(data, 0, minOf(data.size, 320), Charsets.UTF_8)
            return head.contains("\"$MAGIC_STRING\"")
        }
        return false
    }

    internal val BACKUP_PREFS = listOf("idj", "library", "novel", "danmaku", "player", "stv_music_fx_v1", "idj_player_prefs")

    suspend fun createBackupData(ctx: Context): ByteArray {
        val root = createBackupJson(ctx)
        return withContext(Dispatchers.IO) { encodeArchive(root.toString().toByteArray(Charsets.UTF_8)) }
    }

    internal suspend fun createBackupJson(ctx: Context): JSONObject = createBackupJsonImpl(ctx)

    /** 已移除功能（音乐 / Telegram 频道）的 portable 字段原始 JSON 暂存键：恢复时存入、导出时原样写回。 */
    internal const val LEGACY_MUSIC_KEY = "stv.legacy.music"
    internal const val LEGACY_TG_CHANNELS_KEY = "stv.legacy.tgChannels"

    suspend fun restore(ctx: Context, rawData: ByteArray): RestoreSummary {
        val parsed = withContext(Dispatchers.IO) { parseArchive(rawData) }
        return restore(ctx, parsed)
    }

    internal fun parseArchive(rawData: ByteArray): JSONObject {
        if (!isBackupData(rawData)) throw BackupException("不是有效的 i短剧 备份文件（.idjbackup）")
        val obj = runCatching { JSONObject(String(decodeArchive(rawData), Charsets.UTF_8)) }.getOrNull()
            ?: throw BackupException("备份文件已损坏或版本不受支持")
        if (obj.optString("magic") != MAGIC_STRING) throw BackupException("不是有效的 i短剧 备份文件（.idjbackup）")
        return obj
    }

    internal suspend fun restore(ctx: Context, parsed: JSONObject): RestoreSummary =
        restoreImpl(ctx, parsed)

    // ── Compression & Wire Framing (100% compatible with Apple NSData .zlib = raw deflate) ─────────────

    internal fun encodeArchive(jsonBytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true) // nowrap = true -> RFC 1951 raw deflate (matches iOS)
        return try {
            deflater.setInput(jsonBytes)
            deflater.finish()
            val out = ByteArrayOutputStream(jsonBytes.size / 2 + 16)
            out.write(BINARY_HEADER)
            val buf = ByteArray(8192)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } catch (_: Exception) {
            jsonBytes
        } finally {
            deflater.end()
        }
    }

    internal fun decodeArchive(raw: ByteArray): ByteArray {
        if (raw.size >= BINARY_HEADER.size && BINARY_HEADER.indices.all { raw[it] == BINARY_HEADER[it] }) {
            val payload = raw.copyOfRange(BINARY_HEADER.size, raw.size)
            // First try raw deflate (nowrap = true, iOS NSData .zlib), then fallback to standard zlib header.
            return inflate(payload, nowrap = true) ?: inflate(payload, nowrap = false)
                ?: throw BackupException("备份文件已损坏或版本不受支持")
        }
        return raw
    }

    private fun inflate(payload: ByteArray, nowrap: Boolean): ByteArray? {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(payload)
            val out = ByteArrayOutputStream(payload.size * 2)
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, n)
                }
                if (out.size() > (96 shl 20)) return null
            }
            val bytes = out.toByteArray()
            bytes.takeIf { it.isNotEmpty() && it[0] == '{'.code.toByte() }
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    internal fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    internal fun unb64(s: String): ByteArray = Base64.decode(s, Base64.DEFAULT)

    internal fun writeAtomic(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) { dest.delete(); tmp.renameTo(dest) }
    }

    internal fun isSafeSingleName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')

    internal fun isSafeRelativePath(rel: String): Boolean {
        val parts = rel.split('/')
        return parts.isNotEmpty() && parts.all { isSafeSingleName(it) }
    }
}

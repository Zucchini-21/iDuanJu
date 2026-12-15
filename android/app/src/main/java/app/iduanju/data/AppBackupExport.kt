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
import app.iduanju.data.AppBackup.BackupException
import app.iduanju.data.AppBackup.RestoreSummary


/** 未压缩的归档 JSON。 */
internal suspend fun AppBackup.createBackupJsonImpl(ctx: Context): JSONObject {
    val app = IdjApp.instance
    withContext(Dispatchers.Main.immediate) { app.library.flush() }
    app.tvbox.flushForBackup()

    val portable = withContext(Dispatchers.Main.immediate) { buildPortable(ctx, app) }
    val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.6"

    return withContext(Dispatchers.IO) {
        val root = JSONObject()
        root.put("magic", MAGIC_STRING)
        root.put("version", 1)
        // Swift JSONDecoder default Date decoding expects seconds since 2001-01-01 (Apple reference date).
        root.put("createdAt", System.currentTimeMillis() / 1000.0 - 978307200.0)
        root.put("appVersion", ver)
        root.put("portable", portable)

        // 1. Android SharedPreferences lossless snapshot (strictly excluding Hongguo web credentials).
        val prefsObj = exportAndroidPrefs(ctx)
        root.put("androidPrefsBase64", b64(prefsObj.toString().toByteArray(Charsets.UTF_8)))

        // 2. Installed plugin files (bundle.idjplugin, storage.json, plus peer unpacked files for cross-platform stability)
        val pluginFiles = JSONObject()
        run {
            val pluginsRoot = File(ctx.filesDir, "plugins")
            pluginsRoot.listFiles()?.filter { it.isDirectory && isSafeSingleName(it.name) }?.sortedBy { it.name }?.forEach { dir ->
                val filesMap = JSONObject()
                dir.listFiles()?.filter { it.isFile && it.name != "plugin.log" && isSafeSingleName(it.name) && it.length() <= (4 shl 20) }?.sortedBy { it.name }?.forEach { f ->
                    runCatching { filesMap.put(f.name, b64(f.readBytes())) }
                }
                if (filesMap.length() > 0) pluginFiles.put(dir.name, filesMap)
            }
        }
        root.put("pluginFiles", pluginFiles)

        // 3. TVBox configs & local attachments (exact same layout keys as iOS: tvbox_store_v2.json, repos/*, local/*)
        val tvboxFiles = JSONObject()
        var tvboxBytes = 0
        val stateFile = File(ctx.filesDir, "tvbox_store_v2.json")
        if (stateFile.isFile && stateFile.length() <= (4 shl 20)) {
            runCatching {
                val bytes = stateFile.readBytes()
                tvboxFiles.put("tvbox_store_v2.json", b64(bytes))
                tvboxBytes += bytes.size
            }
        }
        run {
            val tvboxRoot = File(ctx.filesDir, "tvbox")
            for (sub in listOf("repos", "local")) {
                val subDir = File(tvboxRoot, sub)
                subDir.listFiles()?.filter { it.isFile && isSafeSingleName(it.name) }?.forEach { f ->
                    val rel = "$sub/${f.name}"
                    val sz = f.length().toInt()
                    if (sz <= (8 shl 20) && tvboxBytes + sz <= (24 shl 20)) {
                        runCatching {
                            val bytes = f.readBytes()
                            tvboxFiles.put(rel, b64(bytes))
                            tvboxBytes += bytes.size
                        }
                    }
                }
            }
        }
        root.put("tvboxFiles", tvboxFiles)

        // 4. Legado book sources (stored as JSON array in SharedPreferences "novel" -> "sources")
        val novelSp = ctx.getSharedPreferences("novel", Context.MODE_PRIVATE)
        val rawSources = novelSp.getString("sources", null)
        if (!rawSources.isNullOrBlank() && rawSources != "[]") {
            val bytes = rawSources.toByteArray(Charsets.UTF_8)
            if (bytes.size <= (32 shl 20)) {
                root.put("legadoSourcesBase64", b64(bytes))
            }
        }

        // 5. Local novel file + Android web novel shelf metadata (`novel-cache-v2/*/book.json`, skipping chapter bodies)
        val novelFiles = JSONObject()
        run {
            var novelBytes = 0
            run {
                val localTxt = File(ctx.filesDir, "novel-local.txt")
                if (localTxt.isFile && localTxt.length() <= (12 shl 20)) {
                    runCatching {
                        val bytes = localTxt.readBytes()
                        novelFiles.put("novel-local.txt", b64(bytes))
                        novelBytes += bytes.size
                    }
                }
            }
            val novelCache = NovelCache(File(ctx.filesDir, "novel-cache-v2"))
            for ((dirName, bookJsonFile) in novelCache.listBookJsonFiles()) {
                if (!isSafeSingleName(dirName)) continue
                val sz = bookJsonFile.length().toInt()
                if (sz <= (4 shl 20) && novelBytes + sz <= (24 shl 20)) {
                    runCatching {
                        val bytes = bookJsonFile.readBytes()
                        novelFiles.put("android-books/$dirName/book.json", b64(bytes))
                        novelBytes += bytes.size
                    }
                }
            }
        }
        root.put("novelFiles", novelFiles)

        root
    }
}

private fun AppBackup.buildPortable(ctx: Context, app: IdjApp): JSONObject {
    val out = JSONObject()

    // Progress + LWW deletion tombstones
    val progArr = JSONArray()
    app.library.history.forEach { p ->
        progArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(p.seriesId))
            .put("title", p.title)
            .put("cover", p.cover)
            .put("epIndex", p.episodeIndex)
            .put("ep", p.episodeNumber)
            .put("sec", p.seconds)
            .put("dur", p.duration)
            .put("updatedAtMs", p.updatedAt)
            .put("epTitle", p.episodeTitle)
            .put("epGroup", p.episodeGroup))
    }
    out.put("progress", progArr)
    out.put("progressMeta", app.library.watchHistoryMeta().toJSON())

    // Favorites + LWW deletion tombstones
    val favArr = JSONArray()
    app.library.favorites.forEach { (sid, v) ->
        favArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(sid))
            .put("title", v.first)
            .put("cover", v.second)
            .put("updatedAtMs", v.third))
    }
    out.put("favorites", favArr)
    out.put("favoritesMeta", app.library.favoritesMeta().toJSON())

    // Search history + LWW deletion tombstones
    out.put("searchHistory", JSONArray(app.library.searchHistory.toList()))
    out.put("searchHistoryMeta", app.library.searchHistoryMeta().toJSON())

    // MacCMS sites
    out.put("cmsSites", JSONArray(app.cms.sites.map { it.toJSON() }))

    // Plugin subscriptions
    out.put("pluginSubscriptions", JSONArray(app.plugins.subscriptions.map { it.toJSON() }))

    // Portable plugin bundles (so iOS & Android can both install plugins seamlessly!)
    val pluginsRoot = File(ctx.filesDir, "plugins")
    val bundles = JSONArray()
    app.plugins.plugins.forEach { p ->
        val bundleFile = File(pluginsRoot, "${p.id}/bundle.idjplugin")
        val text = bundleFile.takeIf { it.isFile && it.length() <= (2 shl 20) }?.let { runCatching { it.readText() }.getOrNull() }
        if (!text.isNullOrBlank()) {
            val storageFile = File(pluginsRoot, "${p.id}/storage.json")
            val storage = storageFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { runCatching { it.readText() }.getOrNull() }
            val cookiesFile = File(pluginsRoot, "${p.id}/cookies.json")
            val cookiesArr = cookiesFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { f ->
                runCatching { JSONArray(f.readText()) }.getOrNull()
            }
            bundles.put(JSONObject()
                .put("id", p.id)
                .put("enabled", p.enabled)
                .put("origin", p.origin)
                .put("bundleText", text)
                .put("extraDomains", JSONArray(p.extraDomains))
                .apply {
                    if (storage != null) put("storageJson", storage)
                    if (cookiesArr != null && cookiesArr.length() > 0) put("cookies", cookiesArr)
                })
        }
    }
    out.put("pluginBundles", bundles)

    // Telegram channels（功能已移除：旧备份恢复时暂存的原始 JSON 原样透传，字段保留兼容）
    out.put("tgChannels", runCatching {
        JSONArray(ctx.getSharedPreferences("idj", Context.MODE_PRIVATE).getString(LEGACY_TG_CHANNELS_KEY, null) ?: "[]")
    }.getOrDefault(JSONArray()))

    // Manga favorites (with tombstones) & progress (with tombstones)
    out.put("mangaFavorites", JSONArray(app.manga.favorites.map { it.json() }))
    out.put("mangaFavMeta", app.manga.favMeta().toJSON())
    out.put("mangaProgress", JSONArray(app.manga.recent.take(100).map { p ->
        JSONObject()
            .put("item", p.item.json())
            .put("chapterId", p.chapterId)
            .put("chapterTitle", p.chapterTitle)
            .put("page", p.page)
            .put("pages", p.pages)
            .put("updatedAtMs", p.at)
    }))
    out.put("mangaProgressMeta", app.manga.progressMeta().toJSON())

    // Novels: shelf books + per-book reading progress + readTime + deletion tombstones
    val novelSp = ctx.getSharedPreferences("novel", Context.MODE_PRIVATE)
    val novelCache = NovelCache(File(ctx.filesDir, "novel-cache-v2"))
    val savedBooks = runCatching { novelCache.books() }.getOrDefault(emptyList())
    val progMap = NovelProgressStore.readAll(novelSp)
    val lastObj = runCatching { JSONObject(novelSp.getString("last", "{}") ?: "{}") }.getOrDefault(JSONObject())
    val lastSrc = lastObj.optString("source")
    val lastUrl = lastObj.optString("url")
    val lastCh = lastObj.optInt("chapter", -1)

    val novelBooksArr = JSONArray()
    val novelProgArr = JSONArray()
    var chapterBudget = 24000
    for (saved in savedBooks) {
        val cKey = "web|${saved.source}|${saved.book.url}"
        val pKey = "${saved.source}|${saved.book.url}"
        val cover = saved.details?.cover?.takeIf { it.isNotBlank() } ?: saved.book.cover
        val author = saved.details?.author?.takeIf { it.isNotBlank() } ?: saved.book.author
        val bJson = JSONObject()
            .put("key", cKey)
            .put("title", saved.book.name)
            .put("format", "web")
            .put("sourceURL", saved.source)
            .put("bookURL", saved.book.url)
            .put("tocURL", saved.book.url)
            .put("addedAtMs", saved.addedAt)
        if (author.isNotBlank()) bJson.put("author", author)
        if (cover.isNotBlank()) bJson.put("coverURL", cover)
        if (saved.chapters.isNotEmpty() && chapterBudget > 0) {
            val count = minOf(saved.chapters.size, chapterBudget)
            chapterBudget -= count
            val chArr = JSONArray()
            for (i in 0 until count) {
                val ch = saved.chapters[i]
                chArr.put(JSONObject().put("title", ch.title).put("url", ch.url))
            }
            bJson.put("chapters", chArr)
        }
        novelBooksArr.put(bJson)

        val rec = progMap[pKey]
        val readTimeMs = novelSp.getLong("reader.time.$pKey", 0L)
        if (rec != null || (saved.source == lastSrc && saved.book.url == lastUrl && lastCh >= 0) || readTimeMs > 0L) {
            val ch = rec?.chapter ?: if (saved.source == lastSrc && saved.book.url == lastUrl && lastCh >= 0) lastCh else 0
            val off = rec?.offset ?: novelSp.getInt("reader.offset.$pKey.$ch", 0)
            val ts = rec?.updatedAt?.takeIf { it > 0L } ?: saved.addedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val chTitle = rec?.chapterTitle?.takeIf { it.isNotBlank() } ?: saved.chapters.getOrNull(ch)?.title.orEmpty()
            val pJson = JSONObject()
                .put("key", cKey)
                .put("chapter", ch)
                .put("offset", off)
                .put("updatedAtMs", ts)
            if (chTitle.isNotBlank()) pJson.put("chapterTitle", chTitle)
            if (readTimeMs > 0L) pJson.put("readTimeSec", readTimeMs / 1000.0)
            novelProgArr.put(pJson)
        }
    }
    out.put("novelBooks", novelBooksArr)
    out.put("novelProgress", novelProgArr)
    val delBooks = NovelProgressStore.readDeletedBooks(novelSp)
    out.put("novelMeta", JSONObject().put("deletedBooks", JSONObject().apply { delBooks.forEach { (k, v) -> put(k, v) } }))

    // Legado replace rules
    val replaceRules = LegadoReplaceStore.all()
    if (replaceRules.isNotEmpty()) {
        out.put("legadoReplaceRulesJson", LegadoReplaceStore.exportJson())
    }

    // Legado source login state + cookies
    val legadoStates = LegadoLogin.exportAuthStatesForSync()
    val legadoCookies = LegadoCookies.snapshotAll()
    if (legadoStates.isNotEmpty() || legadoCookies.isNotEmpty()) {
        val authObj = JSONObject()
        if (legadoStates.isNotEmpty()) {
            val stObj = JSONObject()
            for ((src, m) in legadoStates) {
                val sItem = JSONObject()
                m["loginInfo"]?.takeIf { it.isNotBlank() }?.let { sItem.put("loginInfo", it) }
                m["loginHeader"]?.takeIf { it.isNotBlank() }?.let { sItem.put("loginHeader", it) }
                m["webLogin"]?.takeIf { it.isNotBlank() }?.let { sItem.put("webLogin", it) }
                m["_updatedAtMs"]?.toLongOrNull()?.takeIf { it > 0L }?.let { sItem.put("updatedAtMs", it) }
                m["_loggedOutAtMs"]?.toLongOrNull()?.takeIf { it > 0L }?.let { sItem.put("loggedOutAtMs", it) }
                if (sItem.length() > 0) stObj.put(src, sItem)
            }
            if (stObj.length() > 0) authObj.put("states", stObj)
        }
        if (legadoCookies.isNotEmpty()) {
            val cArr = JSONArray()
            for (c in legadoCookies) {
                val co = JSONObject()
                    .put("name", c.name)
                    .put("value", c.value)
                    .put("domain", c.domain)
                    .put("path", c.path)
                    .put("secure", c.secure)
                c.expiresMs?.let { co.put("expiresMs", it) }
                cArr.put(co)
            }
            authObj.put("cookies", cArr)
        }
        out.put("legadoAuth", authObj)
    }

    // Music（功能已移除：旧备份恢复时暂存的原始 JSON 原样透传，字段保留兼容）
    out.put("music", runCatching {
        JSONObject(ctx.getSharedPreferences("idj", Context.MODE_PRIVATE).getString(LEGACY_MUSIC_KEY, null) ?: "{}")
    }.getOrDefault(JSONObject()))

    // Hongguo Web Account login state + cookies
    app.hgWebAccount.exportPortableAuthJson()?.let { out.put("hongguoAccount", it) }

    // Content filter word lists
    if (app.contentFilter.updatedAtMs > 0L) {
        out.put(
            "contentFilter",
            JSONObject()
                .put("cjk", JSONArray(app.contentFilter.cjk))
                .put("latin", JSONArray(app.contentFilter.latin))
                .put("nonConsent", JSONArray(app.contentFilter.nonConsent))
                .put("updatedAtMs", app.contentFilter.updatedAtMs),
        )
    }

    // Generic plugin login account profiles
    if (app.pluginAccounts.profiles.isNotEmpty()) {
        val accts = JSONObject()
        app.pluginAccounts.profiles.forEach { (pid, prof) ->
            accts.put(pid, JSONObject()
                .put("id", prof.id)
                .put("nickname", prof.nickname)
                .put("avatarURL", prof.avatarUrl)
                .put("subtitle", prof.subtitle))
        }
        out.put("pluginAccounts", accts)
    }

    // Home ordering, folded sources & feature tab switches
    val st = app.settings
    // 排序、隐藏、别名、置顶为空时也导出空值：三方合并要靠它区分「全部取消」和「对端没导出」
    out.put("homePrefs", JSONObject().apply {
        put("homeOrder", JSONArray(st.homeOrder))
        put("homeHidden", JSONArray(st.homeHidden.sorted()))
        if (st.homeFolders.isNotEmpty()) {
            val fArr = JSONArray()
            for (f in st.homeFolders) {
                fArr.put(JSONObject()
                    .put("id", f.id)
                    .put("name", f.name)
                    .put("icon", f.icon)
                    .put("sourceKeys", JSONArray(f.sourceKeys))
                    .put("lastActiveKey", f.lastActiveKey ?: "")
                    .put("locked", f.locked))
            }
            put("homeFolders", fArr)
        }
        val aObj = JSONObject()
        st.homeAliases.forEach { (k, v) -> aObj.put(k, v) }
        put("homeAliases", aObj)
        put("pinnedSearchSources", JSONArray(st.pinnedSearchSources))
        // 已移除入口的开关字段保留兼容：从原始 prefs 读、恢复时写回原始 prefs
        put("showChannelsTab", ctx.getSharedPreferences("idj", Context.MODE_PRIVATE).getBoolean("stv.home.showChannels", true))
        put("showMangaTab", st.showMangaTab)
        put("showNovelTab", st.showNovelTab)
        put("showMusicTab", ctx.getSharedPreferences("idj", Context.MODE_PRIVATE).getBoolean("stv.home.showMusic", true))
        put("showTVBoxTab", st.showTVBoxTab)
        put("enableCMS", st.enableCMS)
    })

    out.put("adultUnlocked", app.cms.adultUnlocked)
    out.put("adStripEnabled", app.settings.adStripEnabled)
    return out
}


internal fun AppBackup.shouldBackupPrefKey(prefName: String, key: String): Boolean {
    // Hongguo auth syncs cleanly via `portable.hongguoAccount`; 旧 WebDAV 凭据键同样永不离开本机。
    if (key.startsWith("stv.hg.web.") || key.startsWith("hg.web.") || key.startsWith("stv.webdav.") || key.startsWith("webdav.")) return false
    // 设备 ID、引导页、更新检查、缓存等只属于本机，不导出也不导入（原 SyncPrefKeys 设备本地表内联于此）
    if (isDeviceLocalPrefKey(prefName, key)) return false
    // Legado sources are exported separately in `legadoSourcesBase64` to avoid duplicating multi-MB blobs.
    if (prefName == "novel" && key == "sources") return false
    return true
}

internal fun AppBackup.exportAndroidPrefs(ctx: Context): JSONObject {
    val out = JSONObject()
    for (name in BACKUP_PREFS) {
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        val entries = JSONObject()
        val all = sp.all
        for (k in all.keys.sorted()) {
            val v = all[k]
            if (!shouldBackupPrefKey(name, k) || v == null) continue
            val entry = JSONObject()
            when (v) {
                is Boolean -> entry.put("t", "b").put("v", v)
                is Int -> entry.put("t", "i").put("v", v)
                is Long -> entry.put("t", "l").put("v", v)
                is Float -> entry.put("t", "f").put("v", v.toDouble())
                is String -> entry.put("t", "s").put("v", v)
                is Set<*> -> entry.put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> continue
            }
            entries.put(k, entry)
        }
        if (entries.length() > 0) out.put(name, entries)
    }
    return out
}


/** 设备本地键：只属于本机，不导出也不导入。 */
private fun isDeviceLocalPrefKey(prefName: String, key: String): Boolean = when (prefName) {
    "idj" -> key in setOf(
        "stv.onboarding.done", "update.lastCheck", "update.ignoredTag", "stv.danmaku.did", "stv.danmaku.iid",
        "hg.purePlayerDevice", "dev.playerSystemProxy", "playbackCacheMB", "stv.music.cloudPlaylists",
    ) || key.startsWith("stv.huangguo.")
    "novel" -> key == "rankSource" || key.startsWith("cloudShelf.")
    else -> false
}

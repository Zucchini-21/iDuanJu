package app.iduanju.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.data.AppBackup
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.ButtonSize
import app.iduanju.ui.components.ButtonTone
import app.iduanju.ui.components.DialogAction
import app.iduanju.ui.components.GlassAlert
import app.iduanju.ui.components.GlassButton
import app.iduanju.ui.components.GlassSlider
import app.iduanju.ui.components.GlassStyle
import app.iduanju.ui.components.GlassStylePref
import app.iduanju.ui.components.GlassTextField
import app.iduanju.ui.components.GlassToast
import app.iduanju.ui.components.SegmentedTabs
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 功能管理：原「我的」页里除 片源插件账号管理 / 我的收藏 / 片源管理 / 插件 之外的全部入口都搬到这里。
 * 每一行都是 [ProfileScreen] 原有实现的逐行移植（数据来源、文案、跳转路由均未改动），
 * 便于「我的」页只留下高频的四个入口。
 */
@Composable
fun FeatureManagementScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val go = LocalNavigate.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var showReleaseList by remember { mutableStateOf(false) }
    var editUpdateMirror by remember { mutableStateOf(false) }
    var backupBusy by remember { mutableStateOf(false) }
    var crashText by remember { mutableStateOf<String?>(null) }
    // 与「我的」页一致：行在执行完动作后仍停留在页面上，结果同时通过 Toast 告知。
    val notify: (String) -> Unit = { message = it; GlassToast.show(it, long = true) }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = AppBackup.createBackupData(ctx)
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入目标文件")
                }
                val kb = maxOf(1, bytes.size / 1024)
                "已导出完整备份（$kb KB）"
            }.onSuccess(notify).onFailure { notify("备份导出失败：${it.message ?: "未知错误"}") }
            backupBusy = false
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取备份文件")
                }
                AppBackup.restore(ctx, bytes).toastText
            }.onSuccess(notify).onFailure { notify("恢复失败：${it.message ?: "文件无效"}") }
            backupBusy = false
        }
    }

    val list = rememberLazyListState()

    SubPage("功能管理", onBack, { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 4 }) { top ->
        LazyColumn(
            Modifier.fillMaxSize(),
            list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 12.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item("library", "group") {
                GroupItem("发现与追踪") {
                    val lib = ia.library
                    LinkRow("观看历史", ProfileIcons.history, trailing = lib.history.size.takeIf { it > 0 }?.toString()) { go("library/history") }
                    RowDivider()
                    LinkRow("剧星榜", ProfileIcons.star) { go("actorRank") }
                }
            }
            item("content", "group") {
                GroupItem("内容") {
                    LinkRow("Telegram 频道", ProfileIcons.telegram, trailing = "${ia.tg.visible(ia.cms.adultUnlocked).size} 个") { go("home/channels") }
                    RowDivider()
                    LinkRow("漫画", ProfileIcons.manga, trailing = ia.manga.favorites.size.takeIf { it > 0 }?.let { "收藏 $it" }) { go("home/manga") }
                    RowDivider()
                    LinkRow("小说", ProfileIcons.manga, sub = "TXT、阅读书源、搜索与发现") { go("novel") }
                    RowDivider()
                    val loggedMusic = ia.musicStore.sourcePrefs.count { !it.customCookie.isNullOrBlank() }
                    val totalMusicSrc = ia.musicStore.enabledOnlineSources.size + ia.musicStore.nasConfigs.size
                    LinkRow(
                        "音乐与音源设置",
                        Icons.Filled.MusicNote,
                        sub = "账号登录、音源优先级、个人 NAS 与缓存",
                        trailing = if (loggedMusic > 0) "已登 $loggedMusic · $totalMusicSrc 源" else "$totalMusicSrc 源",
                    ) { go("music/settings") }
                    RowDivider()
                    LinkRow("下载管理", ProfileIcons.download) { go("downloads") }
                    RowDivider()
                    LinkRow(
                        "内容过滤词表",
                        ProfileIcons.sources,
                        sub = "自维护未成年人与非自愿题材词表，保存后立即生效",
                        trailing = if (ia.contentFilter.isDefault) "默认" else "已自定义",
                    ) { go("content-filter") }
                }
            }
            item("backup", "group") {
                GroupItem("数据备份与迁移") {
                    LinkRow(
                        "WebDAV 多端同步",
                        ProfileIcons.cloud,
                        trailing = ia.webdav.statusBadge ?: "未配置",
                        sub = "iOS / Android 双向合并进度、收藏与已装插件",
                    ) { go("webdav") }
                    RowDivider()
                    LinkRow(
                        if (backupBusy) "正在处理备份…" else "导出完整备份（.idjbackup）",
                        ProfileIcons.backup,
                        sub = "无损打包插件、采集站、TVBox、进度、收藏与书源",
                    ) {
                        if (!backupBusy) {
                            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                            exportBackupLauncher.launch("i短剧备份-$stamp.${AppBackup.FILE_EXTENSION}")
                        }
                    }
                    RowDivider()
                    LinkRow(
                        "从备份文件恢复",
                        ProfileIcons.restore,
                        sub = "智能合并导入，不覆盖本机更新的观看进度",
                    ) {
                        if (!backupBusy) importBackupLauncher.launch(arrayOf("*/*"))
                    }
                }
            }
            item("look", "group") { GroupItem("外观") { AppearanceRows() } }
            if (!app.iduanju.BuildConfig.IDJ_ISOLATED_QA) item("update", "group") {
                GroupItem("更新与维护") {
                    val up = ia.updater
                    LinkRow("检查更新", ProfileIcons.update, trailing = if (up.checking) "检查中…" else up.currentVersion.joinToString(".")) {
                        scope.launch { up.manualCheck()?.let(notify) }
                    }
                    RowDivider()
                    LinkRow(
                        "版本列表与回退",
                        ProfileIcons.update,
                        sub = "查看所有 Android 历史版本，更新异常时可下载旧版回退",
                    ) { showReleaseList = true }
                    RowDivider()
                    SwitchRow(
                        "自动检测更新",
                        ProfileIcons.update,
                        "启动时自动检查 GitHub 新版本，关闭后仍可手动检查",
                        up.autoCheckEnabled,
                    ) { enabled ->
                        up.updateAutoCheckEnabled(enabled)
                        notify(if (enabled) "已开启启动自动检测更新" else "已关闭自动检测更新")
                    }
                    RowDivider()
                    LinkRow(
                        "更新加速镜像",
                        ProfileIcons.update,
                        sub = "国内更新可配置 GitHub 镜像前缀，下载强制校验 SHA-256",
                        trailing = up.mirrorLabel,
                    ) { editUpdateMirror = true }
                }
            }
            item("maintenance", "group") {
                GroupItem("设备维护") {
                    LinkRow("开源许可", ProfileIcons.license) { go("licenses") }
                    RowDivider()
                    ActRow("重载插件运行时", ProfileIcons.reset, scope, notify) {
                        withContext(Dispatchers.IO) { ia.plugins.reloadFromDisk() }
                        "已重载所有插件运行时"
                    }
                    RowDivider()
                    ActRow("清空封面缓存", ProfileIcons.photos, scope, notify) {
                        coil.Coil.imageLoader(ctx).let { l -> l.memoryCache?.clear(); withContext(Dispatchers.IO) { l.diskCache?.clear() } }; "封面缓存已清空"
                    }
                    RowDivider()
                    ActRow("清空播放缓存", ProfileIcons.trash, scope, notify) { withContext(Dispatchers.IO) { java.io.File(ctx.cacheDir, "hg-play").deleteRecursively() }; "播放缓存已清空" }
                    RowDivider()
                    LinkRow(
                        "上次崩溃日志",
                        ProfileIcons.file,
                        sub = "闪退后重新打开 App 即可在此查看堆栈，便于反馈问题",
                        trailing = if (java.io.File(ctx.filesDir, "last_crash.txt").isFile) "有记录" else "无",
                    ) {
                        val f = java.io.File(ctx.filesDir, "last_crash.txt")
                        crashText = runCatching { if (f.isFile) f.readText() else "" }.getOrDefault("")
                        if (crashText.isNullOrEmpty()) notify("没有崩溃记录")
                    }
                }
            }
            item("footer", "footer") {
                Text(
                    message ?: "所有数据由本机直连上游，观看记录和收藏只保存在本机。",
                    color = if (message != null) c.accentWarm else c.secondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    crashText?.let { text ->
        GlassAlert(
            onDismissRequest = { crashText = null },
            title = "上次崩溃日志",
            message = "如果内容太长，截屏前半部分即可定位。",
            actions = listOf(DialogAction("关闭") { crashText = null }),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
            ) {
                Text(text, color = c.secondary, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }

    if (showReleaseList) {
        app.iduanju.update.ReleaseListDialog(ia.updater) { showReleaseList = false }
    }

    if (editUpdateMirror) {
        var mirrorDraft by remember(ia.updater.mirrorPrefix) { mutableStateOf(ia.updater.mirrorPrefix) }
        var mirrorErr by remember { mutableStateOf<String?>(null) }
        GlassAlert(
            onDismissRequest = { editUpdateMirror = false },
            title = "更新加速镜像",
            message = "留空则直连 GitHub；通过镜像下载安装包时会强制校验官方 SHA-256 与系统签名。",
            actions = listOf(
                DialogAction("保存", ButtonTone.Primary) {
                    val err = ia.updater.setMirrorPrefix(mirrorDraft)
                    if (err != null) {
                        mirrorErr = err
                    } else {
                        editUpdateMirror = false
                        notify(if (ia.updater.mirrorPrefix.isEmpty()) "已恢复直连 GitHub 更新" else "已保存更新加速镜像：${ia.updater.mirrorLabel}")
                    }
                },
                DialogAction("取消") { editUpdateMirror = false },
            ),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassTextField(
                    value = mirrorDraft,
                    onValueChange = { mirrorDraft = it; mirrorErr = null },
                    placeholder = "https://gh-proxy.com/（留空直连）",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("直连", tone = ButtonTone.Glass, size = ButtonSize.Small) { mirrorDraft = ""; mirrorErr = null }
                    GlassButton("gh-proxy.com", tone = ButtonTone.Glass, size = ButtonSize.Small) { mirrorDraft = "https://gh-proxy.com/"; mirrorErr = null }
                    GlassButton("ghfast.top", tone = ButtonTone.Glass, size = ButtonSize.Small) { mirrorDraft = "https://ghfast.top/"; mirrorErr = null }
                }
                mirrorErr?.let { Text(it, color = c.accentWarm, fontSize = 12.sp) }
            }
        }
    }
}

/** [Group] with the page gutter (this page owns its own copy; [ProfileScreen] keeps a private one). */
@Composable
private fun GroupItem(title: String? = null, rows: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    Box(Modifier.padding(horizontal = 16.dp)) { Group(title, rows = rows) }

/** 玻璃质感 + 通透度 + 电视端模式切换; its own scope so dragging the slider recomposes only these rows. */
@Composable
private fun AppearanceRows() {
    val c = IdjThemeColors
    val ctx = LocalContext.current
    var confirmTvSwitch by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("玻璃质感", color = c.text, fontSize = 16.sp)
            SegmentedTabs(GlassStyle.entries, GlassStylePref.style, { it.label }, { GlassStylePref.update(it) })
            if (GlassStylePref.style == GlassStyle.LIQUID) {
                val strength = GlassStylePref.strength
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("通透度", color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("${(strength * 100).roundToInt()}%", color = c.secondary, fontSize = 13.sp)
                }
                GlassSlider(strength, { GlassStylePref.updateStrength(it) }, Modifier.testTag("profile.glass.strength"),
                    label = "通透度", valueText = { "${(it * 100).roundToInt()}%" })
            }
        }
        RowDivider()
        LinkRow(
            "切换为电视版界面",
            Icons.Outlined.LiveTv,
            sub = "横屏大字高对比焦点，适配电视与机顶盒遥控器",
        ) { confirmTvSwitch = true }
    }
    if (confirmTvSwitch) {
        GlassAlert(
            onDismissRequest = { confirmTvSwitch = false },
            title = "切换为电视版界面？",
            message = "将进入横屏遥控器布局。随时可在左侧栏「我的 → 切换为触屏手机/平板界面」一键切回。",
            actions = listOf(
                DialogAction("进入电视版", ButtonTone.Primary) {
                    confirmTvSwitch = false
                    app.iduanju.ui.tv.TvModePrefs.switchToTvUi(ctx)
                },
                DialogAction("取消") { confirmTvSwitch = false },
            ),
        )
    }
}

/** Maintenance row: runs [work] and reports its message in the footer. */
@Composable
private fun ActRow(title: String, icon: ImageVector, scope: CoroutineScope, onDone: (String) -> Unit, work: suspend () -> String) =
    LinkRow(title, icon) { scope.launch { onDone(runCatching { work() }.getOrElse { it.message ?: "失败" }) } }


/**
 * 「我的」页下方原有入口组（剧星榜 / Telegram 频道 / 漫画 / 小说 / 音乐与音源 / 下载管理 /
 * WebDAV / 导出与恢复备份）：与功能管理页同一批行、同一路由，保留在「我的」页继续滚动显示。
 * 外观 / 更新 / 设备维护仍只在功能管理页。
 */
@Composable
internal fun ProfileExtraGroups(notify: (String) -> Unit) {
    val ia = IdjApp.instance
    val go = LocalNavigate.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupBusy by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = AppBackup.createBackupData(ctx)
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入目标文件")
                }
                val kb = maxOf(1, bytes.size / 1024)
                "已导出完整备份（$kb KB）"
            }.onSuccess(notify).onFailure { notify("备份导出失败：${it.message ?: "未知错误"}") }
            backupBusy = false
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取备份文件")
                }
                AppBackup.restore(ctx, bytes).toastText
            }.onSuccess(notify).onFailure { notify("恢复失败：${it.message ?: "文件无效"}") }
            backupBusy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        GroupItem("发现与追踪") {
            LinkRow("剧星榜", ProfileIcons.star) { go("actorRank") }
        }
        GroupItem("内容") {
            LinkRow("Telegram 频道", ProfileIcons.telegram, trailing = "${ia.tg.visible(ia.cms.adultUnlocked).size} 个") { go("home/channels") }
            RowDivider()
            LinkRow("漫画", ProfileIcons.manga, trailing = ia.manga.favorites.size.takeIf { it > 0 }?.let { "收藏 $it" }) { go("home/manga") }
            RowDivider()
            LinkRow("小说", ProfileIcons.manga, sub = "TXT、阅读书源、搜索与发现") { go("novel") }
            RowDivider()
            val loggedMusic = ia.musicStore.sourcePrefs.count { !it.customCookie.isNullOrBlank() }
            val totalMusicSrc = ia.musicStore.enabledOnlineSources.size + ia.musicStore.nasConfigs.size
            LinkRow(
                "音乐与音源设置",
                Icons.Filled.MusicNote,
                sub = "账号登录、音源优先级、个人 NAS 与缓存",
                trailing = if (loggedMusic > 0) "已登 $loggedMusic · $totalMusicSrc 源" else "$totalMusicSrc 源",
            ) { go("music/settings") }
            RowDivider()
            LinkRow("下载管理", ProfileIcons.download) { go("downloads") }
        }
        GroupItem("数据备份与迁移") {
            LinkRow(
                "WebDAV 多端同步",
                ProfileIcons.cloud,
                trailing = ia.webdav.statusBadge ?: "未配置",
                sub = "iOS / Android 双向合并进度、收藏与已装插件",
            ) { go("webdav") }
            RowDivider()
            LinkRow(
                if (backupBusy) "正在处理备份…" else "导出完整备份（.idjbackup）",
                ProfileIcons.backup,
                sub = "无损打包插件、采集站、TVBox、进度、收藏与书源",
            ) {
                if (!backupBusy) {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                    exportBackupLauncher.launch("i短剧备份-$stamp.${AppBackup.FILE_EXTENSION}")
                }
            }
            RowDivider()
            LinkRow(
                "从备份文件恢复",
                ProfileIcons.restore,
                sub = "智能合并导入，不覆盖本机更新的观看进度",
            ) {
                if (!backupBusy) importBackupLauncher.launch(arrayOf("*/*"))
            }
        }
    }
}

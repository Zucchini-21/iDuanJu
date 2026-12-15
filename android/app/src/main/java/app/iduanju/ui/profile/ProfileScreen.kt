package app.iduanju.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.data.WatchProgress
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.*
import app.iduanju.ui.home.rootBottomInset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.saveable.rememberSaveable
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

private val ProfileBlue = Color(0xFF087FFC)

/** QA8 手机个人中心。收藏只提供入口，详情仍由独立收藏页管理。 */
@Composable
fun ProfileScreen(onOpenDetail: (String) -> Unit = {}, onOpenFeatureManagement: () -> Unit = {}) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val lib = ia.library
    val go = LocalNavigate.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var loginPluginId by remember { mutableStateOf<String?>(null) }
    var confirmLogoutPlugin by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Most rows sit far above the footer that shows the outcome, so it is also announced as a toast.
    val notify: (String) -> Unit = { message = it; GlassToast.show(it, long = true) }

    val loginPlugins by remember {
        derivedStateOf {
            val adult = ia.cms.adultUnlocked
            // Music plugin logins live inside 「听歌 / 音乐与音源设置」, not stacked on the Profile header.
            ia.plugins.visible(adult).filter { it.type != "music" && ia.plugins.manifest(it.id)?.login == true }
        }
    }
    LaunchedEffect(loginPlugins.map { it.id }) {
        for (p in loginPlugins) {
            if (ia.pluginAccounts.isLoggedIn(p.id)) {
                ia.pluginAccounts.refreshProfile(p.id, pullAfter = false)
            }
        }
    }

    val watching by remember { derivedStateOf { lib.continueWatching.take(10) } }
    val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    val inset = rootBottomInset() + if (ia.musicPlayer.shouldShowGlobalMiniBar) 110.dp else 38.dp
    val expanded = LocalLayoutMetrics.current.tier == SizeTier.Expanded
    val accountBlock: @Composable () -> Unit = {
        if (loginPlugins.isEmpty()) {
            AccountHeading("暂无可登录插件，点此管理插件", false) { go("plugins") }
        } else {
            PluginAccountsBlock(
                plugins = loginPlugins,
                onLogin = { loginPluginId = it },
                onSync = { pid -> scope.launch {
                    ia.pluginAccounts.syncAccount(pid, force = true)
                    notify(ia.pluginAccounts.lastSyncNote[pid] ?: "同步完成")
                } },
                onLogout = { pid, name -> confirmLogoutPlugin = pid to name },
            )
        }
    }
    val manage: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().profileCard(26.dp)) {
            ProfileRow("观看历史", Icons.Outlined.Schedule, lib.history.size) { go("library/history") }
            Hairline(Modifier.padding(start = 59.dp))
            ProfileRow("我的收藏", ProfileIcons.heart, lib.favorites.size) { go("library/favorites") }
            Hairline(Modifier.padding(start = 59.dp))
            ProfileRow("功能管理", Icons.Outlined.DashboardCustomize, null, onOpenFeatureManagement)
        }
        Spacer(Modifier.height(20.dp))
        Text(message ?: "i短剧 · QA8   $ver", color = if (message != null) ProfileBlue else c.secondary,
            fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    val shelf: @Composable () -> Unit = {
        ContinueShelf(watching, onOpenDetail, { go("library/history") }) { lib.removeProgress(it) }
    }
    Box(Modifier.fillMaxSize().background(if (c.dark) c.bg else Color(0xFFF2F2F7)).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.widthIn(max = if (expanded) 1200.dp else 600.dp).fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(top = 17.dp, bottom = inset),
                verticalArrangement = Arrangement.spacedBy(22.dp)) {
                item("title") { Text("我的", color = c.text, fontWeight = FontWeight.Black, fontSize = 32.sp,
                    lineHeight = 40.sp, modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() }) }
                item("shortcuts") { ProfileShortcuts(go) }
                item("account") { accountBlock() }
                if (!expanded) {
                    if (watching.isNotEmpty()) item("watching") { shelf() }
                    item("manage") { Column { manage() } }
                }
            }
            if (expanded) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(top = 24.dp, bottom = inset),
                    verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    if (watching.isNotEmpty()) item("watching") { shelf() }
                    item("manage") { Column { manage() } }
                }
            }
        }
    }

    loginPluginId?.let { pid ->
        PluginLoginDialog(
            pluginId = pid,
            onDismiss = { loginPluginId = null },
            onLoggedIn = { name ->
                notify("已登录：$name")
                if (ia.plugins.manifest(pid)?.type == app.iduanju.core.plugin.PluginType.music) {
                    scope.launch { ia.musicStore.syncCloudPlaylists() }
                }
            },
        )
    }

    confirmLogoutPlugin?.let { (pid, pname) ->
        GlassConfirm(
            onDismissRequest = { confirmLogoutPlugin = null },
            title = "退出「$pname」账号？",
            message = "退出后将停止该插件的云端历史与收藏同步，本地记录不受影响。",
            confirmText = "退出",
            destructive = true,
            onConfirm = {
                confirmLogoutPlugin = null
                scope.launch {
                    ia.pluginAccounts.logout(pid)
                    notify("已退出「$pname」账号")
                }
            },
        )
    }
}

@Composable
private fun Modifier.profileCard(radius: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    val c = IdjThemeColors
    return shadow(if (c.dark) 0.dp else 2.dp, shape, clip = false)
        .clip(shape).background(if (c.dark) c.surface else Color.White)
}

@Composable
private fun ProfileShortcuts(go: (String) -> Unit) {
    val c = IdjThemeColors
    val actions = remember { listOf(
        Triple("片源管理", ProfileIcons.server, "sources"),
        Triple("插件", ProfileIcons.plugin, "plugins"),
        Triple("收藏", ProfileIcons.heart, "library/favorites"),
        Triple("历史", Icons.Outlined.Schedule, "library/history"),
    ) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("常用", color = c.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() })
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = if (maxWidth < 330.dp) 9.dp else 12.dp
            val tile = ((maxWidth - gap * 3) / 4).coerceIn(70.dp, 110.dp)
            val labelSize = if (maxWidth < 330.dp) 12.sp else 14.sp
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                actions.forEach { (title, glyph, route) ->
                    Column(Modifier.weight(1f).heightIn(min = tile).fillMaxHeight()
                        .pressClick(label = title) { go(route) }.profileCard(23.dp).padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
                        Icon(glyph, null, tint = c.text, modifier = Modifier.size(30.dp))
                        Text(title, color = c.text, fontSize = labelSize, fontWeight = FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileRow(title: String, glyph: ImageVector, count: Int?, onClick: () -> Unit) {
    val c = IdjThemeColors
    Row(Modifier.fillMaxWidth().rowClick(onClick = onClick).heightIn(min = 58.dp).padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(ProfileBlue.copy(alpha = .10f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(glyph, null, tint = ProfileBlue, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(11.dp))
        Text(title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        count?.let { Text(it.toString(), color = c.secondary, fontSize = 14.sp, modifier = Modifier.padding(end = 7.dp)) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.tertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AccountHeading(note: String, expanded: Boolean, onClick: () -> Unit) {
    val c = IdjThemeColors
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().profileCard(26.dp).rowClick(onClick = onClick)
        .heightIn(min = 69.dp).padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Box(Modifier.size(44.dp).background(ProfileBlue.copy(alpha = .11f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Group, null, tint = ProfileBlue, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("片源插件账号", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(note, color = c.secondary, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.tertiary,
            modifier = Modifier.size(21.dp).rotate(if (expanded) 90f else 0f))
    }
}

/** Generic account cards for every installed enabled plugin with `permissions.login: true`. */
@Composable
private fun PluginAccountsBlock(
    plugins: List<app.iduanju.plugin.PluginStore.Installed>,
    onLogin: (String) -> Unit,
    onSync: (String) -> Unit,
    onLogout: (String, String) -> Unit,
) {
    val c = IdjThemeColors
    val accounts = IdjApp.instance.pluginAccounts
    var expanded by rememberSaveable { mutableStateOf(false) }
    val logged = plugins.count { accounts.isLoggedIn(it.id) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val action = if (expanded) "收起" else "管理与同步"
        AccountHeading("已登录 $logged/${plugins.size} 个，点此$action", expanded) { expanded = !expanded }
        if (expanded) plugins.forEach { plugin ->
            val pid = plugin.id
            val prof = accounts.profile(pid)
            val syncNote = accounts.lastSyncNote[pid]
            val isSyncing = pid in accounts.syncing
            val supportsQr = accounts.supportsQrLogin(pid)
            Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().dsCard(18.dp)
                    .then(if (prof == null) Modifier.rowClick(onClick = { onLogin(pid) }) else Modifier).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (prof == null) IconWell(Icons.Outlined.QrCodeScanner, 44.dp)
                else Box(Modifier.size(44.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
                    if (prof.avatarUrl.isNotEmpty()) AsyncImage(prof.avatarUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text(prof.nickname.take(1), color = c.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(prof?.nickname ?: "${plugin.name} 登录", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (prof != null) Tag(plugin.name)
                    }
                    Text(
                        if (prof == null) (if (supportsQr) "扫码连接账号，同步观看进度与收藏" else "登录插件账号，同步云端记录")
                        else (syncNote ?: prof.subtitle.ifEmpty { "已连接，观看进度与收藏自动同步" }),
                        color = c.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (prof == null) {
                    GlassButton(if (supportsQr) "去扫码" else "去登录", size = ButtonSize.Small, onClick = { onLogin(pid) })
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassButton(if (isSyncing) "同步中" else "同步", tone = ButtonTone.Glass, size = ButtonSize.Small, enabled = !isSyncing) { onSync(pid) }
                        GlassButton("退出", tone = ButtonTone.Glass, size = ButtonSize.Small) { onLogout(pid, plugin.name) }
                    }
                }
            }
        }
    }
}

/** iOS `ContinueRow`: 112×150 covers with the resume label and progress on the poster; long press deletes the record. */
@Composable
private fun ContinueShelf(list: List<WatchProgress>, onOpen: (String) -> Unit, onAll: () -> Unit, onRemove: (String) -> Unit) {
    val c = IdjThemeColors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("继续观看", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
            Row(Modifier.pressClick(onClick = onAll).heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("全部", color = c.secondary, fontSize = 14.sp)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.secondary, modifier = Modifier.size(17.dp))
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.seriesId }, contentType = { "watching" }) { p -> ContinueCover(p, onOpen, onRemove, Modifier.animateItem()) }
        }
    }
}

private val CoverScrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(0.7f))

@Composable
private fun ContinueCover(p: WatchProgress, onOpen: (String) -> Unit, onRemove: (String) -> Unit, modifier: Modifier) {
    val c = IdjThemeColors
    var menu by remember { mutableStateOf(false) }
    Box(modifier.width(112.dp)) {
        Column(Modifier.pressLongClick(label = "${p.title}，${p.resumeLabel}", longLabel = "删除观看记录", onLongClick = { menu = true }) { onOpen(p.seriesId) },
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(112.dp, 150.dp).clip(RoundedCornerShape(12.dp)).background(c.glass)) {
                Icon(ProfileIcons.film, null, tint = c.tertiary, modifier = Modifier.align(Alignment.Center).size(25.dp))
                AsyncImage(p.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().background(CoverScrim))
                Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(p.resumeLabel, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = .35f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(p.fraction).background(ProfileBlue, CircleShape))
                    }
                }
            }
            Text(p.title, color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GlassMenu(menu, { menu = false }) {
            GlassMenuItem("删除观看记录", icon = Icons.Outlined.Delete, destructive = true) { menu = false; onRemove(p.seriesId) }
        }
    }
}

/** Plain library cell: 3:4 cover + one title line. */
@Composable
internal fun CoverCell(title: String, cover: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = IdjThemeColors
    Column(modifier.pressClick(0.97f, label = title, onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(PosterShape).background(c.glass)) {
            AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Text(title, color = c.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

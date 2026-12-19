package app.iduanju.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.ui.components.GlassSearchField
import app.iduanju.ui.components.GlassSpinner
import app.iduanju.ui.components.Motion
import app.iduanju.ui.components.OptionChip
import app.iduanju.ui.components.PlainIconButton
import app.iduanju.ui.components.glassSurface
import app.iduanju.ui.components.GlassBackdropState
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.theme.IdjDarkColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the player reads from a channel's `media` JSON. */
internal class ChannelMeta(val logo: String, val sources: Int) {
    companion object {
        private val none = ChannelMeta("", 0)
        fun of(ep: HGEpisode): ChannelMeta = runCatching {
            val o = JSONObject(ep.media ?: "{}")
            ChannelMeta(o.optString("logo"), o.optJSONArray("urls")?.length() ?: 0)
        }.getOrDefault(none)
    }
}

@Composable
internal fun LiveBadge(modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(6.dp)).background(IdjDarkColors.danger.copy(0.22f)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(IdjDarkColors.danger))
        Text("LIVE", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
    }
}

/** Channel name + LIVE · 线路 · 分组, in the top bar. */
@Composable
internal fun LiveHeading(session: PlayerSession, dims: PlayerDimens, modifier: Modifier) {
    val ep = session.episode
    val n = session.streams.size
    val i = session.streams.indexOfFirst { it.streamId == session.stream?.streamId }
    Column(modifier) {
        Text(ep?.title?.ifBlank { null } ?: session.detail?.title.orEmpty(), color = Color.White, fontSize = if (dims.tablet) 18.sp else 16.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(shadow = Shadow(Color.Black.copy(0.65f), blurRadius = 6f)))
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiveBadge()
            val sub = listOfNotNull(if (n > 1 && i >= 0) "线路 ${i + 1}/$n" else null, ep?.page?.takeIf { it.isNotBlank() }, session.tags.res).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, color = Color.White.copy(0.72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Live console: 频道 · 线路 · 画面 · 音轨字幕 (no time line, speed or auto-next). */
@Composable
internal fun LiveControls(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, enabled: Boolean, canToggleOrientation: Boolean, onOrientation: () -> Unit) {
    val n = session.streams.size
    val i = session.streams.indexOfFirst { it.streamId == session.stream?.streamId }
    val hasLines = n > 1 || session.multiLine
    val lineValue = when {
        session.multiLine -> session.line?.name?.takeIf { it.isNotBlank() } ?: "线路 ${session.currentLineIndex + 1}"
        n > 1 && i >= 0 -> "${i + 1}/$n"
        else -> null
    }
    val openChannels = { if (dims.landscape) { ui.panel = null; ui.channelDrawer = !ui.channelDrawer } else ui.toggle(PlayerPanel.Channels) }
    if (dims.landscape) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spacer(Modifier.weight(1f))
        LandChip(Icons.AutoMirrored.Filled.FormatListBulleted, "频道", null, ui.channelDrawer, enabled) { openChannels() }
        LandChip(Icons.Filled.SwapHoriz, "线路", lineValue, ui.panel == PlayerPanel.Quality, enabled && (n > 0 || session.multiLine)) { if (hasLines) ui.toggle(PlayerPanel.Quality) else session.retry() }
        LandChip(Icons.Filled.AspectRatio, "画面", if (ui.fill) "铺满" else "适应", ui.fill, enabled) { ui.applyFill(!ui.fill) }
        LandChip(Icons.Filled.ClosedCaption, "音轨字幕", null, ui.panel == PlayerPanel.Tracks, enabled) { ui.toggle(PlayerPanel.Tracks) }
        if (canToggleOrientation) HudIcon(Icons.Filled.FullscreenExit, "退出全屏", onOrientation)
    } else Row(Modifier.fillMaxWidth()) {
        ActionBtn(Icons.AutoMirrored.Filled.FormatListBulleted, "频道", null, ui.panel == PlayerPanel.Channels, false, enabled) { openChannels() }
        ActionBtn(Icons.Filled.SwapHoriz, "线路", lineValue, ui.panel == PlayerPanel.Quality, false, enabled && (n > 0 || session.multiLine)) { if (hasLines) ui.toggle(PlayerPanel.Quality) else session.retry() }
        ActionBtn(Icons.Filled.AspectRatio, "画面", if (ui.fill) "铺满" else "适应", false, ui.fill, enabled) { ui.applyFill(!ui.fill) }
        ActionBtn(Icons.Filled.ClosedCaption, "音轨字幕", null, ui.panel == PlayerPanel.Tracks, false, enabled) { ui.toggle(PlayerPanel.Tracks) }
        if (canToggleOrientation) ActionBtn(Icons.Filled.Fullscreen, "全屏", null, false, false, enabled, onOrientation)
    }
}

/** Landscape / tablet: the channel list as a drawer on the right edge. */
@Composable
internal fun ChannelDrawer(session: PlayerSession, ui: PlayerUi, dims: PlayerDimens, visible: Boolean, backdrop: GlassBackdropState?, modifier: Modifier) {
    AnimatedVisibility(visible, modifier, enter = Motion.sideEnter, exit = Motion.sideExit) {
        Box(Modifier.fillMaxHeight().padding(vertical = 12.dp).padding(end = 12.dp).width(if (dims.tablet) 360.dp else 320.dp)
            .glassSurface(RoundedCornerShape(28.dp), backdrop = backdrop, dark = true, base = PlayerGlass, shadowRadius = 20.dp, fallbackAlpha = 0.7f, activeOverlay = Color.Black.copy(0.28f))
            .pointerInput(Unit) { detectTapGestures { } }) {
            ChannelList(session, Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 14.dp)) { session.select(it) }
        }
    }
}

/** Groups · search · favourites · channels. Filtering runs only when the query, group or list changes. */
@Composable
internal fun ChannelList(session: PlayerSession, modifier: Modifier, onPick: (Int) -> Unit) {
    val pc = IdjDarkColors
    val st = IdjApp.instance.settings
    val channels = session.episodes
    val groups = remember(channels) { listOf(ALL, FAV) + channels.mapNotNull { it.page?.takeIf { p -> p.isNotBlank() } }.distinct() }
    var group by remember(channels) { mutableStateOf(session.episode?.page?.takeIf { it.isNotBlank() } ?: ALL) }
    var query by remember { mutableStateOf("") }
    val favourites = st.liveFavoriteChannels
    val shown = remember(channels, group, query, if (group == FAV) favourites else null) {
        val q = query.trim()
        channels.indices.filter { i ->
            val c = channels[i]
            when {
                q.isNotEmpty() -> c.title.contains(q, ignoreCase = true) || c.page?.contains(q, ignoreCase = true) == true
                group == ALL -> true
                group == FAV -> c.title in favourites
                else -> c.page == group
            }
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(group, channels) { shown.indexOf(session.epIndex).takeIf { it >= 0 }?.let { state.scrollToItem((it - 3).coerceAtLeast(0)) } ?: state.scrollToItem(0) }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("频道", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${shown.size} / ${channels.size}", color = Color.White.copy(0.6f), fontSize = 12.sp)
        }
        GlassSearchField(query, { query = it }, Modifier.padding(top = 10.dp), placeholder = "搜索频道", colors = pc, minHeight = 40.dp)
        LazyRow(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups, key = { it }) { g -> OptionChip(g.removePrefix("\u0000"), g == group && query.isBlank(), onMedia = true, minHeight = 30.dp) { query = ""; group = g } }
        }
        if (shown.isEmpty()) Text(if (group == FAV && query.isBlank()) "还没有收藏的频道" else "没有匹配的频道", color = Color.White.copy(0.6f), fontSize = 13.sp, modifier = Modifier.padding(vertical = 24.dp).align(Alignment.CenterHorizontally))
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(shown, key = { it }, contentType = { 0 }) { i ->
                val ep = channels[i]
                ChannelRow(ep, i + 1, i == session.epIndex, ep.title in favourites, onStar = { st.toggleLiveFavorite(ep.title) }) { onPick(i) }
            }
        }
    }
}

// not names a list could use for a group of its own
private const val ALL = "\u0000全部"
private const val FAV = "\u0000收藏"

@Composable
private fun ChannelRow(ep: HGEpisode, number: Int, current: Boolean, starred: Boolean, onStar: () -> Unit, onClick: () -> Unit) {
    val pc = IdjDarkColors
    val meta = remember(ep.media) { ChannelMeta.of(ep) }
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (current) pc.accentSoft else Color.Transparent)
        .pressClick(0.98f, label = ep.title.ifBlank { "频道 $number" }, onClick = onClick).semantics { selected = current }.padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("%02d".format(number), color = if (current) pc.accent else Color.White.copy(0.45f), fontSize = 11.sp, modifier = Modifier.widthIn(min = 26.dp))
        Box(Modifier.size(34.dp, 24.dp), contentAlignment = Alignment.Center) {
            if (meta.logo.isNotBlank()) coil.compose.AsyncImage(
                remember(meta.logo) { coil.request.ImageRequest.Builder(ctx).data(meta.logo).size(120, 90).build() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Icon(Icons.Filled.LiveTv, null, Modifier.size(18.dp), tint = Color.White.copy(0.35f))
        }
        Spacer(Modifier.width(10.dp))
        Text(ep.title.ifBlank { "频道 $number" }, color = if (current) pc.accent else Color.White.copy(0.9f), fontSize = 14.sp, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (meta.sources > 1) Text("${meta.sources} 条线路", color = Color.White.copy(0.45f), fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
        PlainIconButton(if (starred) Icons.Filled.Star else Icons.Filled.StarBorder, if (starred) "取消收藏" else "收藏", tint = if (starred) pc.accentWarm else Color.White.copy(0.4f), iconSize = 18.dp, onClick = onStar)
    }
}

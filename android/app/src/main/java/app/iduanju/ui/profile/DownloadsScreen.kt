@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.iduanju.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.offline.Download
import app.iduanju.download.EpisodeDownloads
import app.iduanju.ui.components.GlassToast
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 下载管理：整部下载的每集状态/进度、暂停/继续/删除；已完成点按离线播放
 * （走现有播放器，数据源命中本地下载缓存）。状态每秒轮询 DownloadManager。
 */
@Composable
fun DownloadsScreen(onBack: () -> Unit, onPlay: (String, Int) -> Unit) {
    val c = IdjThemeColors
    val ctx = LocalContext.current
    var entries by remember { mutableStateOf(EpisodeDownloads.allEntries(ctx)) }
    var states by remember { mutableStateOf<Map<String, Download>>(emptyMap()) }
    val list = rememberLazyListState()

    LaunchedEffect(Unit) {
        while (true) {
            val snapshot = withContext(Dispatchers.IO) {
                EpisodeDownloads.allEntries(ctx) to EpisodeDownloads.states(ctx)
            }
            entries = snapshot.first
            states = snapshot.second
            delay(1_000)
        }
    }

    SubPage("下载管理", onBack, { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 4 }) { top ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = top), contentAlignment = Alignment.Center) {
                Text(
                    "暂无下载\n在剧详情页点下载按钮可整部下载，下载后断网也能看",
                    color = c.secondary, fontSize = 14.sp, lineHeight = 21.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 12.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    DownloadRow(
                        entry = entry,
                        download = states[entry.id],
                        onPlay = {
                            if (states[entry.id]?.state == Download.STATE_COMPLETED) onPlay(entry.seriesId, entry.ep)
                            else GlassToast.show("还没下载完")
                        },
                        onPause = { EpisodeDownloads.pause(ctx, entry.id) },
                        onResume = { EpisodeDownloads.resume(ctx, entry.id) },
                        onRemove = {
                            EpisodeDownloads.remove(ctx, entry.id)
                            entries = EpisodeDownloads.allEntries(ctx)
                            GlassToast.show("已删除下载")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    entry: EpisodeDownloads.Entry,
    download: Download?,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
) {
    val c = IdjThemeColors
    val state = download?.state
    val paused = download != null && download.stopReason != Download.STOP_REASON_NONE &&
        state != Download.STATE_COMPLETED && state != Download.STATE_FAILED
    val percent = download?.percentDownloaded?.takeIf { it >= 0f }
    val statusText = when {
        download == null -> "等待中"
        state == Download.STATE_COMPLETED -> "已完成 · ${formatBytes(download.bytesDownloaded)}"
        state == Download.STATE_FAILED -> "下载失败，点重试"
        paused -> "已暂停" + (percent?.let { " · ${it.toInt()}%" } ?: "")
        state == Download.STATE_DOWNLOADING ->
            "下载中" + (percent?.let { " · ${it.toInt()}%" } ?: "") + " · ${formatBytes(download.bytesDownloaded)}"
        state == Download.STATE_QUEUED -> "排队中"
        state == Download.STATE_RESTARTING -> "重新开始"
        state == Download.STATE_STOPPED -> "已停止"
        state == Download.STATE_REMOVING -> "删除中"
        else -> "等待中"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface)
            .pressClick(label = "${entry.title} 第${entry.ep}集", onClick = onPlay)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(8.dp)).background(c.glass)) {
            AsyncImage(entry.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                entry.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "第${entry.ep}集" + (entry.epTitle.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") +
                    (entry.quality?.let { " · $it" } ?: ""),
                color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(statusText, color = c.secondary, fontSize = 12.sp)
            if (state == Download.STATE_DOWNLOADING || state == Download.STATE_QUEUED || paused) {
                Spacer(Modifier.height(2.dp))
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { (percent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            state == Download.STATE_COMPLETED ->
                IconButton(Icons.Outlined.PlayArrow, "离线播放", onPlay)
            state == Download.STATE_FAILED ->
                IconButton(Icons.Outlined.Refresh, "重试下载", onResume)
            paused ->
                IconButton(Icons.Outlined.PlayArrow, "继续下载", onResume)
            else ->
                IconButton(Icons.Outlined.Pause, "暂停下载", onPause)
        }
        IconButton(Icons.Outlined.Delete, "删除下载", onRemove)
    }
}

@Composable
private fun IconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = IdjThemeColors
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(c.glass).pressClick(label = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(icon, null, tint = c.text, modifier = Modifier.size(20.dp))
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes.toDouble() / (1L shl 20))
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes.toDouble() / (1L shl 10))
    else -> "$bytes B"
}

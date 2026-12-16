package app.iduanju.ui.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import java.util.Locale
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.GlassConfirm
import app.iduanju.ui.components.GlassSlider
import app.iduanju.ui.components.GlassTextField
import app.iduanju.ui.components.Motion
import app.iduanju.ui.player.DanmakuPrefs
import app.iduanju.ui.player.PlayerPrefs
import app.iduanju.ui.theme.IdjThemeColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * iOS SourcesView (我的 → 片源管理): 内置 sources, adult gate (with 18+ confirmation), 插件管理 link,
 * playback options. The 红果 device override is an advanced option, folded at the bottom.
 */
@Composable
fun SourcesScreen(onBack: () -> Unit) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val ctx = LocalContext.current
    val go = LocalNavigate.current
    var confirmAdult by remember { mutableStateOf(false) }
    var adStrip by remember { mutableStateOf(app.iduanju.core.hls.HLSAdFilter.enabled) }
    var prefetch by remember { mutableStateOf(ia.settings.prefetchEnabled) }
    var cacheMB by remember { mutableIntStateOf(ia.settings.playbackCacheMB) }
    val speedOptions = remember { listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }
    var defaultSpeed by remember {
        val saved = PlayerPrefs.getSpeed(ctx)
        mutableFloatStateOf(speedOptions.minByOrNull { abs(it - saved) } ?: 1.0f)
    }
    var autoNext by remember { mutableStateOf(PlayerPrefs.getAutoNext(ctx)) }
    var autoContinueNextDrama by remember { mutableStateOf(PlayerPrefs.getAutoContinueNextDrama(ctx)) }
    var backgroundPlay by remember { mutableStateOf(PlayerPrefs.getBackgroundPlay(ctx)) }
    var danmakuOn by remember { mutableStateOf(PlayerPrefs.getDanmaku(ctx)) }
    var message by remember { mutableStateOf<String?>(null) }
    val adult = ia.settings.adultUnlocked

    SettingsPage("片源管理", onBack) {
        Group("首页功能频道", footer = "可按个人使用习惯开启或隐藏首页顶部的漫画、小说标签；关闭后仍可在「我的」或设置中随时重新开启。") {
            SwitchRow("漫画", ProfileIcons.manga, "显示首页「漫画」标签", ia.settings.showMangaTab) {
                ia.settings.updateShowMangaTab(it)
            }
            RowDivider()
            SwitchRow("底部小说入口", Icons.Filled.MenuBook, "在底部导航栏（平板侧栏）显示独立「小说」标签", ia.settings.showNovelTab) {
                ia.settings.updateShowNovelTab(it)
            }
        }
        Group("插件") {
            LinkRow(
                "插件管理",
                ProfileIcons.plugin,
                sub = "导入 .idjplugin 插件包、订阅与账号登录",
            ) { go("plugins") }
        }
        Group("成人内容（默认隐藏）", footer = "开启后你自行安装的成人插件与漫画插件才会显示；所有结果一律过滤未成年人与非自愿题材。") {
            SwitchRow("显示成人片源", ProfileIcons.film, "成人插件 / 漫画 · 仅限年满 18 周岁", adult) {
                if (it) confirmAdult = true else { ia.settings.adultUnlocked = false; message = "已隐藏成人片源" }
            }
        }
        Group("播放设置") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("默认播放倍速", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, if (defaultSpeed % 1f == 0f) "%.1f×" else "%.2f×", defaultSpeed),
                        color = c.accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = listOf("0.75×", "1.0×", "1.25×", "1.5×", "2.0×"),
                    selectedIndex = speedOptions.indexOf(defaultSpeed).coerceAtLeast(0),
                    onSelect = { idx ->
                        val v = speedOptions[idx]
                        defaultSpeed = v
                        PlayerPrefs.setSpeed(ctx, v)
                    },
                )
            }
            RowDivider()
            SwitchRow("自动连播下一集", ProfileIcons.play, "当前剧集播完后自动切至下一集", autoNext) {
                autoNext = it
                PlayerPrefs.setAutoNext(ctx, it)
            }
            RowDivider()
            SwitchRow("播完连刷推荐", ProfileIcons.film, "追完最后一集后自动衔接推荐短剧", autoContinueNextDrama) {
                autoContinueNextDrama = it
                PlayerPrefs.setAutoContinueNextDrama(ctx, it)
            }
            RowDivider()
            SwitchRow("后台播放（熄屏听剧）", ProfileIcons.play, "切到后台或锁屏时保持音频继续播放", backgroundPlay) {
                backgroundPlay = it
                PlayerPrefs.setBackgroundPlay(ctx, it)
            }
            RowDivider()
            SwitchRow("去广告", ProfileIcons.adblock, "去掉 HLS 片源里插播的广告片段（adjump、异域名短片段、重复片段）", adStrip) {
                adStrip = it; app.iduanju.core.hls.HLSAdFilter.enabled = it
                ia.settings.adStripEnabled = it
            }
            RowDivider()
            SwitchRow("预加载下一集", ProfileIcons.download, "播放时提前缓存下一集，可减少切集等待", prefetch) {
                prefetch = it; ia.settings.prefetchEnabled = it
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("播放缓存上限", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${cacheMB} MB", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(cacheMB.toFloat(), { cacheMB = (it / 100f).roundToInt() * 100 }, valueRange = 100f..2000f, steps = 18,
                    onValueChangeFinished = { ia.settings.playbackCacheMB = cacheMB }, label = "播放缓存上限", valueText = { "${it.roundToInt()} MB" })
            }
        }
        Group("全局弹幕偏好") {
            SwitchRow("默认开启弹幕", ProfileIcons.send, "进入播放器时默认展示弹幕流", danmakuOn) {
                danmakuOn = it
                PlayerPrefs.setDanmaku(ctx, it)
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕显示区域", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(DanmakuPrefs.areaLabel, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.AREA_STEPS,
                    selectedIndex = DanmakuPrefs.areaLevel,
                    onSelect = { DanmakuPrefs.areaLevel = it },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕滚动速度", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${DanmakuPrefs.speedLabel} · ${DanmakuPrefs.speedDurationLabel}", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.SPEED_LABELS,
                    selectedIndex = DanmakuPrefs.speedLevel,
                    onSelect = { DanmakuPrefs.speedLevel = it },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕不透明度", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${(DanmakuPrefs.opacity * 100f).roundToInt()}%", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(
                    value = DanmakuPrefs.opacity,
                    onValueChange = { DanmakuPrefs.opacity = it },
                    valueRange = 0.20f..1.0f,
                    steps = 15,
                    label = "弹幕不透明度",
                    valueText = { "${(it * 100f).roundToInt()}%" },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("弹幕字号缩放", color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${DanmakuPrefs.fontPercent}% · ${DanmakuPrefs.fontSp.roundToInt()} sp", color = c.secondary, fontSize = 14.sp)
                }
                GlassSlider(
                    value = DanmakuPrefs.fontScale,
                    onValueChange = { DanmakuPrefs.fontScale = it },
                    valueRange = DanmakuPrefs.MIN_FONT_SCALE..DanmakuPrefs.MAX_FONT_SCALE,
                    steps = 37,
                    label = "弹幕字号缩放",
                    valueText = { "${(it * 100f).roundToInt()}% · ${(DanmakuPrefs.BASE_FONT_SP * it).roundToInt()} sp" },
                )
                Spacer(Modifier.height(6.dp))
                PreferencePillRow(
                    labels = DanmakuPrefs.FONT_PRESETS.map { it.first },
                    selectedIndex = DanmakuPrefs.FONT_PRESETS.indexOfFirst { kotlin.math.abs(DanmakuPrefs.fontScale - it.second) < 0.05f },
                    onSelect = { idx -> DanmakuPrefs.fontScale = DanmakuPrefs.FONT_PRESETS[idx].second },
                )
            }
            RowDivider()
            SwitchRow("防挡字幕", ProfileIcons.sources, "自动避开画面底部字幕显示区", DanmakuPrefs.avoidSubtitle) {
                DanmakuPrefs.avoidSubtitle = it
            }
        }
        Note(message)
    }
    if (confirmAdult) GlassConfirm(
        onDismissRequest = { confirmAdult = false },
        title = "显示成人片源？",
        message = "仅限年满 18 周岁的用户。开启后你自行安装的成人片源与漫画插件才会显示；可随时在这里关闭。",
        confirmText = "我已年满 18 周岁",
        onConfirm = { ia.settings.adultUnlocked = true; confirmAdult = false; message = "已显示成人片源" },
    )
}

@Composable
private fun PreferencePillRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val c = IdjThemeColors
    val rows = remember(labels) {
        if (labels.size <= 6) listOf(labels.indices.toList())
        else {
            val split = (labels.size + 1) / 2
            listOf((0 until split).toList(), (split until labels.size).toList())
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowIndices ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowIndices.forEach { idx ->
                    val label = labels[idx]
                    val on = idx == selectedIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) c.accentSoft else c.glass)
                            .border(
                                width = if (on) 1.dp else 0.6.dp,
                                color = if (on) c.accent.copy(alpha = 0.65f) else c.hairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { if (!on) onSelect(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (on) c.accent else c.secondary,
                            fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

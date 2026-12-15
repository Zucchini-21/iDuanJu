package app.iduanju.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.iduanju.ui.components.YMTabGlyph
import app.iduanju.ui.components.YMTabIcon
import app.iduanju.ui.components.ymDockSurface
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.iduanju.ui.category.CategoryScreen
import app.iduanju.ui.components.GlassNavigationRail
import app.iduanju.ui.components.GlassToastHost
import app.iduanju.ui.components.GlassStyle
import app.iduanju.ui.components.GlassStylePref
import app.iduanju.ui.components.LayoutMetrics
import app.iduanju.ui.components.LocalAnimatedVisibilityScope
import app.iduanju.ui.components.LocalGlassBackdrop
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.LocalReduceMotion
import app.iduanju.ui.components.LocalSharedTransitionScope
import app.iduanju.ui.components.Motion
import app.iduanju.ui.components.glassBackdropSource
import app.iduanju.ui.components.glassSelectionLens
import app.iduanju.ui.components.rememberGlassBackdrop
import app.iduanju.ui.components.rememberSystemReduceMotion
import app.iduanju.ui.detail.DetailScreen
import app.iduanju.ui.home.HomeScreen
import app.iduanju.ui.player.PlayerScreen
import app.iduanju.ui.profile.ProfileScreen
import app.iduanju.ui.search.SearchScreen
import app.iduanju.ui.theme.IdjThemeColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The root tab pages: they cross-fade, everything else is pushed. */
private val RootRoutes = setOf("home", "tvbox", "category", "novel", "profile")

/** Lets deep rows (继续观看 · 全部) open a route without threading callbacks through every page. */
val LocalNavigate = androidx.compose.runtime.staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
fun RootScreen(initialRoute: String? = null) {
    val nav = rememberNavController()
    LaunchedEffect(initialRoute) {
        val to = initialRoute?.takeUnless { it == "home" } ?: return@LaunchedEffect
        nav.currentBackStackEntryFlow.first() // the graph is set while the first frame is laid out
        runCatching { nav.navigate(to) }
    }
    val updater = app.iduanju.IdjApp.instance.updater
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        // AGSL shaders compile on Frame 2+ asynchronously on RenderThread (and 120Hz frames are ~8ms each),
        // so wait 5 frames + 1.2s of live UI before marking GPU glass/blur effects healthy for this OS build.
        repeat(5) { androidx.compose.runtime.withFrameNanos { } }
        kotlinx.coroutines.delay(1_200)
        app.iduanju.ui.components.GlassRenderSafety.markStartupRenderHealthy()
    }
    LaunchedEffect(Unit) { updater.autoCheck() }
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                app.iduanju.data.AppAudioArbiter.appInForeground = true
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                app.iduanju.data.AppAudioArbiter.appInForeground = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    // The first player opens without paying for codec lists and native libraries on the main thread.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_500)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.iduanju.ui.player.PlayerWarmup.run() }
    }
    val showNovelTab = app.iduanju.IdjApp.instance.settings.showNovelTab
    val showTVBoxTab = app.iduanju.IdjApp.instance.settings.showTVBoxTab
    val tabRoutes = remember(showTVBoxTab, showNovelTab) {
        buildList {
            add("home")
            if (showTVBoxTab) add("tvbox")
            add("category")
            if (showNovelTab) add("novel")
            add("profile")
        }
    }
    var tab by remember { mutableIntStateOf(0) }
    var novelImmersive by remember { mutableStateOf(false) }
    val back = nav.currentBackStackEntryAsState().value
    val route = back?.destination?.route ?: "home"
    val activeTab = tabRoutes.indexOf(route).takeIf { it >= 0 } ?: tab.coerceIn(0, (tabRoutes.size - 1).coerceAtLeast(0))
    LaunchedEffect(activeTab) { tab = activeTab }
    LaunchedEffect(showTVBoxTab, showNovelTab) {
        val cur = nav.currentBackStackEntry?.destination?.route
        if ((!showNovelTab && cur == "novel") || (!showTVBoxTab && cur == "tvbox")) {
            nav.navigate("home") {
                popUpTo(nav.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    val atRoot = route in tabRoutes
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val metrics = remember(maxWidth, maxHeight, cfg.smallestScreenWidthDp) {
            LayoutMetrics(
                widthDp = maxWidth.value.toInt(),
                heightDp = maxHeight.value.toInt(),
                smallestWidthDp = cfg.smallestScreenWidthDp,
            )
        }
        val showChromeNav = atRoot && !((route == "home" || route == "novel") && novelImmersive)
        val navItems = buildList<Pair<String, @Composable (Boolean) -> Unit>> {
            add("首页" to { on -> YMTabIcon(YMTabGlyph.HOME, size = 21.dp, active = on) })
            if (showTVBoxTab) {
                add("TVBox" to { on -> YMTabIcon(YMTabGlyph.TVBOX, size = 21.dp, active = on) })
            }
            add("找剧" to { on -> YMTabIcon(YMTabGlyph.DISCOVER, size = 21.dp, active = on) })
            if (showNovelTab) {
                add("小说" to { on ->
                    Icon(
                        Icons.Filled.MenuBook,
                        contentDescription = null,
                        tint = if (on) IdjThemeColors.accent else IdjThemeColors.secondary,
                        modifier = Modifier.size(21.dp),
                    )
                })
            }
            add("我的" to { on -> YMTabIcon(YMTabGlyph.PROFILE, size = 21.dp, active = on) })
        }
        val goHome: () -> Unit = {
            if (nav.currentBackStackEntry?.destination?.route != "home" && !nav.popBackStack("home", inclusive = false)) {
                nav.navigate("home") {
                    popUpTo(nav.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
        val onSelectTab: (Int) -> Unit = { i ->
            val target = tabRoutes.getOrNull(i) ?: "home"
            val cur = nav.currentBackStackEntry?.destination?.route
            if (target == "home") {
                goHome()
            } else if (cur != target && !nav.popBackStack(target, inclusive = false)) {
                if (cur == "search" || cur?.startsWith("actorSearch/") == true) nav.popBackStack()
                nav.navigate(target) {
                    popUpTo(nav.graph.startDestinationId) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            tab = tabRoutes.indexOf(nav.currentBackStackEntry?.destination?.route).takeIf { it >= 0 } ?: i
        }

        // "home/<source>" (我的 → 漫画) switches to the 首页 tab and shows that source page.
        val navigate: (String) -> Unit = { r ->
            val targetTabIdx = tabRoutes.indexOf(r)
            if (targetTabIdx >= 0) {
                onSelectTab(targetTabIdx)
            } else if (r.startsWith("home/")) {
                app.iduanju.ui.home.HomeJump.label = mapOf("manga" to "漫画")[r.removePrefix("home/")]
                tab = 0
                goHome()
            } else nav.navigate(r)
        }
        val reduceMotion = rememberSystemReduceMotion()
        val rootBg = IdjThemeColors.bg
        val rootBackdrop = rememberGlassBackdrop(rootBg)

        @OptIn(ExperimentalSharedTransitionApi::class)
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalNavigate provides navigate,
                LocalLayoutMetrics provides metrics,
                LocalReduceMotion provides reduceMotion,
                LocalSharedTransitionScope provides this,
                LocalGlassBackdrop provides if (metrics.useRail || !app.iduanju.ui.components.GlassRenderSafety.canUseBackdropBlur) null else rootBackdrop,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .background(rootBg),
                    ) {
                        if (showChromeNav && metrics.useRail) {
                            GlassNavigationRail(
                                selected = tab,
                                items = navItems,
                                onSelect = onSelectTab,
                                backdrop = null,
                                onSearch = { nav.navigate("search") },
                                searchIcon = { on -> YMTabIcon(YMTabGlyph.SEARCH, size = 20.dp, active = on) },
                            )
                        }
                        NavHost(
                            nav,
                            startDestination = "home",
                            modifier = Modifier.weight(1f).fillMaxHeight().then(
                                if (metrics.useRail || !app.iduanju.ui.components.GlassRenderSafety.canUseBackdropBlur) Modifier else Modifier.glassBackdropSource(rootBackdrop, rootBg)
                            ),
                            // Directional tab transitions + continuity push/pop (respects LocalReduceMotion).
                            // Keep underlying page 100% opaque when popping back from dark player / manga reader.
                            enterTransition = {
                                val from = initialState.destination.route
                                val to = targetState.destination.route
                                if (to in RootRoutes) {
                                    val dir = if (from in RootRoutes) {
                                        val fi = tabRoutes.indexOf(from)
                                        val ti = tabRoutes.indexOf(to)
                                        if (fi >= 0 && ti >= 0) (ti - fi).coerceIn(-1, 1) else 0
                                    } else 0
                                    Motion.tabEnter(dir, reduceMotion)
                                } else Motion.pagePushEnter(reduceMotion)
                            },
                            exitTransition = {
                                val from = initialState.destination.route
                                val to = targetState.destination.route
                                when {
                                    to in RootRoutes -> {
                                        val dir = if (from in RootRoutes) {
                                            val fi = tabRoutes.indexOf(from)
                                            val ti = tabRoutes.indexOf(to)
                                            if (fi >= 0 && ti >= 0) (ti - fi).coerceIn(-1, 1) else 0
                                        } else 0
                                        Motion.tabExit(dir, reduceMotion)
                                    }
                                    to?.startsWith("player/") == true || to?.startsWith("mangaRead/") == true -> androidx.compose.animation.ExitTransition.None
                                    else -> Motion.pagePushExit(reduceMotion)
                                }
                            },
                            popEnterTransition = {
                                val from = initialState.destination.route
                                val to = targetState.destination.route
                                when {
                                    from in RootRoutes -> {
                                        val dir = if (to in RootRoutes) {
                                            val fi = tabRoutes.indexOf(from)
                                            val ti = tabRoutes.indexOf(to)
                                            if (fi >= 0 && ti >= 0) (ti - fi).coerceIn(-1, 1) else 0
                                        } else 0
                                        Motion.tabEnter(dir, reduceMotion)
                                    }
                                    from?.startsWith("player/") == true || from?.startsWith("mangaRead/") == true -> androidx.compose.animation.EnterTransition.None
                                    else -> Motion.pagePopEnter(reduceMotion)
                                }
                            },
                            popExitTransition = {
                                val from = initialState.destination.route
                                val to = targetState.destination.route
                                if (from in RootRoutes) {
                                    val dir = if (to in RootRoutes) {
                                        val fi = tabRoutes.indexOf(from)
                                        val ti = tabRoutes.indexOf(to)
                                        if (fi >= 0 && ti >= 0) (ti - fi).coerceIn(-1, 1) else 0
                                    } else 0
                                    Motion.tabExit(dir, reduceMotion)
                                } else Motion.pagePopExit(reduceMotion)
                            },
                        ) {
                            composable("home") {
                                CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                    HomeScreen(
                                        onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                        onSearch = { nav.navigate("search") },
                                        onPlay = { nav.navigate(Routes.player(it, 0)) },
                                        onOpenManga = { nav.navigate("manga/" + android.net.Uri.encode(it)) },
                                        onImmersiveChanged = { novelImmersive = it },
                                    )
                                }
                            }
                            composable("tvbox") {
                                CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                    app.iduanju.tvbox.TVBoxHubScreen(
                                        onOpenConfig = { nav.navigate("tvbox/config") },
                                        onOpenDetail = { sid -> nav.navigate(Routes.detail(sid)) },
                                        onPlay = { sid, ep -> nav.navigate(Routes.player(sid, ep)) },
                                    )
                                }
                            }
                            composable("tvbox/config") { app.iduanju.tvbox.TVBoxConfigScreen(onBack = { nav.popBackStack() }) }
                            composable("search") {
                                CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                    SearchScreen(
                                        onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                        onBack = { nav.popBackStack() },
                                    )
                                }
                            }
                            composable("category") {
                                CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                    CategoryScreen(
                                        onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                        onSearch = { nav.navigate("search") },
                                    )
                                }
                            }
                            composable("library/{kind}") { e ->
                                CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                    app.iduanju.ui.library.LibraryListScreen(
                                        kind = e.arguments!!.getString("kind")!!,
                                        onBack = { nav.popBackStack() },
                                        onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                        onPlay = { sid, ep -> nav.navigate(Routes.player(sid, ep)) },
                                    )
                                }
                            }
                        composable("profile") {
                            ProfileScreen(
                                onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                onOpenFeatureManagement = { nav.navigate(Routes.FEATURE_MANAGE) },
                            )
                        }
                        composable(Routes.FEATURE_MANAGE) { app.iduanju.ui.profile.FeatureManagementScreen(onBack = { nav.popBackStack() }) }
                        composable(Routes.DOWNLOADS) {
                            app.iduanju.ui.profile.DownloadsScreen(
                                onBack = { nav.popBackStack() },
                                onPlay = { sid, ep -> nav.navigate(Routes.player(sid, ep)) },
                            )
                        }
                        composable("hongguo-login") { app.iduanju.ui.profile.HongguoLoginScreen(onBack = { nav.popBackStack() }) }
                        composable("sources") { app.iduanju.ui.profile.SourcesScreen(onBack = { nav.popBackStack() }) }
                        composable("plugins") { app.iduanju.ui.profile.PluginsScreen(onBack = { nav.popBackStack() }) }
                        composable("content-filter") { app.iduanju.ui.profile.ContentFilterScreen(onBack = { nav.popBackStack() }) }
                        composable("novel") { app.iduanju.novel.NovelScreen(onBack = { nav.popBackStack() }, embedded = showNovelTab, isRootTab = showNovelTab, onFullScreenChange = { novelImmersive = it }) }
                        composable("licenses") { app.iduanju.ui.profile.LicensesScreen(onBack = { nav.popBackStack() }) }
                        composable("actor/{id}?name={name}&avatar={avatar}&role={role}&intro={intro}&pluginId={pluginId}",
                            arguments = listOf("name", "avatar", "role", "intro", "pluginId").map { navArgument(it) { defaultValue = "" } }) { entry ->
                            val args = requireNotNull(entry.arguments)
                            val actor = app.iduanju.core.hongguo.HGCelebrity(
                                requireNotNull(args.getString("id")),
                                args.getString("name").orEmpty(), args.getString("avatar").orEmpty(),
                                args.getString("role").orEmpty(), args.getString("intro").orEmpty(),
                                pluginId = args.getString("pluginId").orEmpty().ifEmpty { null },
                            )
                            app.iduanju.ui.profile.ActorProfileScreen(actor, onBack = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.detail(it)) })
                        }
                        composable(
                            "actorSearch/{name}?source={source}",
                            arguments = listOf(navArgument("source") { defaultValue = "" }),
                        ) { e ->
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                SearchScreen(
                                    onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                    initialQuery = e.arguments!!.getString("name")!!,
                                    initialSource = e.arguments?.getString("source").orEmpty(),
                                    onBack = { nav.popBackStack() },
                                )
                            }
                        }
                        composable("board/{genre}/{sub}") { e ->
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                app.iduanju.ui.category.BoardScreen(
                                    app.iduanju.ui.home.BoardSpec.Hongguo(
                                        app.iduanju.core.hongguo.HGRankGenre.valueOf(e.arguments!!.getString("genre")!!),
                                        app.iduanju.core.hongguo.HGRankSub.valueOf(e.arguments!!.getString("sub")!!),
                                    ),
                                    onBack = { nav.popBackStack() },
                                    onOpenDetail = { nav.navigate(Routes.detail(it)) },
                                )
                            }
                        }
                        composable("plugin-board/{pid}/{cid}/{title}/{isRank}") { e ->
                            val a = requireNotNull(e.arguments)
                            val spec = app.iduanju.ui.home.BoardSpec.Plugin(
                                pluginId = android.net.Uri.decode(a.getString("pid").orEmpty()),
                                catId = android.net.Uri.decode(a.getString("cid").orEmpty()),
                                title = android.net.Uri.decode(a.getString("title").orEmpty()),
                                isRank = a.getString("isRank") == "true",
                            )
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                app.iduanju.ui.category.BoardScreen(spec, onBack = { nav.popBackStack() }, onOpenDetail = { nav.navigate(Routes.detail(it)) })
                            }
                        }
                        composable("detail/{sid}", arguments = listOf(navArgument("sid") { type = NavType.StringType })) { e ->
                            val sid = e.arguments!!.getString("sid")!!
                            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                                DetailScreen(
                                    seriesId = sid,
                                    onBack = { nav.popBackStack() },
                                    onPlay = { s, ep -> nav.navigate(Routes.player(s, ep)) },
                                    onOpenSeries = { nav.navigate(Routes.detail(it)) },
                                )
                            }
                        }
                        composable("manga/{id}") { e -> app.iduanju.manga.MangaDetailScreen(e.arguments!!.getString("id")!!, onBack = { nav.popBackStack() },
                                onRead = { id, i, p -> nav.navigate("mangaRead/" + android.net.Uri.encode(id) + "/$i/$p") }) }
                        composable("mangaRead/{id}/{i}/{p}", arguments = listOf(navArgument("i") { type = NavType.IntType }, navArgument("p") { type = NavType.IntType })) { e ->
                            app.iduanju.manga.MangaReaderScreen(e.arguments!!.getString("id")!!, e.arguments!!.getInt("i"), e.arguments!!.getInt("p"), onBack = { nav.popBackStack() }) }
                        composable(
                            "player/{sid}/{ep}",
                            arguments = listOf(
                                navArgument("sid") { type = NavType.StringType },
                                navArgument("ep") { type = NavType.IntType },
                            ),
                            enterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(if (reduceMotion) Motion.REDUCED_FADE else 180)) },
                            exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (reduceMotion) Motion.REDUCED_FADE else 160)) },
                            popEnterTransition = { androidx.compose.animation.EnterTransition.None },
                            popExitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (reduceMotion) Motion.REDUCED_FADE else 160)) },
                        ) { e ->
                            PlayerScreen(
                                seriesId = e.arguments!!.getString("sid")!!,
                                startEp = e.arguments!!.getInt("ep"),
                                onBack = { nav.popBackStack() },
                                onSwitchSeries = { sid -> nav.navigate(Routes.player(sid, 0)) { popUpTo("player/{sid}/{ep}") { inclusive = true } } },
                            )
                        }
                    }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showChromeNav && !metrics.useRail,
                            enter = Motion.riseEnter(reduceMotion),
                            exit = Motion.riseExit(reduceMotion),
                        ) {
                            if (route == "profile") {
                                app.iduanju.ui.profile.ProfileDock { destination -> navigate(destination) }
                            } else SwipeableGlassTabBar(
                                selected = tab,
                                items = navItems,
                                onSelect = onSelectTab,
                            )
                        }
                    }
                    GlassToastHost(
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                            .padding(start = 20.dp, end = 20.dp, bottom = if (showChromeNav && !metrics.useRail) 82.dp else 28.dp),
                        backdrop = null,
                    )
                    app.iduanju.update.UpdateDialog(updater)
                    app.iduanju.ui.components.SiteVerifyHostOverlay()
                    app.iduanju.ui.components.DomainAuthHostOverlay()
                }
            }
        }
    }
}

private val DockPillShape = RoundedCornerShape(percent = 50)

/**
 * Mode g — Symmetrical floating bottom Liquid Glass dock (`首页 · TVBox · 找剧 · 我的`)
 * with leading-edge-first / trailing-edge-follow capsule stretch (~15% mid-flight height squeeze),
 * horizontal finger-slide tab scrubbing, and haptic ticks. Transform-only via [graphicsLayer].
 */
@Composable
private fun SwipeableGlassTabBar(
    selected: Int,
    items: List<Pair<String, @Composable (Boolean) -> Unit>>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = IdjThemeColors
    val haptic = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current

    var isPressed by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selected.toFloat()) }
    var hoveredIdx by remember { mutableIntStateOf(selected) }
    var smoothedVx by remember { mutableFloatStateOf(0f) }
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)

    val leftEdge = remember { Animatable(selected.toFloat()) }
    val rightEdge = remember { Animatable((selected + 1).toFloat()) }

    LaunchedEffect(selected, isPressed, reduceMotion) {
        if (!isPressed) {
            hoveredIdx = selected
            smoothedVx = 0f
            val targetLeft = selected.toFloat()
            val targetRight = (selected + 1).toFloat()
            if (reduceMotion) {
                leftEdge.snapTo(targetLeft)
                rightEdge.snapTo(targetRight)
            } else {
                val movingRight = targetLeft >= leftEdge.value
                val leadMs = (Motion.CAPSULE * 0.60f).toInt()
                val trailMs = Motion.CAPSULE
                if (movingRight) {
                    launch { rightEdge.animateTo(targetRight, tween(leadMs, easing = Motion.ContinuityEase)) }
                    launch { leftEdge.animateTo(targetLeft, tween(trailMs, easing = Motion.ContinuityEase)) }
                } else {
                    launch { leftEdge.animateTo(targetLeft, tween(leadMs, easing = Motion.ContinuityEase)) }
                    launch { rightEdge.animateTo(targetRight, tween(trailMs, easing = Motion.ContinuityEase)) }
                }
            }
        }
    }

    val activeTab = if (isPressed) hoveredIdx else selected
    val liftProgress by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "dockLensLift",
    )
    val dragPositionWeight by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 1f else 0f,
        animationSpec = if (isPressed || reduceMotion) snap() else spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "dockLensSettle",
    )
    val dockPressScale by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) 1.018f else 1f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.76f, stiffness = 420f),
        label = "dockBarPressScale",
    )
    val velocityStretch by animateFloatAsState(
        targetValue = if (isPressed && !reduceMotion) (1f + (abs(smoothedVx) / 2400f).coerceIn(0f, 0.24f)) else 1f,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.68f, stiffness = 440f),
        label = "dockLensVelocityStretch",
    )

    val markColor = if (c.dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.085f)
    val markRim = remember(c.dark) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = if (c.dark) 0.27f else 0.58f), Color.Transparent))
    }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        BoxWithConstraints(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(58.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val count = items.size.coerceAtLeast(1)
            val innerWidth = (maxWidth - 10.dp).coerceAtLeast(1.dp)
            val slotWidth = innerWidth / count
            val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
            val padPx = with(density) { 5.dp.toPx() }
            val maxIdx = (count - 1).toFloat()

            val currentSlotPos = run {
                val l = leftEdge.value.coerceIn(0f, maxIdx)
                val r = rightEdge.value.coerceIn(l + 0.5f, count.toFloat())
                val resting = l + ((r - l).coerceAtLeast(1f) - 1f) * 0.5f
                val weight = if (isPressed) 1f else dragPositionWeight
                resting + (dragFraction - resting) * weight
            }

            // Layer 1: Outer dock Liquid Glass surface + resting inset selection mark
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = dockPressScale
                        scaleY = dockPressScale
                    }
                    .ymDockSurface(DockPillShape, shadowElevation = 18.dp)
                    .padding(5.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .width(slotWidth)
                        .height(48.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin.Center
                            alpha = (1f - liftProgress * 1.15f).coerceIn(0f, 1f)
                            if (reduceMotion) {
                                translationX = activeTab.coerceIn(0, count - 1) * slotWidthPx
                                scaleX = 1f
                                scaleY = 1f
                            } else {
                                val l = leftEdge.value.coerceIn(0f, maxIdx)
                                val r = rightEdge.value.coerceIn(l + 0.5f, count.toFloat())
                                val span = (r - l).coerceAtLeast(1f)
                                val extraStretch = (span - 1f).coerceIn(0f, 1.5f)
                                val squeezeY = 1f - 0.15f * (extraStretch / 0.85f).coerceIn(0f, 1f)
                                val restingPosition = l + (span - 1f) * 0.5f
                                translationX = (restingPosition + (dragFraction - restingPosition) * dragPositionWeight) * slotWidthPx
                                scaleX = span + (1f - span) * dragPositionWeight
                                scaleY = squeezeY + (1f - squeezeY) * dragPositionWeight
                            }
                        }
                        .clip(DockPillShape)
                        .background(markColor)
                        .border(0.5.dp, markRim, DockPillShape),
                )
            }

            // Layer 2: Unclipped floating crystal lens BETWEEN dock surface and icons (refracts page & rim with chromatic dispersion)
            if (!reduceMotion && liftProgress > 0.01f) {
                val lensX = padPx + currentSlotPos * slotWidthPx
                val liftScaleX = (1f + 0.22f * liftProgress) * velocityStretch
                val liftScaleY = (1f + 0.28f * liftProgress) / sqrt(velocityStretch.coerceAtLeast(1f))
                Box(
                    Modifier
                        .offset { IntOffset(lensX.roundToInt(), 0) }
                        .width(slotWidth)
                        .height(48.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin.Center
                            scaleX = liftScaleX
                            scaleY = liftScaleY
                            alpha = liftProgress.coerceIn(0f, 1f)
                            clip = false
                        }
                        .glassSelectionLens(
                            backdrop = LocalGlassBackdrop.current,
                            shape = DockPillShape,
                            tint = if (c.dark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.22f),
                            lensStrength = liftProgress.coerceIn(0f, 1f),
                        ),
                )
            }

            // Layer 3: Razor-sharp tab icons & labels ON TOP of the crystal lens (with press-down + 1:1 slide gesture)
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(5.dp)
                    .pointerInput(count, slotWidthPx, padPx, reduceMotion) {
                        if (count <= 1) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downX = down.position.x.coerceIn(0f, count * slotWidthPx)
                            val downIdx = (downX / slotWidthPx).toInt().coerceIn(0, count - 1)
                            isPressed = true
                            smoothedVx = 0f
                            dragFraction = (downX / slotWidthPx - 0.5f).coerceIn(0f, maxIdx)
                            hoveredIdx = downIdx
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                            var lastX = down.position.x
                            var lastTimeMs = down.uptimeMillis
                            var canceled = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    canceled = true
                                    break
                                }
                                if (!change.pressed) {
                                    if (change.isConsumed) {
                                        canceled = true
                                    } else {
                                        change.consume()
                                    }
                                    break
                                }
                                val curX = change.position.x
                                val dtMs = (change.uptimeMillis - lastTimeMs).coerceAtLeast(1L)
                                val instVx = ((curX - lastX) / dtMs) * 1000f
                                smoothedVx = smoothedVx * 0.65f + instVx * 0.35f
                                lastX = curX
                                lastTimeMs = change.uptimeMillis

                                val clampedX = curX.coerceIn(0f, count * slotWidthPx)
                                dragFraction = (clampedX / slotWidthPx - 0.5f).coerceIn(0f, maxIdx)
                                val idx = (clampedX / slotWidthPx).toInt().coerceIn(0, count - 1)
                                if (idx != hoveredIdx) {
                                    hoveredIdx = idx
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                if (abs(curX - down.position.x) > 4f) {
                                    change.consume()
                                }
                            }
                            val target = hoveredIdx
                            isPressed = false
                            smoothedVx = 0f
                            if (!canceled) {
                                latestOnSelect(target)
                            } else {
                                hoveredIdx = latestSelected
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { i, (label, icon) ->
                    val on = i == activeTab
                    val prox = if (!reduceMotion && liftProgress > 0.01f) {
                        (1f - abs(currentSlotPos - i)).coerceIn(0f, 1f) * liftProgress
                    } else {
                        0f
                    }
                    val glyphZoom = 1f + 0.10f * prox
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .focusable()
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                this.selected = on
                                onClick(label = label) {
                                    latestOnSelect(i)
                                    true
                                }
                            }
                            .graphicsLayer {
                                scaleX = glyphZoom
                                scaleY = glyphZoom
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            icon(on)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                label,
                                color = if (on) c.accent else c.text.copy(alpha = 0.62f),
                                fontSize = 10.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

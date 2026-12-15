package app.iduanju.ui.home

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val VLOG_BLOGGER_COLUMNS = 3
internal const val VLOG_BLOGGER_HERO_COUNT = 5

internal fun isVlogBloggerGridBoard(pluginId: String, categoryId: String): Boolean =
    categoryId == "bloggers" && pluginId in setOf("local.minis.idj.vlog.preview", "com.idj.bundled.tangxin")

/** A separate, full-page feed: BoardCache only retains items, not hasMore/cursors.
 * The no-argument constructor is used by ViewModelProvider; injection is only for offline tests.
 */
internal class VlogBloggerGridState private constructor(
    private val scopeOverride: CoroutineScope?,
    private val ioDispatcher: CoroutineDispatcher,
    private val fetch: (BoardSpec.Plugin, Int, Int, String?, List<String>) -> HGPage,
) : ViewModel() {
    constructor() : this(null, Dispatchers.IO, { board, page, offset, session, seen ->
        board.fetch(page = page, offset = offset, sessionId = session, seenIds = seen)
    })

    internal constructor(
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher,
        fetch: (Int, Int, String?, List<String>) -> HGPage,
    ) : this(scope, dispatcher, { _, page, offset, session, seen -> fetch(page, offset, session, seen) })

    var items by mutableStateOf<List<HGSeries>>(emptyList())
        private set
    var page by mutableIntStateOf(1)
        private set
    var loading by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    // A duplicate-only page must not truncate subsequent pages. Pause automatic requests instead.
    var autoLoadMore by mutableStateOf(true)
        private set
    private var nextOffset = 0
    private var sessionId: String? = null
    private var revision: Int? = null
    private var generation = 0
    private var job: Job? = null
    private var retryReset = true

    val heroItems: List<HGSeries> get() = items.take(VLOG_BLOGGER_HERO_COUNT)
    val gridRows: List<List<HGSeries>> get() = items.drop(VLOG_BLOGGER_HERO_COUNT).chunked(VLOG_BLOGGER_COLUMNS)

    fun ensureLoaded(board: BoardSpec.Plugin, cacheRevision: Int) {
        if (revision == cacheRevision) return
        revision = cacheRevision
        refresh(board)
    }

    fun refresh(board: BoardSpec.Plugin) = request(board, reset = true)

    fun loadMore(board: BoardSpec.Plugin) {
        if (loading || !hasMore || error != null) return
        request(board, reset = false)
    }

    fun retry(board: BoardSpec.Plugin) {
        if (!loading) request(board, reset = retryReset)
    }

    private fun request(board: BoardSpec.Plugin, reset: Boolean) {
        if (loading && !reset) return
        val token = ++generation
        job?.cancel()
        val requestPage = if (reset) 1 else page
        val requestOffset = if (reset) 0 else nextOffset
        val requestSession = if (reset) null else sessionId
        val previous = if (reset) emptyList() else items
        loading = true
        refreshing = reset && items.isNotEmpty()
        error = null
        retryReset = reset
        job = (scopeOverride ?: viewModelScope).launch {
            try {
                val result = withContext(ioDispatcher) {
                    fetch(board, requestPage, requestOffset, requestSession, previous.map { it.seriesId })
                }
                if (token != generation) return@launch
                val seen = previous.mapTo(HashSet()) { it.seriesId }
                val fresh = result.items.filter { seen.add(it.seriesId) }
                // Stable first occurrence across all pages, with no sorting or per-page dropping.
                items = previous + fresh
                page = requestPage + 1
                nextOffset = result.nextOffset ?: (requestOffset + result.items.size)
                sessionId = result.sessionId?.takeIf { it.isNotEmpty() } ?: requestSession
                hasMore = result.hasMore
                autoLoadMore = fresh.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) {
                    error = (e as? app.iduanju.core.plugin.PluginException)?.friendly
                        ?: (e.message ?: "加载失败")
                }
            } finally {
                if (token == generation) {
                    loading = false
                    refreshing = false
                }
            }
        }
    }
}

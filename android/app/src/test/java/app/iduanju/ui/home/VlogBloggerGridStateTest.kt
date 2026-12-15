package app.iduanju.ui.home

import app.iduanju.core.hongguo.HGPage
import app.iduanju.core.hongguo.HGSeries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Test

/** Pure placeholder data: no IdjApp, Android Main dispatcher, plugin engine or network. */
class VlogBloggerGridStateTest {
    private val board = BoardSpec.Plugin("local.minis.idj.vlog.preview", "bloggers", "示例标题")
    private fun series(vararg ids: String) = ids.map { HGSeries(seriesId = it, title = "示例标题") }
    private fun ids(items: List<HGSeries>) = items.map { it.seriesId }
    private fun feed(fetch: (Int, Int, String?, List<String>) -> HGPage) =
        VlogBloggerGridState(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, fetch)

    @Test fun onlyBothNamedPluginsAndExactBloggersCategoryMatch() {
        for (plugin in listOf("local.minis.idj.vlog.preview", "com.idj.bundled.tangxin")) {
            assertTrue(isVlogBloggerGridBoard(plugin, "bloggers"))
            for (category in listOf("latest", "all", "", "blogger:placeholder", "Bloggers")) {
                assertFalse(isVlogBloggerGridBoard(plugin, category))
            }
        }
        assertFalse(isVlogBloggerGridBoard("other.placeholder.plugin", "bloggers"))
        assertEquals(3, VLOG_BLOGGER_COLUMNS)
        assertEquals(5, VLOG_BLOGGER_HERO_COUNT)
    }

    @Test fun deduplicatesAcrossPagesInOriginalOrderAndSkipsHeroOnlyOnce() {
        val calls = mutableListOf<Int>()
        val state = feed { page, _, _, _ ->
            calls += page
            when (page) {
                1 -> HGPage(series("z", "a", "a", "q", "b", "y", "c", "d"), true)
                2 -> HGPage(series("a", "e", "c", "f", "g", "e"), true)
                else -> HGPage(series("g", "h"), false)
            }
        }
        state.ensureLoaded(board, 0)
        state.loadMore(board)
        state.loadMore(board)
        state.loadMore(board) // No request after hasMore=false.
        assertEquals(listOf(1, 2, 3), calls)
        assertEquals(listOf("z", "a", "q", "b", "y"), ids(state.heroItems))
        assertEquals(listOf(listOf("c", "d", "e"), listOf("f", "g", "h")), state.gridRows.map(::ids))
        assertEquals(ids(state.items), ids(state.heroItems + state.gridRows.flatten()))
        assertFalse(state.hasMore)
        assertFalse(state.loading)
    }

    @Test fun shortFirstPageDoesNotDiscardLaterEntriesOrPartialLastRow() {
        val state = feed { page, _, _, _ ->
            if (page == 1) HGPage(series("a", "b"), true)
            else HGPage(series("c", "d", "e", "f", "g", "h", "i"), false)
        }
        state.ensureLoaded(board, 0)
        assertEquals(listOf("a", "b"), ids(state.heroItems))
        assertTrue(state.gridRows.isEmpty())
        state.loadMore(board)
        assertEquals(listOf("a", "b", "c", "d", "e"), ids(state.heroItems))
        assertEquals(listOf(listOf("f", "g", "h"), listOf("i")), state.gridRows.map(::ids))
        assertTrue(state.gridRows.all { it.size in 1..3 })
    }

    @Test fun duplicateOnlyPagePausesAutoLoadButDoesNotLoseFollowingPage() {
        val state = feed { page, _, _, _ ->
            when (page) {
                1 -> HGPage(series("a", "b"), true)
                2 -> HGPage(series("b", "a"), true)
                else -> HGPage(series("c"), false)
            }
        }
        state.ensureLoaded(board, 0)
        state.loadMore(board)
        assertTrue(state.hasMore)
        assertFalse(state.autoLoadMore)
        assertEquals(3, state.page)
        state.loadMore(board) // Explicit footer tap can continue past an overlapping page.
        assertEquals(listOf("a", "b", "c"), ids(state.items))
        assertFalse(state.hasMore)
    }

    @Test fun failedAppendRetainsItemsAndRetryUsesSamePage() {
        val calls = mutableListOf<Int>()
        var fail = true
        val state = feed { page, _, _, _ ->
            calls += page
            if (page == 2 && fail) throw IllegalStateException("placeholder failure")
            HGPage(series(if (page == 1) "a" else "b"), page == 1)
        }
        state.ensureLoaded(board, 0)
        state.loadMore(board)
        assertEquals(listOf("a"), ids(state.items))
        assertEquals(2, state.page)
        assertNotNull(state.error)
        state.loadMore(board) // Error does not cause automatic retry storms.
        fail = false
        state.retry(board)
        assertEquals(listOf(1, 2, 2), calls)
        assertEquals(listOf("a", "b"), ids(state.items))
        assertNull(state.error)
    }

    @Test fun failedFirstPageRetriesFromOneAndEmptyResultStops() {
        val calls = mutableListOf<Int>()
        var fail = true
        val state = feed { page, _, _, _ ->
            calls += page
            if (fail) throw IllegalStateException("placeholder failure")
            HGPage(emptyList(), false)
        }
        state.ensureLoaded(board, 0)
        assertEquals(1, state.page)
        assertNotNull(state.error)
        fail = false
        state.retry(board)
        assertEquals(listOf(1, 1), calls)
        assertTrue(state.items.isEmpty())
        assertFalse(state.hasMore)
        assertNull(state.error)
    }

    @Test fun passesCursorAndSeenIdsAndRefreshResetsPaging() {
        data class Request(val page: Int, val offset: Int, val session: String?, val seen: List<String>)
        val calls = mutableListOf<Request>()
        var refresh = false
        val state = feed { page, offset, session, seen ->
            calls += Request(page, offset, session, seen)
            if (refresh) HGPage(series("new"), false)
            else if (page == 1) HGPage(series("a", "b"), true, nextOffset = 42, sessionId = "placeholder-session")
            else HGPage(series("c"), false)
        }
        state.ensureLoaded(board, 0)
        state.ensureLoaded(board, 0) // Re-entry is not a re-fetch.
        state.loadMore(board)
        assertEquals(Request(1, 0, null, emptyList()), calls[0])
        assertEquals(Request(2, 42, "placeholder-session", listOf("a", "b")), calls[1])
        refresh = true
        state.ensureLoaded(board, 1) // Cache revision invalidates this independent feed too.
        assertEquals(Request(1, 0, null, emptyList()), calls[2])
        assertEquals(listOf("new"), ids(state.items))
        assertEquals(2, state.page)
        assertFalse(state.loading)
        assertFalse(state.refreshing)
    }

    @Test fun failedRefreshKeepsOldFeedAndRetryStillResetsFromPageOne() {
        val calls = mutableListOf<Int>()
        var fail = false
        var replacement = false
        val state = feed { page, _, _, _ ->
            calls += page
            if (fail) throw IllegalStateException("placeholder refresh failure")
            HGPage(series(if (replacement) "new" else "old"), false)
        }
        state.ensureLoaded(board, 0)
        fail = true
        state.refresh(board)
        assertEquals(listOf("old"), ids(state.items))
        assertNotNull(state.error)
        fail = false
        replacement = true
        state.retry(board)
        assertEquals(listOf(1, 1, 1), calls)
        assertEquals(listOf("new"), ids(state.items))
    }
}

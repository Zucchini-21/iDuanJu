#!/usr/bin/env python3
"""Offline source-contract checks. Not a substitute for Kotlin compilation/JVM tests."""
from pathlib import Path
import ast
import re
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[1]
HOME = ROOT / 'android/app/src/main/java/app/iduanju/ui/home'
VIEWS = (HOME / 'HomeFeedViews.kt').read_text()
STATE = (HOME / 'VlogBloggerGridState.kt').read_text()
TESTS = (ROOT / 'android/app/src/test/java/app/iduanju/ui/home/VlogBloggerGridStateTest.kt').read_text()


def block(source, start):
    offset = source.index(start)
    first = source.index('{', offset)
    depth = 0
    # Kotlin strings/comments in these blocks contain no structural curly braces.
    for i in range(first, len(source)):
        if source[i] == '{':
            depth += 1
        elif source[i] == '}':
            depth -= 1
            if depth == 0:
                return source[offset:i + 1]
    raise AssertionError('unbalanced block: ' + start)


class BloggerGridContracts(unittest.TestCase):
    def test_exact_scope_and_three_columns(self):
        rule = re.search(r'internal fun isVlogBloggerGridBoard.*?\n\s*categoryId == "([^"]+)" && pluginId in setOf\(([^\n]+)\)', STATE, re.S)
        self.assertIsNotNone(rule)
        self.assertEqual('bloggers', rule[1])
        self.assertEqual({'local.minis.idj.vlog.preview', 'com.idj.bundled.tangxin'}, set(re.findall(r'"([^"]+)"', rule[2])))
        self.assertIn('internal const val VLOG_BLOGGER_COLUMNS = 3', STATE)
        self.assertIn('internal const val VLOG_BLOGGER_HERO_COUNT = 5', STATE)
        self.assertIn('boards.singleOrNull()?.takeIf', VIEWS)
        self.assertIn('isVlogBloggerGridBoard(p.id, it.catId)', VIEWS)

    def test_single_vertical_lazy_container(self):
        page = block(VIEWS, 'private fun VlogBloggerGridPage(')
        self.assertEqual(1, page.count('LazyColumn('))
        self.assertNotIn('LazyVerticalGrid', page)
        self.assertNotIn('LazyRow(', page)
        self.assertIn('.chunked(VLOG_BLOGGER_COLUMNS)', STATE)
        self.assertIn('repeat(VLOG_BLOGGER_COLUMNS - row.size)', page)
        self.assertIn('PosterCell(s, null, homeShelfMeta(s), onOpen', page)
        self.assertIn('PosterHero(board.title, picks, onOpen)', page)
        self.assertIn('subTabs(Modifier.padding', page)
        self.assertIn('state.loadMore(board)', page)
        self.assertIn('state.refresh(board)', page)
        self.assertIn('state.retry(board)', page)
        self.assertNotIn('BoardCache.load', page)

    def test_real_api_and_one_global_split(self):
        api = (HOME / 'HomeScreen.kt').read_text()
        self.assertIn('fun fetch(page: Int = 1, offset: Int = 0, sessionId: String? = null, seenIds: List<String> = emptyList())', api)
        self.assertIn('board.fetch(page = page, offset = offset, sessionId = session, seenIds = seen)', STATE)
        self.assertIn('val fresh = result.items.filter { seen.add(it.seriesId) }', STATE)
        self.assertIn('items = previous + fresh', STATE)
        self.assertEqual(1, STATE.count('items.drop(VLOG_BLOGGER_HERO_COUNT)'))
        self.assertIn('items.take(VLOG_BLOGGER_HERO_COUNT)', STATE)
        self.assertIn('hasMore = result.hasMore', STATE)
        self.assertIn('autoLoadMore = fresh.isNotEmpty()', STATE)
        self.assertNotIn('sorted', STATE)
        self.assertIn('catch (e: CancellationException)', STATE)
        self.assertIn('if (token != generation) return@launch', STATE)

    def test_existing_host_paths_unchanged(self):
        original = subprocess.check_output(['git', 'show', '7c78027:android/app/src/main/java/app/iduanju/ui/home/HomeFeedViews.kt'], cwd=ROOT, text=True)
        for symbol in ['internal fun FeedPage(', 'private fun FeedHero(', 'internal fun PosterHero(', 'private fun BoardShelf(']:
            self.assertEqual(block(original, symbol), block(VIEWS, symbol), symbol)
        self.assertEqual(original[original.index('private const val HERO_PICKS'):], VIEWS[VIEWS.index('private const val HERO_PICKS'):])

    def test_jvm_regressions_exist(self):
        self.assertEqual(8, TESTS.count('@Test fun '))
        for name in ['onlyBothNamedPluginsAndExactBloggersCategoryMatch',
                     'deduplicatesAcrossPagesInOriginalOrderAndSkipsHeroOnlyOnce',
                     'shortFirstPageDoesNotDiscardLaterEntriesOrPartialLastRow',
                     'duplicateOnlyPagePausesAutoLoadButDoesNotLoseFollowingPage',
                     'failedAppendRetainsItemsAndRetryUsesSamePage',
                     'failedFirstPageRetriesFromOneAndEmptyResultStops',
                     'passesCursorAndSeenIdsAndRefreshResetsPaging',
                     'failedRefreshKeepsOldFeedAndRetryStillResetsFromPageOne']:
            self.assertIn('@Test fun ' + name, TESTS)
        self.assertIn('Dispatchers.Unconfined', TESTS)
        self.assertNotIn('https://', TESTS)
        self.assertNotIn('IdjApp.instance', TESTS)


if __name__ == '__main__':
    unittest.main(verbosity=2)

package app.iduanju.ui.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 换源候选片源汇总回归测试（Issue #98：超过 12 个已启用片源时不得截断）。 */
class SwitchSourcePlannerTest {

    @Test
    fun mergeSwitchableSourcesKeepsMoreThanTwelveSources() {
        val plugins = (1..20).map { "plugin:p$it" to "插件$it" }

        val result = mergeSwitchableSources(
            currentSid = "plugin:p2:drama-42",
            pluginSources = plugins,
        )

        assertEquals(19, result.size)
        assertFalse(result.any { it.first == "plugin:p2" })
        assertEquals("plugin:p20", result.last().first)
    }

    @Test
    fun mergeSwitchableSourcesDeduplicatesAndExcludesCurrentPlugin() {
        val plugins = listOf(
            "plugin:p1" to "插件1",
            "plugin:p2" to "插件2",
            "plugin:p2" to "重复插件2",
            "plugin:p3" to "插件3",
        )

        val result = mergeSwitchableSources(
            currentSid = "plugin:p1:10086",
            pluginSources = plugins,
        )

        assertEquals(
            listOf(
                "plugin:p2" to "插件2",
                "plugin:p3" to "插件3",
            ),
            result,
        )
    }

    @Test
    fun sourceKeyOfSidExtractsExpectedPrefix() {
        assertEquals("plugin:hg_ai", sourceKeyOfSid("plugin:hg_ai:123"))
        assertEquals("huangguo", sourceKeyOfSid("hg:abc"))
        assertEquals("hongguo", sourceKeyOfSid("7661844828728085528"))
    }
}

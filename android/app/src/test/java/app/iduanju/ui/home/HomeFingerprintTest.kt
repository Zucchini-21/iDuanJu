package app.iduanju.ui.home

import app.iduanju.plugin.PluginStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 首页结构指纹必须抓住「看起来没变、实际影响首页数据」的变更：同版本换脚本、存储变更。 */
class HomeFingerprintTest {
    @get:Rule val tmp = TemporaryFolder()

    private val plugin = PluginStore.Installed("plugin-a", "插件A", "video", false, "1.0.0", true, "manual")

    private fun pluginDir(vararg files: Pair<String, String>): File = tmp.newFolder().also { dir ->
        files.forEach { (name, text) -> File(dir, name).writeText(text) }
    }

    @Test
    fun sameScriptKeepsPluginEntry() {
        val dir = pluginDir("bundle.idjplugin" to """{"script":"v1"}""")
        assertEquals("同一个插件目录必须得到同一个指纹", pluginEntry(plugin, dir), pluginEntry(plugin, dir))
    }

    @Test
    fun sameVersionScriptSwapChangesPluginEntry() {
        val before = pluginEntry(plugin, pluginDir("bundle.idjplugin" to """{"script":"v1"}"""))
        val after = pluginEntry(plugin, pluginDir("bundle.idjplugin" to """{"script":"v2"}"""))
        assertNotEquals("版本号没变但脚本换了，首页必须重建", before, after)
    }

    @Test
    fun storageChangeChangesPluginEntry() {
        val before = pluginEntry(plugin, pluginDir("bundle.idjplugin" to """{"script":"v1"}""", "storage.json" to """{"api":"a"}"""))
        val after = pluginEntry(plugin, pluginDir("bundle.idjplugin" to """{"script":"v1"}""", "storage.json" to """{"api":"b"}"""))
        assertNotEquals("插件存储变了（换了接口地址），首页必须重建", before, after)
    }

    @Test
    fun missingBundleDiffersFromEmptyBundle() {
        val missing = pluginEntry(plugin, pluginDir("storage.json" to """{"api":"a"}"""))
        val empty = pluginEntry(plugin, pluginDir("bundle.idjplugin" to "", "storage.json" to """{"api":"a"}"""))
        assertNotEquals("脚本被删掉与脚本为空不是一回事", missing, empty)
    }

    @Test
    fun disabledPluginChangesPluginEntry() {
        val dir = pluginDir("bundle.idjplugin" to """{"script":"v1"}""")
        assertNotEquals("插件被停用后首页少一个页，指纹必须变", pluginEntry(plugin, dir), pluginEntry(plugin.copy(enabled = false), dir))
    }

    @Test
    fun digestIsStableAndShort() {
        val first = stableDigest("""{"script":"v1"}""".toByteArray(Charsets.UTF_8))
        val second = stableDigest("""{"script":"v1"}""".toByteArray(Charsets.UTF_8))
        assertEquals("同一内容必须得到同一摘要（跨设备、跨进程可重复）", first, second)
        assertEquals("指纹里只放短摘要，不塞大内容", DIGEST_HEX_LENGTH, first.length)
        assertNotEquals(first, stableDigest("""{"script":"v2"}""".toByteArray(Charsets.UTF_8)))
    }

    private companion object {
        const val DIGEST_HEX_LENGTH = 16
    }
}

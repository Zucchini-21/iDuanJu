package app.iduanju.core.plugin

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** QA-only source branch: broad permissions remain explicit in the plugin manifest. */
class DomainRuleQaTest {
    @Test fun topLevelWildcardsParseAndNormalize() {
        for (suffix in listOf("cn", "com", "net", "org")) {
            val rule = DomainRule.parse(" *.${suffix.uppercase()} ")
            assertNotNull(suffix, rule)
            assertEquals("*.$suffix", rule!!.text)
            assertTrue(rule.matches("example.$suffix"))
            assertTrue(rule.matches("cdn.example.$suffix"))
            assertTrue(rule.matches("CDN.EXAMPLE.${suffix.uppercase()}"))
            assertFalse(rule.matches("example.${suffix}evil"))
            assertFalse(rule.matches("example.$suffix.invalid"))
            assertFalse(rule.matches("not$suffix"))
        }
    }

    @Test fun bareSuffixesAndMalformedWildcardsRemainRejected() {
        for (raw in listOf("cn", "com", "*.c", "*.", "*", "*.12", "*.c2", "*.co-m", "https://*.cn", "a.*.cn", "*.cn/", "*.cn:443", "*.127.0.0.1", "*.中文")) {
            assertNull(raw, DomainRule.parse(raw))
        }
    }

    @Test fun exactAndNormalWildcardRulesKeepTheirSemantics() {
        val exact = DomainRule.parse("example.com")!!
        assertTrue(exact.matches("example.com"))
        assertFalse(exact.matches("cdn.example.com"))
        val wildcard = DomainRule.parse("*.example.com")!!
        assertTrue(wildcard.matches("example.com"))
        assertTrue(wildcard.matches("cdn.example.com"))
        assertFalse(wildcard.matches("badexample.com"))
        assertFalse(wildcard.matches("example.com.invalid"))
        assertEquals("*.example.com.cn", DomainRule.suggestedWildcard("cdn.example.com.cn"))
        assertNull(DomainRule.suggestedWildcard("cn"))
    }

    @Test fun explicitBroadHttpAndMediaPermissionsValidate() {
        val json = JSONObject().put("schema", 1).put("id", "local.example.qa")
            .put("name", "示例标题").put("version", "1.0.0")
            .put("author", JSONObject().put("name", "示例作者"))
            .put("type", "video").put("adult", false).put("minAppVersion", "1.0")
            .put("entry", "main.js").put("capabilities", org.json.JSONArray(listOf("home", "detail", "play")))
            .put("permissions", JSONObject().put("http", org.json.JSONArray(listOf("*.cn", "*.com")))
                .put("media", org.json.JSONArray(listOf("*.cn", "*.com"))))
        val manifest = PluginManifest.decode(json)
        assertEquals(emptyList<String>(), manifest.problems())
        val policy = DomainPolicy(manifest.httpDomains + manifest.mediaDomains)
        assertTrue(policy.allows("api.example.cn"))
        assertTrue(policy.allows("cdn.example.com"))
        assertFalse(policy.allows("cdn.example.org"))
    }

    @Test fun broadRulesStillCheckUrlsAndEveryRedirect() {
        val manifest = PluginManifest.decode("""{"schema":1,"id":"local.example.qa","name":"示例标题","version":"1.0.0","author":{"name":"示例作者"},"type":"video","adult":false,"minAppVersion":"1.0","entry":"main.js","capabilities":["home","detail","play"],"permissions":{"http":["*.cn","*.com"],"media":["*.cn","*.com"]}}""")
        val host = PluginHost(manifest, java.nio.file.Files.createTempDirectory("domain-qa").toFile())
        val requested = ArrayList<String>()
        host.fixture = { _, url ->
            requested += url
            when {
                url.endsWith("/start") -> Triple(302, mapOf("location" to "https://cdn.example.com/next"), ByteArray(0))
                url.endsWith("/leak") -> Triple(302, mapOf("location" to "https://example.org/blocked"), ByteArray(0))
                else -> Triple(200, emptyMap(), "ok".toByteArray())
            }
        }
        val result = JSONObject(host.handle("http.request", JSONObject().put("url", "https://api.example.cn/start").toString())!!)
        assertEquals("https://cdn.example.com/next", result.getString("url"))
        assertEquals(200, result.getInt("status"))
        for (url in listOf("https://u:p@example.cn/", "https://example.cn:8443/", "http://example.cn:6688/")) {
            val allowed = JSONObject(host.handle("http.request", JSONObject().put("url", url).toString())!!)
            assertEquals(url, 200, allowed.getInt("status"))
            assertEquals(url, allowed.getString("url"))
        }
        for (url in listOf("https://api.example.cn/leak", "https://127.0.0.1/", "https://example.cn.invalid/", "file:///example.cn")) {
            try {
                host.handle("http.request", JSONObject().put("url", url).toString())
                fail("Should reject: $url")
            } catch (e: PluginException) {
                assertEquals(url, "E_PERMISSION", e.code)
            }
        }
        assertFalse(requested.any { it.contains("example.org") || it.contains("127.0.0.1") })
        assertTrue(requested.contains("https://u:p@example.cn/"))
        assertTrue(requested.contains("https://example.cn:8443/"))
        assertTrue(requested.contains("http://example.cn:6688/"))
    }
}

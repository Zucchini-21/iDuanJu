package app.iduanju.core.plugin

import app.iduanju.core.util.NetGuard
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** Public-network QA policy tests. Validators never connect; HTTP execution uses a total fixture. */
class PluginPublicNetworkTest {
    private fun manifest(http: List<String>, media: List<String> = http): PluginManifest =
        PluginManifest.decode(JSONObject()
            .put("schema", 1).put("id", "local.example.networkqa").put("name", "示例标题")
            .put("version", "1.0.0").put("author", JSONObject().put("name", "示例作者"))
            .put("type", "video").put("adult", false).put("minAppVersion", "1.0")
            .put("entry", "main.js").put("capabilities", JSONArray(listOf("detail", "play")))
            .put("permissions", JSONObject().put("http", JSONArray(http)).put("media", JSONArray(media))))

    private fun host(http: List<String>, media: List<String> = http): PluginHost =
        PluginHost(manifest(http, media), Files.createTempDirectory("public-network-qa").toFile())

    private fun withResolver(resolve: (String) -> List<String>, block: () -> Unit) {
        val previous = NetGuard.resolverOverride
        NetGuard.resolverOverride = resolve
        try {
            block()
        } finally {
            NetGuard.resolverOverride = previous
        }
    }

    private fun assertPermissionDenied(block: () -> Unit) {
        try {
            block()
            fail("Expected E_PERMISSION")
        } catch (e: PluginException) {
            assertEquals("E_PERMISSION", e.code)
        }
    }

    @Test fun ipv4ManifestPermissionsAreExactAndDoNotExpandIpv6Support() {
        val rule = DomainRule.parse(" 1.1.1.1 ")!!
        assertEquals("1.1.1.1", rule.text)
        assertFalse(rule.wildcard)
        assertTrue(rule.matches("1.1.1.1"))
        assertFalse(rule.matches("x.1.1.1.1"))
        assertFalse(rule.matches("1.1.1.10"))
        for (raw in listOf("*.1.1.1.1", "1.1.1.1:6688", "http://1.1.1.1", "u:p@1.1.1.1", "::1", "[::1]", "2606:4700:4700::1111")) {
            assertNull(raw, DomainRule.parse(raw))
        }
        assertNull(DomainRule.suggestedWildcard("1.1.1.1"))
        assertNull(DomainRule.suggestedWildcard("127.0.0.1"))
        assertNotNull(DomainRule.parse("*.cn"))
        assertNotNull(DomainRule.parse("*.com"))
        val m = manifest(listOf("1.1.1.1", "*.cn"), listOf("8.8.8.8", "*.com"))
        assertEquals(emptyList<String>(), m.problems())
        val bundle = PluginBundle.parse(JSONObject().put("manifest", m.raw)
            .put("files", JSONObject().put("main.js", "export default {};")).toString())
        assertEquals(m.httpDomains, bundle.manifest.httpDomains)
        assertTrue(DomainPolicy(m.httpDomains).allows("1.1.1.1"))
        assertFalse(DomainPolicy(m.httpDomains).allows("8.8.8.8"))
    }

    @Test fun declaredPublicIpv4AllowsHttpAnyValidPortAndUserinfoWithoutConnecting() {
        withResolver({ listOf(it) }) {
            val h = host(listOf("1.1.1.1"), listOf("8.8.8.8"))
            assertNull(h.fixture) // Real DNS guard remains enabled; resolver supplies literal public IPs.
            for (scheme in listOf("http", "https")) {
                for (port in listOf(1, 80, 443, 6688, 8443, 65535)) {
                    val url = "$scheme://u:p@1.1.1.1:$port/path"
                    val checked = h.check(url)
                    assertEquals(scheme, checked.scheme)
                    assertEquals(port, checked.port)
                    assertEquals("u", checked.username)
                    assertEquals("p", checked.password)
                    assertTrue(url, h.allowed(url))
                }
            }
            assertTrue(h.ensureHttpDomainAllowed(" 1.1.1.1 ", skipDns = false))
            assertTrue(h.allowsMedia("1.1.1.1", promptIfBlocked = false, skipDns = false))
            assertTrue(h.allowsMedia("8.8.8.8", promptIfBlocked = false, skipDns = false))
            assertFalse("Media-only permission must not authorize fetch", h.allowed("http://8.8.8.8:6688/"))
        }
    }

    @Test fun undeclaredPublicIpv4RequiresAnActualGrantAndPassiveChecksNeverPrompt() {
        withResolver({ listOf(it) }) {
            val h = host(listOf("1.1.1.1"))
            val asked = mutableListOf<String>()
            h.onDomainPermissionRequired = { asked += it; false }
            assertFalse(h.allowed("http://u:p@8.8.8.8:6688/"))
            assertFalse(h.allowsMedia("8.8.8.8", promptIfBlocked = false, skipDns = false))
            assertTrue(asked.isEmpty())
            assertPermissionDenied { h.check("http://u:p@8.8.8.8:6688/") }
            assertEquals(listOf("8.8.8.8"), asked)
            h.onDomainPermissionRequired = { true }
            assertFalse("Callback true alone is not authorization", h.ensureHttpDomainAllowed("8.8.8.8", skipDns = false))
            assertFalse(h.allowsMedia("8.8.8.8", skipDns = false))
            h.onDomainPermissionRequired = { requested -> h.addExtraDomain(requested) }
            assertTrue(h.ensureHttpDomainAllowed("8.8.8.8", skipDns = false))
            assertTrue(h.allowed("http://u:p@8.8.8.8:6688/"))
            assertTrue(h.allowsMedia("8.8.8.8", promptIfBlocked = false, skipDns = false))
            assertEquals(listOf("8.8.8.8"), h.currentExtraDomains())
        }
    }

    @Test fun declaredHostsResolvingToPrivateOrGuardBlockedAddressesFailBeforePolicyAndConsent() {
        // These are the ranges NetGuard already blocks, not a claim that all IANA special ranges are blocked.
        val blocked = listOf(
            "127.0.0.1", "10.1.2.3", "172.16.1.2", "192.168.1.2", "169.254.1.2",
            "0.1.2.3", "100.64.0.1", "224.0.0.1",
            "::1", "::", "fc00::1", "fd00::1", "fe80::1", "ff02::1", "::ffff:127.0.0.1",
        )
        for ((index, ip) in blocked.withIndex()) {
            val alias = "blocked-$index.public-network-qa.test"
            withResolver({ listOf(ip) }) {
                assertTrue("NetGuard baseline for $ip", NetGuard.isBlockedIP(ip))
                // IPv4 is explicitly allowed by its literal. IPv6 remains unsupported in the manifest;
                // the explicitly allowed alias exercises policy.allows == true with blocked IPv6 DNS.
                val h = host(listOf(ip, alias))
                assertNull(h.fixture)
                assertTrue(h.currentMediaPolicy().allows(alias))
                if (!ip.contains(':')) assertTrue(h.currentMediaPolicy().allows(ip))
                var prompts = 0
                h.onDomainPermissionRequired = { prompts++; true }
                for (target in listOf(ip, alias)) {
                    assertFalse("HTTP guard: $target -> $ip", h.ensureHttpDomainAllowed(target, skipDns = false))
                    assertFalse("Media guard: $target -> $ip", h.allowsMedia(target, skipDns = false))
                    assertFalse(h.allowsMedia(target, promptIfBlocked = false, skipDns = false))
                    val urlHost = if (target.contains(':')) "[$target]" else target
                    assertPermissionDenied { h.check("http://u:p@$urlHost:6688/") }
                }
                assertEquals("Blocked $ip must not request consent", 0, prompts)
            }
        }
    }

    @Test fun undeclaredPrivateAddressesNeverReachConsentAndLocalNamesStayBlocked() {
        withResolver({ listOf("127.0.0.1") }) {
            val h = host(listOf("1.1.1.1"))
            var prompts = 0
            h.onDomainPermissionRequired = { prompts++; h.addExtraDomain(it) }
            for (target in listOf("10.2.3.4", "::1", "localhost", "api.localhost", "device.local")) {
                assertFalse(h.ensureHttpDomainAllowed(target, skipDns = false))
                assertFalse(h.allowsMedia(target, skipDns = false))
            }
            assertEquals(0, prompts)
        }
    }

    @Test fun publicIpHttpRequestsAndRedirectsUseOnlyFixturesAndKeepExplicitAuthorization() {
        // Fixtures intentionally bypass DNS: this verifies request/redirect handling, not the private-IP guard.
        // Every fixture invocation returns a response so no request can fall through to a real network service.
        val h = host(listOf("1.1.1.1", "8.8.8.8"))
        val seen = mutableListOf<String>()
        h.fixture = { method, url ->
            assertEquals("GET", method)
            seen += url
            when {
                url.endsWith("/start") -> Triple(302, mapOf("location" to "http://u:p@8.8.8.8:65535/final"), ByteArray(0))
                url.endsWith("/leak") -> Triple(302, mapOf("location" to "http://u:p@9.9.9.9:6688/denied"), ByteArray(0))
                else -> Triple(200, mapOf("content-type" to "text/plain"), "fixture-ok".toByteArray())
            }
        }
        val result = JSONObject(h.handle("http.request", JSONObject()
            .put("url", "http://u:p@1.1.1.1:6688/start").toString())!!)
        assertEquals(200, result.getInt("status"))
        assertEquals("fixture-ok", result.getString("body"))
        assertEquals("http://u:p@8.8.8.8:65535/final", result.getString("url"))
        assertEquals(listOf("http://u:p@1.1.1.1:6688/start", "http://u:p@8.8.8.8:65535/final"), seen)
        assertPermissionDenied {
            h.handle("http.request", JSONObject().put("url", "http://1.1.1.1:6688/leak").toString())
        }
        assertPermissionDenied {
            h.handle("http.request", JSONObject().put("url", "http://u:p@9.9.9.9:6688/denied").toString())
        }
        assertFalse(seen.any { it.contains("9.9.9.9") })
    }
}

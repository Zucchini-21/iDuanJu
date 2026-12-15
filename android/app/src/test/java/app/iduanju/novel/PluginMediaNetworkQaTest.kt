package app.iduanju.novel

import app.iduanju.core.plugin.DomainPolicy
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

/** Pure JVM validators only: these tests never connect or require Android framework stubs. */
class PluginMediaNetworkQaTest {
    private fun req(url: String): Request = Request.Builder().url(url)
        .header("Authorization", "test-only").header("Cookie", "test-only")
        .header("Cookie2", "test-only").header("Referer", "https://example.test/")
        .header("User-Agent", "qa").build()

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
    }

    @Test fun pluginAllowsPublicIpHttpHttpsUserinfoAndAllValidPortsWithExactGrant() {
        val policy = DomainPolicy(listOf("1.1.1.1"))
        for (scheme in listOf("http", "https")) {
            for (port in listOf(1, 80, 443, 6688, 8443, 65535)) {
                val url = "$scheme://u:p@1.1.1.1:$port/audio.mp3"
                val result = guardedMediaRequest(req(url), url, plugin = true, allowHost = policy::allows)
                assertEquals(port, result.url.port)
                assertEquals("u", result.url.username)
                assertEquals("p", result.url.password)
                assertEquals("test-only", result.header("Authorization"))
            }
        }
    }

    @Test fun pluginRequiresGrantAndBlocksPrivateLiteralBeforeCallingPolicy() {
        rejected { guardedMediaRequest(req("http://1.1.1.1:6688/a"), "http://1.1.1.1:6688/a", plugin = true) }
        rejected { guardedMediaRequest(req("http://1.1.1.1:6688/a"), "http://1.1.1.1:6688/a", plugin = true) { false } }
        for (ip in listOf("127.0.0.1", "10.0.0.1", "192.168.1.1", "172.16.0.1", "100.64.0.1", "169.254.1.1", "0.0.0.0", "[::1]", "[fc00::1]", "[fe80::1]")) {
            var called = false
            val url = "http://$ip:6688/a"
            rejected { guardedMediaRequest(req(url), url, plugin = true) { called = true; true } }
            assertFalse("Private address reached media permission callback", called)
        }
        rejected { guardedMediaRequest(req("http://localhost:6688/a"), "http://localhost:6688/a", plugin = true) { true } }
    }

    @Test fun legadoDefaultStillRejectsNonstandardPortsAndUserinfo() {
        rejected { guardedMediaRequest(req("http://1.1.1.1:6688/a"), "http://1.1.1.1:6688/a") }
        rejected { guardedMediaRequest(req("https://1.1.1.1:8443/a"), "https://1.1.1.1:8443/a") }
        rejected { guardedMediaRequest(req("http://u:p@1.1.1.1/a"), "http://1.1.1.1/a") }
        assertEquals("1.1.1.1", guardedMediaRequest(req("http://1.1.1.1/a"), "http://1.1.1.1/a").url.host)
    }

    @Test fun crossOriginAndCrossPortStripSecretsButKeepAllowedMediaHeaders() {
        val origin = "https://1.1.1.1:8443/a"
        for (target in listOf("http://1.1.1.1:8443/b", "https://1.1.1.1:6688/b", "https://8.8.8.8:8443/b")) {
            val result = guardedMediaRequest(req(target), origin, plugin = true) { true }
            for (name in listOf("Authorization", "Cookie", "Cookie2")) assertNull(name, result.header(name))
            assertEquals("qa", result.header("User-Agent"))
            assertEquals("https://example.test/", result.header("Referer"))
        }
        val same = guardedMediaRequest(req("https://1.1.1.1:8443/b"), origin, plugin = true) { true }
        assertEquals("test-only", same.header("Authorization"))
    }

    @Test fun actualSocketEndpointRejectsPrivateAndOnlyPluginRelaxesPort() {
        val public = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 6688)
        checkMediaEndpoint(public, plugin = true)
        try { checkMediaEndpoint(public); fail("Legado port restriction missing") } catch (_: java.io.IOException) { }
        for (ip in listOf(byteArrayOf(127, 0, 0, 1), byteArrayOf(10, 0, 0, 1))) {
            try {
                checkMediaEndpoint(InetSocketAddress(InetAddress.getByAddress(ip), 6688), plugin = true)
                fail("Private socket endpoint permitted")
            } catch (_: java.io.IOException) { }
        }
    }

    @Test fun pluginClientDisablesAutomaticRedirectsForBeforeConnectValidation() {
        val client = pluginAudioHttpClient("http://1.1.1.1:6688/a") { it == "1.1.1.1" }
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertTrue(client.socketFactory is GuardedMediaSocketFactory)
        assertEquals(java.net.Proxy.NO_PROXY, client.proxy)
    }
}

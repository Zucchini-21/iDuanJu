package app.iduanju.core.plugin

import app.iduanju.core.hongguo.HGDetailBlock
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.util.NetGuard
import app.iduanju.core.util.ProviderException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

/** Offline QA media contracts: fake JS responses and deterministic DNS; no media is fetched. */
class PluginPublicMediaTest {
    private val pid = "com.test.publicmedia"
    private val publicHost = "cdn.public-media-fixture.test"
    private val privateHost = "private.public-media-fixture.test"
    private var previousResolver: ((String) -> List<String>)? = null
    private val blockedHosts = listOf(
        "127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1",
        "100.64.0.1", "0.0.0.0", "224.0.0.1", "[::1]", "[fc00::1]", "[fe80::1]",
        "localhost", "service.local", privateHost,
    )

    @Before fun installFixtureDns() {
        previousResolver = NetGuard.resolverOverride
        NetGuard.resolverOverride = { host ->
            when {
                NetGuard.isIPLiteral(host) -> listOf(host.removeSurrounding("[", "]"))
                host == publicHost -> listOf("8.8.8.8")
                host == privateHost -> listOf("192.168.1.2")
                host == "mixed.public-media-fixture.test" -> listOf("8.8.8.8", "10.0.0.2")
                host == "undeclared.public-media-fixture.test" -> listOf("1.1.1.1")
                else -> error("Unexpected DNS lookup in fixture: $host")
            }
        }
    }

    @After fun restoreFixtureDns() { NetGuard.resolverOverride = previousResolver }

    private class ResponseEngine(private val response: JSONObject) : PluginEngine {
        override fun install(hostRaw: (String, String) -> String?) = Unit
        override fun eval(src: String, name: String): Any? = when (name) {
            "st.js" -> "ok"
            "r.js" -> response.toString()
            "has.js" -> true
            else -> null
        }
        override fun close() = Unit
    }

    private fun withInstance(
        response: JSONObject,
        domains: List<String> = listOf(publicHost, "8.8.8.8", "1.1.1.1"),
        type: String = "video",
        test: (PluginInstance) -> Unit,
    ) {
        val caps = if (type == "novel") listOf("detail", "chapters", "content", "audioPlay") else listOf("home", "detail", "play")
        val manifest = PluginManifest.decode(JSONObject()
            .put("schema", 1).put("id", pid).put("name", "示例标题").put("version", "1.0.0")
            .put("author", JSONObject().put("name", "示例作者"))
            .put("type", type).put("adult", false).put("minAppVersion", "1.0").put("entry", "main.js")
            .put("permissions", JSONObject().put("http", JSONArray()).put("media", JSONArray(domains)))
            .put("capabilities", JSONArray(caps)))
        val dir = Files.createTempDirectory("public-media-fixture").toFile()
        var inst: PluginInstance? = null
        try {
            val host = PluginHost(manifest, dir)
            val active = PluginInstance(PluginBundle(manifest, mapOf("main.js" to "export default {}")), host) { ResponseEngine(response) }
            inst = active
            test(active)
        } finally {
            inst?.close()
            dir.deleteRecursively()
        }
    }

    private fun episode() = HGEpisode(1, PluginVideo.epVid(pid, "fixture-series", "fixture-episode"))
    private fun stream(url: String) = JSONObject().put("url", url).put("format", "mp4")
    private fun image(url: String) = JSONObject().put("type", "image").put("url", url)
    private fun video(url: String) = JSONObject().put("type", "video").put("url", url)
    private fun expectRejected(action: () -> Unit) {
        try { action(); fail("Expected media rejection") } catch (_: ProviderException) { /* expected */ }
    }

    @Test fun videoCoversAcceptPublicHttpIpPortsAndUserInfo() {
        val urls = listOf("http://user:pass@8.8.8.8:6688/cover.jpg", "https://1.1.1.1:9443/cover.jpg", "http://$publicHost:8080/cover.jpg")
        val items = JSONArray()
        urls.forEachIndexed { i, url -> items.put(JSONObject().put("id", "fixture-$i").put("title", "示例标题").put("cover", url)) }
        withInstance(JSONObject().put("items", items)) { inst ->
            assertEquals(urls, PluginVideo(inst).list("", 1).items.map { it.cover })
        }
    }

    @Test fun videoCoversRejectDeclaredPrivateHostsBeforePolicyAndFixtureShortcuts() {
        val items = JSONArray()
        blockedHosts.forEachIndexed { i, host -> items.put(JSONObject().put("id", "fixture-$i").put("title", "示例标题")
            .put("cover", "http://user:pass@$host:6688/cover.jpg")) }
        withInstance(JSONObject().put("items", items), blockedHosts) { inst ->
            inst.host.fixture = { _, _ -> error("No HTTP request expected") }
            val result = PluginVideo(inst).list("", 1).items
            assertEquals(blockedHosts.size, result.size)
            assertTrue(result.all { it.cover.isEmpty() })
        }
    }

    @Test fun videoCoversStillRequireMediaPermissionAndHonorExplicitGrant() {
        val host = "undeclared.public-media-fixture.test"
        val url = "http://user:pass@$host:6688/cover.jpg"
        val response = JSONObject().put("items", JSONArray().put(JSONObject().put("id", "fixture").put("title", "示例标题").put("cover", url)))
        withInstance(response) { inst ->
            val provider = PluginVideo(inst)
            assertEquals("", provider.list("", 1).items.single().cover)
            val asked = mutableListOf<String>()
            inst.host.onDomainPermissionRequired = { requested -> asked += requested; inst.host.addExtraDomain(requested) }
            assertEquals(url, provider.list("", 1).items.single().cover)
            assertEquals(listOf(host), asked)
        }
    }

    @Test fun playbackKeepsSessionAuthorizationForPublicHttpAndIpStreams() {
        // play() already authorizes its returned CDN URLs; do not add a new manifest allow-list here.
        val urls = listOf("http://user:pass@8.8.8.8:6688/play.mp4", "https://1.1.1.1:9443/play.mp4",
            "http://$publicHost:8080/play.mp4", "http://[2606:4700:4700::1111]:8080/play.mp4")
        val streams = JSONArray()
        urls.forEach { url -> streams.put(stream(url).put("headers", JSONObject().put("Referer", "http://8.8.8.8/").put("Authorization", "drop"))) }
        withInstance(JSONObject().put("streams", streams), emptyList()) { inst ->
            inst.host.learnedUA = "fixture-agent"
            val result = PluginVideo(inst).resolve(episode())
            assertEquals(urls, result.streams.map { it.url })
            assertEquals("fixture-agent", result.streams.first().headers["User-Agent"])
            assertEquals("http://8.8.8.8/", result.streams.first().headers["Referer"])
            assertFalse(result.streams.first().headers.containsKey("Authorization"))
        }
    }

    @Test fun playbackDropsPrivateDnsIpInvalidSchemesAndMalformedUrls() {
        val streams = JSONArray()
        (blockedHosts + "mixed.public-media-fixture.test").forEach { streams.put(stream("http://user:pass@$it:6688/play.mp4")) }
        listOf("ftp://8.8.8.8/play.mp4", "file:///play.mp4", "http:///play.mp4", "http://bad host/play.mp4").forEach { streams.put(stream(it)) }
        withInstance(JSONObject().put("streams", streams), blockedHosts) { inst ->
            expectRejected { PluginVideo(inst).resolve(episode()) }
        }
    }

    @Test fun detailBlocksAcceptPublicHttpIpPortsUserInfoAndKeepPosterMetadata() {
        val url = "http://user:pass@8.8.8.8:6688/play.m3u8"
        val poster = "http://user:pass@1.1.1.1:8080/poster.jpg"
        val raw = JSONArray().put(image(poster)).put(video(url)
            .put("poster", poster).put("posterHeaders", JSONObject().put("Referer", "http://8.8.8.8/"))
            .put("posterTransform", JSONObject().put("type", "xor").put("key", "fixture")))
        for (skipDns in listOf(false, true)) {
            val blocks = PluginVideo.parseBlocks(raw, DomainPolicy(listOf("8.8.8.8", "1.1.1.1")), pid,
                learnedUA = "fixture-agent", skipDns = skipDns)
            assertEquals(2, blocks.size)
            assertEquals(poster, (blocks[0] as HGDetailBlock.Image).url)
            val clip = blocks[1] as HGDetailBlock.Video
            assertEquals(url, clip.url)
            assertEquals("hls", clip.format)
            assertEquals("fixture-agent", clip.headers["User-Agent"])
            val ref = PluginMedia.parse(clip.poster!!)!!
            assertEquals(poster, ref.url)
            assertEquals("http://8.8.8.8/", ref.headers["Referer"])
            assertEquals("xor", ref.transform!!.getString("type"))
        }
        val https = "https://user:pass@1.1.1.1:9443/play.mp4"
        assertEquals(https, (PluginVideo.parseBlocks(JSONArray().put(video(https)), DomainPolicy(listOf("1.1.1.1")), pid).single() as HGDetailBlock.Video).url)
    }

    @Test fun detailBlocksNeverSkipPrivateDnsEvenWithPolicyOrCallbackApproval() {
        val hosts = blockedHosts + "mixed.public-media-fixture.test"
        val raw = JSONArray()
        hosts.forEach { host ->
            raw.put(image("http://user:pass@$host:6688/image.jpg"))
            raw.put(video("http://user:pass@$host:6688/play.mp4"))
        }
        for (skipDns in listOf(false, true)) {
            var prompted = false
            val blocks = PluginVideo.parseBlocks(raw, DomainPolicy(hosts), pid, skipDns = skipDns,
                onCheckHost = { prompted = true; true })
            assertTrue(blocks.isEmpty())
            assertFalse("Private hosts must not reach authorization callback", prompted)
        }
    }

    @Test fun detailBlocksKeepDotTestFixtureDeterministicWithoutRelaxingDnsChecks() {
        val url = "http://user:pass@$publicHost:6688/play.mp4"
        val raw = JSONArray().put(video(url))
        val policy = DomainPolicy(listOf(publicHost))
        assertEquals(url, (PluginVideo.parseBlocks(raw, policy, pid, skipDns = true).single() as HGDetailBlock.Video).url)
        assertTrue(PluginVideo.parseBlocks(raw, DomainPolicy(emptyList()), pid, skipDns = true).isEmpty())
        val asked = mutableListOf<String>()
        assertEquals(1, PluginVideo.parseBlocks(raw, DomainPolicy(emptyList()), pid, skipDns = true,
            onCheckHost = { asked += it; it == publicHost }).size)
        assertEquals(listOf(publicHost), asked)
        val privatePoster = "http://$privateHost:8080/poster.jpg"
        val clip = PluginVideo.parseBlocks(JSONArray().put(video(url).put("poster", privatePoster)),
            DomainPolicy(listOf(publicHost, privateHost)), pid, skipDns = true).single() as HGDetailBlock.Video
        assertNull(clip.poster)
        assertTrue(PluginVideo.parseBlocks(JSONArray().put(video("ftp://8.8.8.8/play.mp4")),
            DomainPolicy(listOf("8.8.8.8")), pid, skipDns = true).isEmpty())
    }

    @Test fun novelAudioAcceptsAuthorizedPublicHttpIpPortsAndUserInfo() {
        val urls = listOf("http://user:pass@8.8.8.8:6688/audio.mp3", "https://1.1.1.1:9443/audio.mp3", "http://$publicHost:8080/audio.mp3")
        for (url in urls) {
            val response = JSONObject().put("url", url).put("format", "mp3").put("durationMs", 1000)
                .put("headers", JSONObject().put("Referer", "http://8.8.8.8/").put("Cookie", "drop"))
                .put("tones", JSONArray().put(JSONObject().put("id", "fixture").put("name", "Placeholder Tone")))
            withInstance(response, type = "novel") { inst ->
                val audio = PluginNovel(inst).audio("fixture-book", "fixture-chapter", "fixture")
                assertEquals(url, audio.url)
                assertEquals("mp3", audio.format)
                assertEquals(1000L, audio.durationMs)
                assertEquals("Placeholder Tone", audio.tones.single().name)
                assertEquals(mapOf("Referer" to "http://8.8.8.8/"), audio.headers)
            }
        }
    }

    @Test fun novelAudioRejectsDeclaredPrivateIpDnsAndInvalidUrls() {
        val urls = (blockedHosts + "mixed.public-media-fixture.test").map { "http://user:pass@$it:6688/audio.mp3" } +
            listOf("ftp://8.8.8.8/audio.mp3", "file:///audio.mp3", "http:///audio.mp3", "http://bad host/audio.mp3")
        for (url in urls) {
            withInstance(JSONObject().put("url", url), domains = blockedHosts + "mixed.public-media-fixture.test", type = "novel") { inst ->
                expectRejected { PluginNovel(inst).audio("fixture-book", "fixture-chapter") }
            }
        }
    }

    @Test fun novelAudioRequiresMediaAuthorizationAndHonorsExplicitGrant() {
        val host = "undeclared.public-media-fixture.test"
        val url = "http://user:pass@$host:6688/audio.mp3"
        withInstance(JSONObject().put("url", url), type = "novel") { inst ->
            val novel = PluginNovel(inst)
            expectRejected { novel.audio("fixture-book", "fixture-chapter") }
            val asked = mutableListOf<String>()
            inst.host.onDomainPermissionRequired = { requested -> asked += requested; inst.host.addExtraDomain(requested) }
            assertEquals(url, novel.audio("fixture-book", "fixture-chapter").url)
            assertEquals(listOf(host), asked)
        }
    }
}

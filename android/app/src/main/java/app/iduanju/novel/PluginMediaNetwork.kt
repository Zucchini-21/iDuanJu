package app.iduanju.novel

import app.iduanju.core.novel.LegadoMedia
import app.iduanju.core.util.NetGuard
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import javax.net.SocketFactory

/** QA relaxation is opt-in for idj1 audio only; the legacy caller retains checkedURL unchanged. */
internal fun guardedMediaRequest(
    req: Request,
    origin: String,
    plugin: Boolean = false,
    allowHost: ((String) -> Boolean)? = null,
): Request {
    if (!plugin) {
        LegadoMedia.checkedURL(req.url.toString())
    } else {
        val u = req.url
        require(u.scheme == "http" || u.scheme == "https") { "只允许 HTTP(S) 媒体" }
        val blocked = if (NetGuard.isIPLiteral(u.host)) NetGuard.isBlockedIP(u.host)
            else NetGuard.resolvesToBlocked(u.host)
        require(!blocked) { "媒体地址指向内网" }
        require(allowHost?.invoke(u.host) == true) { "插件媒体域名未授权" }
    }
    return if (LegadoMedia.sameOrigin(req.url.toString(), origin)) req else req.newBuilder()
        .removeHeader("Authorization").removeHeader("Cookie").removeHeader("Cookie2").build()
}

internal fun checkMediaEndpoint(endpoint: SocketAddress?, plugin: Boolean = false) {
    val target = endpoint as? InetSocketAddress
    if (target?.address == null || (!plugin && target.port !in listOf(80, 443)) ||
        NetGuard.isBlockedIP(target.address.hostAddress.orEmpty())) {
        throw IOException("媒体连接拒绝内网地址或不允许的端口")
    }
}

/** Check the actual resolved address before TCP connect, including IP literals that bypass Dns. */
internal class GuardedMediaSocketFactory(private val plugin: Boolean = false) : SocketFactory() {
    override fun createSocket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            checkMediaEndpoint(endpoint, plugin)
            super.connect(endpoint, timeout)
        }
        override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)
    }
    override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = createSocket().apply {
        bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port))
    }
    override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = createSocket().apply {
        bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port))
    }
}

/** Per-plugin client: validate every redirect BEFORE connect, and every HLS playlist/key/segment request. */
internal fun pluginAudioHttpClient(origin: String, allowHost: (String) -> Boolean): OkHttpClient =
    OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .socketFactory(GuardedMediaSocketFactory(plugin = true))
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).also { addresses ->
                if (addresses.any { NetGuard.isBlockedIP(it.hostAddress.orEmpty()) }) {
                    throw UnknownHostException("媒体请求拒绝内网地址")
                }
            }
        })
        .followRedirects(false).followSslRedirects(false)
        .addInterceptor { chain ->
            var request = chain.request()
            var hops = 0
            while (true) {
                request = guardedMediaRequest(request, origin, plugin = true, allowHost = allowHost)
                val response = chain.proceed(request)
                if (response.code !in listOf(301, 302, 303, 307, 308)) return@addInterceptor response
                val next = response.header("Location")?.let { request.url.resolve(it) }
                if (next == null) return@addInterceptor response
                response.close()
                if (++hops > 10) throw IOException("媒体跳转过多")
                request = request.newBuilder().url(next).build()
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }.build()

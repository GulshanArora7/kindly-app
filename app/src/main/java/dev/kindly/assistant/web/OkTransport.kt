package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Looks a site up with the phone's own resolver. */
object SystemResolver : Resolver {
    override fun resolve(host: String): List<ByteArray> = InetAddress.getAllByName(host).map { it.address }
}

/**
 * The real transport. A fresh client is made for every request, so nothing (a cookie, a cached
 * answer, a reused connection) carries from one request to the next. Its name lookup returns only
 * the addresses [SafeFetch] already checked, so the connection goes to exactly those and a second
 * answer from the name service can never change where it goes.
 */
object OkTransport : Transport {
    /** A common, generic browser identity with nothing about this phone or about Kindly in it. */
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,application/json;q=0.8,*/*;q=0.1"

    override fun get(url: WebAddress.Url, addresses: List<ByteArray>, headers: Map<String, String>, timeoutMillis: Long, accepts: (String?) -> Boolean): Reply {
        // The checked addresses carry the site's name, so the certificate is checked against the right name.
        val checked = addresses.map { InetAddress.getByAddress(url.host, it) }
        val client = OkHttpClient.Builder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname.equals(url.host, ignoreCase = true)) checked else throw UnknownHostException(hostname)
            })
            // A proxy would do its own name lookup, which the check could not see.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .retryOnConnectionFailure(false)
            .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .connectTimeout(minOf(timeoutMillis, 6_000L), TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(url.request) // the part after # is not sent
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept", ACCEPT)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val type = response.header("Content-Type")
                val location = response.header("Location")
                if (response.code !in 200..299 || !accepts(type)) return Reply(response.code, location, type, ByteArray(0))
                val source = response.body?.byteStream() ?: return Reply(response.code, location, type, ByteArray(0))
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (out.size() < SafeFetch.MAX_BODY) {
                    val n = source.read(chunk, 0, minOf(chunk.size, SafeFetch.MAX_BODY - out.size()))
                    if (n < 0) break
                    out.write(chunk, 0, n)
                }
                val more = out.size() >= SafeFetch.MAX_BODY && source.read() != -1
                return Reply(response.code, location, type, out.toByteArray(), truncated = more)
            }
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }
}

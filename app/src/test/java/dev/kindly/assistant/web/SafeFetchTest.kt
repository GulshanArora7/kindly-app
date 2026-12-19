package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The fetch rules, with a fake resolver and a fake transport: nothing here touches the real network. */
class SafeFetchTest {
    private fun ip(text: String) = text.split('.').map { it.toInt().toByte() }.toByteArray()
    private val publicIp = ip("93.184.216.34")

    /** Answers from a table, and counts how often each name was looked up. */
    private class Names(private val table: Map<String, List<ByteArray>>) : Resolver {
        val lookups = mutableListOf<String>()
        override fun resolve(host: String): List<ByteArray> {
            lookups += host
            return table[host] ?: throw java.net.UnknownHostException(host)
        }
    }

    private class Call(val url: WebAddress.Url, val addresses: List<ByteArray>, val headers: Map<String, String>)

    /** Gives scripted replies in order and records every request it was asked to make. */
    private class Wire(vararg replies: Reply) : Transport {
        private val queue = replies.toMutableList()
        val calls = mutableListOf<Call>()
        override fun get(url: WebAddress.Url, addresses: List<ByteArray>, headers: Map<String, String>, timeoutMillis: Long, accepts: (String?) -> Boolean): Reply {
            calls += Call(url, addresses, headers)
            return queue.removeAt(0)
        }
    }

    private fun page(text: String = "<html><body>hi</body></html>", type: String? = "text/html; charset=utf-8") = Reply(200, null, type, text.toByteArray())
    private fun redirect(to: String, status: Int = 302) = Reply(status, to, null, ByteArray(0))
    private fun failed(result: Fetched) = (result as Fetched.Failed).reason

    @Test
    fun `a good page is fetched, and only from the address that was checked`() {
        val names = Names(mapOf("example.com" to listOf(publicIp)))
        val wire = Wire(page())
        val result = SafeFetch(names, wire).get("https://example.com/a?b=1#frag")
        assertTrue(result is Fetched.Page)
        assertEquals(1, names.lookups.size) // resolved once
        assertEquals("https://example.com/a?b=1", wire.calls.single().url.request) // no fragment sent
        assertTrue(wire.calls.single().addresses.single().contentEquals(publicIp)) // connects to what was checked, not to a fresh lookup
        assertEquals("text/html", (result as Fetched.Page).contentType)
    }

    @Test
    fun `an address that resolves to a private place is refused and nothing is sent`() {
        for (bad in listOf("127.0.0.1", "10.1.2.3", "192.168.0.10", "169.254.169.254", "100.64.0.9", "0.0.0.0", "224.0.0.1")) {
            val wire = Wire(page())
            val result = SafeFetch(Names(mapOf("example.com" to listOf(ip(bad)))), wire).get("https://example.com/")
            assertTrue("$bad: ${(result as? Fetched.Failed)?.reason}", result is Fetched.Failed)
            assertTrue(wire.calls.isEmpty())
        }
    }

    @Test
    fun `one private answer among public ones is enough to refuse`() {
        val wire = Wire(page())
        val names = Names(mapOf("example.com" to listOf(publicIp, ip("10.0.0.5"))))
        assertTrue(SafeFetch(names, wire).get("https://example.com/") is Fetched.Failed)
        assertTrue(wire.calls.isEmpty())
    }

    @Test
    fun `an ipv6 answer that wraps a private address is refused`() {
        val mapped = ByteArray(16).also { it[10] = 0xFF.toByte(); it[11] = 0xFF.toByte(); it[12] = 127; it[15] = 1 }
        val wire = Wire(page())
        assertTrue(SafeFetch(Names(mapOf("example.com" to listOf(mapped))), wire).get("https://example.com/") is Fetched.Failed)
        assertTrue(wire.calls.isEmpty())
    }

    @Test
    fun `a name that does not resolve, or resolves to nothing, fails plainly`() {
        assertTrue(failed(SafeFetch(Names(emptyMap()), Wire()).get("https://nowhere.example/")).contains("could not find"))
        assertTrue(failed(SafeFetch(Names(mapOf("a.example" to emptyList())), Wire()).get("https://a.example/")).contains("could not find"))
    }

    @Test
    fun `addresses that are never looked up at all`() {
        val names = Names(mapOf("example.com" to listOf(publicIp)))
        val wire = Wire()
        val fetch = SafeFetch(names, wire)
        listOf(
            "http://example.com/", "https://127.0.0.1/", "https://[::1]/", "https://localhost/", "https://router/", "https://user@example.com/",
            "https://example.com:8443/", "https://2130706433/", "file:///etc/passwd", "ftp://example.com/",
        ).forEach { assertTrue(it, fetch.get(it) is Fetched.Failed) }
        assertTrue(names.lookups.isEmpty())
        assertTrue(wire.calls.isEmpty())
    }

    @Test
    fun `a redirect is followed by hand and every hop is checked again`() {
        val names = Names(mapOf("a.example" to listOf(publicIp), "b.example" to listOf(ip("151.101.1.1"))))
        val wire = Wire(redirect("https://b.example/next"), redirect("/final?x=1"), page("<html><body>done</body></html>"))
        val result = SafeFetch(names, wire).get("https://a.example/start") as Fetched.Page
        assertEquals("https://b.example/final?x=1", result.url.full)
        assertEquals(listOf("a.example", "b.example", "b.example"), names.lookups)
        assertEquals(3, wire.calls.size)
    }

    @Test
    fun `a redirect to a private name, to http, or to a number is refused`() {
        val names = Names(mapOf("a.example" to listOf(publicIp), "inside.example" to listOf(ip("192.168.1.1"))))
        for (target in listOf("https://inside.example/", "http://a.example/", "https://127.0.0.1/", "https://[::1]/", "javascript:alert(1)", "file:///etc/hosts", "//localhost/x")) {
            val wire = Wire(redirect(target))
            val result = SafeFetch(names, wire).get("https://a.example/")
            assertTrue("$target gave ${result.javaClass.simpleName}", result is Fetched.Failed)
            assertEquals("$target must not have been requested", 1, wire.calls.size)
        }
    }

    @Test
    fun `a name that gives a different answer on the second lookup cannot change where the connection goes`() {
        // A name that is public on the first lookup and private on the second (DNS rebinding). The fetch looks up once
        // per request and hands exactly that answer to the transport, which is told never to look up again.
        var lookups = 0
        val rebinding = Resolver { listOf(if (lookups++ == 0) publicIp else ip("127.0.0.1")) }
        val wire = Wire(page())
        assertTrue(SafeFetch(rebinding, wire).get("https://example.com/") is Fetched.Page)
        assertEquals(1, lookups)
        assertTrue(wire.calls.single().addresses.single().contentEquals(publicIp))
    }

    @Test
    fun `at most five redirects are followed`() {
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        val five = Wire(*Array(5) { redirect("https://a.example/$it") }, page())
        assertTrue(SafeFetch(names, five).get("https://a.example/") is Fetched.Page)
        val six = Wire(*Array(6) { redirect("https://a.example/$it") }, page())
        assertTrue(failed(SafeFetch(names, six).get("https://a.example/")).contains("too many redirects"))
        assertEquals(6, six.calls.size)
    }

    @Test
    fun `a redirect with nowhere to go, or one that is not followed, fails`() {
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        assertTrue(SafeFetch(names, Wire(Reply(302, null, null, ByteArray(0)))).get("https://a.example/") is Fetched.Failed)
        val wire = Wire(redirect("https://a.example/other"))
        val result = SafeFetch(names, wire).get("https://a.example/", follow = false) as Fetched.Failed
        assertEquals(302, result.status)
        assertEquals(1, wire.calls.size)
    }

    @Test
    fun `headers go to the first request only, never on to a redirect target`() {
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        val wire = Wire(redirect("https://a.example/two"), page())
        SafeFetch(names, wire).get("https://a.example/", headers = mapOf("X-Subscription-Token" to "secret"))
        assertEquals(mapOf("X-Subscription-Token" to "secret"), wire.calls[0].headers)
        assertTrue(wire.calls[1].headers.isEmpty())
    }

    @Test
    fun `only text is read`() {
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        for (type in listOf("image/png", "application/pdf", "application/octet-stream", "video/mp4", null, "")) {
            assertTrue("$type", SafeFetch(names, Wire(page(type = type))).get("https://a.example/") is Fetched.Failed)
        }
        for (type in listOf("text/html", "text/plain; charset=utf-8", "application/json", "application/xml", "text/xml", "application/ld+json", "application/rss+xml", "application/xhtml+xml", "TEXT/HTML")) {
            assertTrue(type, SafeFetch(names, Wire(page(type = type))).get("https://a.example/") is Fetched.Page)
        }
    }

    @Test
    fun `an error answer, a failed connection and a timeout are plain failures`() {
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        assertEquals(404, (SafeFetch(names, Wire(Reply(404, null, "text/html", ByteArray(0)))).get("https://a.example/") as Fetched.Failed).status)
        val broken = Transport { _, _, _, _, _ -> throw IOException("connection reset") }
        assertTrue(failed(SafeFetch(names, broken).get("https://a.example/")).contains("could not reach"))
        val slow = Transport { _, _, _, _, _ -> throw java.net.SocketTimeoutException("timeout") }
        assertTrue(failed(SafeFetch(names, slow).get("https://a.example/")).contains("too long"))
    }

    @Test
    fun `the time limit covers the whole chain, not each step`() {
        var clock = 0L
        val names = Names(mapOf("a.example" to listOf(publicIp)))
        val slowHops = Transport { _, _, _, left, _ ->
            clock += 6_000
            assertTrue(left in 1..SafeFetch.TOTAL_MILLIS)
            Reply(302, "https://a.example/again", null, ByteArray(0))
        }
        val result = SafeFetch(names, slowHops, now = { clock }).get("https://a.example/")
        assertTrue(failed(result), failed(result).contains("too long"))
    }
}

package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edges of the fetch rules that the main tests leave out: loops, odd redirect targets, cut bodies. */
class SafeFetchEdgeTest {
    private val publicIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)

    private class Wire(private val reply: (Int) -> Reply) : Transport {
        val urls = mutableListOf<String>()
        override fun get(url: WebAddress.Url, addresses: List<ByteArray>, headers: Map<String, String>, timeoutMillis: Long, accepts: (String?) -> Boolean): Reply {
            urls += url.full
            return reply(urls.size)
        }
    }

    private fun fetch(wire: Wire) = SafeFetch({ listOf(publicIp) }, wire)

    @Test
    fun `two pages that redirect to each other stop after five redirects`() {
        val wire = Wire { n -> Reply(302, if (n % 2 == 1) "https://a.example/b" else "https://a.example/a", null, ByteArray(0)) }
        val result = fetch(wire).get("https://a.example/a")
        assertTrue((result as Fetched.Failed).reason.contains("too many redirects"))
        assertEquals(SafeFetch.MAX_REDIRECTS + 1, wire.urls.size)
    }

    @Test
    fun `a page redirecting to itself is a loop that stops too`() {
        val wire = Wire { Reply(301, "/", null, ByteArray(0)) }
        assertTrue(fetch(wire).get("https://a.example/") is Fetched.Failed)
        assertTrue(wire.urls.size <= SafeFetch.MAX_REDIRECTS + 1)
    }

    @Test
    fun `a redirect to a number in any spelling, or with a user name, is refused before it is requested`() {
        for (target in listOf("https://0x7f000001/", "https://017700000001/", "https://127.1/", "https://[::ffff:127.0.0.1]/", "https://user:pw@a.example/", "https://a.example:444/")) {
            val wire = Wire { Reply(302, target, null, ByteArray(0)) }
            assertTrue("$target", fetch(wire).get("https://a.example/") is Fetched.Failed)
            assertEquals("$target was requested", 1, wire.urls.size)
        }
    }

    @Test
    fun `a body that was cut at the limit is reported as cut`() {
        val wire = Wire { Reply(200, null, "text/plain", ByteArray(SafeFetch.MAX_BODY), truncated = true) }
        val page = fetch(wire).get("https://a.example/") as Fetched.Page
        assertTrue(page.truncated)
        assertEquals(SafeFetch.MAX_BODY, page.body.size)
    }

    @Test
    fun `a whole body is not reported as cut`() {
        val page = fetch(Wire { Reply(200, null, "text/plain", "hello".toByteArray()) }).get("https://a.example/") as Fetched.Page
        assertFalse(page.truncated)
    }

    @Test
    fun `answers that are neither a page nor a redirect are errors, whatever their body`() {
        for (status in listOf(100, 300, 304, 400, 403, 429, 500, 503)) {
            val result = fetch(Wire { Reply(status, "https://a.example/x", "text/html", "hi".toByteArray()) }).get("https://a.example/")
            assertTrue("$status", result is Fetched.Failed)
        }
    }

    @Test
    fun `the whole page text of another script comes back unharmed`() {
        val text = "<html><body>नमस्ते — שלום — مرحبا</body></html>"
        val page = fetch(Wire { Reply(200, null, "text/html; charset=utf-8", text.toByteArray()) }).get("https://a.example/") as Fetched.Page
        assertEquals(text, String(page.body, Charsets.UTF_8))
    }
}

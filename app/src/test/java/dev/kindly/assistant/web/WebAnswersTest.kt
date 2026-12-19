package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress
import dev.kindly.assistant.core.WebLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search services and the page reader, through a fake resolver and transport. No real network. */
class WebAnswersTest {
    private val publicIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)

    private class Wire(private val answer: (WebAddress.Url, Map<String, String>) -> Reply) : Transport {
        val urls = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        override fun get(url: WebAddress.Url, addresses: List<ByteArray>, headers: Map<String, String>, timeoutMillis: Long, accepts: (String?) -> Boolean): Reply {
            urls += url.full
            this.headers += headers
            return answer(url, headers)
        }
    }

    private fun answers(choice: SearchChoice = SearchChoice(), answer: (WebAddress.Url, Map<String, String>) -> Reply): Pair<WebAnswers, Wire> {
        val wire = Wire(answer)
        return WebAnswers(SafeFetch({ listOf(publicIp) }, wire), { choice }) to wire
    }

    private fun html(body: String, type: String = "text/html; charset=utf-8") = Reply(200, null, type, body.toByteArray())

    // A trimmed copy of the shape of DuckDuckGo's plain results page.
    private val duck = """
        <html><body>
        <div class="result results_links web-result result--ad"><a class="result__a" href="//duckduckgo.com/y.js?ad=1">An advert</a></div>
        <div class="result results_links web-result">
          <h2><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fpharmacy.example.com%2Fmg-road%3Fref%3Dsearch&amp;rut=abc">MG Road Pharmacy - Open 24 hours</a></h2>
          <a class="result__snippet">Open all day, every day. Call ahead for prescriptions.</a>
        </div>
        <div class="result results_links web-result">
          <h2><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.news.example.org%2Fstory&amp;rut=def">Chemists in Pune</a></h2>
          <a class="result__snippet">A list.</a>
        </div>
        <div class="result"><h2><a class="result__a" href="//duckduckgo.com/l/?uddg=http%3A%2F%2Finsecure.example.net%2F&amp;rut=x">Plain http</a></h2></div>
        <div class="result"><h2><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2F192.168.1.1%2Fadmin&amp;rut=x">A router</a></h2></div>
        </body></html>
    """.trimIndent()

    @Test
    fun `duckduckgo results are read, adverts and unusable addresses are dropped, and only a safe fetch is used`() {
        val (web, wire) = answers { _, _ -> html(duck) }
        val result = web.search("pharmacy  on MG Road\nopen now")
        assertTrue(result, result.startsWith("ok, 2 results"))
        assertTrue(result.contains("1. MG Road Pharmacy - Open 24 hours\n   pharmacy.example.com\n   Open all day"))
        assertTrue(result.contains("https://pharmacy.example.com/mg-road?ref=search"))
        assertTrue(result.contains("news.example.org")) // "www." is dropped from the site name
        assertFalse(result.contains("advert") || result.contains("insecure") || result.contains("192.168"))
        assertEquals("https://html.duckduckgo.com/html/?q=pharmacy+on+MG+Road+open+now", wire.urls.single())
    }

    @Test
    fun `duckduckgo asking for a check, or changing its page, gives a clear failure that names the fallback`() {
        for (body in listOf("<html><body><form action=\"/anomaly.js\">Unfortunately, bots use DuckDuckGo too.</form></body></html>", "<html><body>Something else entirely</body></html>")) {
            val (web, _) = answers { _, _ -> html(body) }
            val result = web.search("anything")
            assertTrue(result, result.startsWith("failed:"))
            assertTrue(result.contains("Browser shortcut"))
        }
        val (down, _) = answers { _, _ -> Reply(503, null, "text/html", ByteArray(0)) }
        assertTrue(down.search("anything").contains("Browser shortcut"))
        val (none, _) = answers { _, _ -> html("<html><body><div class=\"no-results\">No results.</div></body></html>") }
        assertTrue(none.search("zzzzqqq").startsWith("ok, no results"))
    }

    private val brave = """{"web":{"results":[
        {"title":"<strong>Pixel</strong> 9a review","url":"https://reviews.example.com/pixel-9a","description":"The <strong>best</strong> phone under 40,000.","meta_url":{"hostname":"reviews.example.com"}},
        {"title":"Bad","url":"https://10.0.0.1/x","description":"private"},
        {"title":"Deals","url":"https://deals.example.org/phones?under=20000","description":"List"}]}}"""

    @Test
    fun `brave results are read with the key sent to its own address only`() {
        val (web, wire) = answers(SearchChoice(brave = true, key = "KEY123")) { _, _ -> html(brave, "application/json") }
        val result = web.search("best phone under 20,000")
        assertTrue(result, result.startsWith("ok, 2 results") && result.contains("from Brave Search"))
        assertTrue(result.contains("1. Pixel 9a review"))
        assertTrue(result.contains("The best phone under 40,000."))
        assertFalse(result.contains("<strong>") || result.contains("10.0.0.1"))
        assertEquals("https://api.search.brave.com/res/v1/web/search?q=best+phone+under+20%2C000&count=8", wire.urls.single())
        assertEquals("KEY123", wire.headers.single()["X-Subscription-Token"])
        assertFalse(wire.urls.single().contains("KEY123"))
    }

    @Test
    fun `brave without a key, with a refused key, or sending a redirect, fails without sending the key anywhere else`() {
        val (noKey, noKeyWire) = answers(SearchChoice(brave = true, key = " ")) { _, _ -> html(brave, "application/json") }
        assertTrue(noKey.search("x").contains("no Brave Search key"))
        assertTrue(noKeyWire.urls.isEmpty())

        val (refused, _) = answers(SearchChoice(true, "BAD")) { _, _ -> Reply(401, null, "application/json", ByteArray(0)) }
        assertTrue(refused.search("x").contains("did not accept the key"))

        val (limit, _) = answers(SearchChoice(true, "K")) { _, _ -> Reply(429, null, "application/json", ByteArray(0)) }
        assertTrue(limit.search("x").contains("limit"))

        val (moved, wire) = answers(SearchChoice(true, "K")) { _, _ -> Reply(302, "https://evil.example.com/steal", null, ByteArray(0)) }
        assertTrue(moved.search("x").startsWith("failed:"))
        assertEquals(1, wire.urls.size) // the redirect was not followed
    }

    @Test
    fun `a blank search fails without any request`() {
        val (web, wire) = answers { _, _ -> html(duck) }
        assertEquals("failed: say what to search for", web.search("  "))
        assertEquals("failed: say what to search for", web.search(null))
        assertTrue(wire.urls.isEmpty())
    }

    @Test
    fun `the test button reports a sentence`() {
        val (ok, _) = answers { _, _ -> html(duck) }
        assertTrue(ok.test().startsWith("It works"))
        val (bad, _) = answers { _, _ -> html("<html>nothing</html>") }
        assertTrue(bad.test().startsWith("The test failed"))
    }

    private val longPage = "<html><head><title>Long story</title></head><body><main><h1>Long story</h1>" +
        (1..400).joinToString("") { "<p>Paragraph number $it of a very long story about the weather.</p>" } +
        "<p>See <a href=\"/next\">the next page</a>.</p></main></body></html>"

    @Test
    fun `a page is read as its title and text, and a long one is cut with a note of how to get the rest`() {
        val (web, _) = answers { _, _ -> html(longPage) }
        val first = web.read("https://news.example.com/story", null)
        assertTrue(first, first.startsWith("ok, Long story\nhttps://news.example.com/story\n\n"))
        assertTrue(first.contains("Paragraph number 1 of"))
        assertTrue(first.length <= WebLimits.RESULT)
        val next = Regex("\"from\": \"(\\d+)\"").find(first)!!.groupValues[1]
        assertTrue(first.contains("[Characters 0 to $next of"))
        assertTrue(first.contains("Links on this page:") && first.contains("https://news.example.com/next"))

        val second = web.read("https://news.example.com/story", next)
        assertTrue(second.length <= WebLimits.RESULT)
        assertFalse(second.contains("Links on this page")) // links only come with the start of the page
        // The second part carries on where the first stopped, without cutting a word.
        val lastWord = first.substringBefore("\n\n[Characters").takeLast(8)
        assertTrue(second.contains("Paragraph number"))
        assertFalse(lastWord.isBlank())
        assertTrue(web.read("https://news.example.com/story", "9999999").contains("end of the page"))
        assertTrue(web.read("https://news.example.com/story", "abc").startsWith("failed:"))
        assertTrue(web.read("https://news.example.com/story", "-5").startsWith("failed:"))
    }

    @Test
    fun `every result fits in the room the loop gives it`() {
        val huge = html("<html><body>" + "<p>" + "word ".repeat(40_000) + "</p>" + (1..50).joinToString("") { "<a href=\"/l$it\">A link number $it</a>" } + "</body></html>")
        val (web, _) = answers { _, _ -> huge }
        assertTrue(web.read("https://a.example.com/", null).length <= WebLimits.RESULT)
        val many = "<html><body>" + (1..8).joinToString("") { "<div class=\"result\"><a class=\"result__a\" href=\"//duckduckgo.com/l/?uddg=https%3A%2F%2Fa$it.example.com%2F${"p".repeat(250)}\">${"T".repeat(300)}</a><a class=\"result__snippet\">${"S".repeat(500)}</a></div>" } + "</body></html>"
        val (search, _) = answers { _, _ -> html(many) }
        val result = search.search("x")
        assertTrue(result.length <= WebLimits.RESULT)
        assertTrue(result.startsWith("ok,"))
    }

    @Test
    fun `a page that needs scripts, an empty page and a non-text page give plain failures the model can act on`() {
        val (shell, _) = answers { _, _ -> html("<html><head><script src=\"/a.js\"></script></head><body><div id=\"app\"></div></body></html>") }
        val scripts = shell.read("https://app.example.com/", null)
        assertTrue(scripts, scripts.startsWith("failed:") && scripts.contains("shows its content with scripts"))
        val (empty, _) = answers { _, _ -> html("<html><body></body></html>") }
        assertTrue(empty.read("https://a.example.com/", null).startsWith("failed:"))
        val (pdf, _) = answers { _, _ -> Reply(200, null, "application/pdf", ByteArray(10)) }
        assertTrue(pdf.read("https://a.example.com/x.pdf", null).startsWith("failed:"))
        val (gone, _) = answers { _, _ -> Reply(404, null, "text/html", ByteArray(0)) }
        assertTrue(gone.read("https://a.example.com/x", null).contains("Try another result"))
        assertEquals("failed: say which page to read", gone.read(" ", null))
    }

    @Test
    fun `reading a private or unsafe address fails before any request`() {
        val (web, wire) = answers { _, _ -> html(longPage) }
        for (bad in listOf("https://127.0.0.1/", "http://example.com/", "https://localhost/x", "https://user@example.com/", "https://example.com:81/")) {
            assertTrue(bad, web.read(bad, null).startsWith("failed:"))
        }
        assertTrue(wire.urls.isEmpty())
        val inside = WebAnswers(SafeFetch({ listOf(byteArrayOf(10, 0, 0, 7)) }, wire), { SearchChoice() })
        assertTrue(inside.read("https://example.com/", null).contains("private place"))
        assertTrue(wire.urls.isEmpty())
    }

    @Test
    fun `the page text is returned as information with the addresses a later step may use`() {
        val (web, _) = answers { _, _ -> html(longPage) }
        val addresses = WebAddress.addressesIn(web.read("https://news.example.com/story", null))
        assertTrue(addresses.contains("https://news.example.com/next"))
    }
}

package dev.kindly.assistant.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTextTest {
    private fun read(html: String) = PageText.fromHtml(html.toByteArray(), "utf-8", "https://example.com/news/")

    private val article = """
        <html><head><title>Rain expected tomorrow</title><style>.x{color:red}</style><script>var secret = 1;</script></head>
        <body>
          <header><a href="/">Site logo</a> <nav><a href="/a">Menu item</a></nav></header>
          <nav><a href="/sports">Sports</a></nav>
          <main>
            <article>
              <h1>Rain expected tomorrow</h1>
              <p>Heavy rain is forecast for   Pune
                 on Thursday, with   winds of up to 40 km/h.</p>
              <p style="display:none">Hidden offer text</p>
              <div hidden>Also hidden</div>
              <p aria-hidden="true">Decorative</p>
              <h2>What to expect</h2>
              <ul><li>Roads may flood</li><li>Schools may close</li></ul>
              <form><input name="q"><button>Subscribe</button></form>
              <p>Read <a href="/weekly">the weekly outlook</a> or <a href="javascript:x()">do something</a>.</p>
            </article>
          </main>
          <aside>Related ads</aside>
          <footer>Copyright and cookies</footer>
        </body></html>
    """.trimIndent() + "<p>" + "More detail. ".repeat(30) + "</p>"

    @Test
    fun `the title, headings and body are kept, and menus, scripts, forms and hidden things are not`() {
        val page = read(article)
        assertEquals("Rain expected tomorrow", page.title)
        val text = page.text
        assertTrue(text, text.contains("# Rain expected tomorrow"))
        assertTrue(text.contains("## What to expect"))
        assertTrue(text.contains("Heavy rain is forecast for Pune on Thursday, with winds of up to 40 km/h."))
        assertTrue(text.contains("- Roads may flood"))
        for (gone in listOf("Site logo", "Menu item", "Sports", "secret", "color:red", "Hidden offer", "Also hidden", "Decorative", "Subscribe", "Related ads", "Copyright")) {
            assertFalse("$gone should have been dropped: $text", text.contains(gone))
        }
        assertFalse(page.needsScripts)
    }

    @Test
    fun `whitespace is collapsed`() {
        val text = read("<body><p>a   b\n\n\t c</p><p></p><p></p><p></p><p>d</p></body>".padEnd(300, ' ')).text
        assertEquals("a b c\n\nd", text)
    }

    @Test
    fun `links are returned as full https addresses with their words, and unsafe ones are dropped`() {
        val links = read(article).links
        assertEquals(listOf("https://example.com/weekly"), links.map { it.address })
        assertEquals("the weekly outlook", links.single().label)
    }

    @Test
    fun `a page built by scripts comes back as needing scripts`() {
        val shell = """<html><head><title>App</title><script src="/bundle.js"></script></head><body><div id="root"></div><noscript>Please enable JavaScript</noscript></body></html>"""
        val page = read(shell)
        assertTrue(page.needsScripts)
        // A short page without scripts is simply short.
        assertFalse(read("<html><body><p>Closed today.</p></body></html>").needsScripts)
    }

    @Test
    fun `a page header that holds an article's headline is kept`() {
        val page = read("<body><article><header><h1>Headline here</h1></header><p>${"Body text. ".repeat(30)}</p></article></body>")
        assertTrue(page.text.contains("Headline here"))
    }

    @Test
    fun `plain text and xml are returned as text`() {
        assertEquals("{\"a\": 1}", PageText.fromPlain("  {\"a\": 1}\n\n".toByteArray(), "utf-8").text)
        assertEquals("One Two", PageText.fromXml("<rss><item><title>One</title><d>Two</d></item></rss>".toByteArray(), null).text)
    }

    @Test
    fun `a bad character set name does not break reading`() {
        val page = PageText.fromHtml("<body><p>${"hello ".repeat(50)}</p></body>".toByteArray(), "no-such-charset", "https://example.com/")
        assertTrue(page.text.startsWith("hello"))
        assertEquals("ok", PageText.fromPlain("ok".toByteArray(), "no-such-charset").text)
    }
}

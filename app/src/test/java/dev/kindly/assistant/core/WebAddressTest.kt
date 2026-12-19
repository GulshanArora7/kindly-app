package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which internet addresses and web addresses the web tool will touch. Nothing here uses the network. */
class WebAddressTest {
    private fun v4(text: String) = text.split('.').map { it.toInt().toByte() }.toByteArray()

    /** "2001:db8::1" style text to 16 bytes, for the tests only. */
    private fun v6(text: String): ByteArray {
        val halves = text.split("::")
        fun groups(part: String) = if (part.isEmpty()) emptyList() else part.split(':')
        val head = groups(halves[0])
        val tail = if (halves.size > 1) groups(halves[1]) else emptyList()
        fun words(g: List<String>): List<Int> = g.flatMap { piece ->
            if (piece.contains('.')) v4(piece).map { it.toInt() and 0xFF }.chunked(2).map { (a, b) -> a * 256 + b }
            else listOf(piece.toInt(16))
        }
        val first = words(head)
        val last = words(tail)
        val all = first + List(8 - first.size - last.size) { 0 } + last
        return all.flatMap { listOf((it shr 8).toByte(), (it and 0xFF).toByte()) }.toByteArray()
    }

    private fun public(text: String) = assertTrue("$text should be public", WebAddress.isPublic(if (text.contains(':')) v6(text) else v4(text)))
    private fun notPublic(text: String) = assertFalse("$text should be refused", WebAddress.isPublic(if (text.contains(':')) v6(text) else v4(text)))

    @Test
    fun `ordinary internet addresses are public`() {
        listOf("8.8.8.8", "1.1.1.1", "93.184.216.34", "172.15.255.255", "172.32.0.1", "100.63.255.255", "100.128.0.1", "169.253.1.1", "192.169.0.1", "198.17.0.1", "198.20.0.1", "223.255.255.255").forEach(::public)
        listOf("2606:4700:4700::1111", "2a00:1450:4009:81f::200e", "2001:4860:4860::8888", "2001:200::1").forEach(::public)
    }

    @Test
    fun `this machine, the local network and special ranges are refused`() {
        listOf(
            "0.0.0.0", "0.1.2.3", "127.0.0.1", "127.255.255.254", "10.0.0.1", "10.255.255.255",
            "172.16.0.1", "172.31.255.255", "192.168.0.1", "192.168.1.254", "169.254.169.254", "169.254.0.1",
            "100.64.0.1", "100.100.100.100", "100.127.255.255", "192.0.0.1", "192.0.2.1", "198.18.0.1", "198.19.255.255",
            "198.51.100.1", "203.0.113.9", "224.0.0.1", "239.255.255.255", "240.0.0.1", "255.255.255.255",
        ).forEach(::notPublic)
    }

    @Test
    fun `an address of the wrong length is refused`() {
        assertFalse(WebAddress.isPublic(ByteArray(0)))
        assertFalse(WebAddress.isPublic(ByteArray(5)))
        assertFalse(WebAddress.isPublic(ByteArray(15)))
    }

    @Test
    fun `ipv6 loopback, unspecified, unique-local, link-local and multicast are refused`() {
        listOf("::", "::1", "fc00::1", "fd12:3456:789a::1", "fdff::1", "fe80::1", "febf::1", "fec0::1", "ff02::1", "ff00::").forEach(::notPublic)
    }

    @Test
    fun `an ipv4 address wrapped in ipv6 is judged by the ipv4 inside it`() {
        // IPv4-mapped.
        notPublic("::ffff:127.0.0.1")
        notPublic("::ffff:10.0.0.1")
        notPublic("::ffff:192.168.1.1")
        notPublic("::ffff:169.254.169.254")
        notPublic("::ffff:100.64.0.1")
        public("::ffff:8.8.8.8")
        // NAT64.
        notPublic("64:ff9b::7f00:1")
        notPublic("64:ff9b::a00:1")
        notPublic("64:ff9b::192.168.0.1")
        public("64:ff9b::808:808")
        // Local-use NAT64 is never public.
        notPublic("64:ff9b:1::808:808")
        // The old IPv4-compatible form, and 6to4.
        notPublic("::127.0.0.1")
        notPublic("::8.8.8.8")
        notPublic("2002:7f00:1::1")
        notPublic("2002:c0a8:101::1")
        public("2002:808:808::1")
        // Teredo, documentation, and anything outside the ranges handed out for the internet.
        notPublic("2001::1")
        notPublic("2001:db8::1")
        notPublic("100::1")
        notPublic("4000::1")
    }

    private fun ok(raw: String) = (WebAddress.check(raw) as? WebAddress.Parsed.Ok)?.url
    private fun refused(raw: String) = assertTrue("$raw should be refused", WebAddress.check(raw) is WebAddress.Parsed.Refused)

    @Test
    fun `an ordinary https address is accepted and taken apart`() {
        val url = ok("HTTPS://News.Example.COM/a/b?x=1&y=2#top")!!
        assertEquals("news.example.com", url.host)
        assertEquals("/a/b", url.path)
        assertEquals("x=1&y=2", url.query)
        assertEquals("top", url.fragment)
        assertEquals("https://news.example.com/a/b?x=1&y=2", url.request) // the fragment is never sent
        assertEquals("https://news.example.com/a/b?x=1&y=2#top", url.full)
        assertTrue(url.carriesExtra)
        assertEquals("/", ok("https://example.com")!!.path)
        assertFalse(ok("https://example.com/page")!!.carriesExtra)
        assertEquals("example.com", ok("https://example.com./")!!.host)
        assertEquals("co.uk", ok("https://bbc.co.uk/")!!.host.removePrefix("bbc."))
        assertEquals("xn--bcher-kva.example", ok("https://xn--bcher-kva.example/")!!.host)
    }

    @Test
    fun `only https is accepted`() {
        listOf(
            "http://example.com", "ftp://example.com", "file:///etc/passwd", "javascript:alert(1)", "data:text/html,hi",
            "intent://example.com", "//example.com", "example.com", "", "   ", "https:/example.com", "https:example.com",
        ).forEach(::refused)
    }

    @Test
    fun `numbers, bare names and names that mean this network are refused`() {
        listOf(
            "https://127.0.0.1/", "https://10.0.0.1/admin", "https://192.168.1.1", "https://8.8.8.8/", "https://[::1]/", "https://[2606:4700::1111]/",
            "https://2130706433/", "https://0x7f000001/", "https://0x7f.0.0.1/", "https://017700000001/", "https://127.1/", "https://1.2.3/",
            "https://localhost/", "https://router/", "https://intranet/", "https://printer.local/", "https://nas.lan/", "https://x.internal/",
            "https://foo.localhost/", "https://x.home.arpa/", "https://host./", "https://.example.com/", "https://exa mple.com/",
            "https://-bad.example.com/", "https://bad-.example.com/", "https://a..b.com/", "https://ex_ample.com/", "https://bücher.example/",
        ).forEach(::refused)
    }

    @Test
    fun `a user name, a password or a port is refused`() {
        listOf(
            "https://user@example.com/", "https://user:pass@example.com/", "https://example.com@evil.com/", "https://example.com:8443/",
            "https://example.com:443/", "https://example.com:/", "https://example.com:80@evil.com/",
        ).forEach(::refused)
        // "@" after the site name is only part of the path.
        assertEquals("example.com", ok("https://example.com/@user")!!.host)
        // After a # the rest is only a fragment, which is never sent; the site is still evil.com.
        assertEquals("evil.com", ok("https://evil.com#@example.com/")!!.host)
    }

    @Test
    fun `whitespace and control characters are refused`() {
        listOf("https://example.com/a b", "https://example.com/a\nb", "https://example.com/\u0000", "https://exam\tple.com", "https://example.com/a\u007f").forEach(::refused)
        refused("https://example.com/" + "a".repeat(WebAddress.MAX_ADDRESS))
    }

    @Test
    fun `dot segments are removed so a path cannot hide where it goes`() {
        assertEquals("/c", ok("https://example.com/a/../b/../c")!!.path)
        assertEquals("/a/c", ok("https://example.com/a/./b/../c")!!.path)
        assertEquals("/", ok("https://example.com/../../")!!.path)
        assertEquals("/a/", ok("https://example.com/a/b/..")!!.path)
        assertEquals("/a/.hidden", ok("https://example.com/a/.hidden")!!.path)
    }

    @Test
    fun `a link is made into a full address from the page it was on`() {
        val base = ok("https://example.com/news/today/index.html?x=1")!!
        assertEquals("https://other.org/p", WebAddress.resolve(base, "https://other.org/p"))
        assertEquals("https://other.org/p", WebAddress.resolve(base, "//other.org/p"))
        assertEquals("https://example.com/about", WebAddress.resolve(base, "/about"))
        assertEquals("https://example.com/news/today/second.html", WebAddress.resolve(base, "second.html"))
        assertEquals("https://example.com/news/today/index.html?q=2", WebAddress.resolve(base, "?q=2"))
        assertEquals("https://example.com/news/today/index.html?x=1#end", WebAddress.resolve(base, "#end"))
        assertEquals("https://example.com/news/other", ok(WebAddress.resolve(base, "../other"))!!.let { "https://${it.host}${it.path}" })
        // Anything that is not https is passed through unchanged, so it is refused and never upgraded.
        assertEquals("http://example.com/x", WebAddress.resolve(base, "http://example.com/x"))
        refused(WebAddress.resolve(base, "http://example.com/x"))
        refused(WebAddress.resolve(base, "javascript:alert(1)"))
        refused(WebAddress.resolve(base, "file:///etc/passwd"))
    }

    @Test
    fun `two spellings of the same page compare equal`() {
        val a = WebAddress.normalise("https://Example.com/news/")
        assertEquals(a, WebAddress.normalise("HTTPS://example.COM/news"))
        assertEquals("https://example.com", WebAddress.normalise("https://example.com/"))
        assertEquals(WebAddress.normalise("https://example.com/a%2fb"), WebAddress.normalise("https://example.com/a%2Fb"))
        assertTrue(WebAddress.normalise("https://example.com/a?x=1") != WebAddress.normalise("https://example.com/a?x=2"))
        assertTrue(WebAddress.normalise("https://example.com/a") != WebAddress.normalise("https://example.com/a#frag"))
        assertNull(WebAddress.normalise("http://example.com/a"))
        assertNull(WebAddress.normalise("https://127.0.0.1/a"))
    }

    @Test
    fun `addresses are found in text without the full stop that ends a sentence`() {
        val found = WebAddress.addressesIn("See https://a.example.com/x?y=1. Also (https://b.example.org/p), and \"https://c.example.net\"!")
        assertEquals(listOf("https://a.example.com/x?y=1", "https://b.example.org/p", "https://c.example.net"), found)
    }
}

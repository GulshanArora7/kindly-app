package dev.kindly.assistant.core

/**
 * What the web tool may fetch. Pure rules, with no Android and no network in them, so they can be
 * tested thoroughly: which internet addresses are public, which web addresses are acceptable, and
 * how an address is written so two spellings of the same page compare equal.
 *
 * Why this matters: Kindly runs on the owner's phone, usually on their home or office network. A
 * web address chosen by a tricked model must never be able to reach something on that network (a
 * router, a camera, a printer) or on the phone itself. The adapter resolves the name, asks this
 * file about every address that came back, and connects only to addresses that passed.
 */
object WebAddress {

    // ---- Internet addresses ----

    /**
     * True when [bytes], an IPv4 address (4 bytes) or an IPv6 address (16 bytes), is an ordinary
     * address on the public internet. Everything else is refused: this machine, the local network,
     * link-local, carrier-grade NAT, documentation and test ranges, multicast, unspecified, and
     * IPv6 forms that merely wrap one of those (IPv4-mapped, NAT64, 6to4).
     */
    fun isPublic(bytes: ByteArray): Boolean = when (bytes.size) {
        4 -> publicV4(bytes[0].u(), bytes[1].u(), bytes[2].u())
        16 -> publicV6(bytes)
        else -> false
    }

    private fun Byte.u() = toInt() and 0xFF

    private fun publicV4(a: Int, b: Int, c: Int): Boolean = when {
        PrivateRanges.v4(a, b) -> false // a home or office network, and carrier-grade NAT
        a == 0 -> false // "this network", including 0.0.0.0
        a == 127 -> false // this machine
        a == 169 && b == 254 -> false // link-local
        a == 192 && b == 0 && (c == 0 || c == 2) -> false // protocol assignments, documentation
        a == 192 && b == 88 && c == 99 -> false // old 6to4 relay
        a == 198 && b in 18..19 -> false // benchmarking
        a == 198 && b == 51 && c == 100 -> false // documentation
        a == 203 && b == 0 && c == 113 -> false // documentation
        a >= 224 -> false // multicast and reserved, including the broadcast address
        else -> true
    }

    private fun publicV6(x: ByteArray): Boolean {
        val b = IntArray(16) { x[it].u() }
        // ::/80 holds the unspecified address, loopback and the old IPv4-compatible form; only ::ffff:a.b.c.d (IPv4-mapped) can be judged by the IPv4 inside it.
        if ((0..9).all { b[it] == 0 }) {
            return b[10] == 0xFF && b[11] == 0xFF && publicV4(b[12], b[13], b[14])
        }
        // 64:ff9b::/96 is NAT64: an IPv4 address inside an IPv6 one. 64:ff9b:1::/48 is for local use.
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B) {
            return (4..11).all { b[it] == 0 } && publicV4(b[12], b[13], b[14])
        }
        if (PrivateRanges.v6(b[0])) return false // unique-local, fc00::/7
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0x80) return false // link-local, fe80::/10
        if (b[0] == 0xFE && (b[1] and 0xC0) == 0xC0) return false // old site-local, fec0::/10
        if (b[0] == 0xFF) return false // multicast
        // 6to4 carries an IPv4 address in bytes 2 to 5.
        if (b[0] == 0x20 && b[1] == 0x02) return publicV4(b[2], b[3], b[4])
        if (b[0] == 0x20 && b[1] == 0x01) {
            if (b[2] <= 0x01) return false // 2001:0::/23: Teredo and other protocol assignments
            if (b[2] == 0x0D && b[3] == 0xB8) return false // documentation
        }
        // Only 2000::/3 is handed out as ordinary internet addresses.
        return (b[0] and 0xE0) == 0x20
    }

    // ---- Web addresses ----

    /** A web address that passed [check]: always https, never with a port, user name or password. */
    data class Url(val host: String, val path: String, val query: String?, val fragment: String?) {
        /** What is sent to the site. The part after # never leaves the phone. */
        val request: String get() = "https://$host$path" + (query?.let { "?$it" } ?: "")

        /** The whole address, as it should be shown to the owner. */
        val full: String get() = request + (fragment?.let { "#$it" } ?: "")

        /** True when it carries anything after the page name: a query or a fragment. */
        val carriesExtra: Boolean get() = query != null || fragment != null
    }

    sealed interface Parsed {
        data class Ok(val url: Url) : Parsed
        data class Refused(val reason: String) : Parsed
    }

    private val TOP_LEVEL_NOT_PUBLIC = setOf("localhost", "local", "internal", "lan", "home", "corp", "intranet", "localdomain", "arpa")

    /**
     * Checks a web address the model or a page produced. Only https, only the default port, no
     * user name, and a real name for a site (never a number such as 127.0.0.1 or 2130706433, and
     * never a bare name such as "router").
     */
    fun check(raw: String): Parsed {
        val text = raw.trim()
        if (text.isEmpty()) return Parsed.Refused("there is no address")
        if (text.length > MAX_ADDRESS) return Parsed.Refused("that address is too long")
        if (text.any { it <= ' ' || it == '\u007f' }) return Parsed.Refused("that is not a web address")
        if (!text.startsWith("https://", ignoreCase = true)) return Parsed.Refused("only https addresses can be read")
        val rest = text.substring("https://".length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, end)
        if (authority.contains('@')) return Parsed.Refused("an address with a user name in it is not allowed")
        if (authority.contains('[') || authority.contains(']')) return Parsed.Refused("an address given as numbers is not allowed")
        if (authority.contains(':')) return Parsed.Refused("an address with a port or given as numbers is not allowed")
        val host = authority.lowercase().removeSuffix(".")
        hostProblem(host)?.let { return Parsed.Refused(it) }

        var tail = rest.substring(end)
        var fragment: String? = null
        tail.indexOf('#').let { if (it >= 0) { fragment = tail.substring(it + 1); tail = tail.substring(0, it) } }
        var query: String? = null
        tail.indexOf('?').let { if (it >= 0) { query = tail.substring(it + 1); tail = tail.substring(0, it) } }
        val path = removeDots(tail.ifEmpty { "/" })
        return Parsed.Ok(Url(host, path, query?.ifEmpty { null }, fragment?.ifEmpty { null }))
    }

    /** Why [host] cannot be a public site's name, or null when it can. */
    private fun hostProblem(host: String): String? {
        if (host.isEmpty()) return "there is no site name in that address"
        if (host.length > 253) return "that site name is too long"
        if (host.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.') }) return "that is not an ordinary site name"
        if (!host.contains('.')) return "a name without a dot is not a public site"
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith("-") || it.endsWith("-") }) return "that is not an ordinary site name"
        // A site name always ends in letters. Numbers, 0x7f and the like are ways of writing an IP address.
        val top = labels.last()
        if (top.first() !in 'a'..'z') return "an address given as numbers is not allowed"
        if (top in TOP_LEVEL_NOT_PUBLIC) return "that is not a public site"
        return null
    }

    /** "/a/./b/../c" becomes "/a/c". */
    private fun removeDots(path: String): String {
        if (!path.contains("/.") ) return path
        val kept = ArrayDeque<String>()
        val parts = path.split('/')
        parts.forEachIndexed { i, part ->
            when {
                i == 0 -> Unit
                part == "." -> Unit
                part == ".." -> kept.removeLastOrNull()
                else -> kept.addLast(part)
            }
        }
        val last = parts.last()
        val keepSlash = last == "." || last == ".."
        return "/" + kept.joinToString("/") + if (keepSlash && kept.isNotEmpty()) "/" else ""
    }

    /**
     * Turns a link found on a page, or a redirect's Location, into a full address. A different
     * scheme is passed through unchanged so that [check] refuses it, and so a redirect to http
     * is never quietly upgraded or followed.
     */
    fun resolve(base: Url, link: String): String {
        val ref = link.trim()
        return when {
            Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(ref) -> ref
            ref.startsWith("//") -> "https:$ref"
            ref.startsWith("/") -> "https://${base.host}$ref"
            ref.startsWith("?") -> "https://${base.host}${base.path}$ref"
            ref.startsWith("#") -> base.request + ref
            ref.isEmpty() -> base.request
            else -> "https://${base.host}${base.path.substring(0, base.path.lastIndexOf('/') + 1)}$ref"
        }
    }

    /**
     * One way of writing an address, so that two spellings of the same page compare equal: the
     * scheme and site name in lower case, no trailing slash, percent codes in capitals. Null when
     * [raw] is not an acceptable address at all, which means it can never match anything.
     */
    fun normalise(raw: String): String? {
        val url = (check(raw) as? Parsed.Ok)?.url ?: return null
        val path = url.path.trimEnd('/')
        return ("https://${url.host}$path" + (url.query?.let { "?$it" } ?: "") + (url.fragment?.let { "#$it" } ?: ""))
            .replace(Regex("%[0-9a-fA-F]{2}")) { it.value.uppercase() }
    }

    /** Every https address written in [text], in order, without the punctuation that ends a sentence. */
    fun addressesIn(text: String): List<String> =
        Regex("https://[^\\s<>\"'()\\[\\]{}]+", RegexOption.IGNORE_CASE).findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.toList()

    const val MAX_ADDRESS = 2000
}

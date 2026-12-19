package dev.kindly.assistant.core

import java.net.InetAddress

/**
 * Decides whether an address is on a private network, such as the owner's home. It is the one
 * rule that lets a model on a home computer be reached over plain http, so it is deliberately
 * strict: anything it is not sure about is "not private", and the address must be https instead.
 *
 * Private means: 10.0.0.0/8, 172.16.0.0/12 and 192.168.0.0/16 (home and office networks),
 * 100.64.0.0/10 (Tailscale and similar), and IPv6 unique-local fc00::/7. Loopback (the phone
 * itself), link-local (169.254.x.x, fe80::) and every public address are not private.
 *
 * Plain Kotlin on purpose: no Android imports, so the rule can be tested on any computer.
 */
object HomeNetwork {
    /** [address] is the raw bytes: 4 for IPv4, 16 for IPv6. Any other length is not private. */
    fun isPrivate(address: ByteArray): Boolean = when (address.size) {
        4 -> PrivateRanges.v4(address[0].toInt() and 0xFF, address[1].toInt() and 0xFF)
        16 -> {
            // ::ffff:a.b.c.d is an IPv4 address in IPv6 clothing; judge it as the IPv4 address it holds.
            val mapped = (0 until 10).all { address[it].toInt() == 0 } &&
                (address[10].toInt() and 0xFF) == 0xFF && (address[11].toInt() and 0xFF) == 0xFF
            if (mapped) PrivateRanges.v4(address[12].toInt() and 0xFF, address[13].toInt() and 0xFF)
            else PrivateRanges.v6(address[0].toInt() and 0xFF)
        }
        else -> false
    }

    /**
     * [text] must be an address written out in numbers ("192.168.1.20", "fd12::5"). A host name
     * is never private here, because a name has to be looked up and the answer can change.
     */
    fun isPrivate(text: String): Boolean = literalBytes(text)?.let { isPrivate(it) } ?: false

    /** The bytes of a written-out address, or null if [text] is a name or is not an address. Never looks anything up. */
    fun literalBytes(text: String): ByteArray? {
        val host = text.trim().removePrefix("[").removeSuffix("]")
        val v4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        val v6 = Regex("""[0-9A-Fa-f:.]+""")
        return when {
            v4.matches(host) -> {
                val parts = host.split('.').map { it.toInt() }
                if (parts.any { it > 255 }) null else ByteArray(4) { parts[it].toByte() }
            }
            host.contains(':') && v6.matches(host) -> try {
                // With a ':' and only these characters, nothing is looked up.
                InetAddress.getByName(host).address.let { if (it.size == 4) mappedBytes(it) else it }
            } catch (e: Exception) {
                null
            }
            else -> null
        }
    }

    // Java hands back plain IPv4 bytes for ::ffff:a.b.c.d; rebuild the mapped form so no case is lost.
    private fun mappedBytes(v4: ByteArray): ByteArray =
        ByteArray(16).also { it[10] = 0xFF.toByte(); it[11] = 0xFF.toByte(); v4.copyInto(it, 12) }
}

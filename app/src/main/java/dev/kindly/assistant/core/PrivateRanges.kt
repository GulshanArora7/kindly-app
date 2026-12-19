package dev.kindly.assistant.core

/**
 * The address ranges that belong to a home or office network, written down once. Two rules read
 * them from opposite sides: a model on the owner's computer may be reached over plain http only
 * inside them ([HomeNetwork]), and a web page may be fetched only outside them ([WebAddress]).
 */
internal object PrivateRanges {
    /** [a] and [b] are the first two numbers of an IPv4 address. */
    fun v4(a: Int, b: Int): Boolean = when {
        a == 10 -> true // 10.0.0.0/8
        a == 172 -> b in 16..31 // 172.16.0.0/12
        a == 192 -> b == 168 // 192.168.0.0/16
        a == 100 -> b in 64..127 // 100.64.0.0/10: carrier-grade NAT, and Tailscale and similar
        else -> false
    }

    /** [first] is the first byte of an IPv6 address: fc00::/7, the unique-local range. */
    fun v6(first: Int): Boolean = (first and 0xFE) == 0xFC
}

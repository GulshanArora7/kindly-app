package dev.kindly.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNetworkTest {
    private fun yes(text: String) = assertTrue("$text should be private", HomeNetwork.isPrivate(text))
    private fun no(text: String) = assertFalse("$text should not be private", HomeNetwork.isPrivate(text))

    @Test fun tenSlashEight() {
        yes("10.0.0.0"); yes("10.255.255.255"); yes("10.1.2.3")
        no("9.255.255.255"); no("11.0.0.0")
    }

    @Test fun oneSevenTwoSixteen() {
        yes("172.16.0.0"); yes("172.31.255.255")
        no("172.15.255.255"); no("172.32.0.0")
    }

    @Test fun oneNineTwo() {
        yes("192.168.0.0"); yes("192.168.255.255"); yes("192.168.1.20")
        no("192.167.255.255"); no("192.169.0.0"); no("192.0.2.1")
    }

    @Test fun tailscaleRange() {
        yes("100.64.0.0"); yes("100.127.255.255"); yes("100.100.100.100")
        no("100.63.255.255"); no("100.128.0.0")
    }

    @Test fun uniqueLocalV6() {
        yes("fc00::1"); yes("fd12:3456:789a::1"); yes("fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff")
        no("fbff::1"); no("fe00::1")
    }

    @Test fun mappedV4IsJudgedAsV4() {
        yes("::ffff:192.168.1.20"); yes("::ffff:10.0.0.1"); yes("::ffff:100.64.0.1")
        no("::ffff:127.0.0.1"); no("::ffff:8.8.8.8"); no("::ffff:169.254.1.1")
        // Only the exact ::ffff: prefix is a mapped address.
        no("::192.168.1.20")
        no("64:ff9b::192.168.1.20")
    }

    @Test fun loopbackIsNotPrivate() {
        no("127.0.0.1"); no("127.255.255.254"); no("::1"); no("0.0.0.0"); no("::")
    }

    @Test fun linkLocalIsNotPrivate() {
        no("169.254.0.1"); no("169.254.169.254"); no("fe80::1"); no("febf::1")
    }

    @Test fun publicIsNotPrivate() {
        no("8.8.8.8"); no("1.1.1.1"); no("93.184.216.34"); no("2001:4860:4860::8888"); no("2606:4700::1111")
    }

    @Test fun namesAndJunkAreNeverPrivate() {
        no("localhost"); no("my-computer.local"); no("192.168.1"); no("192.168.1.256"); no("192.168.1.1.1")
        no(""); no("  "); no("[]"); no("fd00::zz")
        no("0xC0.168.1.1")
    }

    @Test fun bracketsAreAccepted() {
        yes("[fd12::5]"); no("[::1]")
    }

    @Test fun rawBytes() {
        assertTrue(HomeNetwork.isPrivate(byteArrayOf(192.toByte(), 168.toByte(), 1, 20)))
        assertFalse(HomeNetwork.isPrivate(byteArrayOf(8, 8, 8, 8)))
        assertFalse(HomeNetwork.isPrivate(byteArrayOf(10, 0, 0)))
        assertFalse(HomeNetwork.isPrivate(ByteArray(0)))
        assertFalse(HomeNetwork.isPrivate(ByteArray(5)))
        val mapped = ByteArray(16).also { it[10] = -1; it[11] = -1; it[12] = 10; it[15] = 1 }
        assertTrue(HomeNetwork.isPrivate(mapped))
        val ula = ByteArray(16).also { it[0] = 0xFD.toByte() }
        assertTrue(HomeNetwork.isPrivate(ula))
    }
}

package dev.kindly.assistant.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LlmFactoryTest {
    private fun refused(address: String): String {
        try {
            LlmFactory.customClient(address, "", "m")
        } catch (e: LlmException) {
            return e.message!!
        }
        fail("$address should have been refused")
        return ""
    }

    @Test fun httpToPublicAddressIsRefused() {
        assertTrue(refused("http://8.8.8.8/v1").contains("not on a home network"))
        assertTrue(refused("http://93.184.216.34:11434/v1").contains("not on a home network"))
    }

    @Test fun httpToLoopbackAndLinkLocalIsRefused() {
        assertTrue(refused("http://127.0.0.1:11434/v1").contains("not on a home network"))
        assertTrue(refused("http://[::1]:11434/v1").contains("not on a home network"))
        assertTrue(refused("http://169.254.169.254/v1").contains("not on a home network"))
    }

    @Test fun otherSchemesAreRefused() {
        assertTrue(refused("ftp://192.168.1.20/v1").startsWith("Your server's address must start with https://"))
        assertTrue(refused("192.168.1.20:11434/v1").startsWith("Your server's address must start with https://"))
    }

    @Test fun hostNamesAreCheckedWhenUsedNotWhenCreated() {
        // A name cannot be judged until it is looked up, and that happens once, at the moment of the request.
        LlmFactory.customClient("http://my-computer.local:11434/v1", "", "m")
        val failing = LlmFactory.customClient("http://localhost:11434/v1", "", "m")
        try {
            failing.complete("s", "u")
            fail()
        } catch (e: LlmException) {
            assertEquals(true, e.message!!.contains("not on a home network"))
        }
    }

    @Test fun homeAddressesAndHttpsAreAccepted() {
        LlmFactory.customClient("http://192.168.1.20:11434/v1", "", "m")
        LlmFactory.customClient("http://100.64.1.1:1234/v1", "key", "m")
        LlmFactory.customClient("http://[fd12::5]:1234/v1", "", "m")
        LlmFactory.customClient("https://my-server.example/v1", "", "m")
    }
}

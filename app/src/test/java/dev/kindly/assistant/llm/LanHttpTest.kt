package dev.kindly.assistant.llm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class LanHttpTest {
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val port = server.localPort
    @Volatile private var received = ""

    @After fun close() = server.close()

    // The fake only needs to answer once: read the request, then run [reply] on the socket.
    private fun serve(reply: (Socket) -> Unit) = thread(isDaemon = true) {
        server.accept().use { socket ->
            val input = socket.getInputStream()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            val length = Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt()
            val body = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
            received = head.toString() + String(body)
            reply(socket)
        }
    }

    // Tests talk to 127.0.0.1, which the real rule refuses, so they allow everything.
    private fun lan(read: Int = 5_000) = LanHttp(connectTimeoutMs = 2_000, readTimeoutMs = read, isAllowed = { true })
    private val url get() = "http://127.0.0.1:$port/v1/chat/completions"

    @Test fun contentLengthReply() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 10\r\n\r\n{\"a\":\"b\"}\n".toByteArray()) }
        val r = lan().postJson(url, mapOf("Authorization" to "Bearer k"), "{\"x\":1}")
        assertEquals(200, r.status)
        assertEquals("{\"a\":\"b\"}\n", r.body)
        assertTrue(received.startsWith("POST /v1/chat/completions HTTP/1.1\r\n"))
        assertTrue(received.contains("Host: 127.0.0.1:$port\r\n"))
        assertTrue(received.contains("Authorization: Bearer k\r\n"))
        assertTrue(received.contains("Content-Length: 7\r\n"))
        assertTrue(received.endsWith("{\"x\":1}"))
    }

    @Test fun chunkedReply() {
        serve {
            it.getOutputStream().write(
                ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" +
                    "5\r\n{\"a\":\r\n7;ext=1\r\n\"héy\"}\r\n0\r\nX-Trailer: 1\r\n\r\n").toByteArray(),
            )
        }
        val r = lan().postJson(url, emptyMap(), "{}")
        assertEquals(200, r.status)
        assertEquals("{\"a\":\"héy\"}", r.body)
    }

    @Test fun replyEndedByClosing() {
        serve { it.getOutputStream().write("HTTP/1.0 200 OK\r\n\r\n{\"ok\":true}".toByteArray()) }
        assertEquals("{\"ok\":true}", lan().postJson(url, emptyMap(), "{}").body)
    }

    @Test fun non200IsReturnedWithItsBody() {
        serve { it.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\n\r\nno model!".toByteArray()) }
        val r = lan().postJson(url, emptyMap(), "{}")
        assertEquals(404, r.status)
        assertEquals("no model!", r.body)
    }

    @Test fun silentServerTimesOut() {
        serve { Thread.sleep(2_000) }
        try {
            lan(read = 300).postJson(url, emptyMap(), "{}")
            fail("should have timed out")
        } catch (e: LlmException) {
            assertTrue(e.message!!, e.message!!.contains("took too long"))
        }
    }

    @Test fun cutOffReplyIsAFailure() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\nshort".toByteArray()) }
        try {
            lan().postJson(url, emptyMap(), "{}")
            fail()
        } catch (e: LlmException) {
            assertTrue(e.message!!.contains("could not get a reply"))
        }
    }

    @Test fun nothingListeningIsNotReachable() {
        val dead = ServerSocket(0).use { it.localPort }
        try {
            lan().postJson("http://127.0.0.1:$dead/v1", emptyMap(), "{}")
            fail()
        } catch (e: LlmException) {
            assertEquals("I could not reach the model on your computer. Are you on your home network?", e.message)
        }
    }

    @Test fun realRuleRefusesLoopbackAndPublic() {
        for (u in listOf("http://127.0.0.1:$port/v1", "http://8.8.8.8/v1", "http://169.254.1.1/v1", "http://[::1]:$port/v1")) {
            try {
                LanHttp().postJson(u, emptyMap(), "{}")
                fail("$u should be refused")
            } catch (e: LlmException) {
                assertTrue(e.message!!, e.message!!.contains("not on a home network"))
            }
        }
    }

    @Test fun everyResolvedAddressMustBePrivate() {
        val mixed = LanHttp(resolve = {
            listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 5)), InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)))
        })
        try {
            mixed.postJson("http://my-computer.example/v1", emptyMap(), "{}")
            fail()
        } catch (e: LlmException) {
            assertTrue(e.message!!.contains("not on a home network"))
        }
    }

    @Test fun connectsToTheAddressThatWasChecked() {
        // The name is looked up once; the connection goes to what that lookup returned.
        var lookups = 0
        val once = LanHttp(connectTimeoutMs = 2_000, readTimeoutMs = 5_000, isAllowed = { true }, resolve = {
            lookups++
            listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        })
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray()) }
        assertEquals(200, once.postJson("http://some-name.example:$port/v1", emptyMap(), "{}").status)
        assertEquals(1, lookups)
        assertFalse(received.isEmpty())
    }

    @Test fun httpsAndOddAddressesAreRefused() {
        for (u in listOf("https://192.168.1.2/v1", "ftp://192.168.1.2/", "http://user:pw@192.168.1.2/v1", "not a url")) {
            try {
                lan().postJson(u, emptyMap(), "{}")
                fail("$u should be refused")
            } catch (e: LlmException) {
            }
        }
    }
}

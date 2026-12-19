package dev.kindly.assistant.llm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The corners of the small http reader: hostile or broken replies, and what is sent. */
class LanHttpEdgeTest {
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val port = server.localPort
    @Volatile private var received = ""

    @After fun close() = server.close()

    private fun serve(reply: (Socket) -> Unit) = thread(isDaemon = true) {
        server.accept().use { socket ->
            val input = socket.getInputStream()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            val length = Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt()
            val body = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
            received = head.toString() + String(body, Charsets.UTF_8)
            reply(socket)
        }
    }

    private fun lan() = LanHttp(connectTimeoutMs = 2_000, readTimeoutMs = 3_000, isAllowed = { true })
    private val url get() = "http://127.0.0.1:$port/v1/chat/completions"

    private fun failsWith(part: String, call: () -> Unit) {
        try {
            call()
            fail("should have failed with '$part'")
        } catch (e: LlmException) {
            assertTrue(e.message!!, e.message!!.contains(part))
        }
    }

    @Test
    fun `a length far beyond the limit is refused without trying to hold it`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 99999999999\r\n\r\nabc".toByteArray()) }
        failsWith("could not get a reply") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `a chunk larger than the limit is refused`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nFFFFFFF\r\nabc".toByteArray()) }
        failsWith("could not get a reply") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `a chunk size that is not a number is a failure`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\nabc\r\n0\r\n\r\n".toByteArray()) }
        failsWith("could not get a reply") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `chunks that stop before the last one are a failure and not a short answer`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nhello\r\n".toByteArray()) }
        failsWith("could not get a reply") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `chunked wins over a content length, in any capitals, and hex sizes may be upper case`() {
        serve {
            it.getOutputStream().write(
                ("HTTP/1.1 200 OK\r\nContent-Length: 3\r\ntransfer-ENCODING: Chunked\r\n\r\nA\r\n0123456789\r\n3\r\nabc\r\n0\r\n\r\n").toByteArray(),
            )
        }
        assertEquals("0123456789abc", lan().postJson(url, emptyMap(), "{}").body)
    }

    @Test
    fun `a reply that is not http is a plain failure`() {
        serve { it.getOutputStream().write("SSH-2.0-OpenSSH\r\n".toByteArray()) }
        failsWith("something I could not read") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `a server that hangs up without a word is a plain failure`() {
        serve { }
        failsWith("something I could not read") { lan().postJson(url, emptyMap(), "{}") }
    }

    @Test
    fun `line feeds alone are enough to end the header lines`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\nContent-Length: 2\n\n{}".toByteArray()) }
        assertEquals("{}", lan().postJson(url, emptyMap(), "{}").body)
    }

    @Test
    fun `a header value with a line break is refused and nothing of it is sent`() {
        failsWith("not valid") { lan().postJson(url, mapOf("Authorization" to "Bearer x\r\nX-Evil: 1"), "{}") }
    }

    @Test
    fun `the length counts bytes, so text in other scripts is sent whole`() {
        val body = "{\"t\":\"héllo 😀 नमस्ते مرحبا\"}"
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray()) }
        lan().postJson(url, emptyMap(), body)
        assertTrue(received.contains("Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\n"))
        assertTrue(received.endsWith(body))
    }

    @Test
    fun `a query on the address is kept in the request line`() {
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray()) }
        lan().postJson("http://127.0.0.1:$port/v1/x?y=1&z=a%20b", emptyMap(), "{}")
        assertTrue(received.startsWith("POST /v1/x?y=1&z=a%20b HTTP/1.1\r\n"))
    }

    @Test
    fun `a bracketed v6 address is looked up without its brackets and keeps them in the host line`() {
        var looked = ""
        val v6 = LanHttp(connectTimeoutMs = 2_000, readTimeoutMs = 3_000, isAllowed = { true }, resolve = {
            looked = it
            listOf(InetAddress.getByName("127.0.0.1"))
        })
        serve { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray()) }
        v6.postJson("http://[fd12::5]:$port/v1", emptyMap(), "{}")
        assertEquals("fd12::5", looked)
        assertTrue(received.contains("Host: [fd12::5]:$port\r\n"))
    }

    @Test
    fun `an address that resolves to nothing is not reachable, and one that fails to resolve says so`() {
        failsWith("could not reach") { LanHttp(isAllowed = { true }, resolve = { emptyList() }).postJson("http://x.example/v1", emptyMap(), "{}") }
        failsWith("could not reach") { LanHttp(isAllowed = { true }, resolve = { throw java.net.UnknownHostException(it) }).postJson("http://x.example/v1", emptyMap(), "{}") }
    }
}

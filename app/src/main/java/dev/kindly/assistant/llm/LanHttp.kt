package dev.kindly.assistant.llm

import dev.kindly.assistant.core.HomeNetwork
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI

/** What came back from the model on the owner's computer. */
class LanResponse(val status: Int, val body: String)

/**
 * The one place where the app speaks plain http, and only to a computer on the owner's own
 * network (see [HomeNetwork]). The rest of the app is blocked from plain http by the network
 * security config, so this is done by hand over an ordinary socket, which that config does not
 * cover. It knows just enough HTTP/1.1 to send one JSON request and read one reply.
 *
 * The host is looked up once. Every address that comes back must be private, and the connection
 * goes to one of those exact addresses, so a second, different answer from the network between
 * the check and the connection cannot send the screen text somewhere else.
 *
 * [isAllowed] and [resolve] exist only so tests can talk to 127.0.0.1; the app always uses the
 * defaults.
 */
class LanHttp(
    private val connectTimeoutMs: Int = 10_000,
    // Local models are slow, especially with a screenshot: this is the wait for each part of the reply.
    private val readTimeoutMs: Int = 5 * 60_000,
    private val isAllowed: (ByteArray) -> Boolean = HomeNetwork::isPrivate,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    fun postJson(url: String, headers: Map<String, String>, body: String): LanResponse {
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            throw LlmException("The server address is not valid.")
        }
        val host = uri.host
        if (!"http".equals(uri.scheme, ignoreCase = true) || host.isNullOrBlank() || uri.userInfo != null) {
            throw LlmException("The server address is not valid.")
        }
        val port = if (uri.port == -1) 80 else uri.port
        val path = (uri.rawPath.orEmpty().ifEmpty { "/" }) + (uri.rawQuery?.let { "?$it" } ?: "")

        val addresses = try {
            resolve(host.removePrefix("[").removeSuffix("]"))
        } catch (e: IOException) {
            throw unreachable()
        }
        if (addresses.isEmpty()) throw unreachable()
        if (!addresses.all { isAllowed(it.address) }) throw notPrivate()

        val socket = connectToOne(addresses, port)
        try {
            socket.soTimeout = readTimeoutMs
            val payload = body.toByteArray(Charsets.UTF_8)
            val hostHeader = if (uri.port == -1) host else "$host:$port"
            val head = buildString {
                append("POST $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Accept: application/json\r\n")
                append("Connection: close\r\n")
                headers.forEach { (name, value) ->
                    // A header value with a line break could smuggle in extra headers.
                    require(!name.contains('\n') && !name.contains('\r') && !value.contains('\n') && !value.contains('\r')) {
                        "bad header"
                    }
                    append("$name: $value\r\n")
                }
                append("\r\n")
            }
            val out = socket.getOutputStream()
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            out.flush()
            return readResponse(socket.getInputStream())
        } catch (e: SocketTimeoutException) {
            throw LlmException("The model on your computer took too long to answer.")
        } catch (e: IllegalArgumentException) {
            throw LlmException("The server address or key is not valid.")
        } catch (e: IOException) {
            throw LlmException("I could not get a reply from the model on your computer.")
        } finally {
            try {
                socket.close()
            } catch (_: IOException) {
            }
        }
    }

    private fun connectToOne(addresses: List<InetAddress>, port: Int): Socket {
        var timedOut = false
        for (address in addresses) {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(address, port), connectTimeoutMs)
                return socket
            } catch (e: SocketTimeoutException) {
                timedOut = true
                socket.close()
            } catch (e: IOException) {
                socket.close()
            }
        }
        throw if (timedOut) LlmException("The model on your computer did not answer in time. Are you on your home network?") else unreachable()
    }

    private fun readResponse(input: InputStream): LanResponse {
        val statusLine = readLine(input) ?: throw LlmException("The model on your computer sent back something I could not read.")
        val parts = statusLine.split(' ', limit = 3)
        val status = parts.getOrNull(1)?.toIntOrNull()
        if (!statusLine.startsWith("HTTP/1.") || status == null) {
            throw LlmException("The model on your computer sent back something I could not read.")
        }
        var length = -1L
        var chunked = false
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon < 0) continue
            val value = line.substring(colon + 1).trim()
            when (line.substring(0, colon).trim().lowercase()) {
                "content-length" -> length = value.toLongOrNull() ?: -1L
                "transfer-encoding" -> chunked = value.lowercase().contains("chunked")
            }
        }
        val bytes = when {
            chunked -> readChunked(input)
            length >= 0 -> readExactly(input, length)
            else -> readToEnd(input)
        }
        return LanResponse(status, String(bytes, Charsets.UTF_8))
    }

    private fun readChunked(input: InputStream): ByteArray {
        val all = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input) ?: throw IOException("cut off")
            val size = sizeLine.substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("bad chunk")
            if (size == 0L) {
                // Skip any trailer lines up to the blank one.
                while (true) if (readLine(input).isNullOrEmpty()) break
                return all.toByteArray()
            }
            if (all.size() + size > MAX_BODY) throw IOException("too big")
            all.write(readExactly(input, size))
            readLine(input) // the line break after each chunk
        }
    }

    private fun readExactly(input: InputStream, length: Long): ByteArray {
        if (length > MAX_BODY) throw IOException("too big")
        val bytes = ByteArray(length.toInt())
        var done = 0
        while (done < bytes.size) {
            val n = input.read(bytes, done, bytes.size - done)
            if (n < 0) throw IOException("cut off")
            done += n
        }
        return bytes
    }

    private fun readToEnd(input: InputStream): ByteArray {
        val all = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            all.write(buffer, 0, n)
            if (all.size() > MAX_BODY) throw IOException("too big")
        }
        return all.toByteArray()
    }

    /** One line, without its line break; null at the end of the stream. Reads a byte at a time so no body bytes are lost. */
    private fun readLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.size() == 0) null else String(line.toByteArray(), Charsets.ISO_8859_1)
            if (b == '\n'.code) break
            if (b != '\r'.code) line.write(b)
            if (line.size() > 16_384) throw IOException("line too long")
        }
        return String(line.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun unreachable() = LlmException("I could not reach the model on your computer. Are you on your home network?")

    private fun notPrivate() = LlmException(
        "That address is not on a home network, so Kindly will not send anything to it over plain http. Use an https:// address instead.",
    )

    companion object {
        private const val MAX_BODY = 32L * 1024 * 1024
    }
}

package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress

/** Turns a site's name into its internet addresses (4 or 16 bytes each). Throws when it cannot. */
fun interface Resolver {
    fun resolve(host: String): List<ByteArray>
}

/** What a site sent back. [body] is cut at the size limit; [truncated] says whether anything was left out. */
class Reply(
    val status: Int,
    val location: String?,
    val contentType: String?,
    val body: ByteArray,
    val truncated: Boolean = false,
)

/**
 * Makes one request, and only to [addresses]: the ones that were already checked. It must not
 * look the name up again, follow a redirect, keep cookies, or send anything but [headers] and
 * the fixed ones. [accepts] is asked about the content type before the body is read.
 */
fun interface Transport {
    fun get(url: WebAddress.Url, addresses: List<ByteArray>, headers: Map<String, String>, timeoutMillis: Long, accepts: (String?) -> Boolean): Reply
}

/** What a fetch came to: the page that finally answered, or a plain reason it did not. */
sealed interface Fetched {
    class Page(val url: WebAddress.Url, val contentType: String, val body: ByteArray, val truncated: Boolean) : Fetched
    class Failed(val reason: String, val status: Int? = null) : Fetched
}

/**
 * The only way Kindly reads the web. Every address, including each step of a redirect, is held
 * to the same rules: https only, a real public site name, an internet address that is public for
 * every answer the name gave, and a connection made to exactly those addresses. GET only, no
 * body, no cookies, no sign-in, no referrer, a fixed user agent, a size limit and a time limit.
 */
class SafeFetch(
    private val resolver: Resolver,
    private val transport: Transport,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Fetches [address]. [headers] are sent to the first site only, which is how a search key
     * reaches its own service and nowhere else; with [follow] off a redirect is a failure, so a
     * key can never be sent on to another address.
     */
    fun get(address: String, headers: Map<String, String> = emptyMap(), follow: Boolean = true): Fetched {
        val deadline = now() + TOTAL_MILLIS
        var current = address
        var hops = 0
        while (true) {
            val url = when (val checked = WebAddress.check(current)) {
                is WebAddress.Parsed.Ok -> checked.url
                is WebAddress.Parsed.Refused -> return Fetched.Failed("that address cannot be read: ${checked.reason}")
            }
            val found = try {
                resolver.resolve(url.host)
            } catch (e: Exception) {
                return Fetched.Failed("could not find the site ${url.host}")
            }
            // One answer that points inside the phone or the local network is enough to refuse: the site could be made to answer with it.
            if (found.isEmpty()) return Fetched.Failed("could not find the site ${url.host}")
            if (found.any { !WebAddress.isPublic(it) }) return Fetched.Failed("that address points to a private place, so it was not opened")

            val left = deadline - now()
            if (left <= 0) return Fetched.Failed("the site took too long to answer")
            val reply = try {
                // Only the first request carries the caller's headers.
                transport.get(url, found, if (hops == 0) headers else emptyMap(), left, ::acceptable)
            } catch (e: java.io.InterruptedIOException) {
                return Fetched.Failed("the site took too long to answer")
            } catch (e: java.io.IOException) {
                return Fetched.Failed("could not reach the site: ${e.message.orEmpty().take(100)}")
            } catch (e: IllegalArgumentException) {
                return Fetched.Failed("that address cannot be read")
            }

            when (reply.status) {
                in 200..299 -> {
                    val type = reply.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                    if (!acceptable(type)) return Fetched.Failed("that is not a page of text (${type.ifBlank { "unknown type" }})")
                    return Fetched.Page(url, type, reply.body, reply.truncated)
                }
                301, 302, 303, 307, 308 -> {
                    if (!follow) return Fetched.Failed("the service sent the request somewhere else, so it was not followed", reply.status)
                    if (++hops > MAX_REDIRECTS) return Fetched.Failed("the address went through too many redirects")
                    val next = reply.location?.takeIf { it.isNotBlank() } ?: return Fetched.Failed("the site sent a redirect with nowhere to go")
                    // A redirect to http, or to another kind of address, is refused by the check at the top of the loop.
                    current = WebAddress.resolve(url, next)
                }
                else -> return Fetched.Failed("the site answered with an error (${reply.status})", reply.status)
            }
        }
    }

    companion object {
        const val MAX_REDIRECTS = 5
        const val MAX_BODY = 2 * 1024 * 1024
        const val TOTAL_MILLIS = 10_000L

        /** Text only: web pages, plain text, JSON and XML. Pictures, downloads, video and the like are never read. */
        fun acceptable(contentType: String?): Boolean {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
            return type == "text/html" || type == "application/xhtml+xml" || type == "text/plain" ||
                type == "application/json" || type == "application/xml" || type == "text/xml" ||
                type.endsWith("+json") || type.endsWith("+xml")
        }
    }
}

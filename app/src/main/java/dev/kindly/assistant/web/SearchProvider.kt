package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebAddress
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.net.URLEncoder

/** One search result: what it is called, the site it is on, a line from it, and its full address. */
data class SearchHit(val title: String, val site: String, val snippet: String, val address: String)

sealed interface SearchOutcome {
    data class Found(val hits: List<SearchHit>) : SearchOutcome
    /** [problem] is written for the model to read, and says what to do instead. */
    data class Failed(val problem: String) : SearchOutcome
}

/** Which search service the owner chose, and the key for the one that needs it. */
data class SearchChoice(val brave: Boolean = false, val key: String = "")

/** A search service. Both implementations fetch only through [SafeFetch]. */
interface SearchProvider {
    val name: String
    fun search(query: String, count: Int = 8): SearchOutcome
}

private const val FALLBACK = "Use the Browser shortcut to search instead if it is listed, or tell the owner you could not search."

private fun siteOf(address: String): String = (WebAddress.check(address) as? WebAddress.Parsed.Ok)?.url?.host?.removePrefix("www.").orEmpty()

private fun encode(query: String): String = URLEncoder.encode(query, "UTF-8")

/**
 * DuckDuckGo's plain page of results, read the way a person would see it. It needs no key and no
 * account, but it is not a service made for this: it can change or start asking for a check
 * without notice. When it does, the tool says so plainly instead of guessing.
 */
class DuckDuckGoSearch(private val fetch: SafeFetch) : SearchProvider {
    override val name = "DuckDuckGo"

    override fun search(query: String, count: Int): SearchOutcome {
        val page = when (val got = fetch.get("https://html.duckduckgo.com/html/?q=${encode(query)}")) {
            is Fetched.Page -> got
            is Fetched.Failed -> return SearchOutcome.Failed("the search did not work (${got.reason}). $FALLBACK")
        }
        val doc = Jsoup.parse(String(page.body, Charsets.UTF_8), page.url.full)
        val hits = doc.select("div.result").asSequence()
            .filter { !it.hasClass("result--ad") }
            .mapNotNull { result ->
                val link = result.selectFirst("a.result__a") ?: return@mapNotNull null
                val address = unwrap(link.attr("href")) ?: return@mapNotNull null
                if (siteOf(address).endsWith("duckduckgo.com")) return@mapNotNull null
                SearchHit(link.text().trim(), siteOf(address), result.selectFirst(".result__snippet")?.text().orEmpty().trim(), address)
            }
            .filter { it.title.isNotBlank() && WebAddress.check(it.address) is WebAddress.Parsed.Ok }
            .take(count).toList()
        if (hits.isNotEmpty()) return SearchOutcome.Found(hits)
        val text = doc.text()
        return when {
            text.contains("No results", ignoreCase = true) -> SearchOutcome.Found(emptyList())
            // A check for robots, or a page that is not the one expected: this service is not working just now.
            else -> SearchOutcome.Failed("the search service did not give results it could read (it may be asking for a check, or may have changed). $FALLBACK")
        }
    }

    /** DuckDuckGo wraps each result address in a redirect of its own; the real address is inside it. */
    private fun unwrap(href: String): String? {
        val full = if (href.startsWith("//")) "https:$href" else href
        val at = full.indexOf("uddg=")
        if (at < 0) return full.takeIf { it.startsWith("https://", ignoreCase = true) }
        val raw = full.substring(at + 5).substringBefore('&')
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()
    }
}

/** Brave Search's own interface, with the owner's key. More dependable than reading a web page. */
class BraveSearch(private val fetch: SafeFetch, private val key: String) : SearchProvider {
    override val name = "Brave Search"

    override fun search(query: String, count: Int): SearchOutcome {
        if (key.isBlank()) return SearchOutcome.Failed("no Brave Search key is saved, so the search could not run. The owner can add one under Settings, Tools, or switch to DuckDuckGo there. $FALLBACK")
        // The key goes to this one address only; a redirect is a failure, so it can never be sent on.
        val got = fetch.get(
            "https://api.search.brave.com/res/v1/web/search?q=${encode(query)}&count=$count",
            headers = mapOf("X-Subscription-Token" to key, "Accept" to "application/json"),
            follow = false,
        )
        val page = when (got) {
            is Fetched.Page -> got
            is Fetched.Failed -> return SearchOutcome.Failed(
                when (got.status) {
                    401, 403, 422 -> "Brave Search did not accept the key. The owner can check it under Settings, Tools. $FALLBACK"
                    429 -> "Brave Search says its limit is used up for now. $FALLBACK"
                    else -> "the search did not work (${got.reason}). $FALLBACK"
                },
            )
        }
        return try {
            val results = JSONObject(String(page.body, Charsets.UTF_8)).optJSONObject("web")?.optJSONArray("results")
            val hits = buildList {
                if (results != null) for (i in 0 until results.length()) {
                    val r = results.optJSONObject(i) ?: continue
                    val address = r.optString("url")
                    if (WebAddress.check(address) !is WebAddress.Parsed.Ok) continue
                    // Brave marks the matching words with tags; only the words are wanted.
                    add(SearchHit(plain(r.optString("title")), siteOf(address), plain(r.optString("description")), address))
                }
            }
            SearchOutcome.Found(hits.take(count))
        } catch (e: org.json.JSONException) {
            SearchOutcome.Failed("Brave Search sent back something unreadable. $FALLBACK")
        }
    }

    private fun plain(html: String) = Jsoup.parse(html).text().trim()
}

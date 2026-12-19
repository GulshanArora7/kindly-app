package dev.kindly.assistant.web

import dev.kindly.assistant.core.WebLimits

/**
 * "Web answers": look something up and read a page without opening the browser. Returns the short
 * text the planner is given, starting "ok, " or "failed: ". Whether a search or an address may go
 * out at all is decided before this is reached, by the loop; the rules for what may be fetched are
 * in [SafeFetch].
 */
class WebAnswers(private val fetch: SafeFetch, private val choice: () -> SearchChoice) {

    fun provider(): SearchProvider = choice().let { if (it.brave) BraveSearch(fetch, it.key) else DuckDuckGoSearch(fetch) }

    fun search(query: String?): String {
        val words = query.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_QUERY)
        if (words.isEmpty()) return "failed: say what to search for"
        val service = provider()
        return when (val outcome = service.search(words)) {
            is SearchOutcome.Failed -> "failed: ${outcome.problem}"
            is SearchOutcome.Found -> format(words, service.name, outcome.hits)
        }
    }

    private fun format(query: String, service: String, hits: List<SearchHit>): String {
        if (hits.isEmpty()) return "ok, no results for \"$query\" from $service. Try other words, or say that nothing was found."
        val head = "ok, ${hits.size} results for \"${query.take(100)}\" from $service. To open one, use read with its address.\n"
        val out = StringBuilder(head)
        hits.forEachIndexed { i, hit ->
            // An address that does not fit whole is left out: a shortened one could not be opened.
            if (hit.address.length > MAX_HIT_ADDRESS) return@forEachIndexed
            val entry = "${i + 1}. ${hit.title.take(120)}\n   ${hit.site}\n" +
                (if (hit.snippet.isBlank()) "" else "   ${hit.snippet.take(220)}\n") + "   ${hit.address}\n"
            if (out.length + entry.length <= WebLimits.RESULT - 100) out.append(entry)
        }
        return out.toString().trimEnd()
    }

    fun read(url: String?, from: String?): String {
        val address = url.orEmpty().trim()
        if (address.isEmpty()) return "failed: say which page to read"
        val start = from?.trim()?.takeIf { it.isNotEmpty() }?.let { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return "failed: \"from\" must be a number of characters, such as 4000" } ?: 0
        val page = when (val got = fetch.get(address)) {
            is Fetched.Page -> got
            is Fetched.Failed -> return "failed: ${got.reason}. Try another result, or say that you could not read it."
        }
        val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(page.contentType)?.groupValues?.get(1)
        val content = when {
            page.contentType.contains("html") -> PageText.fromHtml(page.body, charset, page.url.full)
            page.contentType.contains("xml") -> PageText.fromXml(page.body, charset)
            else -> PageText.fromPlain(page.body, charset)
        }
        if (content.needsScripts) return "failed: this page shows its content with scripts, so I could not read it. Try another result or another site."
        if (content.text.isBlank()) return "failed: there was no text on that page to read. Try another result."

        val text = content.text
        if (start >= text.length) return "ok, ${page.url.full.take(300)}: that is the end of the page; there is nothing after character $start."
        var end = minOf(text.length, start + SLICE)
        // Do not cut a word in half; the next read carries on from exactly where this one stopped.
        if (end < text.length) text.lastIndexOfAny(charArrayOf(' ', '\n'), end).takeIf { it > start + SLICE - 300 }?.let { end = it }
        val out = StringBuilder("ok, ${content.title.take(200).ifBlank { "(no title)" }}\n${page.url.full.take(300)}\n\n")
        out.append(text, start, end)
        if (end < text.length || page.truncated) {
            out.append("\n\n[Characters $start to $end of ${text.length}${if (page.truncated) "+" else ""} shown. To read more, use read with the same url and \"from\": \"$end\".]")
        }
        if (start == 0 && content.links.isNotEmpty()) {
            val links = StringBuilder("\n\nLinks on this page:")
            content.links.forEach { link ->
                val line = "\n- ${link.label}: ${link.address}"
                if (out.length + links.length + line.length <= WebLimits.RESULT - 50) links.append(line)
            }
            if (links.length > "\n\nLinks on this page:".length) out.append(links)
        }
        return out.toString()
    }

    /** For the Settings test button: one real search, reported in a sentence. */
    fun test(): String {
        val service = provider()
        return when (val outcome = service.search("weather today", 3)) {
            is SearchOutcome.Failed -> "The test failed: ${outcome.problem}"
            is SearchOutcome.Found -> if (outcome.hits.isEmpty()) "${service.name} answered, but with no results." else "It works. ${service.name} gave ${outcome.hits.size} results."
        }
    }

    companion object {
        const val MAX_QUERY = 300
        const val MAX_HIT_ADDRESS = 300
        const val SLICE = 3800

        fun live(choice: () -> SearchChoice) = WebAnswers(SafeFetch(SystemResolver, OkTransport), choice)
    }
}

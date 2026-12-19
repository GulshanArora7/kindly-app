package dev.kindly.assistant.device.connections

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import dev.kindly.assistant.core.Catalog

/**
 * YouTube: its results for a search, or a link the owner gave, shown in the YouTube app. Which
 * video to play is then one tap on the screen, done by the normal loop with the usual checks.
 *
 * Offered only for the YouTube app itself. YouTube Music and Spotify are music players and are
 * offered the Music connection instead, which plays by name. This one is listed before Music and
 * the generic app search because it is the more specific route for this app.
 */
internal object YouTubeConnection : PhoneConnection {
    override val info = Catalog.YOUTUBE

    const val PACKAGE = "com.google.android.youtube"

    override fun offeredBy(phone: Phone, pkg: String) = pkg == PACKAGE && phone.views(pkg, "https://www.youtube.com/watch?v=x")

    override fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String = when (action) {
        "search" -> search(phone, args["query"], app)
        "open" -> open(phone, args["url"], app)
        else -> "failed: there is no such action"
    }

    private fun search(phone: Phone, query: String?, app: String): String {
        val wanted = query?.trim().orEmpty()
        if (wanted.isEmpty()) return "failed: say what to search for"
        val done = "YouTube's results for \"$wanted\" should be on screen. Look at the screen and tap the video that was asked for"
        val asked = phone.handTo(app, Intent(Intent.ACTION_VIEW, Uri.parse(resultsAddress(wanted))), done)
        // If the app will not take the link, the standard search request is the next best thing.
        return if (asked.startsWith("failed")) {
            phone.handTo(app, Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, wanted).putExtra("query", wanted), done)
        } else asked
    }

    private fun open(phone: Phone, url: String?, app: String): String {
        val wanted = url?.trim().orEmpty()
        if (wanted.isEmpty()) return "failed: say which link to open"
        val link = linkOrNull(wanted) ?: return "failed: only a YouTube link (https://www.youtube.com/… or https://youtu.be/…) can be opened this way"
        return phone.handTo(app, Intent(Intent.ACTION_VIEW, Uri.parse(link)), "opened the YouTube link. Look at the screen and play it if it is a video")
    }

    /**
     * The results page for [query]. Everything the model wrote goes into one parameter and is
     * percent-encoded, so spaces, & and # cannot end it, start another, or change the host.
     */
    fun resultsAddress(query: String): String = "https://www.youtube.com/results?search_query=" + Uri.encode(query.trim())

    /** YouTube's own names, over https, with nothing before the name and nothing after it but a path, query or fragment. */
    private val YOUTUBE_LINK = Regex("https://(?:(?:www\\.|m\\.)?youtube\\.com|youtu\\.be)(?:[/?#][^\\s\\\\]*)?", RegexOption.IGNORE_CASE)

    /** [url] when it is a link on a YouTube address, or null. The same text goes on; it is only judged, never rebuilt. */
    fun linkOrNull(url: String): String? {
        val text = url.trim()
        if (text.any { it.isISOControl() }) return null
        return text.takeIf { YOUTUBE_LINK.matches(it) }
    }
}

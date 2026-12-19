package dev.kindly.assistant.device.connections

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import dev.kindly.assistant.core.Catalog
import dev.kindly.assistant.core.SearchLinks

/**
 * Search inside an app: for any app that takes Android's standard search request (video, shopping
 * and store apps often do), this lands on its results in one step. What to tap in the results is
 * still decided on the screen.
 */
internal object SearchConnection : PhoneConnection {
    override val info = Catalog.SEARCH

    override fun offeredBy(phone: Phone, pkg: String) = SearchLinks.known(pkg) || phone.handles(pkg, Intent(Intent.ACTION_SEARCH))

    override fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String {
        if (action != "find") return "failed: there is no such action"
        val wanted = args["query"]?.trim().orEmpty()
        if (wanted.isEmpty()) return "failed: say what to search for"
        val done = "the results for \"$wanted\" should be on screen. Look at the screen and tap the one that was asked for"
        // A shop that is known to ignore the standard request is sent straight to its own results page.
        SearchLinks.results(app, wanted)?.let { link ->
            if (phone.send(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(app))) return "ok, $done"
        }
        // Apps read the words from one of these two places.
        val intent = Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, wanted).putExtra("query", wanted)
        return phone.handTo(app, intent, done)
    }
}

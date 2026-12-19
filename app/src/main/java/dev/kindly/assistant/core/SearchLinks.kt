package dev.kindly.assistant.core

import java.net.URLEncoder

/**
 * Some apps take Android's standard search request and then show an empty search box. For those,
 * the app's own results address lands on the results in one step. The address is opened in that
 * app and no other, and only the query is put into it.
 */
object SearchLinks {
    private val RESULTS = mapOf(
        "in.amazon.mShop.android.shopping" to "https://www.amazon.in/s?k=",
        "com.amazon.mShop.android.shopping" to "https://www.amazon.com/s?k=",
        "com.flipkart.android" to "https://www.flipkart.com/search?q=",
    )

    fun known(pkg: String): Boolean = pkg in RESULTS

    /** The results address for [query] in [pkg], or null when the app has none listed. The query cannot change the address around it. */
    fun results(pkg: String, query: String): String? = RESULTS[pkg]?.let { it + URLEncoder.encode(query.trim(), "UTF-8") }
}

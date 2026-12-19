package dev.kindly.assistant.device.connections

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the YouTube shortcut hands to the app, and that no search or link can steer it anywhere else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeRequestsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private inner class Catching(private val accepts: (Intent) -> Boolean = { true }) : Phone(app, { emptyList() }) {
        val sent = ArrayList<Intent>()
        override fun send(intent: Intent): Boolean {
            sent += intent
            return accepts(intent)
        }
    }

    private fun search(query: String, phone: Catching = Catching()) = YouTubeConnection.run(phone, "search", mapOf("query" to query), "com.google.android.youtube") to phone.sent

    @Test
    fun `a search opens YouTube's results in the YouTube app, with spaces, ampersands and hashes encoded`() {
        val (result, sent) = search("lo-fi beats & chill #study")
        assertTrue(result, result.startsWith("ok"))
        val intent = sent.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("com.google.android.youtube", intent.`package`)
        assertEquals("https://www.youtube.com/results?search_query=lo-fi%20beats%20%26%20chill%20%23study", intent.dataString)
        // Decoded again it is exactly what was asked for, as one parameter.
        assertEquals("lo-fi beats & chill #study", intent.data!!.getQueryParameter("search_query"))
    }

    @Test
    fun `text in other scripts is encoded and comes back whole`() {
        val query = "भजन संग्रह 音楽 café"
        val intent = search(query).second.single()
        assertEquals(query, intent.data!!.getQueryParameter("search_query"))
        assertTrue(intent.dataString!!.all { it.code < 128 })
    }

    @Test
    fun `a hostile search cannot change the host, the path or add parameters`() {
        for (query in listOf(
            "x&redirect=https://evil.example/", "x#@evil.example", "https://evil.example/?a=b", "@evil.example/path", "x\r\nHost: evil.example",
            "x?search_query=other", "../../evil", "x%26y=1", "\\evil.example",
        )) {
            val uri = Uri.parse(YouTubeConnection.resultsAddress(query))
            assertEquals(query, "www.youtube.com", uri.host)
            assertEquals(query, "https", uri.scheme)
            assertEquals(query, "/results", uri.path)
            assertEquals(query, listOf("search_query"), uri.queryParameterNames.toList())
            assertEquals(query, query.trim(), uri.getQueryParameter("search_query"))
            assertNull(query, uri.fragment)
            assertNull(query, uri.userInfo)
        }
    }

    @Test
    fun `an empty search opens nothing`() {
        val (result, sent) = search("   ")
        assertTrue(result, result.startsWith("failed"))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `when the app will not take the link the standard search request is tried`() {
        val phone = Catching { it.action == Intent.ACTION_SEARCH }
        val (result, sent) = search("cats", phone)
        assertTrue(result, result.startsWith("ok"))
        assertEquals(listOf(Intent.ACTION_VIEW, Intent.ACTION_SEARCH), sent.map { it.action })
        assertEquals("cats", sent.last().getStringExtra("query"))
        assertEquals("com.google.android.youtube", sent.last().`package`)
    }

    @Test
    fun `only a link on YouTube's own names is opened`() {
        val good = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ?t=42", "https://m.youtube.com/@channel",
            "https://youtube.com/playlist?list=PL123", "HTTPS://WWW.YOUTUBE.COM/shorts/abc", "https://www.youtube.com",
        )
        for (url in good) assertEquals(url, url, YouTubeConnection.linkOrNull(url))
        assertEquals("https://youtu.be/abc", YouTubeConnection.linkOrNull("  https://youtu.be/abc \n"))
        val bad = listOf(
            "http://www.youtube.com/watch?v=1", "www.youtube.com/watch?v=1", "https://evil.example/", "https://youtube.com.evil.example/watch",
            "https://www.youtube.com@evil.example/", "https://www.youtube.com:8080/", "https://www.youtube.com\\@evil.example/",
            "https://evil.example/https://www.youtube.com/", "https://notyoutube.com/", "https://www.youtube.com/a b", "https://www.youtube.com/\nx",
            "javascript:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "https://www.youtube.com.evil.example", "https://www.youtube.com?x=1@evil.example\\",
            "https://music.youtube.com/watch?v=1", "",
        )
        for (url in bad) assertNull(url, YouTubeConnection.linkOrNull(url))
    }

    @Test
    fun `opening a link hands it to the YouTube app unchanged, and refuses anything else without opening`() {
        val phone = Catching()
        val ok = YouTubeConnection.run(phone, "open", mapOf("url" to "https://youtu.be/abc?t=5"), "com.google.android.youtube")
        assertTrue(ok, ok.startsWith("ok"))
        assertEquals("https://youtu.be/abc?t=5", phone.sent.single().dataString)
        assertEquals("com.google.android.youtube", phone.sent.single().`package`)
        val refused = YouTubeConnection.run(phone, "open", mapOf("url" to "https://evil.example/"), "com.google.android.youtube")
        assertTrue(refused, refused.startsWith("failed"))
        assertEquals(1, phone.sent.size)
        assertTrue(YouTubeConnection.run(phone, "bogus", emptyMap(), "x").startsWith("failed"))
    }

    @Test
    fun `no app is named when none is set up, and nothing is sent`() {
        val phone = Catching()
        val result = YouTubeConnection.run(phone, "search", mapOf("query" to "cats"), "")
        assertTrue(result, result.startsWith("failed"))
        assertTrue(phone.sent.isEmpty())
    }
}

package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A shop's own results address: only the query goes in, and it cannot change the address around it. */
class SearchLinksTest {
    @Test
    fun `a listed shop gets its results address with the words made safe`() {
        assertEquals("https://www.amazon.in/s?k=running+shoes", SearchLinks.results("in.amazon.mShop.android.shopping", " running shoes "))
        assertEquals("https://www.flipkart.com/search?q=usb+c+cable", SearchLinks.results("com.flipkart.android", "usb c cable"))
    }

    @Test
    fun `a query cannot add to the address or leave the shop`() {
        val link = SearchLinks.results("in.amazon.mShop.android.shopping", "shoes&tag=evil#frag/../../x?y=1 @evil.example")!!
        assertTrue(link.startsWith("https://www.amazon.in/s?k="))
        val query = link.removePrefix("https://www.amazon.in/s?k=")
        assertTrue(query, query.none { it in "&#/?@ " })
    }

    @Test
    fun `an app that is not listed has no address`() {
        assertNull(SearchLinks.results("com.example.shop", "shoes"))
        assertTrue(SearchLinks.known("com.flipkart.android") && !SearchLinks.known("com.example.shop"))
    }
}

package com.glassdock.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebShortcutTest {

    @Test
    fun normalizeUrlAddsHttpsWhenSchemeMissing() {
        assertEquals("https://bbc.co.uk/news", WebShortcutStore.normalizeUrl("bbc.co.uk/news"))
        assertEquals("https://example.com", WebShortcutStore.normalizeUrl("  example.com  "))
    }

    @Test
    fun normalizeUrlKeepsHttpAndHttps() {
        assertEquals("http://192.168.1.20:8123", WebShortcutStore.normalizeUrl("http://192.168.1.20:8123"))
        assertEquals("https://example.com/a?b=c", WebShortcutStore.normalizeUrl("https://example.com/a?b=c"))
    }

    @Test
    fun normalizeUrlRejectsInvalidInput() {
        assertNull(WebShortcutStore.normalizeUrl(""))
        assertNull(WebShortcutStore.normalizeUrl("not a url"))
        assertNull(WebShortcutStore.normalizeUrl("ftp://example.com"))
        assertNull(WebShortcutStore.normalizeUrl("javascript:alert(1)"))
        assertNull(WebShortcutStore.normalizeUrl("file:///sdcard/x.html"))
    }

    @Test
    fun defaultTitleUsesSiteName() {
        assertEquals("BBC", WebShortcutStore.defaultTitleFor("https://www.bbc.co.uk/news"))
        assertEquals("Wikipedia", WebShortcutStore.defaultTitleFor("https://en.wikipedia.org/wiki/Fire_TV"))
        assertEquals("Youtube", WebShortcutStore.defaultTitleFor("https://m.youtube.com"))
        assertEquals("RTE", WebShortcutStore.defaultTitleFor("https://www.rte.ie/player"))
        assertEquals("Example", WebShortcutStore.defaultTitleFor("https://example.com"))
        assertEquals("192.168.1.20", WebShortcutStore.defaultTitleFor("http://192.168.1.20:8123"))
        assertEquals("homeassistant", WebShortcutStore.defaultTitleFor("http://homeassistant:8123"))
    }

    @Test
    fun websiteSpecsUseStableKeysAndOpenAsWebsites() {
        val spec = WebShortcutStore.toAppSpec(WebShortcut("web:abc12345", "News", "https://bbc.co.uk/news"))
        assertEquals("web:abc12345", FavoritesStore.keyFor(spec))
        assertEquals("Website", spec.category)
        assertEquals("bbc.co.uk", spec.tagline)
        assertEquals("https://bbc.co.uk/news", spec.webUrl)
    }
}

package com.glassdock.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandsTest {

    @Test
    fun shellQuoteEscapesSingleQuotes() {
        assertEquals("'it'\\''s'", Commands.shellQuote("it's"))
        assertEquals("'a; rm -rf /'", Commands.shellQuote("a; rm -rf /"))
    }

    @Test
    fun typedTextEncodesSpacesAndSplitsLines() {
        assertEquals(
            listOf("input text 'hello%sworld'", "input keyevent 66", "input text 'line%stwo'"),
            Commands.typeTextCommands("input", "hello world\nline two")
        )
    }

    @Test
    fun typedTextDropsCharactersFireTvCannotType() {
        assertEquals(listOf("cmd input text 'caf'"), Commands.typeTextCommands("cmd input", "café😀"))
        assertEquals(emptyList<String>(), Commands.typeTextCommands("input", "😀"))
    }

    @Test
    fun deleteCommandRepeatsDeleteKey() {
        assertEquals("input keyevent 67 67 67", Commands.deleteCommand("input", 3))
        assertNull(Commands.deleteCommand("input", 0))
    }

    @Test
    fun linkCommandTargetsGlassDockReceiver() {
        assertEquals(
            "am start -n com.glassdock.launcher/.RemoteLinkActivity -f 0x18000000 --es url 'https://bbc.co.uk/news' --es mode pin --es title 'BBC News'",
            Commands.glassDockLinkCommand("https://bbc.co.uk/news", pin = true, title = " BBC News ")
        )
        assertEquals(
            "am start -n com.glassdock.launcher/.RemoteLinkActivity -f 0x18000000 --es url 'https://x.y/?a=1&b='\\''2'\\''' --es mode open",
            Commands.glassDockLinkCommand("https://x.y/?a=1&b='2'", pin = false, title = null)
        )
    }

    @Test
    fun extractUrlFindsLinkInSharedText() {
        assertEquals("https://example.com/a?b=c", Commands.extractUrl("Look at this https://example.com/a?b=c, cool"))
        assertEquals("https://example.com/page", Commands.extractUrl("example.com/page"))
        assertEquals("http://192.168.1.20:8123", Commands.extractUrl("http://192.168.1.20:8123"))
        assertNull(Commands.extractUrl("no link here"))
        assertNull(Commands.extractUrl(null))
    }

    @Test
    fun parseHostDefaultsToAdbPort() {
        assertEquals("192.168.1.50" to 5555, Commands.parseHost(" 192.168.1.50 "))
        assertEquals("192.168.1.50" to 5556, Commands.parseHost("192.168.1.50:5556"))
        assertNull(Commands.parseHost(""))
        assertNull(Commands.parseHost("192.168.1.50:abc"))
    }

    @Test
    fun smartLinkRecognisesYouTube() {
        val watch = Commands.smartLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")!!
        assertEquals("YouTube", watch.appName)
        assertTrue(watch.script.contains("'https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s'"))
        assertTrue(watch.script.contains("com.amazon.firetv.youtube"))
        assertTrue(Commands.smartLink("https://youtu.be/dQw4w9WgXcQ")!!.script.contains("watch?v=dQw4w9WgXcQ'"))
        assertTrue(Commands.smartLink("https://m.youtube.com/shorts/abcDEF12345")!!.script.contains("watch?v=abcDEF12345'"))
        assertTrue(Commands.smartLink("https://www.youtube.com/playlist?list=PL1234567890abcdef")!!.script.contains("playlist?list=PL1234567890abcdef"))
        assertNull(Commands.smartLink("https://www.youtube.com/feed/subscriptions"))
    }

    @Test
    fun smartLinkRecognisesNetflixAndDisney() {
        val title = Commands.smartLink("https://www.netflix.com/ie/title/80057281")!!
        assertEquals("Netflix", title.appName)
        assertTrue(title.script.contains("'netflix://title/80057281'"))
        assertTrue(Commands.smartLink("https://www.netflix.com/watch/80057281?trackId=1")!!.script.contains("'http://www.netflix.com/watch/80057281'"))
        assertTrue(Commands.smartLink("https://www.netflix.com/browse")!!.script.contains("monkey -p"))
        assertEquals("Disney+", Commands.smartLink("https://www.disneyplus.com/video/abc")!!.appName)
        assertNull(Commands.smartLink("https://www.bbc.co.uk/iplayer"))
    }

    @Test
    fun smartLinkScriptFallsBackWhenAppMissing() {
        val script = Commands.smartLink("https://youtu.be/dQw4w9WgXcQ")!!.script
        assertTrue(script.endsWith("echo ${Commands.NO_APP_MARKER}"))
        assertTrue(script.contains(Commands.OPENED_APP_MARKER))
    }

    @Test
    fun sleepTimerCommands() {
        val start = Commands.sleepTimerStartCommand(30)
        assertTrue(start.contains("sleep 1800; if"))
        assertTrue(start.contains("then input keyevent 223"))
        assertTrue(start.startsWith(Commands.sleepTimerCancelCommand()))
        assertEquals(1795, Commands.parseSleepTimerStatus("1795\n"))
        assertNull(Commands.parseSleepTimerStatus("none"))
        assertNull(Commands.parseSleepTimerStatus("-3"))
    }

    @Test
    fun glassDockExportCleansUp() {
        val cmd = Commands.glassDockExportCommand("backup", Commands.GLASSDOCK_BACKUP_FILE)
        assertTrue(cmd.contains("--es mode backup"))
        assertTrue(cmd.endsWith("rm -f ${Commands.GLASSDOCK_BACKUP_FILE}"))
        assertEquals("am start -n 'com.netflix.ninja/.MainActivity' -a android.intent.action.MAIN -f 0x10200000",
            Commands.launchAppCommand("com.netflix.ninja/.MainActivity"))
    }
}

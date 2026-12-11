package com.nuvio.livetv.core

import kotlin.test.*

class M3uParserTest {
    private val sample = """
#EXTM3U url-tvg="https://epg.example/guide.xml.gz, https://epg.example/b.xml" x-tvg-url="https://epg.example/guide.xml.gz"
#EXTINF:-1 tvg-id="kare.us" tvg-name="KARE" tvg-logo="https://img/k.png" group-title="Locals, MN" tvg-chno="11.1",KARE 11 HD
http://tuner.local/auto/v11.1
#EXTINF:-1 tvg-id="" group-title="News",CNN, International
#EXTVLCOPT:http-user-agent=NuvioTV/1.0
#EXTVLCOPT:http-referrer=https://ref.example/
https://cdn.example/cnn.m3u8
#EXTINF:-1,Radio One
#EXTGRP:Radio
https://cdn.example/r1.aac|User-Agent=VLC&referer=https://x.example
#EXTINF:-1,CNN, International
https://cdn.example/cnn-backup.m3u8
""".trimIndent()

    @Test fun headerGuideUrlsDeduped() =
        assertEquals(listOf("https://epg.example/guide.xml.gz", "https://epg.example/b.xml"), M3uParser.parse(sample).epgUrls)

    @Test fun attributesAndCommaInQuotes() {
        val c = M3uParser.parse(sample).channels[0]
        assertEquals("kare.us", c.id); assertEquals("kare.us", c.epgId)
        assertEquals("KARE 11 HD", c.name)
        assertEquals("Locals, MN", c.group)
        assertEquals("11.1", c.number)
        assertEquals("https://img/k.png", c.logoUrl)
        assertEquals("http://tuner.local/auto/v11.1", c.streamUrl)
    }

    @Test fun titleWithCommaAndVlcHeaders() {
        val c = M3uParser.parse(sample).channels[1]
        assertEquals("CNN, International", c.name)
        assertNull(c.epgId)
        assertEquals(mapOf("User-Agent" to "NuvioTV/1.0", "Referer" to "https://ref.example/"), c.headers)
    }

    @Test fun extgrpAndPipeHeaders() {
        val c = M3uParser.parse(sample).channels[2]
        assertEquals("Radio", c.group)
        assertEquals("https://cdn.example/r1.aac", c.streamUrl)
        assertEquals(mapOf("User-Agent" to "VLC", "Referer" to "https://x.example"), c.headers)
    }

    @Test fun duplicateNamesGetUniqueIdsAndHeadersDoNotLeak() {
        val ch = M3uParser.parse(sample).channels
        assertEquals(4, ch.size)
        assertEquals(ch.map { it.id }.distinct().size, ch.size)
        assertTrue(ch[3].headers.isEmpty())
    }

    @Test fun bareUrlsAndCrlf() {
        val p = M3uParser.parse("#EXTM3U\r\nhttp://a/1.ts\r\n\r\nhttp://a/2.ts\r\n")
        assertEquals(listOf("1.ts", "2.ts"), p.channels.map { it.name })
    }
}

class ChannelMatcherTest {
    @Test fun normalize() {
        assertEquals("espn", ChannelMatcher.normalizeName("US: ESPN HD"))
        assertEquals("bbcone", ChannelMatcher.normalizeName("UK | BBC One FHD"))
        assertEquals("kare11", ChannelMatcher.normalizeName("KARE-11"))
    }

    @Test fun matchOrder() {
        val epg = listOf(
            EpgChannel("KARE.us", listOf("KARE 11"), number = "11.1"),
            EpgChannel("espn.us", listOf("ESPN")),
            EpgChannel("tpt.us", listOf("TPT"), number = "2.1"),
            EpgChannel("fox1", listOf("FOX")), EpgChannel("fox2", listOf("FOX")),
        )
        val ch = listOf(
            LiveChannel("a", "whatever", "u", epgId = "kare.us"),
            LiveChannel("b", "US: ESPN HD", "u"),
            LiveChannel("c", "Twin Cities PBS", "u", number = "2.1"),
            LiveChannel("d", "FOX", "u"),
            LiveChannel("e", "Nothing", "u"),
        )
        assertEquals(mapOf("a" to "KARE.us", "b" to "espn.us", "c" to "tpt.us"), ChannelMatcher.match(ch, epg))
    }
}

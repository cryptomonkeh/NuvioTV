package com.nuvio.livetv.core

import kotlin.test.*

class PlaylistFiltersTest {
    private val xml = """
        <tv>
          <channel id="cnn.us"><display-name>CNN</display-name></channel>
          <channel id="bbc1.uk"><display-name>BBC One</display-name></channel>
          <channel id="other.xx"><display-name>Not In Playlist</display-name></channel>
          <programme channel="cnn.us" start="20261211180000 +0000" stop="20261211190000 +0000"><title>News</title></programme>
          <programme channel="bbc1.uk" start="20261211180000 +0000" stop="20261211190000 +0000"><title>Drama</title></programme>
          <programme channel="other.xx" start="20261211180000 +0000" stop="20261211190000 +0000"><title>Skip me</title></programme>
          <programme channel="cnn.us" start="20261220180000 +0000" stop="20261220190000 +0000"><title>Too late</title></programme>
        </tv>
    """.trimIndent()

    private val playlist = M3uParser.parse(
        """
        #EXTM3U
        #EXTINF:-1 tvg-id="cnn.us",CNN
        http://x/live/u/p/1.ts
        #EXTINF:-1,UK: BBC One HD
        http://x/live/u/p/2.ts
        """.trimIndent()
    ).channels

    @Test fun keepsOnlyMatchedChannelsInsideWindow() {
        val from = XmltvTime.parse("20261211000000 +0000")!!
        val to = XmltvTime.parse("20261214000000 +0000")!!
        val guide = XmltvParser.parse(xml, PlaylistGuideFilter(playlist, from, to))
        assertEquals(listOf("News", "Drama"), guide.programmes.map { it.title })
        assertEquals(3, guide.channels.size)
    }

    @Test fun keepsEverythingInWindowWhenNoChannelsListedYet() {
        val f = PlaylistGuideFilter(playlist, 0, 100)
        assertTrue(f.keep("anything", 10, 20))
        assertFalse(f.keep("anything", 100, 120))
    }

    @Test fun dropsXtreamFilmsAndSeries() {
        val p = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="News",CNN
            http://host:8080/live/u/p/1.ts
            #EXTINF:-1 group-title="Movies",Some Film
            http://host:8080/movie/u/p/99.mkv
            #EXTINF:-1 group-title="Series",Some Show S01E01
            http://host:8080/series/u/p/100.mp4
            #EXTINF:-1,Plain HLS
            https://cdn.example/stream/index.m3u8
            """.trimIndent()
        )
        assertEquals(listOf("CNN", "Plain HLS"), LiveOnly.filter(p).channels.map { it.name })
    }
}

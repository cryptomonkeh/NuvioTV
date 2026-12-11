package com.nuvio.tv.data.livetv

import com.nuvio.livetv.core.GuideWindow
import com.nuvio.livetv.core.XmltvTime
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveTvPipelineTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private var now = XmltvTime.parse("20261211183000 +0000")!!
    private lateinit var loader: LiveTvSourceLoader
    private lateinit var pipeline: LiveTvPipeline

    private val xml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv>
          <channel id="cnn.us"><display-name>CNN</display-name></channel>
          <channel id="bbc1.uk"><display-name>BBC One</display-name></channel>
          <programme channel="cnn.us" start="20261211180000 +0000" stop="20261211190000 +0000"><title>News Hour</title></programme>
          <programme channel="cnn.us" start="20261211190000 +0000" stop="20261211200000 +0000"><title>Late News</title></programme>
          <programme channel="bbc1.uk" start="20261211180000 +0000" stop="20261211193000 +0000"><title>Drama</title></programme>
        </tv>
    """.trimIndent()

    private fun gz(s: String): Buffer {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(s.toByteArray()) }
        return Buffer().write(bos.toByteArray())
    }

    private fun m3u(guide: String) = """
        #EXTM3U url-tvg="$guide"
        #EXTINF:-1 tvg-id="cnn.us" group-title="News",CNN HD
        http://host/live/u/p/1.ts
        #EXTINF:-1 group-title="UK",UK: BBC One
        http://host/live/u/p/2.ts
        #EXTINF:-1 group-title="Movies",A Film
        http://host/movie/u/p/3.mkv
    """.trimIndent()

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        loader = LiveTvSourceLoader(OkHttpClient(), tmp.newFolder("cache")) { now }
        pipeline = LiveTvPipeline(loader) { now }
    }

    @After fun tearDown() = server.shutdown()

    @Test fun loadsGzippedGuideAnnouncedByPlaylist() {
        server.enqueue(MockResponse().setBody(m3u(server.url("/epg.xml.gz").toString())))
        server.enqueue(MockResponse().setBody(gz(xml)))
        val snap = pipeline.load(server.url("/get.php?username=a&password=b").toString(), null, LiveTvSourceLoader.Mode.NETWORK)!!
        assertEquals(listOf("CNN HD", "UK: BBC One"), snap.channels.map { it.name })
        assertEquals(1, snap.hiddenVodCount)
        assertTrue(snap.usingPlaylistGuide)
        assertNull(snap.guideError)
        val (cur, next) = snap.guide.nowNext(snap.channels[0], now)
        assertEquals("News Hour", cur?.title)
        assertEquals("Late News", next?.title)
        assertEquals("Drama", snap.guide.nowNext(snap.channels[1], now).first?.title)
        val row = snap.guide.row(snap.channels[1], GuideWindow.startingAt(now))
        assertEquals("Drama", row.first().programme?.title)
        assertEquals(1f, snap.guide.coverage())
    }

    @Test fun overrideGuideLinkWinsAndPlainXmlWorks() {
        server.enqueue(MockResponse().setBody(m3u("http://unused.invalid/x.xml")))
        server.enqueue(MockResponse().setBody(xml))
        val snap = pipeline.load(server.url("/pl.m3u").toString(), server.url("/mine.xml").toString(), LiveTvSourceLoader.Mode.NETWORK)!!
        assertFalse(snap.usingPlaylistGuide)
        assertEquals("/mine.xml", server.takeRequest().let { server.takeRequest().path })
        assertEquals("News Hour", snap.guide.nowNext(snap.channels[0], now).first?.title)
    }

    @Test fun usesCacheWhenFreshAndFallsBackToItWhenServerFails() {
        val pl = server.url("/pl.m3u").toString()
        server.enqueue(MockResponse().setBody(m3u(server.url("/epg.xml").toString())))
        server.enqueue(MockResponse().setBody(xml))
        pipeline.load(pl, null, LiveTvSourceLoader.Mode.NETWORK)
        assertEquals(2, server.requestCount)

        val cached = pipeline.load(pl, null, LiveTvSourceLoader.Mode.PREFER_CACHE)!!
        assertEquals(2, server.requestCount)
        assertEquals(2, cached.channels.size)

        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(503))
        val stale = pipeline.load(pl, null, LiveTvSourceLoader.Mode.NETWORK)!!
        assertEquals("The server answered 401", stale.playlistError)
        assertEquals("The server answered 503", stale.guideError)
        assertEquals("News Hour", stale.guide.nowNext(stale.channels[0], now).first?.title)
    }

    @Test fun cacheOnlyReturnsNullBeforeFirstDownload() {
        assertNull(pipeline.load(server.url("/pl.m3u").toString(), null, LiveTvSourceLoader.Mode.CACHE_ONLY))
        assertEquals(0, server.requestCount)
    }

    @Test fun badPlaylistFailsWithoutLeakingTheLink() {
        server.enqueue(MockResponse().setResponseCode(404))
        val url = server.url("/get.php?username=secretuser&password=secretpass").toString()
        val e = assertFailsWith<LiveTvSourceLoader.LoadException> { pipeline.load(url, null, LiveTvSourceLoader.Mode.NETWORK) }
        assertFalse(e.message!!.contains("secret"))
        val e2 = assertFailsWith<LiveTvSourceLoader.LoadException> { pipeline.load("ftp://x/y", null, LiveTvSourceLoader.Mode.NETWORK) }
        assertEquals("Only http and https links are supported", e2.message)
    }

    @Test fun guideFailureStillShowsChannels() {
        server.enqueue(MockResponse().setBody(m3u(server.url("/epg.xml").toString())))
        server.enqueue(MockResponse().setBody("<tv><programme channel=\"cnn.us\" start=\"garbage\""))
        val snap = pipeline.load(server.url("/pl.m3u").toString(), null, LiveTvSourceLoader.Mode.NETWORK)!!
        assertEquals(2, snap.channels.size)
        assertNotNull(snap.guideFetchedAtMs)
    }

    @Test fun noGuideLinkExplainsWhatToDo() {
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,CNN\nhttp://h/live/1.ts\n"))
        val snap = pipeline.load(server.url("/pl.m3u").toString(), null, LiveTvSourceLoader.Mode.NETWORK)!!
        assertTrue(snap.guideError!!.startsWith("No guide link"))
    }
}

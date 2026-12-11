package com.nuvio.tv.data.livetv

import com.nuvio.app.features.iptv.IptvPlaylist
import com.nuvio.app.features.iptv.IptvPlaylistType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LiveTvEndToEndTest {
    @Test
    fun m3uAndXmltvBecomeAGuide() = runBlocking {
        val server = MockWebServer()
        val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
        val now = ZonedDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0)
        val xml = """<?xml version="1.0"?><tv>
<channel id="bbc1.uk"><display-name>BBC One</display-name></channel>
<channel id="espn.us"><display-name>ESPN</display-name></channel>
<programme start="${now.minusHours(1).format(fmt)}" stop="${now.plusHours(1).format(fmt)}" channel="bbc1.uk"><title>News at Noon</title></programme>
<programme start="${now.plusHours(1).format(fmt)}" stop="${now.plusHours(2).format(fmt)}" channel="bbc1.uk"><title>Quiz</title></programme>
<programme start="${now.minusHours(1).format(fmt)}" stop="${now.plusHours(2).format(fmt)}" channel="espn.us"><title>NFL: Bears vs Packers</title></programme>
</tv>"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/list.m3u" -> MockResponse().setBody(
                    "#EXTM3U x-tvg-url=\"${server.url("/guide.xml")}\"\n" +
                        "#EXTINF:-1 tvg-id=\"bbc1.uk\" group-title=\"UK\",BBC One HD\n${server.url("/s/1")}\n" +
                        "#EXTINF:-1 tvg-id=\"espn.us\" group-title=\"Sports\",ESPN\n${server.url("/s/2")}\n"
                )
                "/guide.xml" -> MockResponse().setBody(xml)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val repo = LiveTvRepository()
        repo.start()
        repo.addSource(IptvPlaylist(id = "", type = IptvPlaylistType.M3u, name = "Test", url = server.url("/list.m3u").toString()))
        val ready = withTimeout(30_000) {
            repo.state.first { it is LiveTvLoadState.Ready && (it.snapshot.guideFetchedAtMs != null) } as LiveTvLoadState.Ready
        }
        val channels = ready.snapshot.channels
        assertEquals(2, channels.size)
        val bbc = channels.first { it.name.startsWith("BBC") }
        val (nowP, next) = ready.snapshot.guide.nowNext(bbc, System.currentTimeMillis())
        assertEquals("News at Noon", nowP?.title)
        assertEquals("Quiz", next?.title)
        val launch = repo.launch(bbc.id)
        assertNotNull(launch)
        server.shutdown()
    }
}

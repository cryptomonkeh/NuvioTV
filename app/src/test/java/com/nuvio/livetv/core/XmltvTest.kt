package com.nuvio.livetv.core

import kotlin.test.*

class XmltvTimeTest {
    @Test fun utcWithOffset() = assertEquals(1_797_013_800_000L, XmltvTime.parse("20261211183000 +0000"))
    @Test fun negativeOffsetMovesForward() =
        assertEquals(XmltvTime.parse("20261212003000 +0000"), XmltvTime.parse("20261211183000 -0600"))
    @Test fun colonOffsetAndNoSeconds() =
        assertEquals(XmltvTime.parse("20261211170000 +0000"), XmltvTime.parse("202612111800 +01:00"))
    @Test fun noZoneIsUtc() = assertEquals(XmltvTime.parse("20261211183000 +0000"), XmltvTime.parse("20261211183000"))
    @Test fun dateOnly() = assertEquals(XmltvTime.parse("20261211000000 +0000"), XmltvTime.parse("20261211"))
    @Test fun leapDay() = assertEquals(XmltvTime.parse("20280301000000") !! - 86_400_000L, XmltvTime.parse("20280229000000"))
    @Test fun epoch() = assertEquals(0L, XmltvTime.parse("19700101000000 +0000"))
    @Test fun garbage() { assertNull(XmltvTime.parse("tomorrow")); assertNull(XmltvTime.parse("20261311000000")); assertNull(XmltvTime.parse("20261211183000 EST5")) }
}

class XmltvParserTest {
    private val sample = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE tv SYSTEM "xmltv.dtd" [ <!ENTITY x "y"> ]>
<!-- grabbed by test -->
<tv generator-info-name="test">
  <channel id="kare.us">
    <display-name>KARE 11</display-name>
    <display-name>11.1</display-name>
    <icon src="https://img/kare.png"/>
  </channel>
  <channel id="tpt.us"><display-name lang="en">TPT &amp; Friends</display-name><lcn>2</lcn></channel>
  <programme start="20261211180000 -0600" stop="20261211183000 -0600" channel="kare.us">
    <title lang="en">KARE 11 News at 6</title>
    <title lang="es">Noticias</title>
    <desc><![CDATA[Local <news> & weather]]></desc>
    <category>News</category><category>News</category><category>Local</category>
    <episode-num system="xmltv_ns">0.4.</episode-num>
    <new/>
  </programme>
  <programme start="20261211183000 -0600" channel="kare.us">
    <title>Wheel &#x26; Deal</title>
    <episode-num system="onscreen">S41E80</episode-num>
    <episode-num system="xmltv_ns">40.79.</episode-num>
    <rating system="VCHIP"><value>TV-G</value></rating>
  </programme>
  <programme start="20261211190000 -0600" stop="20261211200000 -0600" channel="kare.us"><title>Movie</title></programme>
  <programme start="20261211185500 -0600" stop="20261211193000 -0600" channel="tpt.us"><title>Overlap A</title></programme>
  <programme start="20261211192000 -0600" stop="20261211200000 -0600" channel="tpt.us"><title>Overlap B</title></programme>
  <programme start="bad" channel="tpt.us"><title>Dropped</title></programme>
  <programme start="20261211200000 -0600" stop="20261211200000 -0600" channel="tpt.us"><title>Zero</title></programme>
</tv>"""

    private fun t(s: String) = XmltvTime.parse(s)!!

    @Test fun channels() {
        val g = XmltvParser.parse(sample)
        assertEquals(listOf("kare.us", "tpt.us"), g.channels.map { it.id })
        val kare = g.channels[0]
        assertEquals(listOf("KARE 11"), kare.displayNames)
        assertEquals("11.1", kare.number)
        assertEquals("https://img/kare.png", kare.iconUrl)
        assertEquals("TPT & Friends", g.channels[1].displayNames.single())
        assertEquals("2", g.channels[1].number)
    }

    @Test fun programmeFields() {
        val p = XmltvParser.parse(sample).programmes.first { it.title.startsWith("KARE") }
        assertEquals(t("20261212000000 +0000"), p.startMs)
        assertEquals(30 * 60_000L, p.durationMs)
        assertEquals("Local <news> & weather", p.description)
        assertEquals(listOf("News", "Local"), p.categories)
        assertEquals("S1 E5", p.episode)
        assertTrue(p.isNew)
    }

    @Test fun missingStopTakesNextStartAndOnscreenWins() {
        val p = XmltvParser.parse(sample).programmes.first { it.title == "Wheel & Deal" }
        assertEquals(t("20261211190000 -0600"), p.endMs)
        assertEquals("S41E80", p.episode)
        assertEquals("TV-G", p.rating)
    }

    @Test fun overlapsTrimmedAndBadDropped() {
        val tpt = XmltvParser.parse(sample).programmes.filter { it.channelId == "tpt.us" }.sortedBy { it.startMs }
        assertEquals(listOf("Overlap A", "Overlap B"), tpt.map { it.title })
        assertEquals(tpt[1].startMs, tpt[0].endMs)
    }

    @Test fun filterSkipsChannelsAndTimes() {
        val g = XmltvParser.parse(sample, ProgrammeFilter.window(t("20261211183000 -0600"), t("20261211190000 -0600"), setOf("kare.us")))
        assertEquals(listOf("Wheel & Deal"), g.programmes.map { it.title })
    }

    @Test fun lastProgrammeWithoutStopGetsDefault() {
        val g = XmltvParser.parse("""<tv><programme start="20261211180000" channel="a"><title>Only</title></programme></tv>""")
        assertEquals(30 * 60_000L, g.programmes.single().durationMs)
    }

    @Test fun oneCharAtATimeStreamGivesSameResult() {
        var pos = 0
        val slow = CharSource { buf, off, _ -> if (pos >= sample.length) -1 else { buf[off] = sample[pos++]; 1 } }
        assertEquals(XmltvParser.parse(sample), XmltvParser.parse(slow))
    }

    @Test fun xmltvNs() {
        assertEquals("S2 E5", XmltvParser.xmltvNsToDisplay("1.4.0/1"))
        assertEquals("S1 E10", XmltvParser.xmltvNsToDisplay("0 . 9/12 ."))
        assertEquals("E3", XmltvParser.xmltvNsToDisplay(".2."))
        assertNull(XmltvParser.xmltvNsToDisplay(".."))
    }

    @Test fun entities() {
        assertEquals("a&b<c>\"'é😀 &bogus; &", XmlPullReader.decodeEntities("a&amp;b&lt;c&gt;&quot;&apos;&#233;&#x1F600; &bogus; &"))
    }

    @Test fun cdataWithBracketsBeforeEnd() {
        val g = XmltvParser.parse("""<tv><programme start="20261211180000" stop="20261211190000" channel="a"><title><![CDATA[x]]]]></title></programme></tv>""")
        assertEquals("x]]", g.programmes.single().title)
    }
}

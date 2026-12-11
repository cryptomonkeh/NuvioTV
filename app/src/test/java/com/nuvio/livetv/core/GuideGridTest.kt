package com.nuvio.livetv.core

import kotlin.test.*

class GuideGridTest {
    private val m = GuideTime.MINUTE_MS
    private val base = XmltvTime.parse("20261211180000 +0000")!! // 18:00 UTC, on a half hour
    private fun p(ch: String, fromMin: Int, toMin: Int, title: String) =
        Programme(ch, base + fromMin * m, base + toMin * m, title)

    private val index = GuideIndex(listOf(
        p("a", -45, 15, "Early"), p("a", 15, 60, "Mid"), p("a", 90, 300, "Late"),
        p("b", 0, 30, "B1"),
    ))

    @Test fun windowAlignsToHalfHour() {
        val w = GuideWindow.startingAt(base + 17 * m)
        assertEquals(base, w.startMs)
        assertEquals(base + 180 * m, w.endMs)
        assertEquals((0 until 6).map { base + it * 30 * m }, w.slots())
        assertEquals(GuideWindow.startingAt(base + 47 * m).startMs, base + 30 * m)
    }

    @Test fun floorBeforeEpoch() = assertEquals(-GuideTime.SLOT_MS, GuideTime.floorTo(-1L))

    @Test fun nowNext() {
        assertEquals("Mid" to "Late", index.nowNext("a", base + 20 * m).let { it.first?.title to it.second?.title })
        assertEquals(null to "Late", index.nowNext("a", base + 70 * m).let { it.first?.title to it.second?.title })
        assertEquals(null to null, index.nowNext("zzz", base))
        assertEquals("Mid", index.at("a", base + 15 * m)?.title)
        assertNull(index.at("a", base + 60 * m))
    }

    @Test fun rowClipsFillsGapsAndFlagsEdges() {
        val w = GuideWindow(base, base + 120 * m)
        val row = GuideGrid.row(index, "a", w)
        assertEquals(listOf("Early", "Mid", null, "Late"), row.map { it.programme?.title })
        assertTrue(row[0].continuesBefore); assertEquals(base, row[0].startMs)
        assertEquals(base + 60 * m to base + 90 * m, row[2].startMs to row[2].endMs)
        assertTrue(row[3].continuesAfter); assertEquals(w.endMs, row[3].endMs)
        // Row tiles the window exactly.
        assertEquals(w.startMs, row.first().startMs); assertEquals(w.endMs, row.last().endMs)
        row.zipWithNext().forEach { (x, y) -> assertEquals(x.endMs, y.startMs) }
    }

    @Test fun channelWithoutListingsIsOneGap() {
        val w = GuideWindow(base, base + 60 * m)
        assertEquals(listOf(GridCell(null, w.startMs, w.endMs, false, false)), GuideGrid.row(index, null, w))
    }

    @Test fun verticalMoveKeepsTimeSlot() {
        val w = GuideWindow(base, base + 120 * m)
        val rowA = GuideGrid.row(index, "a", w)
        val rowB = GuideGrid.row(index, "b", w)
        val anchor = GuideNavigator.anchorOf(rowA[1]) // Mid starts at +15
        assertEquals(0, GuideNavigator.indexAt(rowB, anchor)) // B1 covers +15
        assertEquals(1, GuideNavigator.indexAt(rowB, base + 45 * m)) // gap after B1
        assertEquals(rowB.lastIndex, GuideNavigator.indexAt(rowB, base + 999 * m))
    }

    @Test fun horizontalEdgesShiftWindow() {
        val now = base + 10 * m
        val w = GuideWindow.startingAt(now, 120 * m)
        val row = GuideGrid.row(index, "a", w)
        assertEquals(GuideNavigator.Move.Focus(1), GuideNavigator.right(row, 0))
        assertEquals(GuideNavigator.Move.ShiftWindow(GuideTime.SLOT_MS, w.endMs), GuideNavigator.right(row, row.lastIndex))
        // Can't scroll left past the current half hour.
        assertEquals(GuideNavigator.Move.Focus(0), GuideNavigator.left(row, 0, w, now))
        val later = w.shiftedBy(60 * m)
        assertEquals(GuideNavigator.Move.ShiftWindow(-GuideTime.SLOT_MS, later.startMs - GuideTime.SLOT_MS),
            GuideNavigator.left(GuideGrid.row(index, "a", later), 0, later, now))
    }

    @Test fun progress() {
        val p = p("a", 0, 60, "x")
        assertEquals(0.5f, p.progressAt(base + 30 * m)); assertEquals(0f, p.progressAt(base - m)); assertEquals(1f, p.progressAt(base + 99 * m))
    }
}

class ChannelOrderingTest {
    private val ch = listOf(
        LiveChannel("x", "zeta", "u", number = "102"),
        LiveChannel("y", "Alpha", "u", number = "5.2", group = "Local"),
        LiveChannel("z", "beta", "u"),
        LiveChannel("w", "Gamma", "u", number = "5.1", group = "Local"),
        LiveChannel("v", "delta", "u", number = "12", group = "News"),
    )

    @Test fun byNumberThenFavoritesFirst() {
        assertEquals(listOf("w", "y", "v", "x", "z"), ChannelOrdering.sort(ch).map { it.id })
        assertEquals(listOf("v", "z", "w", "y", "x"), ChannelOrdering.sort(ch, setOf("z", "v")).map { it.id })
    }

    @Test fun byName() = assertEquals(listOf("y", "z", "v", "w", "x"), ChannelOrdering.sort(ch, order = ChannelOrdering.Order.NAME).map { it.id })

    @Test fun groupsAndFilter() {
        assertEquals(listOf("Local", "News"), ChannelOrdering.groups(ch))
        assertEquals(listOf("y", "w"), ChannelOrdering.filter(ch, group = "Local").map { it.id })
        assertEquals(listOf("v"), ChannelOrdering.filter(ch, query = "12").map { it.id })
        assertEquals(listOf("y"), ChannelOrdering.filter(ch, query = "alp").map { it.id })
    }
}

class LiveGuideTest {
    @Test fun endToEnd() {
        val playlist = M3uParser.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",A\nhttp://s/a\n#EXTINF:-1,B HD\nhttp://s/b\n#EXTINF:-1,C\nhttp://s/c\n")
        val xml = XmltvParser.parse("""<tv><channel id="a"><display-name>A</display-name></channel>
            <channel id="b.x"><display-name>B</display-name><icon src="https://i/b.png"/></channel>
            <programme start="20261211180000" stop="20261211190000" channel="a"><title>Show A</title></programme>
            <programme start="20261211180000" stop="20261211190000" channel="b.x"><title>Show B</title></programme></tv>""")
        val g = LiveGuide(playlist.channels, xml)
        val now = XmltvTime.parse("20261211183000")!!
        assertEquals(listOf("Show A", "Show B", null), g.channels.map { g.nowNext(it, now).first?.title })
        assertEquals("https://i/b.png", g.logo(g.channels[1]))
        assertEquals(2f / 3f, g.coverage())
    }
}

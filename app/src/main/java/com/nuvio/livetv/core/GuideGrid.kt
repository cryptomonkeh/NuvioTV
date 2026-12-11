package com.nuvio.livetv.core

object GuideTime {
    const val MINUTE_MS = 60_000L
    const val SLOT_MS = 30 * MINUTE_MS

    fun floorTo(timeMs: Long, stepMs: Long = SLOT_MS): Long = Math2.floorDiv(timeMs, stepMs) * stepMs
}

internal object Math2 {
    fun floorDiv(a: Long, b: Long): Long { val q = a / b; return if ((a % b != 0L) && ((a < 0) != (b < 0))) q - 1 else q }
}

/** The visible time span of the grid. "Jump to now" = [GuideWindow.startingAt] now. */
data class GuideWindow(val startMs: Long, val endMs: Long) {
    init { require(endMs > startMs) { "empty window" } }

    val durationMs: Long get() = endMs - startMs

    /** Half-hour marks for the time header. */
    fun slots(stepMs: Long = GuideTime.SLOT_MS): List<Long> {
        val first = GuideTime.floorTo(startMs, stepMs).let { if (it < startMs) it + stepMs else it }
        return generateSequence(first) { it + stepMs }.takeWhile { it < endMs }.toList()
    }

    fun shiftedBy(deltaMs: Long) = GuideWindow(startMs + deltaMs, endMs + deltaMs)

    fun contains(timeMs: Long) = timeMs in startMs until endMs

    /** Offset of [timeMs] from the window start in minutes, for pixel math in the UI. */
    fun minutesFromStart(timeMs: Long): Float = (timeMs - startMs).toFloat() / GuideTime.MINUTE_MS

    companion object {
        /** Window starting at the half hour at or before [nowMs]. */
        fun startingAt(nowMs: Long, spanMs: Long = 3 * 60 * GuideTime.MINUTE_MS): GuideWindow {
            val start = GuideTime.floorTo(nowMs)
            return GuideWindow(start, start + spanMs)
        }
    }
}

/** One block in a channel row: a programme or a gap with no listing. Times are clipped to the window. */
data class GridCell(
    val programme: Programme?,
    val startMs: Long,
    val endMs: Long,
    /** True when the programme began before the window (show a left arrow). */
    val continuesBefore: Boolean,
    /** True when the programme runs past the window (show a right arrow). */
    val continuesAfter: Boolean,
) {
    val isGap: Boolean get() = programme == null
    val durationMs: Long get() = endMs - startMs
}

object GuideGrid {
    /** Cells that tile the whole window for one channel; gaps get a filler cell. */
    fun row(index: GuideIndex, epgId: String?, window: GuideWindow): List<GridCell> {
        val progs = if (epgId == null) emptyList() else index.between(epgId, window.startMs, window.endMs)
        val cells = ArrayList<GridCell>(progs.size * 2 + 1)
        var cursor = window.startMs
        for (p in progs) {
            val s = maxOf(p.startMs, window.startMs)
            val e = minOf(p.endMs, window.endMs)
            if (e <= cursor) continue
            if (s > cursor) cells += GridCell(null, cursor, s, false, false)
            val cs = maxOf(s, cursor)
            cells += GridCell(p, cs, e, continuesBefore = (p.startMs < cs), continuesAfter = (p.endMs > window.endMs))
            cursor = e
        }
        if (cursor < window.endMs) cells += GridCell(null, cursor, window.endMs, false, false)
        return cells
    }
}

/**
 * D-pad / arrow-key movement in the grid. Vertical moves keep the time the user is "on"
 * (the anchor), so going up and down a column stays in the same time slot, like cable boxes.
 */
object GuideNavigator {
    /** Anchor time for a focused cell: its visible start. */
    fun anchorOf(cell: GridCell): Long = cell.startMs

    /** Index of the cell in [row] covering [anchorMs], clamped to the row. */
    fun indexAt(row: List<GridCell>, anchorMs: Long): Int {
        if (row.isEmpty()) return -1
        val i = row.indexOfFirst { anchorMs >= it.startMs && anchorMs < it.endMs }
        return when {
            i >= 0 -> i
            anchorMs < row.first().startMs -> 0
            else -> row.lastIndex
        }
    }

    sealed interface Move {
        data class Focus(val index: Int) : Move
        /** At the edge of the window: the UI should shift the window and refocus at [anchorMs]. */
        data class ShiftWindow(val deltaMs: Long, val anchorMs: Long) : Move
    }

    fun right(row: List<GridCell>, index: Int, stepMs: Long = GuideTime.SLOT_MS): Move =
        if (index < row.lastIndex) Move.Focus(index + 1)
        else Move.ShiftWindow(stepMs, row[index].endMs)

    fun left(row: List<GridCell>, index: Int, window: GuideWindow, nowMs: Long, stepMs: Long = GuideTime.SLOT_MS): Move =
        when {
            index > 0 -> Move.Focus(index - 1)
            // Don't scroll into the past further than the slot holding "now".
            window.startMs - stepMs < GuideTime.floorTo(nowMs) -> Move.Focus(index)
            else -> Move.ShiftWindow(-stepMs, window.startMs - stepMs)
        }
}

/** Sorting and filtering for the channel column. */
object ChannelOrdering {
    enum class Order { NUMBER, NAME, PLAYLIST }

    fun sort(channels: List<LiveChannel>, favorites: Set<String> = emptySet(), order: Order = Order.NUMBER): List<LiveChannel> {
        val base = when (order) {
            Order.PLAYLIST -> channels
            Order.NAME -> channels.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            Order.NUMBER -> channels.sortedWith(Comparator { a, b ->
                compareNumbers(a.number, b.number).takeIf { it != 0 } ?: a.name.compareTo(b.name, ignoreCase = true)
            })
        }
        return base.filter { it.id in favorites } + base.filter { it.id !in favorites }
    }

    /** "5.1" < "5.2" < "12" < "102"; channels without a number go last. */
    fun compareNumbers(a: String?, b: String?): Int {
        val pa = a?.let(::numberParts); val pb = b?.let(::numberParts)
        if (pa == null && pb == null) return 0
        if (pa == null) return 1
        if (pb == null) return -1
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { -1 }; val y = pb.getOrElse(i) { -1 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun numberParts(n: String): List<Int>? =
        n.trim().split('.', '-').map { it.toIntOrNull() ?: return null }.takeIf { it.isNotEmpty() }

    fun groups(channels: List<LiveChannel>): List<String> = channels.mapNotNull { it.group }.distinct()

    fun filter(channels: List<LiveChannel>, group: String? = null, query: String = ""): List<LiveChannel> {
        val q = query.trim()
        return channels.filter { c ->
            (group == null || c.group == group) &&
                (q.isEmpty() || c.name.contains(q, ignoreCase = true) || c.number == q)
        }
    }
}

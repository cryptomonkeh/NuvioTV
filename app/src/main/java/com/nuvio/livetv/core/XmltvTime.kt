package com.nuvio.livetv.core

/** Parses XMLTV dates: "YYYYMMDDhhmmss +HHMM" (seconds, minutes and zone optional; no zone = UTC). */
object XmltvTime {
    fun parse(raw: String?): Long? {
        val s = raw?.trim() ?: return null
        var i = 0
        while (i < s.length && s[i].isDigit()) i++
        val digits = s.substring(0, i)
        if (digits.length < 8) return null
        val year = digits.substring(0, 4).toInt()
        val month = digits.substring(4, 6).toInt()
        val day = digits.substring(6, 8).toInt()
        val hour = digits.part(8)
        val minute = digits.part(10)
        val second = digits.part(12)
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..60) return null
        val offsetMinutes = parseOffset(s.substring(i).trim()) ?: return null
        val days = daysFromCivil(year, month, day)
        val local = ((days * 24 + hour) * 60 + minute) * 60 + second
        return (local - offsetMinutes * 60L) * 1000L
    }

    private fun String.part(at: Int): Int = if (length >= at + 2) substring(at, at + 2).toInt() else 0

    /** Returns offset in minutes, 0 for empty/"Z"/"UTC"/"GMT", null when malformed. */
    internal fun parseOffset(z: String): Int? {
        if (z.isEmpty() || z.equals("Z", true) || z.equals("UTC", true) || z.equals("GMT", true)) return 0
        val sign = when (z[0]) { '+' -> 1; '-' -> -1; else -> return null }
        val d = z.substring(1).replace(":", "")
        if (d.length != 4 || !d.all { it.isDigit() }) return null
        val h = d.substring(0, 2).toInt(); val m = d.substring(2, 4).toInt()
        if (h > 14 || m > 59) return null
        return sign * (h * 60 + m)
    }

    /** Days since 1970-01-01 for a proleptic Gregorian date (H. Hinnant's algorithm). */
    internal fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }
}

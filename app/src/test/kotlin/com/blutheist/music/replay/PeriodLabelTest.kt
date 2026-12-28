package com.blutheist.music.replay

import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class PeriodLabelTest {
    private fun label(p: String, first: String? = null) = periodLabel(p, first, LocalDate.of(2027, 1, 31), Locale.US)

    @Test fun everyPeriod() {
        assertEquals("The last seven days", label("week"))
        assertEquals("January 2027", label("month"))
        assertEquals("December 2026", label("lastMonth"))
        assertEquals("2027", label("year"))
        assertEquals("Since Nov 2026", label("all", "2026-11"))
        assertEquals("All time", label("all"))
    }
}

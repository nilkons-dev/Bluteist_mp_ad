package com.blutheist.music.replay

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** `periodLabel` of views/ReplayView.tsx. [period] is the stats id; [firstMonth] is "yyyy-MM" of the oldest listening. */
fun periodLabel(period: String, firstMonth: String?, today: LocalDate, locale: Locale = Locale.getDefault()): String {
    fun month(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
    return when (period) {
        "week" -> "The last seven days"
        "month" -> month(today)
        "lastMonth" -> month(today.withDayOfMonth(1).minusMonths(1))
        "year" -> today.year.toString()
        else -> firstMonth?.let { "Since " + LocalDate.parse("$it-01").format(DateTimeFormatter.ofPattern("MMM yyyy", locale)) } ?: "All time"
    }
}

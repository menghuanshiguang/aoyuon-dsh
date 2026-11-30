package io.aoyuon.dsh.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * Pins the row's time anchor. The interesting cases are the ones a screenshot never shows twice:
 * the midnight boundary, the seven-day cutoff, and New Year.
 */
class RelativeTimeTest {

    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    private fun format(then: Long, now: Long): String =
        RelativeTime.format(thenMillis = then, nowMillis = now, zone = zone)

    @Test
    fun earlierTodayShowsA_24HourClock() {
        val now = at(2026, 11, 30, 18, 5)
        assertEquals("14:20", format(at(2026, 11, 30, 14, 20), now))
        assertEquals("00:01", format(at(2026, 11, 30, 0, 1), now))
    }

    @Test
    fun theMidnightBoundaryIsACalendarDayNot_24Hours() {
        val now = at(2026, 11, 30, 0, 5)
        // Fifteen minutes earlier, but a different day: this is what "14:15" would get wrong.
        assertEquals("昨天", format(at(2026, 11, 29, 23, 50), now))
    }

    @Test
    fun yesterdayIsAWord() {
        assertEquals("昨天", format(at(2026, 11, 29, 9, 0), at(2026, 11, 30, 9, 0)))
    }

    @Test
    fun theLastWeekCountsInDays() {
        val now = at(2026, 11, 30, 12, 0)
        assertEquals("2 天前", format(at(2026, 11, 28, 12, 0), now))
        assertEquals("7 天前", format(at(2026, 11, 23, 12, 0), now))
    }

    @Test
    fun eightDaysFallsBackToADate() {
        assertEquals("11月22日", format(at(2026, 11, 22, 12, 0), at(2026, 11, 30, 12, 0)))
    }

    @Test
    fun anotherYearCarriesTheYear() {
        // 13 days back: past the relative window, so the year has to appear.
        assertEquals("2025年12月20日", format(at(2025, 12, 20, 12, 0), at(2026, 1, 2, 12, 0)))
    }

    @Test
    fun aRecentInstantFromLastYearIsStillRelative() {
        // The year branch must not swallow the relative window at New Year.
        assertEquals("2 天前", format(at(2025, 12, 31, 12, 0), at(2026, 1, 2, 12, 0)))
    }

    @Test
    fun aFutureInstantIsNeverRelative() {
        // A clock skew or an imported session must not render as "-3 天前".
        assertEquals("12月1日", format(at(2026, 12, 1, 9, 0), at(2026, 11, 30, 9, 0)))
    }

    @Test
    fun aZeroTimestampStillRendersADate() {
        assertEquals("1970年1月1日", format(0L, at(2026, 11, 30, 12, 0)))
    }
}

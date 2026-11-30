package io.aoyuon.dsh.ui

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The time anchor on the right of a session row: `14:20` / `昨天` / `3 天前`.
 *
 * `docs/15 §三` makes this one of the two things that make the list read like the reference instead
 * of a to-do list. It is a pure function on two instants so a JVM test can pin every boundary — a
 * screen that formats dates inline cannot be tested without an emulator, and time formatting is the
 * kind of code that is wrong only at 23:59 or in January.
 *
 * `java.time` is deliberately not used: `minSdk` is 24 and `java.time` needs API 26 or core library
 * desugaring, which this project does not turn on. `Calendar` is available everywhere.
 */
object RelativeTime {

    /** Days older than this fall back to a date, so the list keeps a readable width. */
    private const val RELATIVE_DAYS = 7L

    private const val MILLIS_PER_DAY = 86_400_000.0

    /**
     * Formats [thenMillis] as seen from [nowMillis], in [zone].
     *
     * The day boundary is a **calendar** boundary, not 24 hours: at 00:05, something from 23:50 the
     * previous evening is "昨天", not "14:15". A future instant is never relative — it prints a date.
     */
    fun format(
        thenMillis: Long,
        nowMillis: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val then = Calendar.getInstance(zone).apply { timeInMillis = thenMillis }
        val now = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
        val days = daysBetween(then, now)
        return when {
            // The fields come from `then`, which was built in `zone`. A SimpleDateFormat here reads
            // the JVM default zone instead: on a UTC runner the Shanghai 14:20 printed as 06:20, and
            // 00:01 printed as the previous day's 16:01. Judging a day in one zone and printing it
            // in another is the one bug this file exists to make impossible, so both halves use the
            // same Calendar.
            days == 0L -> String.format(
                Locale.US,
                "%02d:%02d",
                then.get(Calendar.HOUR_OF_DAY),
                then.get(Calendar.MINUTE),
            )
            days == 1L -> "昨天"
            days in 2L..RELATIVE_DAYS -> "$days 天前"
            then.get(Calendar.YEAR) == now.get(Calendar.YEAR) ->
                "${then.get(Calendar.MONTH) + 1}月${then.get(Calendar.DAY_OF_MONTH)}日"
            else ->
                "${then.get(Calendar.YEAR)}年${then.get(Calendar.MONTH) + 1}月" +
                    "${then.get(Calendar.DAY_OF_MONTH)}日"
        }
    }

    /**
     * Whole calendar days from [then] to [now], so a DST day of 23 or 25 hours still counts as one.
     * Rounded rather than divided because `MILLIS_PER_DAY` assumes no offset change.
     */
    private fun daysBetween(then: Calendar, now: Calendar): Long {
        val delta = midnight(now) - midnight(then)
        return Math.round(delta / MILLIS_PER_DAY)
    }

    private fun midnight(calendar: Calendar): Long {
        val copy = calendar.clone() as Calendar
        copy.set(Calendar.HOUR_OF_DAY, 0)
        copy.set(Calendar.MINUTE, 0)
        copy.set(Calendar.SECOND, 0)
        copy.set(Calendar.MILLISECOND, 0)
        return copy.timeInMillis
    }
}

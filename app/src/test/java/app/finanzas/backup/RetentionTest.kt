package app.finanzas.backup

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class RetentionTest {
    private val zone = ZoneId.of("America/Bogota")
    private fun at(date: LocalDate, hour: Int = 9) = date.atTime(hour, 0).atZone(zone).toInstant()
    private fun kept(copies: List<Instant>) = copies - Retention.expired(copies, zone) { it }.toSet()

    @Test fun dailyBackupsStayBounded() {
        var copies = listOf<Instant>()
        val start = LocalDate.of(2025, 1, 1)
        for (day in 0L..730L) {
            val today = start.plusDays(day)
            copies = kept(copies + at(today))
            assertTrue("$today: ${copies.size}", copies.size <= 12)
            val dates = copies.map { it.atZone(zone).toLocalDate() }
            for (n in 0L..minOf(6L, day)) assertTrue(today.minusDays(n) in dates)
            if (day > 90) {
                assertTrue(today.withDayOfMonth(1).minusDays(1) in dates)
                assertTrue(today.withDayOfMonth(1).minusMonths(1).minusDays(1) in dates)
                for (n in 1L..3L) assertTrue(today.with(DayOfWeek.MONDAY).minusWeeks(n).plusDays(6) in dates)
            }
        }
    }
    @Test fun keepsLastThreeOfTheSameDay() {
        val day = LocalDate.of(2026, 5, 20)
        assertEquals(listOf(10, 11, 12).map { at(day, it) }, kept((8..12).map { at(day, it) }))
    }
    @Test fun gapsDoNotExpireOldCopies() {
        val copies = listOf(at(LocalDate.of(2024, 3, 1)), at(LocalDate.of(2026, 5, 20)))
        assertEquals(copies, kept(copies))
    }
    @Test fun usesLocalDay() {
        // 21:00 y 18:00 en Bogotá son el mismo día, aunque en UTC caigan en días distintos.
        val day = LocalDate.of(2026, 5, 20)
        val copies = listOf(at(day, 18), at(day, 21)) + (1L..3L).map { at(day.plusDays(it)) }
        assertEquals(listOf(at(day, 18)), Retention.expired(copies, zone) { it })
    }
    @Test fun unreadableDateIsKept() {
        assertTrue(Retention.expired((1..40).toList(), zone) { null }.isEmpty())
    }
}

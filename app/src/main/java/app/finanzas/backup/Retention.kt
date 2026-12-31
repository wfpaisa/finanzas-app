package app.finanzas.backup

import java.time.*
import java.time.temporal.TemporalAdjusters.previousOrSame

/**
 * Copias que se conservan: la última de cada uno de los 7 días más recientes con copia,
 * de las 4 semanas más recientes y de los 3 meses más recientes. Las 3 últimas se
 * conservan siempre, para que una copia manual no desaparezca el mismo día.
 */
object Retention {
    fun <T> expired(copies: List<T>, zone: ZoneId = ZoneId.systemDefault(), created: (T) -> Instant?): List<T> {
        // Una copia sin fecha legible no se borra.
        val dated = copies.mapNotNull { copy -> created(copy)?.let { copy to it } }.sortedByDescending { it.second }
        fun latest(count: Int, period: (LocalDate) -> LocalDate) =
            dated.distinctBy { period(it.second.atZone(zone).toLocalDate()) }.take(count)
        val kept = (dated.take(3) + latest(7) { it } +
            latest(4) { it.with(previousOrSame(DayOfWeek.MONDAY)) } +
            latest(3) { it.withDayOfMonth(1) }).toSet()
        return dated.filter { it !in kept }.map { it.first }
    }
}

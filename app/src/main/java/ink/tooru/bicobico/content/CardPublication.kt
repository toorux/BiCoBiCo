package ink.tooru.bicobico.content

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val monthDay = DateTimeFormatter.ofPattern("MM-dd")

internal data class CardPublication(val label: String, val nextChange: Long? = null)

/** Both timestamps are Unix seconds. Only wake a visible card when its label changes. */
internal fun cardPublication(published: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): CardPublication? {
    if (published <= 0 || published > now) return null
    val age = now - published
    fun relative(unit: Long, suffix: String): CardPublication {
        val count = age / unit
        return CardPublication(if (count == 0L) "刚刚" else "$count$suffix", published + (count + 1) * unit)
    }
    return when {
        age < 3600 -> relative(60, "分钟前")
        age < 86400 -> relative(3600, "小时前")
        age < 7 * 86400 -> relative(86400, "天前")
        else -> {
            val date = Instant.ofEpochSecond(published).atZone(zone).toLocalDate()
            val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
            if (date.year == today.year) {
                val newYear = today.plusYears(1).withDayOfYear(1).atStartOfDay(zone)
                CardPublication(date.format(monthDay), newYear.toEpochSecond())
            } else CardPublication(date.toString())
        }
    }
}

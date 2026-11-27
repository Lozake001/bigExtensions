package keiyoushi.utils

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Instant

@Deprecated(
    message = "Use Instant.tryParse, DateTimeFormatter.tryParseDate, tryParseDateTime, or tryParseZonedDateTime instead.",
)
fun SimpleDateFormat.tryParse(date: String?): Long {
    date ?: return 0L

    return parse(date, ParsePosition(0))?.time ?: 0L
}

fun DateTimeFormatter.tryParseDate(
    date: String?,
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    date ?: return 0L

    return runCatching {
        LocalDate.parse(date, this)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)
}

fun DateTimeFormatter.tryParseDateTime(
    date: String?,
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    date ?: return 0L

    return runCatching {
        LocalDateTime.parse(date, this)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)
}

fun DateTimeFormatter.tryParseZonedDateTime(date: String?): Long {
    date ?: return 0L

    return runCatching {
        ZonedDateTime.parse(date, this)
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)
}

fun Instant.Companion.tryParse(date: String?): Long {
    date ?: return 0L

    return parseOrNull(date)?.toEpochMilliseconds() ?: 0L
}

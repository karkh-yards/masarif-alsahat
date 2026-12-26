package com.example.util

import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

object FormatUtils {

    private val numberFormat: NumberFormat
        get() = NumberFormat.getNumberInstance(Locale.US)

    private val arabicMonths = arrayOf(
        "كانون الثاني",
        "شباط",
        "آذار",
        "نيسان",
        "أيار",
        "حزيران",
        "تموز",
        "آب",
        "أيلول",
        "تشرين الأول",
        "تشرين الثاني",
        "كانون الأول",
    )

    fun formatIqd(amount: Long): String {
        return "${numberFormat.format(amount)} د.ع"
    }

    fun formatNumber(amount: Long): String {
        return numberFormat.format(amount)
    }

    fun parsePositiveIqd(raw: String): Long? {
        val cleaned = raw
            .replace(",", "")
            .replace("،", "")
            .replace(" ", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val normalized = convertArabicDigitsToLatin(cleaned)
        val value = normalized.toLongOrNull() ?: return null
        return if (value >= 1L) value else null
    }

    fun parseNonNegativeIqd(raw: String): Long {
        val cleaned = raw
            .replace(",", "")
            .replace("،", "")
            .replace(" ", "")
            .trim()
        if (cleaned.isEmpty()) return 0L
        val normalized = convertArabicDigitsToLatin(cleaned).filter { it.isDigit() }
        if (normalized.isEmpty()) return 0L
        return normalized.take(12).toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    }

    fun convertArabicDigitsToLatin(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append((ch - '٠' + '0'.code).toChar())
                in '۰'..'۹' -> sb.append((ch - '۰' + '0'.code).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun todayStartMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun monthStartMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun todayLabel(): String {
        val cal = Calendar.getInstance()
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = arabicMonths[cal.get(Calendar.MONTH)]
        return "اليوم ($day $month)"
    }

    fun dayBoundsMillis(anyMillisInDay: Long): Pair<Long, Long> {
        val start = Calendar.getInstance().apply {
            timeInMillis = anyMillisInDay
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val end = (start.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1)
        }
        return start.timeInMillis to end.timeInMillis
    }

    fun formatShortDate(timestampMillis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val month = arabicMonths[cal.get(Calendar.MONTH)]
        val year = cal.get(Calendar.YEAR)
        return "$day $month $year"
    }

    fun formatTableDateTime(timestampMillis: Long): String {
        val target = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val day = target.get(Calendar.DAY_OF_MONTH)
        val month = target.get(Calendar.MONTH) + 1
        val year = target.get(Calendar.YEAR)
        val hour24 = target.get(Calendar.HOUR_OF_DAY)
        val minute = target.get(Calendar.MINUTE)
        val period = if (hour24 < 12) "ص" else "م"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val timeText = "$hour12:${minute.toString().padStart(2, '0')} $period"
        return "$year/${month.toString().padStart(2, '0')}/${day.toString().padStart(2, '0')}\n$timeText"
    }

    fun formatExpenseTimestamp(timestampMillis: Long): String {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply { timeInMillis = timestampMillis }

        val hour24 = target.get(Calendar.HOUR_OF_DAY)
        val minute = target.get(Calendar.MINUTE)
        val period = if (hour24 < 12) "ص" else "م"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val timeText = "$hour12:${minute.toString().padStart(2, '0')} $period"

        val isSameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
        if (isSameDay) {
            return "اليوم $timeText"
        }

        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val isYesterday = yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) {
            return "أمس $timeText"
        }

        val day = target.get(Calendar.DAY_OF_MONTH)
        val month = arabicMonths[target.get(Calendar.MONTH)]
        return "$day $month • $timeText"
    }

    fun formatRelativeTime(timestampMillis: Long): String {
        val diffMillis = max(0L, System.currentTimeMillis() - timestampMillis)
        val minutes = diffMillis / 60_000L
        val hours = diffMillis / 3_600_000L
        val days = diffMillis / 86_400_000L

        return when {
            minutes < 1 -> "الآن"
            minutes == 1L -> "قبل دقيقة"
            minutes == 2L -> "قبل دقيقتين"
            minutes in 3..10 -> "قبل $minutes دقائق"
            minutes < 60 -> "قبل $minutes دقيقة"
            hours == 1L -> "قبل ساعة"
            hours == 2L -> "قبل ساعتين"
            hours in 3..10 -> "قبل $hours ساعات"
            hours < 24 -> "قبل $hours ساعة"
            days == 1L -> "أمس"
            days == 2L -> "قبل يومين"
            else -> formatExpenseTimestamp(timestampMillis)
        }
    }
}

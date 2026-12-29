package com.example.messenger

import java.util.Calendar
import java.util.Locale

/**
 * Parses Telegram date separator headers (English, Persian Jalali, numeric) and clock times
 * (converting Persian/Arabic digits cleanly) into chronological epoch timestamps so messages
 * captured while scrolling sort in true date & time order.
 */
object TelegramDateParser {

    data class ParsedDate(
        val label: String,
        val dayStartMillis: Long
    )

    data class ParsedTime(
        val displayTime: String,
        val hour24: Int,
        val minute: Int
    )

    fun toLatinDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '۰'..'۹' -> sb.append((ch - '۰' + '0'.code).toChar())
                in '٠'..'٩' -> sb.append((ch - '٠' + '0'.code).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun isLikelyDateSeparator(raw: String): Boolean = parseDateSeparator(raw) != null

    fun parseDateSeparator(raw: String): ParsedDate? {
        val trimmed = raw
            .replace(Regex("[\\u200E\\u200F\\u202A-\\u202E]"), "")
            .trim()
        if (trimmed.length !in 2..36) return null
        if (trimmed.contains('\n')) return null

        val norm = toLatinDigits(trimmed).lowercase(Locale.ROOT)
        val todayCal = startOfToday()

        // Today / Yesterday
        if (norm == "today" || norm == "امروز") {
            return ParsedDate(label = "امروز", dayStartMillis = todayCal.timeInMillis)
        }
        if (norm == "yesterday" || norm == "دیروز") {
            todayCal.add(Calendar.DAY_OF_YEAR, -1)
            return ParsedDate(label = "دیروز", dayStartMillis = todayCal.timeInMillis)
        }

        // Jalali date like "7 دی" or "28 آذر 1405" or "14 دی 1404"
        JALALI_TEXT_DATE_REGEX.matchEntire(norm)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@let
            val monthName = m.groupValues[2].trim()
            val month = JALALI_MONTHS[monthName] ?: return@let
            if (day !in 1..31) return@let
            val explicitYear = m.groupValues[3].toIntOrNull()
            val currentJalali = gregorianToJalali(
                todayCal.get(Calendar.YEAR),
                todayCal.get(Calendar.MONTH) + 1,
                todayCal.get(Calendar.DAY_OF_MONTH)
            )
            val year = explicitYear ?: inferBestJalaliYear(currentJalali, month, day)
            val greg = jalaliToGregorian(year, month, day)
            val cal = startOfDay(greg[0], greg[1] - 1, greg[2])
            return ParsedDate(label = trimmed, dayStartMillis = cal.timeInMillis)
        }

        // Numeric Jalali or Gregorian: "1405/10/07" or "2026-12-28" or "28.12.26"
        NUMERIC_DATE_REGEX.matchEntire(norm)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@let
            val b = m.groupValues[2].toIntOrNull() ?: return@let
            val c = m.groupValues[3].toIntOrNull() ?: return@let
            val cal = when {
                a in 1350..1500 && b in 1..12 && c in 1..31 -> {
                    val g = jalaliToGregorian(a, b, c)
                    startOfDay(g[0], g[1] - 1, g[2])
                }
                a in 1990..2100 && b in 1..12 && c in 1..31 -> startOfDay(a, b - 1, c)
                c in 1990..2100 && b in 1..12 && a in 1..31 -> startOfDay(c, b - 1, a)
                c in 0..99 && b in 1..12 && a in 1..31 -> startOfDay(2000 + c, b - 1, a)
                else -> return@let
            }
            return ParsedDate(label = trimmed, dayStartMillis = cal.timeInMillis)
        }

        // English: "December 28" or "December 28, 2026" or "Dec 28"
        EN_MONTH_FIRST_REGEX.matchEntire(norm)?.let { m ->
            val month = ENGLISH_MONTHS[m.groupValues[1]] ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            if (day !in 1..31) return@let
            val explicitYear = m.groupValues[3].toIntOrNull()
            val year = explicitYear ?: inferBestGregorianYear(todayCal, month - 1, day)
            return ParsedDate(label = trimmed, dayStartMillis = startOfDay(year, month - 1, day).timeInMillis)
        }

        // English: "28 December" or "28 December 2026"
        EN_DAY_FIRST_REGEX.matchEntire(norm)?.let { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@let
            val month = ENGLISH_MONTHS[m.groupValues[2]] ?: return@let
            if (day !in 1..31) return@let
            val explicitYear = m.groupValues[3].toIntOrNull()
            val year = explicitYear ?: inferBestGregorianYear(todayCal, month - 1, day)
            return ParsedDate(label = trimmed, dayStartMillis = startOfDay(year, month - 1, day).timeInMillis)
        }

        return null
    }

    fun extractTime(raw: String): ParsedTime? {
        val norm = toLatinDigits(raw)
        val match = TIME_REGEX.findAll(norm).lastOrNull() ?: return null
        val hourRaw = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (minute !in 0..59 || hourRaw !in 0..23) return null

        val amPm = match.groupValues[3].trim().lowercase(Locale.ROOT)
        val hour24 = when {
            amPm == "pm" || amPm == "ب.ظ" || amPm == "ب‌.ظ" -> if (hourRaw < 12) hourRaw + 12 else hourRaw
            amPm == "am" || amPm == "ق.ظ" || amPm == "ق‌.ظ" -> if (hourRaw == 12) 0 else hourRaw
            else -> hourRaw
        }.coerceIn(0, 23)

        val display = String.format(Locale.ROOT, "%02d:%02d", hour24, minute)
        return ParsedTime(displayTime = display, hour24 = hour24, minute = minute)
    }

    fun isPureTime(raw: String): Boolean {
        val norm = toLatinDigits(raw.trim())
        return PURE_TIME_REGEX.matches(norm)
    }

    fun combineDayAndTime(dayStartMillis: Long?, parsedTime: ParsedTime?): Long {
        if (dayStartMillis == null) return 0L
        if (parsedTime == null) return dayStartMillis
        return dayStartMillis + (parsedTime.hour24 * 3_600_000L) + (parsedTime.minute * 60_000L)
    }

    fun formatDayLabel(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return ""
        val today = startOfToday()
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val msgDayStart = startOfDay(
            msgCal.get(Calendar.YEAR),
            msgCal.get(Calendar.MONTH),
            msgCal.get(Calendar.DAY_OF_MONTH)
        ).timeInMillis

        val diffDays = ((today.timeInMillis - msgDayStart) / 86_400_000L).toInt()
        return when (diffDays) {
            0 -> "امروز"
            1 -> "دیروز"
            else -> {
                val j = gregorianToJalali(
                    msgCal.get(Calendar.YEAR),
                    msgCal.get(Calendar.MONTH) + 1,
                    msgCal.get(Calendar.DAY_OF_MONTH)
                )
                val monthFa = JALALI_MONTH_NAMES.getOrElse(j[1] - 1) { "" }
                "${j[2]} $monthFa ${j[0]}"
            }
        }
    }

    fun formatClockTime(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return ""
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        return String.format(
            Locale.ROOT,
            "%02d:%02d",
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    private fun startOfToday(): Calendar {
        val cal = Calendar.getInstance()
        return startOfDay(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
    }

    private fun startOfDay(year: Int, monthZeroBased: Int, day: Int): Calendar {
        return Calendar.getInstance().apply {
            clear()
            set(year, monthZeroBased, day, 0, 0, 0)
        }
    }

    private fun inferBestGregorianYear(today: Calendar, monthZeroBased: Int, day: Int): Int {
        val curYear = today.get(Calendar.YEAR)
        val candidate = startOfDay(curYear, monthZeroBased, day)
        // If date is more than 2 days in the future, assume it belongs to previous year
        return if (candidate.timeInMillis > today.timeInMillis + 2 * 86_400_000L) curYear - 1 else curYear
    }

    private fun inferBestJalaliYear(currentJalali: IntArray, month: Int, day: Int): Int {
        val curY = currentJalali[0]
        val curM = currentJalali[1]
        val curD = currentJalali[2]
        return if (month > curM || (month == curM && day > curD + 1)) curY - 1 else curY
    }

    // Standard lightweight Jalali <-> Gregorian conversion
    private fun gregorianToJalali(gy: Int, gm: Int, gd: Int): IntArray {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + (days / 31)
            jd = 1 + (days % 31)
        } else {
            jm = 7 + ((days - 186) / 30)
            jd = 1 + ((days - 186) % 30)
        }
        return intArrayOf(jy, jm, jd)
    }

    private fun jalaliToGregorian(jy: Int, jm: Int, jd: Int): IntArray {
        val jyAdj = jy + 1595
        var days = -355668 + (365 * jyAdj) + ((jyAdj / 33) * 8) + (((jyAdj % 33) + 3) / 4) + jd +
            if (jm < 7) (jm - 1) * 31 else ((jm - 7) * 30) + 186
        var gy = 400 * (days / 146097)
        days %= 146097
        if (days > 36524) {
            gy += 100 * (--days / 36524)
            days %= 36524
            if (days >= 365) days++
        }
        gy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            gy += (days - 1) / 365
            days = (days - 1) % 365
        }
        var gd = days + 1
        val salA = intArrayOf(
            0, 31, if ((gy % 4 == 0 && gy % 100 != 0) || (gy % 400 == 0)) 29 else 28,
            31, 30, 31, 30, 31, 31, 30, 31, 30, 31
        )
        var gm = 0
        while (gm < 13 && gd > salA[gm]) {
            gd -= salA[gm]
            gm++
        }
        return intArrayOf(gy, gm, gd)
    }

    private val PURE_TIME_REGEX = Regex("^\\d{1,2}:\\d{2}(\\s*(am|pm|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ))?$", RegexOption.IGNORE_CASE)
    private val TIME_REGEX = Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?:\\s*(am|pm|ق\\.ظ|ب\\.ظ|ق‌\\.ظ|ب‌\\.ظ))?(?!\\d)", RegexOption.IGNORE_CASE)
    private val NUMERIC_DATE_REGEX = Regex("^(\\d{1,4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,4})$")
    private val EN_MONTH_FIRST_REGEX = Regex("^([a-z]+)\\s+(\\d{1,2})(?:,?\\s+(\\d{4}))?$")
    private val EN_DAY_FIRST_REGEX = Regex("^(\\d{1,2})\\s+([a-z]+)(?:,?\\s+(\\d{4}))?$")
    private val JALALI_TEXT_DATE_REGEX = Regex("^(\\d{1,2})\\s+(فروردین|اردیبهشت|خرداد|تیر|مرداد|شهریور|مهر|آبان|آذر|دی|بهمن|اسفند)(?:\\s+(\\d{4}))?$")

    private val JALALI_MONTH_NAMES = listOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    private val JALALI_MONTHS = mapOf(
        "فروردین" to 1, "اردیبهشت" to 2, "خرداد" to 3,
        "تیر" to 4, "مرداد" to 5, "شهریور" to 6,
        "مهر" to 7, "آبان" to 8, "آذر" to 9,
        "دی" to 10, "بهمن" to 11, "اسفند" to 12
    )

    private val ENGLISH_MONTHS = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12
    )
}

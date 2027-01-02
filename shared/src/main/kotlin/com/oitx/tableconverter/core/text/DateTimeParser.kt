package com.oitx.tableconverter.core.text

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * 成交日期时间解析器（纯 Kotlin）。与 HarmonyOS core/text/DateTimeParser.ets 行为一致。
 *
 * 券商 App 的成交时间写法繁多：
 *   2026-12-11 09:35:24 / 2026/12/11 9:35 / 2026年12月11日 09:35
 *   12/11/2026 9:35（美式月/日/年）/ 12-11 09:35（缺年份）/ 09:35:24（仅时间，日期在分组标题）
 *
 * 规则（规格 §4.3 第 2 条）：
 *   - 归一为真 Excel 序列 + 时间小数，禁止 M/D/YYYY 形态留在单元格里
 *   - 缺年份按参考时间（截图文件时间 / 当前时间）补全，并标注 yearInferred；
 *     若补全后的日期晚于参考日期，则取上一年（成交不可能发生在未来）
 *   - 非法日期（2 月 30 日等）一律返回 null，不猜测
 */
data class DateTimeParts(
    /** Excel 日期序列值（含时间小数） */
    val serial: Double,
    val year: Int,
    val month: Int,
    val day: Int,
    val hasTime: Boolean,
    val hour: Int,
    val minute: Int,
    val second: Int,
    /** 原文是否缺少年份（已推断补全） */
    val yearInferred: Boolean,
    /** 规范化文本：YYYY-MM-DD 或 YYYY-MM-DD HH:MM:SS */
    val text: String
)

/** 仅时间 */
data class TimeParts(val hour: Int, val minute: Int, val second: Int)

object DateTimeParser {
    private val WS = "\\s"
    private val RE_YMD_TIME = Regex("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:\\s+|T|,(?:\\d{3})?)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_YMD = Regex("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?$")
    private val RE_MDY_TIME = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})(?:\\s+|T)?(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_MDY = Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})$")
    private val RE_COMPACT_TIME = Regex("^(\\d{4})(\\d{2})(\\d{2})(?:\\s+)?(\\d{2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_COMPACT = Regex("^(\\d{4})(\\d{2})(\\d{2})$")
    private val RE_MD_TIME = Regex("^(\\d{1,2})[-/月](\\d{1,2})日?(?:\\s+)?(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_MD = Regex("^(\\d{1,2})[-/月](\\d{1,2})日?$")
    private val RE_TIME = Regex("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_AMPM = Regex("\\s*(AM|PM)$", RegexOption.IGNORE_CASE)
    private val DAY_SPACE = Regex("日\\s+")

    /** 规范化（全角转半角、空白折叠；与 TS 的 ValueParser.normalize 一致） */
    fun normalize(raw: String): String {
        var s = ValueParser.normalize(raw)
        s = DAY_SPACE.replace(s, "日 ")
        return s
    }

    /** 仅解析时间部分（09:35 / 9:35:24）；非法返回 null */
    fun parseTimeOnly(raw: String): TimeParts? {
        val m = RE_TIME.matchEntire(normalize(raw)) ?: return null
        return timeOf(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull() ?: 0)
    }

    /**
     * 主入口：解析日期/日期时间；缺年份时用参考日期推断。支持 12 小时制后缀（9:35:24 AM / PM）。
     * @param refYear 参考年份（0 = 不推断，缺年份即失败）
     */
    fun parse(raw: String, refYear: Int, refMonth: Int, refDay: Int): DateTimeParts? {
        var s = normalize(raw)
        if (s.isEmpty()) {
            return null
        }
        var am = false
        var pm = false
        val ampm = RE_AMPM.find(s)
        if (ampm != null) {
            pm = ampm.groupValues[1].equals("PM", ignoreCase = true)
            am = !pm
            s = s.substring(0, ampm.range.first).trim()
        }
        val parts = parseCore(s, refYear, refMonth, refDay) ?: return null
        if (am || pm) {
            var h = parts.hour
            if (pm && h < 12) {
                h += 12
            }
            if (am && h == 12) {
                h = 0
            }
            return build(parts.year, parts.month, parts.day, h, parts.minute, parts.second, parts.yearInferred)
        }
        return parts
    }

    private fun parseCore(s: String, refYear: Int, refMonth: Int, refDay: Int): DateTimeParts? {
        RE_YMD_TIME.matchEntire(s)?.let { m ->
            return build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toIntOrNull() ?: 0, false)
        }
        RE_YMD.matchEntire(s)?.let { m ->
            return build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), 0, 0, 0, false)
        }
        RE_MDY_TIME.matchEntire(s)?.let { m ->
            val md = monthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt()) ?: return null
            return build(m.groupValues[3].toInt(), md[0], md[1], m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toIntOrNull() ?: 0, false)
        }
        RE_MDY.matchEntire(s)?.let { m ->
            val md = monthDay(m.groupValues[1].toInt(), m.groupValues[2].toInt()) ?: return null
            return build(m.groupValues[3].toInt(), md[0], md[1], 0, 0, 0, false)
        }
        RE_COMPACT_TIME.matchEntire(s)?.let { m ->
            return build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toIntOrNull() ?: 0, false)
        }
        RE_COMPACT.matchEntire(s)?.let { m ->
            return build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), 0, 0, 0, false)
        }
        RE_MD_TIME.matchEntire(s)?.let { m ->
            if (refYear <= 0) {
                return null
            }
            val year = inferYear(m.groupValues[1].toInt(), m.groupValues[2].toInt(), refYear, refMonth, refDay)
            return build(year, m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toIntOrNull() ?: 0, true)
        }
        RE_MD.matchEntire(s)?.let { m ->
            if (refYear <= 0) {
                return null
            }
            val year = inferYear(m.groupValues[1].toInt(), m.groupValues[2].toInt(), refYear, refMonth, refDay)
            return build(year, m.groupValues[1].toInt(), m.groupValues[2].toInt(), 0, 0, 0, true)
        }
        return null
    }

    /** 文本是否"看起来像"日期/时间（用于列信号判断，不做完整校验；忽略 12 小时制后缀） */
    fun looksLikeDateTime(raw: String): Boolean {
        val s = RE_AMPM.replace(normalize(raw), "")
        return RE_YMD_TIME.containsMatchIn(s) || RE_YMD.containsMatchIn(s) || RE_MDY_TIME.containsMatchIn(s) || RE_MDY.containsMatchIn(s) ||
            RE_MD_TIME.containsMatchIn(s) || RE_MD.containsMatchIn(s) || RE_COMPACT_TIME.containsMatchIn(s)
    }

    /** 文本是否仅为时间 */
    fun isTimeOnly(raw: String): Boolean = RE_TIME.matches(normalize(raw))

    /** 是否为不含年份的月日写法（12-11 / 12/11 09:35） */
    fun isMonthDayOnly(raw: String): Boolean {
        val s = normalize(raw)
        return RE_MD.matches(s) || RE_MD_TIME.matches(s)
    }

    /** 日期部分 + 时间部分组合（日期已校验合法，组合失败时原样返回日期） */
    fun combine(date: DateTimeParts, time: TimeParts): DateTimeParts {
        return build(date.year, date.month, date.day, time.hour, time.minute, time.second, date.yearInferred) ?: date
    }

    /** 缺年份推断：晚于参考日期则取上一年 */
    fun inferYear(month: Int, day: Int, refYear: Int, refMonth: Int, refDay: Int): Int {
        return if (month > refMonth || (month == refMonth && day > refDay)) refYear - 1 else refYear
    }

    /** 月/日消歧：第一段 > 12 且第二段 ≤ 12 时视为"日/月" */
    private fun monthDay(a: Int, b: Int): IntArray? {
        return if (a > 12 && b <= 12) intArrayOf(b, a) else intArrayOf(a, b)
    }

    private fun timeOf(h: Int, m: Int, s: Int): TimeParts? {
        if (h > 23 || m > 59 || s > 59) {
            return null
        }
        return TimeParts(h, m, s)
    }

    private fun pad(n: Int): String = if (n < 10) "0$n" else n.toString()

    private fun build(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, yearInferred: Boolean): DateTimeParts? {
        timeOf(hour, minute, second) ?: return null
        val dateSerial = serialOf(year, month, day) ?: return null
        val hasTime = !(hour == 0 && minute == 0 && second == 0)
        val frac = (hour * 3600 + minute * 60 + second).toDouble() / 86400.0
        var text = "$year-${pad(month)}-${pad(day)}"
        if (hasTime) {
            text += " ${pad(hour)}:${pad(minute)}:${pad(second)}"
        }
        return DateTimeParts(dateSerial + frac, year, month, day, hasTime, hour, minute, second, yearInferred, text)
    }

    private val epochMs: Long = utcCalendar().apply { set(1899, Calendar.DECEMBER, 30, 0, 0, 0) }.timeInMillis

    /** 公历日期 → Excel 序列值（与 ValueParser.serialOf 一致；本地实现以避免模块初始化顺序依赖） */
    fun serialOf(year: Int, month: Int, day: Int): Int? {
        if (year < 1900 || year > 9999 || month < 1 || month > 12 || day < 1 || day > 31) {
            return null
        }
        val cal = utcCalendar()
        cal.set(year, month - 1, day, 0, 0, 0)
        val ms = cal.timeInMillis
        val check = utcCalendar()
        check.timeInMillis = ms
        if (check.get(Calendar.MONTH) != month - 1 || check.get(Calendar.DAY_OF_MONTH) != day) {
            return null
        }
        val serial = Math.round((ms - epochMs).toDouble() / 86400000.0).toInt()
        return if (serial in 2..60) serial - 1 else serial
    }

    private fun utcCalendar(): GregorianCalendar {
        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        cal.clear()
        return cal
    }
}

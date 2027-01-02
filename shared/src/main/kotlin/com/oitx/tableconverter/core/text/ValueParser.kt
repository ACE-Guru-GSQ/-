package com.oitx.tableconverter.core.text

import com.oitx.tableconverter.core.model.ParsedValue
import com.oitx.tableconverter.core.model.ValueKind
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * 数值 / 日期 / 金额解析器（纯 Kotlin，无依赖）。
 * 与 HarmonyOS core/text/ValueParser.ets 行为一致。
 *
 * 职责：判断单元格文本是否为数字、百分比、日期，并转换为
 * Excel OOXML 存储所需的原始值（数字或 1900 日期序列值）。
 * 解析失败时按普通文本处理 —— 不猜测、不伪装。
 */
object ValueParser {
    /** Excel 日期纪元：1899-12-30（与 Excel 1900 日期系统一致），对应 TS 的 Date.UTC(1899, 11, 30) */
    private val EXCEL_EPOCH_MS: Long = utcCalendar().apply { set(1899, Calendar.DECEMBER, 30, 0, 0, 0) }.timeInMillis

    /**
     * JS 正则 \s 的等价字符类（ECMAScript WhiteSpace ∪ LineTerminator）。
     * Java 默认的 \s 只含 ASCII 空白，不含 NBSP / 全角空格 / FEFF 等，这里显式列出以保持语义一致。
     */
    private const val WS_CLASS = "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

    /** JS 的 "."（不匹配 \n \r \u2028 \u2029；Java 默认的 "." 还会排除 \u0085） */
    private const val JS_DOT = "[^\\n\\r\\u2028\\u2029]"

    private val WS_RUN = Regex("[$WS_CLASS]+")
    private val WS_EDGE = Regex("^[$WS_CLASS]+|[$WS_CLASS]+$")
    private val CURRENCY = Regex("[¥￥\$€£]")

    // 千分位校验：必须形如 d{1,3}(,d{3})+ 或不含逗号
    private val THOUSANDS = Regex("^\\d{1,3}(,\\d{3})+(\\.\\d+)?\\z")
    private val PLAIN_NUMBER = Regex("^\\d+(\\.\\d+)?\\z")

    // 日期 + 可选时间
    private val DATE_YMD = Regex("^(\\d{4})[-/.年][$WS_CLASS]*(\\d{1,2})[-/.月][$WS_CLASS]*(\\d{1,2})日?\\z")
    // 仅中文「YYYY年M月」视为年月；"2024.1"/"2024-01" 这类写法与版本号、区间写法歧义，按文本处理
    private val DATE_YM = Regex("^(\\d{4})年[$WS_CLASS]*(\\d{1,2})月\\z")
    // M/D/YYYY 或 D/M/YYYY（第二段 >12 时判定为“日”在前）
    private val DATE_US = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})\\z")
    // 日期 + 时间（如 "2024-01-05 12:30"）
    private val DATE_TIME = Regex("^($JS_DOT*\\d$JS_DOT*)[$WS_CLASS]+(\\d{1,2}):(\\d{2})(:(\\d{2}))?\\z")

    fun text(raw: String): ParsedValue {
        // 与 TS 一致：不使用 raw，统一返回文本类型
        return ParsedValue(ValueKind.TEXT, 0.0, false)
    }

    /**
     * 解析入口。规则：
     *  - 整数/小数（含千分位、货币符号 ¥￥$€£、括号负数、全角数字）
     *  - 百分比（45% → 0.45，percent=true）
     *  - 日期（YYYY-MM-DD、YYYY/M/D、YYYY.M.D、YYYY年M月D日、YYYY年M月、M/D/YYYY）
     *  - 日期时间（日期 + HH:MM[:SS]）
     *  - 其余一律返回 text
     */
    fun parse(raw: String): ParsedValue {
        val s = ValueParser.normalize(raw)
        if (s.isEmpty()) {
            return ValueParser.text("")
        }

        // 先尝试日期（日期可能包含数字，需要先于纯数字判断部分形态）
        val dateVal = ValueParser.tryDate(s)
        if (dateVal != null) {
            return ParsedValue(ValueKind.DATE, dateVal.toDouble(), false)
        }

        val numVal = ValueParser.tryNumber(s)
        if (numVal != null) {
            if (s.indexOf('%') >= 0) {
                return ParsedValue(ValueKind.NUMBER, numVal / 100, true)
            }
            return ParsedValue(ValueKind.NUMBER, numVal, false)
        }

        return ValueParser.text("")
    }

    /** 全角转半角、去空白、去零宽字符 */
    fun normalize(raw: String): String {
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            val code = ch.code
            // 全角 ASCII 区 FF01~FF5E
            if (code in 0xFF01..0xFF5E) {
                out.append((code - 0xFEE0).toChar())
            } else if (code == 0x3000) {
                out.append(' ')
            } else if (code == 0x200B || code == 0x200C || code == 0xFEFF) {
                // 零宽字符丢弃
            } else {
                out.append(ch)
            }
        }
        // TS: out.trim().replace(/\s+/g, ' ')
        return WS_RUN.replace(WS_EDGE.replace(out.toString(), ""), " ")
    }

    private fun tryNumber(s: String): Double? {
        var t = CURRENCY.replace(s, "")
        t = WS_RUN.replace(t, "")
        if (t.isEmpty()) {
            return null
        }
        var negative = false
        if (t.firstOrNull() == '(' && t.lastOrNull() == ')') {
            negative = true
            t = t.substring(1, t.length - 1)
        }
        val head = t.firstOrNull()
        if (head == '-' || head == '−' || head == '－') {
            negative = true
            t = t.substring(1)
        } else if (t.lastOrNull() == '-') {
            negative = true
            t = t.substring(0, t.length - 1)
        }
        t = t.replace("%", "")
        if (t.isEmpty()) {
            return null
        }
        if (t.indexOf(',') >= 0 && !THOUSANDS.matches(t)) {
            return null
        }
        t = t.replace(",", "")
        if (!PLAIN_NUMBER.matches(t)) {
            return null
        }
        val n = t.toDouble()
        if (n.isInfinite() || n.isNaN()) {
            return null
        }
        return if (negative) -n else n
    }

    private fun tryDate(s: String): Int? {
        // 日期 + 可选时间
        val m = DATE_YMD.find(s)
        if (m != null) {
            val serial = ValueParser.serialOf(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            if (serial == null) {
                return null
            }
            return serial
        }

        val mYm = DATE_YM.find(s)
        if (mYm != null) {
            return ValueParser.serialOf(mYm.groupValues[1].toInt(), mYm.groupValues[2].toInt(), 1)
        }

        val mUs = DATE_US.find(s)
        if (mUs != null) {
            var month = mUs.groupValues[1].toInt()
            var day = mUs.groupValues[2].toInt()
            if (month > 12 && day <= 12) {
                val tmp = month
                month = day
                day = tmp
            }
            return ValueParser.serialOf(mUs.groupValues[3].toInt(), month, day)
        }
        return null
    }

    /** 日期 + 时间组合（如 "2024-01-05 12:30"）也由 parse 顶层处理 */
    fun parseWithTime(raw: String): ParsedValue {
        val s = ValueParser.normalize(raw)
        val m = DATE_TIME.find(s)
        if (m != null) {
            val datePart = ValueParser.tryDate(m.groupValues[1])
            if (datePart != null) {
                val hh = m.groupValues[2].toInt()
                val mm = m.groupValues[3].toInt()
                val ss = m.groups[5]?.value?.toInt() ?: 0
                if (hh <= 23 && mm <= 59 && ss <= 59) {
                    val frac = (hh * 3600 + mm * 60 + ss).toDouble() / 86400.0
                    // v2.0：带时间部分的日期时间标记 hasTime，导出使用 yyyy-mm-dd hh:mm:ss 样式
                    return ParsedValue(ValueKind.DATE, datePart + frac, false, true)
                }
            }
        }
        return ValueParser.parse(raw)
    }

    /** 公历日期 → Excel 序列值；非法日期返回 null */
    fun serialOf(year: Int, month: Int, day: Int): Int? {
        if (year < 1900 || year > 9999) {
            return null
        }
        if (month < 1 || month > 12) {
            return null
        }
        if (day < 1 || day > 31) {
            return null
        }
        val cal = utcCalendar()
        cal.set(year, month - 1, day, 0, 0, 0)
        val ms = cal.timeInMillis
        // 校验（如 2 月 30 日会被历法自动进位，需回验）
        val check = utcCalendar()
        check.timeInMillis = ms
        if (check.get(Calendar.MONTH) != month - 1 || check.get(Calendar.DAY_OF_MONTH) != day) {
            return null
        }
        val serial = Math.round((ms - ValueParser.EXCEL_EPOCH_MS).toDouble() / 86400000.0).toInt()
        // Excel 1900 日期系统的闰年缺陷：1900-01-01 ~ 1900-02-28 的序列值比真实天数小 1
        // （Excel 把不存在的 1900-02-29 记为 60，1900-03-01 为 61）。
        if (serial in 2..60) {
            return serial - 1
        }
        return serial
    }

    private fun utcCalendar(): GregorianCalendar {
        val cal = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        cal.clear()
        return cal
    }
}

package com.oitx.tableconverter.core.text

import com.oitx.tableconverter.core.model.ParsedValue
import com.oitx.tableconverter.core.model.ValueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 镜像 tests/unit/ValueParser.test.ts（13 个用例，输入与期望值一致）。
 * TS 的 assert.deepEqual(…) 对应 ParsedValue 数据类的结构相等比较。
 */
class ValueParserTest {
    private fun number(num: Double, percent: Boolean = false): ParsedValue =
        ParsedValue(kind = ValueKind.NUMBER, num = num, percent = percent)

    @Test // 纯数字识别
    fun plainNumbers() {
        assertEquals(number(123.0), ValueParser.parse("123"))
        assertEquals(number(3.14), ValueParser.parse("3.14"))
        assertEquals(number(1234.5), ValueParser.parse("1,234.5"))
        assertEquals(number(0.5), ValueParser.parse("0.5"))
    }

    @Test // 货币符号与负数
    fun currencySymbolsAndNegatives() {
        assertEquals(number(12000.0), ValueParser.parse("¥12,000"))
        assertEquals(number(99.9), ValueParser.parse("\$99.9"))
        assertEquals(number(-42.0), ValueParser.parse("-42"))
        assertEquals(number(-500.0), ValueParser.parse("(500)"))
        assertEquals(number(-200.0), ValueParser.parse("（２００）"))
    }

    @Test // 百分比
    fun percentages() {
        assertEquals(number(0.45, percent = true), ValueParser.parse("45%"))
        assertEquals(number(0.125, percent = true), ValueParser.parse("12.5%"))
    }

    @Test // 非数字按文本处理（不猜测）
    fun nonNumbersStayText() {
        assertEquals(ValueKind.TEXT, ValueParser.parse("ABC").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("12,34").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("12a34").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("2024-13-40").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("13:30").kind)
    }

    @Test // ISO 日期
    fun isoDate() {
        val v = ValueParser.parse("2024-01-05")
        assertEquals(ValueKind.DATE, v.kind)
        assertEquals(45296.0, v.num, 0.0) // 2024-01-01 = 45292（Excel 基准）
        assertEquals(45296.0, ValueParser.parse("2024-1-5").num, 0.0)
    }

    @Test // 中文日期
    fun chineseDate() {
        val v = ValueParser.parse("2024年3月8日")
        assertEquals(ValueKind.DATE, v.kind)
        assertEquals(45359.0, v.num, 0.0)
        val v2 = ValueParser.parse("2024年12月")
        assertEquals(ValueKind.DATE, v2.kind)
        assertEquals(45627.0, v2.num, 0.0) // 2024-12-01 的 Excel 序列值
    }

    @Test // 斜杠日期（含日月歧义处理）
    fun slashDates() {
        assertEquals(45296.0, ValueParser.parse("2024/1/5").num, 0.0)
        assertEquals(ValueParser.serialOf(2024, 1, 2)!!.toDouble(), ValueParser.parse("1/2/2024").num, 0.0)
        // 13/2/2024：首段 >12 → 判定"日"在前
        assertEquals(ValueParser.serialOf(2024, 2, 13)!!.toDouble(), ValueParser.parse("13/2/2024").num, 0.0)
    }

    @Test // 日期时间组合
    fun dateTimeCombination() {
        val v = ValueParser.parseWithTime("2024-01-05 12:30")
        assertEquals(ValueKind.DATE, v.kind)
        assertTrue(Math.abs(v.num - (45296 + 0.5208333333333)) < 1e-9)
    }

    @Test // 非法日期回退为文本
    fun invalidDatesFallBackToText() {
        assertEquals(ValueKind.TEXT, ValueParser.parse("2024-02-30").kind)
        assertEquals(ValueKind.TEXT, ValueParser.parse("1899-12-31").kind) // 低于 1900 不接受
    }

    @Test // 全角数字归一化
    fun fullWidthDigits() {
        assertEquals(number(123.0), ValueParser.parse("１２３"))
    }

    @Test // 1900 闰年缺陷处理
    fun excel1900LeapBug() {
        // Excel 中 1900-03-01 = 61
        assertEquals(61, ValueParser.serialOf(1900, 3, 1))
    }

    // ---- 最终审计补充：1900 日期系统与年月歧义 ----

    @Test // Excel 1900 日期系统：1900 年 1~2 月序列值修正
    fun excel1900JanFebSerialAdjustment() {
        assertEquals(1, ValueParser.serialOf(1900, 1, 1)) // Excel 序列 1 = 1900-01-01
        assertEquals(59, ValueParser.serialOf(1900, 2, 28)) // Excel 序列 59 = 1900-02-28
        assertEquals(61, ValueParser.serialOf(1900, 3, 1)) // Excel 跳过不存在的 1900-02-29
        assertEquals(5, ValueParser.serialOf(1900, 1, 5))
    }

    @Test // "2024-01" 这类歧义写法不再被当作年月日期；"2024.1" 是合法小数
    fun ambiguousYearMonthIsNotADate() {
        assertEquals(number(2024.1), ValueParser.parse("2024.1")) // 小数优先于年月猜测
        assertEquals(ValueKind.TEXT, ValueParser.parse("2024-01").kind)
        assertEquals(ValueKind.DATE, ValueParser.parse("2024年1月").kind) // 中文年月仍识别为日期
    }
}

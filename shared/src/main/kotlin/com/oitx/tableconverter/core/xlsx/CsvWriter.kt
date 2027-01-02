package com.oitx.tableconverter.core.xlsx

import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import java.math.BigDecimal
import java.math.RoundingMode

/** 一个工作表对应的 CSV */
data class CsvSheet(val name: String, val data: ByteArray)

/**
 * CSV(Excel) 附加导出（纯 Kotlin，零依赖）。与 HarmonyOS core/xlsx/CsvWriter.ets 一致。
 *   - UTF-8 + BOM：Excel 直接双击打开不乱码
 *   - 含逗号 / 引号 / 换行的文本按 RFC 4180 加引号并转义引号
 *   - 数值输出最短十进制；日期时间输出规范化文本
 */
object CsvWriter {
    val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun buildSheets(wb: WorkbookSpec): List<CsvSheet> {
        return wb.sheets.map { ws -> CsvSheet(ws.name, BOM + buildSheet(ws).toByteArray(Charsets.UTF_8)) }
    }

    /** 单个工作表 → CSV 文本（不含 BOM） */
    fun buildSheet(ws: WorksheetSpec): String {
        val lines = mutableListOf<String>()
        if (ws.title.isNotEmpty()) {
            lines.add(escape(ws.title))
        }
        for (row in ws.rows) {
            lines.add(row.joinToString(",") { cell -> cellText(cell ?: SheetCell("", ValueKind.TEXT, 0.0, false, 1.0, false)) })
        }
        return lines.joinToString("\r\n") + "\r\n"
    }

    fun cellText(cell: SheetCell): String {
        if (cell.kind == ValueKind.NUMBER && cell.num.isFinite()) {
            return numStr(cell.num)
        }
        if (cell.kind == ValueKind.DATE && cell.num.isFinite() && cell.text.isNotEmpty()) {
            return cell.text // GridConverter 已写入规范化日期时间文本
        }
        return escape(cell.text)
    }

    /** RFC 4180：含 , " \\r \\n 时加引号，引号加倍 */
    fun escape(text: String): String {
        return if (Regex("[\",\\r\\n]").containsMatchIn(text)) "\"" + text.replace("\"", "\"\"") + "\"" else text
    }

    /** 数值字符串：整数直接输出，小数四舍五入到 10 位后去尾零（与 XlsxWriter 的 CSV 场景一致） */
    private fun numStr(n: Double): String {
        if (n == Math.floor(n) && !n.isInfinite() && Math.abs(n) < 1e15) {
            return n.toLong().toString()
        }
        return BigDecimal(n).setScale(10, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }
}

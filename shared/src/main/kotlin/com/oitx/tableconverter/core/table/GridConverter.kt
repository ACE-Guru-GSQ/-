package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.MergeRange
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.text.DateTimeParser
import com.oitx.tableconverter.core.text.ValueParser
import java.util.Calendar

/** 列类型强制后的单元格分类结果 */
data class CellKindResult(
    val text: String,
    val kind: ValueKind,
    val num: Double,
    val percent: Boolean,
    val hasTime: Boolean,
    /** 解析失败（保留原文并标低置信） */
    val invalid: Boolean
)

/** 转换选项 */
class ConvertOptions(
    /** 是否导出复核状态为 duplicate 的行（默认 false） */
    var includeDuplicateRows: Boolean = false,
    /** 日期时间缺年份时的参考日期（null = 当前时间） */
    var referenceYear: Int? = null,
    var referenceMonth: Int? = null,
    var referenceDay: Int? = null
)

/**
 * TableGrid → WorksheetSpec 转换器（纯 Kotlin）。与 HarmonyOS core/table/GridConverter.ets 行为一致。
 *
 * v2.0：按列语义类型强制单元格类型：
 *   code / text → 强制 inlineStr 文本（证券编码保留前导 0）
 *   number     → 强制数值，解析失败则保留原文并标低置信
 *   datetime   → 真 Excel 日期序列 + 时间小数（缺年份按参考时间推断）
 *   date       → 真 Excel 日期序列
 * 模板网格中复核状态为 duplicate 的行默认不导出（去重跳过）。
 */
object GridConverter {
    private val CURRENCY_UNIT = Regex("[¥￥\$€£元股]")
    private val NUMBER_BODY = Regex("^\\d+(\\.\\d+)?$")
    private val LEADING_MINUS = Regex("^[-−－]")

    fun toWorksheet(grid: TableGrid, name: String, options: ConvertOptions? = null): WorksheetSpec {
        val opt = options ?: ConvertOptions()
        val colCount = maxOf(grid.colCount, 1)
        val rowCount = maxOf(grid.rowCount, 0)
        val rows = mutableListOf<MutableList<SheetCell?>>()
        val rowDup = mutableListOf<Boolean>()
        for (r in 0 until rowCount) {
            val rowArr = mutableListOf<SheetCell?>()
            for (c in 0 until colCount) {
                rowArr.add(null)
            }
            rows.add(rowArr)
            rowDup.add(false)
        }
        val kinds = columnKinds(grid, colCount)
        val merges = mutableListOf<MergeRange>()
        val now = Calendar.getInstance()
        val refYear = opt.referenceYear ?: now.get(Calendar.YEAR)
        val refMonth = opt.referenceMonth ?: (now.get(Calendar.MONTH) + 1)
        val refDay = opt.referenceDay ?: now.get(Calendar.DAY_OF_MONTH)
        val skipDup = opt.includeDuplicateRows != true && grid.mode == TableMode.TEMPLATE
        for (cell in grid.cells) {
            val r = cell.row
            val c = cell.col
            if (r >= rowCount || c >= colCount) {
                continue
            }
            val parsed = classify(cell, kinds[c], refYear, refMonth, refDay)
            val sc = SheetCell(
                text = parsed.text,
                kind = parsed.kind,
                num = parsed.num,
                percent = parsed.percent,
                conf = cell.conf,
                lowConfidence = cell.lowConfidence || parsed.invalid,
                hasTime = parsed.hasTime
            )
            val existing = rows[r][c]
            if (existing == null || existing.text.isEmpty()) {
                rows[r][c] = sc
            } else {
                // 冲突时保留已有内容（placeCell 阶段已尽量避免）
                if (sc.text.length > existing.text.length) {
                    rows[r][c] = sc
                }
            }
            if (skipDup && cell.review == ReviewState.DUPLICATE) {
                rowDup[r] = true
            }
            if (cell.rowSpan > 1 || cell.colSpan > 1) {
                merges.add(MergeRange(r, c, minOf(r + cell.rowSpan - 1, rowCount - 1), minOf(c + cell.colSpan - 1, colCount - 1)))
            }
        }

        // 残余空白 + 去重行剔除（行号重映射，合并区域同步平移）
        val remap = mutableListOf<Int>()
        val finalRows = mutableListOf<MutableList<SheetCell?>>()
        for (r in 0 until rowCount) {
            if (rowDup[r]) {
                remap.add(-1)
                continue
            }
            remap.add(finalRows.size)
            val rowArr = mutableListOf<SheetCell?>()
            for (c in 0 until colCount) {
                val v = rows[r][c]
                rowArr.add(v ?: SheetCell(text = "", kind = ValueKind.TEXT, num = 0.0, percent = false, conf = 1.0, lowConfidence = false))
            }
            finalRows.add(rowArr)
        }
        val finalMerges = mutableListOf<MergeRange>()
        for (mg in merges) {
            val r1 = remap[mg.r1]
            val r2 = remap[mg.r2]
            if (r1 < 0 || r2 < 0) {
                continue
            }
            finalMerges.add(MergeRange(r1, mg.c1, r2, mg.c2))
        }

        return WorksheetSpec(
            name = name,
            title = grid.title,
            hasHeader = grid.hasHeader,
            rows = finalRows,
            merges = finalMerges,
            colCount = colCount,
            columnKinds = kinds
        )
    }

    /** 各列语义类型：模板网格自带，普通表格为 ""（按通用规则解析） */
    fun columnKinds(grid: TableGrid, colCount: Int): MutableList<String> {
        val kinds = mutableListOf<String>()
        for (c in 0 until colCount) {
            kinds.add(grid.columnKinds.getOrNull(c) ?: "")
        }
        return kinds
    }

    private fun classify(cell: TableCell, kind: String, refYear: Int, refMonth: Int, refDay: Int): CellKindResult {
        val raw = cell.text
        fun fallback(): CellKindResult {
            val p = ValueParser.parseWithTime(raw)
            return CellKindResult(raw, p.kind, p.num, p.percent, p.hasTime, false)
        }
        if (raw.trim().isEmpty() || kind.isEmpty()) {
            return fallback()
        }
        if (kind == "code" || kind == "text") {
            return CellKindResult(raw, ValueKind.TEXT, 0.0, false, false, false)
        }
        if (kind == "number") {
            val n = strictNumber(raw)
            if (n == null) {
                return CellKindResult(raw, ValueKind.TEXT, 0.0, false, false, true)
            }
            return CellKindResult(raw, ValueKind.NUMBER, n, false, false, false)
        }
        if (kind == "datetime" || kind == "date") {
            val dt = DateTimeParser.parse(raw, refYear, refMonth, refDay)
            if (dt == null) {
                val p = ValueParser.parseWithTime(raw)
                if (p.kind == ValueKind.DATE) {
                    return CellKindResult(raw, ValueKind.DATE, p.num, false, kind == "datetime", false)
                }
                return CellKindResult(raw, ValueKind.TEXT, 0.0, false, false, raw.trim().isNotEmpty())
            }
            return CellKindResult(dt.text, ValueKind.DATE, dt.serial, false, kind == "datetime" && dt.hasTime, false)
        }
        return fallback()
    }

    /** 严格数值：货币符号 / 千分位 / 数字内空格 / 括号负数 → number；否则 null */
    fun strictNumber(raw: String): Double? {
        var t = CURRENCY_UNIT.replace(ValueParser.normalize(raw), "").replace(",", "")
        t = com.oitx.tableconverter.core.template.ListLayoutParser.collapseDigitSpaces(t).trim()
        var negative = false
        if (t.length > 2 && t.startsWith("(") && t.endsWith(")")) {
            negative = true
            t = t.substring(1, t.length - 1)
        }
        if (t.length > 1 && (t[0] == '-' || t[0] == '−' || t[0] == '－')) {
            negative = true
            t = t.substring(1)
        } else if (t.length > 1 && t[0] == '+') {
            t = t.substring(1)
        }
        if (!NUMBER_BODY.matches(t)) {
            return null
        }
        val n = t.toDoubleOrNull() ?: return null
        if (n.isInfinite() || n.isNaN()) {
            return null
        }
        return if (negative) -n else n
    }

    /** 网格中低置信度单元格数量 */
    fun lowConfCount(grid: TableGrid): Int {
        return grid.cells.count { it.lowConfidence }
    }
}

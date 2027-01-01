package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.MergeRange
import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.text.ValueParser

/**
 * TableGrid → WorksheetSpec 转换器（纯 Kotlin）。
 * 与 HarmonyOS core/table/GridConverter.ets 行为一致。
 *
 * 负责把还原出的网格转换为 XLSX 生成所需的规格：
 * 数值/日期/百分比在此分类，空白单元格保持真实空白。
 */
object GridConverter {
    /**
     * 转换过程与 TS 一致分两步：先以 null 占位构建行数组，再把残余的 null
     * 替换为空的 SheetCell（text=''，kind=TEXT），因此返回的 rows 中不含 null。
     */
    fun toWorksheet(grid: TableGrid, name: String): WorksheetSpec {
        val colCount = maxOf(grid.colCount, 1)
        val rowCount = maxOf(grid.rowCount, 0)
        val rows = mutableListOf<MutableList<SheetCell?>>()
        for (r in 0 until rowCount) {
            val rowArr = mutableListOf<SheetCell?>()
            for (c in 0 until colCount) {
                rowArr.add(null)
            }
            rows.add(rowArr)
        }
        val merges = mutableListOf<MergeRange>()
        for (cell in grid.cells) {
            val r = cell.row
            val c = cell.col
            if (r >= rowCount || c >= colCount) {
                continue
            }
            val parsed = ValueParser.parseWithTime(cell.text)
            val sc = SheetCell(
                text = cell.text,
                kind = parsed.kind,
                num = parsed.num,
                percent = parsed.percent,
                conf = cell.conf,
                lowConfidence = cell.lowConfidence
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
            if (cell.rowSpan > 1 || cell.colSpan > 1) {
                merges.add(
                    MergeRange(
                        r1 = r,
                        c1 = c,
                        r2 = minOf(r + cell.rowSpan - 1, rowCount - 1),
                        c2 = minOf(c + cell.colSpan - 1, colCount - 1)
                    )
                )
            }
        }

        // 残余空白
        val finalRows = mutableListOf<MutableList<SheetCell?>>()
        for (r in 0 until rowCount) {
            val rowArr = mutableListOf<SheetCell?>()
            for (c in 0 until colCount) {
                val v = rows[r][c]
                if (v == null) {
                    rowArr.add(SheetCell(text = "", kind = ValueKind.TEXT, num = 0.0, percent = false, conf = 1.0, lowConfidence = false))
                } else {
                    rowArr.add(v)
                }
            }
            finalRows.add(rowArr)
        }

        return WorksheetSpec(
            name = name,
            title = grid.title,
            hasHeader = grid.hasHeader,
            rows = finalRows,
            merges = merges,
            colCount = colCount
        )
    }

    /** 网格中低置信度单元格数量 */
    fun lowConfCount(grid: TableGrid): Int {
        var n = 0
        for (cell in grid.cells) {
            if (cell.lowConfidence) {
                n++
            }
        }
        return n
    }
}

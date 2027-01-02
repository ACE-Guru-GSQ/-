package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.FieldConflict
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode

/** 复核统计 */
data class ReviewCounts(
    val ok: Int,
    val pending: Int,
    val mismatch: Int,
    val duplicate: Int,
    val inferred: Int,
    /** 参与统计的数据行数（不含表头） */
    val rows: Int
)

/**
 * 导入预览态 / 复核队列纯函数（纯 Kotlin）。与 HarmonyOS core/table/ReviewOps.ets 一致。
 *  - 跨网格去重：多张截图（含重叠的长截图）之间重复的成交行标记 duplicate
 *  - 复核统计 / 导出门禁（列冲突未解决不得导出）/ 冲突解决
 */
object ReviewOps {
    val REVIEW_STATES = listOf(ReviewState.OK, ReviewState.PENDING, ReviewState.MISMATCH, ReviewState.DUPLICATE, ReviewState.INFERRED)

    fun reviewLabel(state: String): String = when (state) {
        ReviewState.PENDING -> "待处理"
        ReviewState.MISMATCH -> "对账不符"
        ReviewState.DUPLICATE -> "去重跳过"
        ReviewState.INFERRED -> "年份推断"
        else -> "正常"
    }

    /** 某行的复核状态（以首个带状态的单元格为准；普通表格返回 ""） */
    fun rowState(grid: TableGrid, row: Int): String {
        return grid.cells.firstOrNull { it.row == row && it.review.isNotEmpty() }?.review ?: ""
    }

    fun counts(grid: TableGrid): ReviewCounts {
        var ok = 0
        var pending = 0
        var mismatch = 0
        var duplicate = 0
        var inferred = 0
        var rows = 0
        val start = if (grid.hasHeader) 1 else 0
        for (r in start until grid.rowCount) {
            val st = rowState(grid, r)
            if (st.isEmpty()) {
                continue
            }
            rows++
            when (st) {
                ReviewState.PENDING -> pending++
                ReviewState.MISMATCH -> mismatch++
                ReviewState.DUPLICATE -> duplicate++
                ReviewState.INFERRED -> inferred++
                else -> ok++
            }
        }
        return ReviewCounts(ok, pending, mismatch, duplicate, inferred, rows)
    }

    /** 跨网格去重：返回新网格列表（不修改入参）；仅处理模板网格 */
    fun dedupAcrossGrids(grids: List<TableGrid>): DedupResult {
        val out = mutableListOf<TableGrid>()
        val seen = mutableListOf<String>()
        var duplicates = 0
        for (g in grids) {
            if (g.mode != TableMode.TEMPLATE) {
                out.add(g)
                continue
            }
            val copy = g.copy(
                cells = g.cells.map { it.copy() }.toMutableList(),
                warnings = g.warnings,
                columnKinds = g.columnKinds,
                conflicts = g.conflicts
            )
            for (r in 1 until g.rowCount) {
                val key = rowKey(g, r)
                if (key.isEmpty()) {
                    continue
                }
                val idx = seen.indexOf(key)
                if (idx >= 0) {
                    duplicates++
                    for (cell in copy.cells) {
                        if (cell.row == r) {
                            cell.review = ReviewState.DUPLICATE
                            if (cell.col == 0) {
                                cell.reviewNote = (if (cell.reviewNote.isEmpty()) "" else cell.reviewNote + "；") + "与其他截图中的记录重复，去重跳过"
                            }
                        }
                    }
                } else {
                    seen.add(key)
                }
            }
            out.add(copy)
        }
        return DedupResult(out, duplicates)
    }

    data class DedupResult(val grids: List<TableGrid>, val duplicates: Int)

    /** 行去重键：全部单元格文本（表头行或含空格的行返回 ""） */
    private fun rowKey(grid: TableGrid, row: Int): String {
        val parts = mutableListOf<String>()
        for (c in 0 until grid.colCount) {
            val text = grid.cells.firstOrNull { it.row == row && it.col == c }?.text ?: ""
            if (text.isEmpty()) {
                return ""
            }
            parts.add(text)
        }
        return parts.joinToString("|")
    }

    /** 导出门禁：存在未解决列冲突的网格说明；空列表表示允许导出 */
    fun exportBlockers(grids: List<TableGrid>): List<String> {
        val out = mutableListOf<String>()
        for (i in grids.indices) {
            for (c in grids[i].conflicts) {
                out.add("第 ${i + 1} 张图片的「${fieldLabel(c.field)}」列冲突未解决（${c.candidates.joinToString(" / ")}），请先选定一列")
            }
        }
        return out
    }

    /** 解决列冲突：移除该字段的冲突标记并返回选定结果（设备层持久化后重新识别时作为 chosen 传入） */
    fun resolveConflict(grid: TableGrid, field: String, header: String): ResolveResult {
        val remaining = grid.conflicts.filter { it.field != field }
        val copy = grid.copy(conflicts = remaining.toMutableList())
        return ResolveResult(copy, FieldConflict(field, mutableListOf(header)))
    }

    data class ResolveResult(val grid: TableGrid, val selected: FieldConflict)

    fun fieldLabel(field: String): String = when (field) {
        "datetime" -> "成交日期"
        "code" -> "证券编码"
        "name" -> "证券名称"
        "price" -> "价格"
        "qty" -> "数量"
        "amount" -> "成交额"
        "netAmount" -> "发生金额"
        "direction" -> "方向"
        else -> field
    }
}

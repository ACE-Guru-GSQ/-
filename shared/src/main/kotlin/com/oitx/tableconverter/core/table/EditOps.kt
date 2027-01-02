package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode

/**
 * 表格编辑纯函数集（纯 Kotlin，可单元测试）。
 * 与 HarmonyOS core/table/EditOps.ets 行为一致。
 *
 * 编辑界面持有不可变副本并调用这些函数生成新网格，
 * 配合快照栈实现撤销/恢复。所有函数都不会修改传入的网格：
 * 返回的网格（及其单元格）均为新实例。
 */
object EditOps {
    fun clone(grid: TableGrid): TableGrid {
        val cells = mutableListOf<TableCell>()
        for (c in grid.cells) {
            // v2.0：复核状态 / 方向等元数据随克隆保留
            cells.add(c.copy())
        }
        val warnings = mutableListOf<String>()
        for (w in grid.warnings) {
            warnings.add(w)
        }
        return TableGrid(
            rowCount = grid.rowCount,
            colCount = grid.colCount,
            cells = cells,
            hasHeader = grid.hasHeader,
            title = grid.title,
            mode = grid.mode,
            warnings = warnings,
            templateId = grid.templateId,
            columnKinds = grid.columnKinds.toMutableList(),
            conflicts = grid.conflicts.map { it.copy(candidates = it.candidates.toMutableList()) }.toMutableList()
        )
    }

    /** 找到覆盖 (r,c) 的单元格（考虑跨行跨列，返回原点） */
    fun coveringCell(grid: TableGrid, r: Int, c: Int): TableCell? {
        for (cell in grid.cells) {
            if (r >= cell.row && r < cell.row + cell.rowSpan && c >= cell.col && c < cell.col + cell.colSpan) {
                return cell
            }
        }
        return null
    }

    fun setCellText(grid: TableGrid, r: Int, c: Int, text: String): TableGrid {
        val g = EditOps.clone(grid)
        val target = EditOps.coveringCell(g, r, c)
        if (target == null) {
            g.cells.add(TableCell(row = r, col = c, rowSpan = 1, colSpan = 1, text = text, conf = 1.0, lowConfidence = false))
            if (r + 1 > g.rowCount) {
                g.rowCount = r + 1
            }
            if (c + 1 > g.colCount) {
                g.colCount = c + 1
            }
        } else {
            target.text = text
            target.lowConfidence = false // 人工修正后取消低置信标记
            // v2.0：人工修正即视为已复核；对账不符 / 待处理状态清除（重复标记保留，由去重逻辑维护）
            if (target.review.isNotEmpty() && target.review != com.oitx.tableconverter.core.model.ReviewState.DUPLICATE) {
                target.review = com.oitx.tableconverter.core.model.ReviewState.OK
                target.reviewNote = ""
            }
        }
        return g
    }

    fun clearCell(grid: TableGrid, r: Int, c: Int): TableGrid {
        return EditOps.setCellText(grid, r, c, "")
    }

    fun insertRow(grid: TableGrid, at: Int): TableGrid {
        val g = EditOps.clone(grid)
        val pos = maxOf(0, minOf(at, g.rowCount))
        for (cell in g.cells) {
            if (cell.row >= pos) {
                cell.row += 1
            }
        }
        g.cells.add(TableCell(row = pos, col = 0, rowSpan = 1, colSpan = 1, text = "", conf = 1.0, lowConfidence = false))
        g.rowCount += 1
        if (g.colCount == 0) {
            g.colCount = 1
        }
        return g
    }

    fun deleteRow(grid: TableGrid, at: Int): TableGrid {
        if (grid.rowCount <= 1) {
            return EditOps.clone(grid)
        }
        val g = EditOps.clone(grid)
        val survivors = mutableListOf<TableCell>()
        for (cell in g.cells) {
            if (cell.row + cell.rowSpan - 1 < at) {
                survivors.add(cell)
            } else if (cell.row > at) {
                cell.row -= 1
                survivors.add(cell)
            } else if (cell.row == at && cell.rowSpan == 1) {
                // 被删除行上的普通单元格：丢弃
            } else {
                // 跨行单元格：压缩
                if (cell.row == at) {
                    cell.row = maxOf(0, cell.row - 0) // 与 TS 一致（恒等于原值，保留以对应原逻辑）
                    cell.rowSpan -= 1
                    if (cell.rowSpan >= 1) {
                        survivors.add(cell)
                    }
                } else {
                    cell.rowSpan -= 1
                    survivors.add(cell)
                }
            }
        }
        g.cells = survivors
        g.rowCount -= 1
        return g
    }

    fun insertCol(grid: TableGrid, at: Int): TableGrid {
        val g = EditOps.clone(grid)
        val pos = maxOf(0, minOf(at, g.colCount))
        for (cell in g.cells) {
            if (cell.col >= pos) {
                cell.col += 1
            }
        }
        g.cells.add(TableCell(row = 0, col = pos, rowSpan = 1, colSpan = 1, text = "", conf = 1.0, lowConfidence = false))
        g.colCount += 1
        if (g.rowCount == 0) {
            g.rowCount = 1
        }
        return g
    }

    fun deleteCol(grid: TableGrid, at: Int): TableGrid {
        if (grid.colCount <= 1) {
            return EditOps.clone(grid)
        }
        val g = EditOps.clone(grid)
        val survivors = mutableListOf<TableCell>()
        for (cell in g.cells) {
            if (cell.col + cell.colSpan - 1 < at) {
                survivors.add(cell)
            } else if (cell.col > at) {
                cell.col -= 1
                survivors.add(cell)
            } else if (cell.col == at && cell.colSpan == 1) {
                // 被删除列上的普通单元格：丢弃
            } else {
                if (cell.col == at) {
                    cell.colSpan -= 1
                    if (cell.colSpan >= 1) {
                        survivors.add(cell)
                    }
                } else {
                    cell.colSpan -= 1
                    survivors.add(cell)
                }
            }
        }
        g.cells = survivors
        g.colCount -= 1
        return g
    }

    /** 合并 r1..r2 行 × c1..c2 列组成的矩形区域（含范围内原点单元格内容合并） */
    fun mergeRange(grid: TableGrid, r1: Int, c1: Int, r2: Int, c2: Int): TableGrid {
        val top = minOf(r1, r2)
        val bottom = maxOf(r1, r2)
        val left = minOf(c1, c2)
        val right = maxOf(c1, c2)
        val g = EditOps.clone(grid)
        var origin = EditOps.coveringCell(g, top, left)
        if (origin == null) {
            val cell = TableCell(row = top, col = left, rowSpan = 1, colSpan = 1, text = "", conf = 1.0, lowConfidence = false)
            g.cells.add(cell)
            origin = cell
        }
        if (top < origin.row || left < origin.col) {
            // 原点被别的合并块覆盖：拒绝（避免破坏现有合并）。
            // 与 TS 一致：直接返回传入的原网格（未做任何修改）
            return grid
        }
        if (bottom > origin.row + origin.rowSpan - 1 || right > origin.col + origin.colSpan - 1) {
            origin.rowSpan = bottom - origin.row + 1
            origin.colSpan = right - origin.col + 1
        }
        // 吸收被覆盖的其他单元格
        val kept = mutableListOf<TableCell>()
        for (cell in g.cells) {
            if (cell === origin) {
                kept.add(cell)
                continue
            }
            val covered = cell.row >= top && cell.row + cell.rowSpan - 1 <= bottom
                && cell.col >= left && cell.col + cell.colSpan - 1 <= right
            if (covered) {
                if (origin.text.isEmpty() && cell.text.isNotEmpty()) {
                    origin.text = cell.text
                } else if (origin.text.isNotEmpty() && cell.text.isNotEmpty()) {
                    origin.text = origin.text + " " + cell.text
                }
            } else {
                kept.add(cell)
            }
        }
        g.cells = kept
        return g
    }

    fun splitCell(grid: TableGrid, r: Int, c: Int): TableGrid {
        val g = EditOps.clone(grid)
        val target = EditOps.coveringCell(g, r, c)
        if (target != null && (target.rowSpan > 1 || target.colSpan > 1)) {
            target.rowSpan = 1
            target.colSpan = 1
        }
        return g
    }

    fun toggleHeader(grid: TableGrid): TableGrid {
        val g = EditOps.clone(grid)
        g.hasHeader = !g.hasHeader
        return g
    }

    fun setTitle(grid: TableGrid, title: String): TableGrid {
        val g = EditOps.clone(grid)
        g.title = title
        return g
    }

    /** 列宽估算（字符视觉宽 → px），供编辑界面使用 */
    fun defaultColWidth(grid: TableGrid, col: Int): Int {
        var maxLen = 4
        for (cell in grid.cells) {
            if (cell.col == col) {
                val len = EditOps.visualLen(cell.text)
                if (len > maxLen) {
                    maxLen = len
                }
            }
        }
        return maxOf(64, minOf(260, maxLen * 14 + 28))
    }

    /** 视觉宽度：CJK 与全角字符按 2 计（按码点遍历，与 TS 的 for...of 一致） */
    fun visualLen(text: String): Int {
        var n = 0
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            if (code > 0x2E7F) {
                n += 2
            } else {
                n += 1
            }
            i += Character.charCount(code)
        }
        return n
    }
}

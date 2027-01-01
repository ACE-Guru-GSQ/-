package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 镜像 tests/unit/EditOps.test.ts（9 个用例，输入与期望值一致）。
 */
class EditOpsTest {
    private companion object {
        fun cell(row: Int, col: Int, rowSpan: Int = 1, colSpan: Int = 1, text: String, conf: Double = 1.0, low: Boolean = false): TableCell =
            TableCell(row = row, col = col, rowSpan = rowSpan, colSpan = colSpan, text = text, conf = conf, lowConfidence = low)

        fun makeGrid(): TableGrid {
            // 3x3：第 2 行 0~1 列合并
            val cells = mutableListOf(
                cell(0, 0, text = "甲"),
                cell(0, 1, text = "乙"),
                cell(0, 2, text = "丙"),
                cell(1, 0, colSpan = 2, text = "合并块"),
                cell(1, 2, text = "X"),
                cell(2, 0, text = "A3"),
                cell(2, 1, text = "B3"),
                cell(2, 2, text = "C3")
            )
            return TableGrid(
                rowCount = 3, colCount = 3, cells = cells, hasHeader = true,
                title = "", mode = TableMode.LINES, warnings = mutableListOf()
            )
        }

        fun textAt(g: TableGrid, r: Int, c: Int): String {
            val cell = EditOps.coveringCell(g, r, c)
            return cell?.text ?: "<void>"
        }
    }

    @Test // 单元格编辑与低置信取消
    fun setCellTextClearsLowConfidence() {
        var g = makeGrid()
        g.cells[5] = cell(2, 0, text = "A3", conf = 0.5, low = true)
        g = EditOps.setCellText(g, 2, 0, "人工修正")
        assertEquals("人工修正", textAt(g, 2, 0))
        val target = EditOps.coveringCell(g, 2, 0)
        assertFalse(target!!.lowConfidence) // 人工修正后取消高亮
    }

    @Test // 插入行与删除行
    fun insertAndDeleteRow() {
        var g = makeGrid()
        g = EditOps.insertRow(g, 1)
        assertEquals(4, g.rowCount)
        assertEquals("X", textAt(g, 2, 2)) // 原第 2 行下移
        assertEquals("甲", textAt(g, 0, 0))
        g = EditOps.deleteRow(g, 1)
        assertEquals(3, g.rowCount)
        assertEquals("X", textAt(g, 1, 2))
    }

    @Test // 删除行时压缩跨行合并
    fun deleteRowCompressesRowSpan() {
        var g = makeGrid()
        // 把第 1 行合并块扩展为跨 1~2 行
        g = EditOps.mergeRange(g, 1, 0, 2, 1)
        var target = EditOps.coveringCell(g, 1, 0)
        assertEquals(2, target!!.rowSpan)
        g = EditOps.deleteRow(g, 1)
        target = EditOps.coveringCell(g, 1, 0)
        assertEquals(1, target!!.rowSpan)
    }

    @Test // 插入列与删除列
    fun insertAndDeleteCol() {
        var g = makeGrid()
        g = EditOps.insertCol(g, 1)
        assertEquals(4, g.colCount)
        assertEquals("", textAt(g, 0, 1)) // 新空列
        assertEquals("乙", textAt(g, 0, 2))
        g = EditOps.deleteCol(g, 1)
        assertEquals(3, g.colCount)
        assertEquals("乙", textAt(g, 0, 1))
    }

    @Test // 删除列时压缩跨列合并
    fun deleteColCompressesColSpan() {
        var g = makeGrid()
        g = EditOps.deleteCol(g, 1) // 删除合并块的第二列
        val target = EditOps.coveringCell(g, 1, 0)
        assertEquals(1, target!!.colSpan)
        assertEquals("合并块", target.text)
    }

    @Test // 合并与拆分
    fun mergeAndSplit() {
        var g = makeGrid()
        g = EditOps.mergeRange(g, 2, 0, 2, 1) // A3+B3 → 合并
        val merged = EditOps.coveringCell(g, 2, 0)
        assertEquals(2, merged!!.colSpan)
        assertEquals("A3 B3", merged.text) // 内容保留
        g = EditOps.splitCell(g, 2, 0)
        val after = EditOps.coveringCell(g, 2, 0)
        assertEquals(1, after!!.colSpan)
        assertEquals("A3 B3", textAt(g, 2, 0))
    }

    @Test // 清空单元格
    fun clearCell() {
        val g = EditOps.clearCell(makeGrid(), 0, 0)
        assertEquals("", textAt(g, 0, 0))
    }

    @Test // 不可变性：原网格不被修改
    fun immutability() {
        val original = makeGrid()
        // TS 用 JSON.stringify 快照；这里用独立构造的结构相等副本做快照
        val snapshot = makeGrid()
        assertEquals(snapshot, original)
        EditOps.insertRow(original, 1)
        EditOps.mergeRange(original, 0, 0, 1, 1)
        EditOps.setCellText(original, 2, 2, "改")
        assertEquals(snapshot, original)
    }

    @Test // 表头切换与标题设置
    fun toggleHeaderAndSetTitle() {
        var g = makeGrid()
        assertEquals(true, g.hasHeader)
        g = EditOps.toggleHeader(g)
        assertEquals(false, g.hasHeader)
        g = EditOps.setTitle(g, "测试标题")
        assertEquals("测试标题", g.title)
    }
}

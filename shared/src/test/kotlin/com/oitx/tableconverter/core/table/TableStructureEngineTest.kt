package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.model.ValueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 镜像 tests/unit/TableStructureEngine.test.ts（8 个用例，输入与期望值一致）。
 */
class TableStructureEngineTest {
    private companion object {
        /** 与 TS 测试的 item() 助手一致 */
        fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double, conf: Double = 1.0): TextItem =
            TextItem(text = text, box = Box(x0 = x0, y0 = y0, x1 = x1, y1 = y1), conf = conf)

        /** 与 TS 测试的 cellAt() 助手一致 */
        fun cellAt(grid: TableGrid, r: Int, c: Int): String {
            val cell = EditOps.coveringCell(grid, r, c)
            return cell?.text ?: "<void>"
        }

        fun flowTable(): List<TextItem> = listOf(
            item("姓名", 50.0, 100.0, 150.0, 130.0),
            item("数量", 400.0, 100.0, 500.0, 130.0),
            item("金额", 800.0, 100.0, 920.0, 130.0),
            item("张三", 50.0, 145.0, 140.0, 175.0),
            item("10", 400.0, 145.0, 460.0, 175.0),
            item("1200.50", 800.0, 145.0, 900.0, 175.0),
            item("李四", 50.0, 190.0, 140.0, 220.0),
            item("5", 400.0, 190.0, 460.0, 220.0),
            item("300", 800.0, 190.0, 880.0, 220.0),
            item("王五", 50.0, 235.0, 140.0, 265.0),
            item("88", 800.0, 235.0, 880.0, 265.0) // 第二列为真实空白单元格
        )
    }

    @Test // 无框表格：行列还原与空白单元格
    fun flowRowsColsAndBlankCells() {
        val grids = TableStructureEngine.buildFromFlow(flowTable(), 1000, 500)
        assertEquals(1, grids.size)
        val g = grids[0]
        assertEquals(4, g.rowCount)
        assertEquals(3, g.colCount)
        assertEquals(TableMode.FLOW, g.mode)
        assertTrue(g.hasHeader) // 首行无数字，其余有
        assertEquals("姓名", cellAt(g, 0, 0))
        assertEquals("1200.50", cellAt(g, 1, 2))
        assertEquals("李四", cellAt(g, 2, 0))
        assertEquals("", cellAt(g, 3, 1)) // 空白单元格真实还原
        assertEquals("88", cellAt(g, 3, 2))
    }

    @Test // 无框表格：标题识别
    fun flowTitleDetection() {
        val items = listOf(item("销售统计表", 50.0, 20.0, 260.0, 45.0)) + flowTable()
        val grids = TableStructureEngine.buildFromFlow(items, 1000, 500)
        assertEquals(1, grids.size)
        assertEquals("销售统计表", grids[0].title)
    }

    @Test // 无框表格：一图两表自动拆分
    fun flowSplitsTwoTables() {
        val items = listOf(
            item("名称", 50.0, 100.0, 150.0, 130.0),
            item("数量", 400.0, 100.0, 500.0, 130.0),
            item("苹果", 50.0, 145.0, 140.0, 175.0),
            item("10", 400.0, 145.0, 460.0, 175.0),
            // 大空隙（230 → 400，超过 1.8 倍行高 54）
            item("月份", 50.0, 400.0, 150.0, 430.0),
            item("金额", 400.0, 400.0, 500.0, 430.0),
            item("一月", 50.0, 445.0, 140.0, 475.0),
            item("999", 400.0, 445.0, 460.0, 475.0)
        )
        val grids = TableStructureEngine.buildFromFlow(items, 1000, 600)
        assertEquals(2, grids.size)
        assertEquals(2, grids[0].rowCount)
        assertEquals(2, grids[1].rowCount)
        assertEquals("999", cellAt(grids[1], 1, 1))
    }

    @Test // 边框模式：网格归属与合并单元格
    fun linesCellPlacementAndMergedCell() {
        val items = listOf(
            item("甲", 120.0, 110.0, 180.0, 140.0),
            item("乙", 320.0, 110.0, 380.0, 140.0),
            item("丙", 520.0, 110.0, 580.0, 140.0),
            item("跨列合并", 120.0, 210.0, 480.0, 240.0),
            item("A3", 120.0, 310.0, 180.0, 340.0),
            item("B3", 320.0, 310.0, 380.0, 340.0),
            item("C3", 520.0, 310.0, 580.0, 340.0)
        )
        val lines = GridLines(mutableListOf(100, 300, 500, 700), mutableListOf(100, 200, 300, 400))
        val grids = TableStructureEngine.buildFromLines(items, lines, 800, 500)
        assertEquals(1, grids.size)
        val g = grids[0]
        assertEquals(TableMode.LINES, g.mode)
        assertEquals(3, g.rowCount)
        assertEquals(3, g.colCount)
        assertEquals("乙", cellAt(g, 0, 1))
        // 合并单元格：第 2 行第 1~2 列
        val origin = EditOps.coveringCell(g, 1, 0)
        assertNotNull(origin)
        assertEquals("跨列合并", origin!!.text)
        assertEquals(2, origin.colSpan)
        val right = EditOps.coveringCell(g, 1, 1)
        assertSame(origin, right) // 同一合并块
        assertEquals("C3", cellAt(g, 2, 2))
    }

    @Test // 边框模式：标题识别
    fun linesTitleDetection() {
        val items = listOf(
            item("员工信息", 150.0, 40.0, 400.0, 70.0),
            item("姓名", 120.0, 110.0, 180.0, 140.0),
            item("年龄", 320.0, 110.0, 380.0, 140.0),
            item("张三", 120.0, 210.0, 180.0, 240.0),
            item("30", 320.0, 210.0, 380.0, 240.0)
        )
        val lines = GridLines(mutableListOf(100, 300, 500), mutableListOf(100, 200, 300))
        val grids = TableStructureEngine.buildFromLines(items, lines, 600, 400)
        assertEquals(1, grids.size)
        assertEquals("员工信息", grids[0].title)
        assertTrue(grids[0].hasHeader)
    }

    @Test // 线条不足时退化为无框模式
    fun insufficientLinesFallBackToFlow() {
        val lines = GridLines(mutableListOf(100), mutableListOf(100, 200))
        val grids = TableStructureEngine.buildFromLines(flowTable(), lines, 1000, 500)
        assertEquals(1, grids.size)
        assertEquals(TableMode.FLOW, grids[0].mode)
        assertEquals(4, grids[0].rowCount)
    }

    @Test // 低置信度标记
    fun lowConfidenceMarking() {
        val items = listOf(
            item("姓名", 50.0, 100.0, 150.0, 130.0),
            item("数量", 400.0, 100.0, 500.0, 130.0),
            item("张三", 50.0, 145.0, 140.0, 175.0, 0.55), // 低置信度
            item("9", 400.0, 145.0, 460.0, 175.0)
        )
        val grids = TableStructureEngine.buildFromFlow(items, 1000, 300)
        assertEquals(1, grids.size)
        val lowCells = grids[0].cells.filter { it.lowConfidence }
        assertEquals(1, lowCells.size)
        assertEquals("张三", lowCells[0].text)
        assertTrue(grids[0].warnings.any { it.indexOf("置信度") >= 0 })
    }

    @Test // 网格 → 工作表：数值类型分类
    fun gridToWorksheetValueKinds() {
        val grids = TableStructureEngine.buildFromFlow(flowTable(), 1000, 500)
        val ws = GridConverter.toWorksheet(grids[0], "测试")
        assertEquals(3, ws.colCount)
        assertEquals(ValueKind.NUMBER, ws.rows[1][2]!!.kind)
        assertEquals(1200.5, ws.rows[1][2]!!.num, 0.0)
        assertEquals(ValueKind.NUMBER, ws.rows[2][1]!!.kind)
        assertEquals(5.0, ws.rows[2][1]!!.num, 0.0)
        assertEquals(ValueKind.TEXT, ws.rows[0][0]!!.kind)
        assertEquals("", ws.rows[3][1]!!.text) // 空白保持空白
    }
}

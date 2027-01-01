package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.ExportMode
import com.oitx.tableconverter.core.model.ExportOptions
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TextItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 镜像 tests/integration/Pipeline.test.ts 中的多图规划部分（仅规划器，不含 XLSX 生成与 Python 交叉验证）：
 *  - perImageSheets：两张图片 → 一个工作簿两个工作表
 *  - mergedSheet：列数不同时回退为每图一表
 *  - mergedSheet：相同结构合并成功（11 行）
 *  - separateFiles：文件命名
 * 无框表格输入与 TS 测试一样由 TableStructureEngine.buildFromFlow 从同一组合成 OCR 条目还原。
 */
class MultiImagePlannerTest {
    private companion object {
        /** 与 TS 测试的 item() 助手一致 */
        fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double, conf: Double = 1.0): TextItem =
            TextItem(text = text, box = Box(x0 = x0, y0 = y0, x1 = x1, y1 = y1), conf = conf)

        /** 模拟一张"月度销售报表"的 OCR 输出（无框表格 + 标题 + 空白格 + 货币/日期/百分比） */
        fun salesReport(): List<TextItem> {
            val cols = listOf(60, 300, 560, 820)
            val colW = 200
            val rows = listOf(100, 180, 260, 340, 420)
            val data = listOf(
                listOf("产品", "单价", "折扣率", "销售额"),
                listOf("笔记本电脑", "6,999", "15%", "¥209,970"),
                listOf("无线鼠标", "129", "20%", "¥12,642"),
                listOf("机械键盘", "", "10%", "¥5,310"),
                listOf("显示器", "1,599", "8%", "¥127,920")
            )
            val items = mutableListOf(item("2024年第一季度销售报表", 60.0, 30.0, 400.0, 58.0))
            for (r in data.indices) {
                for (c in data[r].indices) {
                    val text = data[r][c]
                    if (text.isEmpty()) {
                        continue
                    }
                    val y0 = rows[r]
                    val x1 = cols[c] + colW * (if (text.length > 8) 1.3 else 0.6)
                    items.add(item(text, cols[c].toDouble(), y0.toDouble(), x1, (y0 + 30).toDouble(), if (r == 0) 1.0 else 0.95))
                }
            }
            return items
        }

        fun salesGrid(): TableGrid = TableStructureEngine.buildFromFlow(salesReport(), 1100, 520).single()
    }

    @Test // 导出规划：两张图片 → 一个工作簿两个工作表
    fun perImageSheets() {
        val grids = TableStructureEngine.buildFromFlow(salesReport(), 1100, 520)
        assertEquals(1, grids.size)
        val g = grids[0]
        assertEquals(5, g.rowCount)
        assertEquals(4, g.colCount)
        assertEquals("2024年第一季度销售报表", g.title)
        assertTrue(g.hasHeader)

        val secondGrid = TableStructureEngine.buildFromFlow(salesReport(), 1100, 520)
        val opt = ExportOptions(mode = ExportMode.PER_IMAGE_SHEETS, baseName = "销售报表")
        val workbooks = MultiImagePlanner.plan(listOf(g, secondGrid[0]), listOf("一月", "二月"), opt)
        assertEquals(1, workbooks.size)
        assertEquals(2, workbooks[0].sheets.size)
        assertEquals("一月", workbooks[0].sheets[0].name)
        assertEquals("二月", workbooks[0].sheets[1].name)
    }

    @Test // 列数不同时拒绝强行合并（构造一个 2 列表格与 4 列表格对比）
    fun mergedSheetFallsBackWhenColCountsDiffer() {
        val g = salesGrid()
        val narrowGrid = TableStructureEngine.buildFromFlow(
            listOf(
                item("姓名", 50.0, 100.0, 150.0, 130.0), item("数值", 400.0, 100.0, 500.0, 130.0),
                item("甲", 50.0, 145.0, 140.0, 175.0), item("1", 400.0, 145.0, 460.0, 175.0)
            ),
            600, 250
        )
        assertEquals(1, narrowGrid.size)
        assertEquals(2, narrowGrid[0].colCount)
        val narrow = MultiImagePlanner.plan(listOf(g, narrowGrid[0]), listOf("a", "b"), ExportOptions(ExportMode.MERGED_SHEET, "合并"))
        assertEquals(1, narrow.size) // 回退后仍是单工作簿
        assertEquals(2, narrow[0].sheets.size) // 回退为每图一表
        assertTrue(narrow[0].warnings.any { it.indexOf("回退") >= 0 })
    }

    @Test // 相同结构合并成功
    fun mergedSheetSuccess() {
        val g = salesGrid()
        val second = salesGrid()
        val merged = MultiImagePlanner.plan(listOf(g, second), listOf("a", "b"), ExportOptions(ExportMode.MERGED_SHEET, "合并"))
        assertEquals(1, merged.size)
        assertEquals(11, merged[0].sheets[0].rows.size) // 5+5+1 分隔行
    }

    @Test // 分文件导出
    fun separateFilesNaming() {
        val g = salesGrid()
        val second = salesGrid()
        val sep = MultiImagePlanner.plan(listOf(g, second), listOf("一月", "二月"), ExportOptions(ExportMode.SEPARATE_FILES, "销售报表"))
        assertEquals(2, sep.size)
        assertEquals("销售报表_01.xlsx", sep[0].fileName)
        assertEquals("销售报表_02.xlsx", sep[1].fileName)
    }
}

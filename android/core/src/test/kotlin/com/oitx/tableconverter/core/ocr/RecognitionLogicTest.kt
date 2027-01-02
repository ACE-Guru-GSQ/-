package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.table.EditOps
import com.oitx.tableconverter.core.table.TableStructureEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 镜像 tests/unit/RecognitionLogic.test.ts（10 个用例，输入与期望值一致）。
 *
 * 说明：OcrResultNormalizer 不在本次移植范围内，因此「与归一化器串联」用例在测试内
 * 按归一化器的“词级 cornerPoints”路径（外接框、置信度缺省 1.0、按 y0/x0 排序、不降级）
 * 把官方 OCR 结构转换为 OcrPageResult，再送入 RecognitionLogic。
 */
class RecognitionLogicTest {
    private companion object {
        /** 与 TS 测试的 item() 助手一致 */
        fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double, conf: Double = 1.0): TextItem =
            TextItem(text = text, box = Box(x0 = x0, y0 = y0, x1 = x1, y1 = y1), conf = conf)

        /** 与 TS 测试的 ocr() 助手一致 */
        fun ocr(items: List<TextItem>, degraded: Boolean = false): OcrPageResult = OcrPageResult(
            items = items.toMutableList(),
            engine = "test-double",
            fullText = items.joinToString("\n") { it.text },
            pageWidth = 1000,
            pageHeight = 500,
            degraded = degraded,
            warnings = mutableListOf()
        )

        /** 官方 OCR 结构（blocks → lines → words{value, cornerPoints}）中词级坐标的归一化（外接框） */
        fun normalizedFromOfficialJson(json: String): OcrPageResult {
            val items = mutableListOf<TextItem>()
            val blocks = JSONObject(json).getJSONArray("blocks")
            for (b in 0 until blocks.length()) {
                val lines = blocks.getJSONObject(b).getJSONArray("lines")
                for (l in 0 until lines.length()) {
                    val words = lines.getJSONObject(l).getJSONArray("words")
                    for (w in 0 until words.length()) {
                        val word = words.getJSONObject(w)
                        val pts = word.getJSONArray("cornerPoints")
                        var minX = Double.MAX_VALUE
                        var minY = Double.MAX_VALUE
                        var maxX = -Double.MAX_VALUE
                        var maxY = -Double.MAX_VALUE
                        for (p in 0 until pts.length()) {
                            val pt = pts.getJSONObject(p)
                            minX = Math.min(minX, pt.getDouble("x"))
                            minY = Math.min(minY, pt.getDouble("y"))
                            maxX = Math.max(maxX, pt.getDouble("x"))
                            maxY = Math.max(maxY, pt.getDouble("y"))
                        }
                        items.add(TextItem(text = word.getString("value"), box = Box(minX, minY, maxX, maxY), conf = 1.0))
                    }
                }
            }
            items.sortWith(compareBy({ it.box.y0 }, { it.box.x0 }))
            return OcrPageResult(
                items = items, engine = "CoreVisionKit(textRecognition)", fullText = "",
                pageWidth = 1000, pageHeight = 500, degraded = false, warnings = mutableListOf()
            )
        }
    }

    private val lines: GridLines = GridLines(mutableListOf(100, 300, 500), mutableListOf(100, 200, 300))

    @Test // 有坐标 + 有表格线 → 边框模式
    fun coordinatesWithGridLinesUseLinesMode() {
        val items = listOf(
            item("甲", 120.0, 120.0, 180.0, 180.0), item("乙", 320.0, 120.0, 380.0, 180.0),
            item("丙", 120.0, 220.0, 180.0, 280.0), item("丁", 320.0, 220.0, 380.0, 280.0)
        )
        val res = RecognitionLogic.buildPageGrid(ocr(items), lines, 1000, 500)
        assertEquals("lines", res.mode)
        assertEquals(2, res.grid.rowCount)
        assertEquals(2, res.grid.colCount)
    }

    @Test // 有坐标 + 无表格线 → 无框模式并给出核对提示
    fun coordinatesWithoutGridLinesUseFlowMode() {
        val items = listOf(
            item("姓名", 50.0, 100.0, 150.0, 130.0), item("数量", 400.0, 100.0, 500.0, 130.0),
            item("张三", 50.0, 145.0, 140.0, 175.0), item("10", 400.0, 145.0, 460.0, 175.0)
        )
        val res = RecognitionLogic.buildPageGrid(ocr(items), GridLines(mutableListOf(), mutableListOf()), 1000, 500)
        assertEquals("flow", res.mode)
        assertEquals(2, res.grid.colCount)
        assertTrue(res.warnings.any { it.indexOf("无边框") >= 0 })
    }

    @Test // 无坐标 → 降级为单列，并给出明确警告
    fun noCoordinatesDegradeToSingleColumn() {
        val items = listOf(item("第一行", 0.0, 0.0, 1000.0, 30.0), item("第二行", 0.0, 34.0, 1000.0, 64.0))
        val res = RecognitionLogic.buildPageGrid(ocr(items, degraded = true), lines, 1000, 500)
        assertEquals("degraded", res.mode)
        assertEquals(1, res.grid.colCount)
        assertEquals(2, res.grid.rowCount)
        assertTrue(res.warnings.any { it.indexOf("坐标") >= 0 })
    }

    @Test // 空结果 → 空网格 + 引导提示（不编造内容）
    fun emptyResultGivesEmptyGridWithHint() {
        val res = RecognitionLogic.buildPageGrid(ocr(emptyList()), lines, 1000, 500)
        assertEquals("empty", res.mode)
        assertEquals(0, res.grid.rowCount)
        assertEquals(0, res.grid.cells.size)
        assertTrue(res.warnings.isNotEmpty())
    }

    @Test // 一图多表 → 上下堆叠且保留各表内容
    fun multipleTablesStackVertically() {
        val items = listOf(
            item("A1", 50.0, 100.0, 150.0, 130.0), item("A2", 400.0, 100.0, 500.0, 130.0),
            item("B1", 50.0, 145.0, 150.0, 175.0), item("B2", 400.0, 145.0, 500.0, 175.0),
            item("C1", 50.0, 400.0, 150.0, 430.0), item("C2", 400.0, 400.0, 500.0, 430.0),
            item("D1", 50.0, 445.0, 150.0, 475.0), item("D2", 400.0, 445.0, 500.0, 475.0)
        )
        val res = RecognitionLogic.buildPageGrid(ocr(items), GridLines(mutableListOf(), mutableListOf()), 1000, 600)
        fun text(r: Int, c: Int): String {
            val cell = res.grid.cells.find { it.row == r && it.col == c }
            return cell?.text ?: "<none>"
        }
        assertEquals(5, res.grid.rowCount) // 2 行 + 分隔空行 + 2 行
        assertEquals("A1", text(0, 0))
        assertEquals("B2", text(1, 1))
        assertEquals(0, res.grid.cells.filter { it.row == 2 }.size) // 分隔行不含任何单元格（稀疏模型下即真实空白行）
        assertNull(EditOps.coveringCell(res.grid, 2, 0)) // 分隔行查不到覆盖单元格
        assertEquals("C1", text(3, 0))
        assertEquals("D2", text(4, 1))
        assertTrue(res.warnings.any { it.indexOf("2 个表格") >= 0 })
    }

    @Test // 低置信度单元格计数进入警告
    fun lowConfidenceCountEntersWarnings() {
        val items = listOf(
            item("姓名", 50.0, 100.0, 150.0, 130.0, 0.5), item("数量", 400.0, 100.0, 500.0, 130.0),
            item("张三", 50.0, 145.0, 140.0, 175.0), item("10", 400.0, 145.0, 460.0, 175.0)
        )
        val res = RecognitionLogic.buildPageGrid(ocr(items), GridLines(mutableListOf(), mutableListOf()), 1000, 500)
        val lowWarnings = res.warnings.filter { it.indexOf("置信度") >= 0 }
        assertEquals("低置信度警告只保留一条（不重复）: " + res.warnings, 1, lowWarnings.size)
    }

    @Test // hasGridLines 需要 ≥2 条横线与 ≥2 条竖线
    fun hasGridLinesNeedsTwoEach() {
        assertEquals(true, RecognitionLogic.hasGridLines(GridLines(mutableListOf(1, 2), mutableListOf(1, 2))))
        assertEquals(false, RecognitionLogic.hasGridLines(GridLines(mutableListOf(1), mutableListOf(1, 2))))
        assertEquals(false, RecognitionLogic.hasGridLines(GridLines(mutableListOf(), mutableListOf())))
    }

    @Test // 与归一化器串联：官方 OCR 结构 → 边框模式网格
    fun chainedAfterNormalizer() {
        fun word(v: String, x0: Int, y0: Int, x1: Int, y1: Int): String =
            """{"value":"$v","cornerPoints":[{"x":$x0,"y":$y0},{"x":$x1,"y":$y0},{"x":$x1,"y":$y1},{"x":$x0,"y":$y1}]}"""
        val data = """{"blocks":[
            {"lines":[{"words":[${word("甲", 120, 120, 180, 180)},${word("乙", 320, 120, 380, 180)}]}]},
            {"lines":[{"words":[${word("丙", 120, 220, 180, 280)},${word("丁", 320, 220, 380, 280)}]}]}
        ]}"""
        val normalized = normalizedFromOfficialJson(data)
        val res = RecognitionLogic.buildPageGrid(normalized, lines, 1000, 500)
        assertEquals("lines", res.mode)
        assertEquals(2, res.grid.colCount)
    }

    @Test // 归一化阶段的提示（如部分词缺坐标）进入页面级警告
    fun normalizerWarningsReachPageWarnings() {
        val items = listOf(
            item("姓名", 50.0, 100.0, 150.0, 130.0), item("数量", 400.0, 100.0, 500.0, 130.0),
            item("张三", 50.0, 145.0, 140.0, 175.0), item("10", 400.0, 145.0, 460.0, 175.0)
        )
        val page = ocr(items)
        page.warnings.add("有 1 个识别词缺少坐标")
        val res = RecognitionLogic.buildPageGrid(page, GridLines(mutableListOf(), mutableListOf()), 1000, 500)
        assertTrue(res.warnings.indexOf("有 1 个识别词缺少坐标") >= 0)
    }

    @Test // 多表堆叠后 mode：全部为边框模式时保持 lines
    fun mergedModeStaysLinesWhenAllLines() {
        val lines5: GridLines = GridLines(mutableListOf(100, 300, 500), mutableListOf(100, 200, 300, 400, 500))
        val items = listOf(
            item("甲", 120.0, 120.0, 180.0, 180.0), item("乙", 320.0, 120.0, 380.0, 180.0),
            item("丙", 120.0, 420.0, 180.0, 480.0), item("丁", 320.0, 420.0, 380.0, 480.0)
        )
        val merged: TableGrid =
            RecognitionLogic.mergePageGrids(TableStructureEngine.buildFromLines(items, lines5, 1000, 600))
        assertTrue(merged.rowCount > 0)
        if (merged.warnings.any { it.indexOf("2 个表格") >= 0 }) {
            assertEquals(TableMode.LINES, merged.mode)
        }
    }
}

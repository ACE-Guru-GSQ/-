package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.template.ListTemplate
import com.oitx.tableconverter.core.template.TemplateOptions
import com.oitx.tableconverter.core.text.DateTimeParser
import com.oitx.tableconverter.core.text.ValueParser
import com.oitx.tableconverter.core.xlsx.CsvWriter
import com.oitx.tableconverter.core.xlsx.XlsxTestSupport
import com.oitx.tableconverter.core.xlsx.XlsxWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.0 核心链路（Kotlin）：镜像 tests/unit/V2Core.test.ts 的关键用例 ——
 * 券商模板分支接入识别决策 → 列类型强制 → XLSX 日期时间样式 / 强制文本 → 复核队列（去重 / 导出门禁）→ CSV。
 */
class V2CoreTest {
    private fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double, conf: Double = 1.0) = TextItem(text, Box(x0, y0, x1, y1), conf)

    private fun ocr(items: List<TextItem>) = OcrPageResult(items.toMutableList(), "test-double", items.joinToString("\n") { it.text }, 1200, 600, false, mutableListOf())

    /** 表头版式成交页（同花顺列名）+ 合计行 */
    private fun brokerPage(): List<TextItem> {
        val xs = listOf(40.0, 200.0, 340.0, 500.0, 640.0, 780.0, 920.0)
        val header = listOf("成交日期", "证券代码", "证券名称", "买卖标志", "成交数量", "成交价格", "成交金额")
        val rows = listOf(
            listOf("2026-12-11 09:35:24", "601318", "中国平安", "卖出", "100", "32.6", "3,260.00"),
            listOf("2026-12-11 09:36:10", "000001", "平安银行", "买入", "30 4", "2", "608")
        )
        val items = mutableListOf<TextItem>()
        header.forEachIndexed { c, t -> items.add(item(t, xs[c], 100.0, xs[c] + 90, 130.0)) }
        rows.forEachIndexed { i, r -> r.forEachIndexed { c, t -> items.add(item(t, xs[c], 150.0 + i * 50, xs[c] + 90, 180.0 + i * 50)) } }
        items.add(item("合计", 40.0, 260.0, 130.0, 290.0))
        items.add(item("3,868.00", 920.0, 260.0, 1010.0, 290.0))
        return items
    }

    @Test // 决策入口：券商成交列表走模板分支；关闭模板分支回退几何算法
    fun templateBranchInDecisionEntry() {
        val page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600)
        assertEquals("template", page.mode)
        assertEquals(3, page.grid.rowCount)
        assertEquals(listOf("datetime", "text", "code", "number", "number", "number"), page.grid.columnKinds)
        assertTrue(page.warnings.any { it.contains("预设") })
        val off = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600, RecognitionLogic.RecognizeOptions(template = false))
        assertNotEquals("template", off.mode)
        val plain = RecognitionLogic.buildPageGrid(
            ocr(listOf(item("姓名", 50.0, 100.0, 150.0, 130.0), item("数量", 400.0, 100.0, 500.0, 130.0), item("张三", 50.0, 145.0, 140.0, 175.0), item("10", 400.0, 145.0, 460.0, 175.0))),
            GridLines(), 1000, 500
        )
        assertEquals("flow", plain.mode)
    }

    @Test // 模板分支优先于端侧模型；模型异常回退几何算法
    fun templateBeatsModelAndModelErrorsFallBack() {
        var called = 0
        val model: (OcrPageResult) -> com.oitx.tableconverter.core.model.TableGrid? = { called++; null }
        val page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600, RecognitionLogic.RecognizeOptions(model = model))
        assertEquals("template", page.mode)
        assertEquals(0, called)
        val throwing: (OcrPageResult) -> com.oitx.tableconverter.core.model.TableGrid? = { throw IllegalStateException("model failed") }
        val fallback = RecognitionLogic.buildPageGrid(
            ocr(listOf(item("姓名", 50.0, 100.0, 150.0, 130.0), item("数量", 400.0, 100.0, 500.0, 130.0), item("张三", 50.0, 145.0, 140.0, 175.0), item("10", 400.0, 145.0, 460.0, 175.0))),
            GridLines(), 1000, 500, RecognitionLogic.RecognizeOptions(model = throwing)
        )
        assertEquals("flow", fallback.mode)
        val good: (OcrPageResult) -> com.oitx.tableconverter.core.model.TableGrid? = {
            com.oitx.tableconverter.core.model.TableGrid(1, 1, mutableListOf(com.oitx.tableconverter.core.model.TableCell(0, 0, 1, 1, "模型", 1.0, false)))
        }
        val modelPage = RecognitionLogic.buildPageGrid(ocr(listOf(item("甲", 50.0, 100.0, 150.0, 130.0), item("乙", 400.0, 100.0, 500.0, 130.0))), GridLines(), 1000, 500, RecognitionLogic.RecognizeOptions(model = good))
        assertEquals("model", modelPage.mode)
    }

    @Test // DateTimeParser：美式日期 + AM/PM、缺年份推断、非法日期
    fun dateTimeParsing() {
        assertEquals("2026-12-11 09:35:24", DateTimeParser.parse("12/11/2026 9:35:24 AM", 2027, 1, 2)!!.text)
        assertEquals("2026-12-11 13:05:00", DateTimeParser.parse("12/11/2026 1:05 PM", 2027, 1, 2)!!.text)
        assertEquals("2026-12-11 00:05:00", DateTimeParser.parse("12/11/2026 12:05 AM", 2027, 1, 2)!!.text)
        val noYear = DateTimeParser.parse("12-28 09:35", 2027, 1, 2)!!
        assertEquals("2026-12-28 09:35:00", noYear.text)
        assertTrue(noYear.yearInferred)
        assertEquals(2026, DateTimeParser.parse("01-05 09:35", 2027, 1, 2)!!.year)
        assertNull(DateTimeParser.parse("2026-02-30", 2027, 1, 2))
        assertNull(DateTimeParser.parse("25:00", 2027, 1, 2))
        assertNull(DateTimeParser.parse("hello", 2027, 1, 2))
        assertEquals(ValueParser.serialOf(2026, 12, 11)!!.toDouble(), DateTimeParser.parse("2026-12-11", 2027, 1, 2)!!.serial, 1e-9)
        val p = ValueParser.parseWithTime("12/11/2026 9:35")
        assertEquals(com.oitx.tableconverter.core.model.ValueKind.DATE, p.kind)
        assertTrue(p.hasTime)
    }

    @Test // XLSX：datetime 列 s=7；编码列强制 inlineStr；独立解析读回
    fun xlsxColumnKindsAndDatetimeStyle() {
        val page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600)
        val ws = GridConverter.toWorksheet(page.grid, "成交", ConvertOptions(referenceYear = 2027, referenceMonth = 1, referenceDay = 2))
        val wb = XlsxWriter.buildWorkbook(WorkbookSpec("broker.xlsx", mutableListOf(ws)))
        val sheet1 = XlsxTestSupport.entry(wb, "xl/worksheets/sheet1.xml")
        val styles = XlsxTestSupport.entry(wb, "xl/styles.xml")
        assertTrue(styles.contains("numFmtId=\"166\" formatCode=\"yyyy-mm-dd hh:mm:ss\""))
        assertTrue(styles.contains("<cellXfs count=\"8\">"))
        assertTrue(Regex("<c r=\"A2\" s=\"7\"><v>").containsMatchIn(sheet1))
        assertTrue(sheet1.contains("t=\"inlineStr\"><is><t xml:space=\"preserve\">000001</t></is>"))
        assertTrue(Regex("<c r=\"E2\" s=\"3\"><v>-100</v></c>").containsMatchIn(sheet1))
        assertTrue(Regex("<c r=\"E3\" s=\"3\"><v>304</v></c>").containsMatchIn(sheet1))
        assertTrue(XlsxTestSupport.violations(wb).joinToString(), XlsxTestSupport.violations(wb).isEmpty())
        val values = XlsxTestSupport.values(wb).getValue("成交")
        assertEquals("000001", values["C3"])
        assertEquals(-100L, (values["E2"] as Number).toLong())
        XlsxTestSupport.writeSample("broker_kotlin.xlsx", wb)
    }

    @Test // 去重行默认不导出；跨网格去重与导出门禁
    fun reviewQueueDedupAndBlockers() {
        val g1 = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600).grid
        val g2 = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600).grid
        val r = ReviewOps.dedupAcrossGrids(listOf(g1, g2))
        assertEquals(2, r.duplicates)
        assertEquals(ReviewState.DUPLICATE, ReviewOps.rowState(r.grids[1], 1))
        assertEquals(ReviewState.OK, ReviewOps.rowState(r.grids[0], 1))
        val planned = MultiImagePlanner.plan(listOf(g1, g2), listOf("a", "b"), com.oitx.tableconverter.core.model.ExportOptions(com.oitx.tableconverter.core.model.ExportMode.MERGED_SHEET, "x"))
        assertEquals(3, planned[0].sheets[0].rows.size)
        assertTrue(planned[0].warnings.any { it.contains("去重") })
        assertTrue(ReviewOps.exportBlockers(listOf(g1)).isEmpty())
        val conflicted = g1.copy(conflicts = mutableListOf(com.oitx.tableconverter.core.model.FieldConflict("datetime", mutableListOf("日期", "时间"))))
        assertEquals(1, ReviewOps.exportBlockers(listOf(conflicted)).size)
        assertTrue(ReviewOps.resolveConflict(conflicted, "datetime", "时间").grid.conflicts.isEmpty())
        // duplicate 行默认不导出
        val dup = g1.cells.filter { it.row == 1 }.map { it.copy(row = 3, review = ReviewState.DUPLICATE) }
        val withDup = g1.copy(rowCount = 4, cells = (g1.cells + dup).toMutableList())
        assertEquals(3, GridConverter.toWorksheet(withDup, "a").rows.size)
        assertEquals(4, GridConverter.toWorksheet(withDup, "a", ConvertOptions(includeDuplicateRows = true)).rows.size)
        assertEquals(1, ReviewOps.counts(withDup).duplicate)
    }

    @Test // CSV：BOM、转义、数值与日期文本
    fun csvExport() {
        val page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), GridLines(), 1200, 600)
        val ws = GridConverter.toWorksheet(page.grid, "成交", ConvertOptions(referenceYear = 2027, referenceMonth = 1, referenceDay = 2))
        val sheets = CsvWriter.buildSheets(WorkbookSpec("b", mutableListOf(ws)))
        assertEquals(0xEF, sheets[0].data[0].toInt() and 0xFF)
        val lines = String(sheets[0].data, Charsets.UTF_8).removePrefix("\uFEFF").split("\r\n")
        assertEquals("成交日期,证券名称,证券编码,价格,数量,成交额", lines[0])
        assertEquals("2026-12-11 09:35:24,中国平安,601318,32.6,-100,3260", lines[1])
        assertEquals("2026-12-11 09:36:10,平安银行,000001,2,304,608", lines[2])
        assertEquals("\"a,b\"", CsvWriter.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvWriter.escape("say \"hi\""))
    }

    @Test // 模板选项：编码口径与方向列
    fun templateOptionsAffectOutput() {
        val tpl = ListTemplate.builtin()
        val opt = TemplateOptions(codeLength = 3, directionColumn = true, referenceYear = 2027, referenceMonth = 1, referenceDay = 2)
        val items = listOf(
            item("中国平安", 40.0, 100.0, 110.0, 130.0), item("600", 180.0, 100.0, 250.0, 130.0), item("卖出", 300.0, 100.0, 370.0, 130.0),
            item("12/11/2026 9:35:24 AM", 40.0, 140.0, 270.0, 170.0), item("32.6", 300.0, 140.0, 350.0, 170.0), item("5", 400.0, 140.0, 460.0, 170.0), item("163", 520.0, 140.0, 700.0, 170.0)
        )
        val res = com.oitx.tableconverter.core.template.ListLayoutParser.parse(items, tpl, opt)
        assertTrue(res.matched)
        val grid = res.grid!!
        assertEquals(7, grid.colCount)
        assertEquals(TableMode.TEMPLATE, grid.mode)
        assertEquals("卖出", grid.cells.first { it.row == 1 && it.col == 6 }.text)
        assertEquals(ReviewState.OK, grid.cells.first { it.row == 1 && it.col == 0 }.review)
    }
}

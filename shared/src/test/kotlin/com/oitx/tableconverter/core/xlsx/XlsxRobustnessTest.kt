package com.oitx.tableconverter.core.xlsx

import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.util.Geom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

/**
 * XLSX 健壮性集成测试（镜像 tests/integration/XlsxRobustness.test.ts，6 个用例）：
 * 特殊字符、超长文本、非法数值、工作表名约束、空网格、大数据量性能。
 * TS 版交给独立 Python 验证器（zipfile + xml.etree + openpyxl）交叉校验；
 * 这里改为用 JDK 自带 ZipFile / StAX 解析器读回并断言同样的事实，
 * 同时把产物写到 oitx.xlsxOutDir（build/xlsx-samples）供 Python 验证器继续交叉校验。
 */
class XlsxRobustnessTest {
  private fun sc(text: String): SheetCell {
    return SheetCell(text, ValueKind.TEXT, 0.0, false, 1.0, false)
  }

  private fun numCell(v: Double, percent: Boolean = false): SheetCell {
    return SheetCell("", ValueKind.NUMBER, v, percent, 1.0, false)
  }

  private fun row(vararg cells: SheetCell?): MutableList<SheetCell?> = cells.toMutableList()

  private fun ws(name: String, rows: MutableList<MutableList<SheetCell?>>): WorksheetSpec {
    return WorksheetSpec(name, "", false, rows, mutableListOf(), rows[0].size)
  }

  @Test
  fun specialCharsNewlinesAndLongTextAreEscapedAndReadBackIntact() {
    val special = "A&B <tag> \"q\" 'a' &lt;已转义?"
    val multiline = "第一行\n第二行"
    val long10k = "长".repeat(10000)
    val overLimit = "X".repeat(40000) // 超过 Excel 32767 上限 → 写出时截断
    val wb = WorkbookSpec(
      "robust.xlsx",
      mutableListOf(ws("健壮性", mutableListOf(row(sc(special), sc(multiline), sc(long10k), sc(overLimit))))),
      mutableListOf()
    )
    val bytes = XlsxWriter.buildWorkbook(wb)
    val sheet1 = XlsxTestSupport.entry(bytes, "xl/worksheets/sheet1.xml")
    assertFalse("原始尖括号不得泄漏为 XML 标记", sheet1.contains("<tag>"))
    assertTrue(sheet1.contains("&amp;B &lt;tag&gt; &quot;q&quot; &apos;a&apos; &amp;lt;已转义?"))
    assertFalse("不得出现非法数值 NaN", sheet1.contains("NaN"))

    XlsxTestSupport.writeSample("robust.xlsx", bytes)
    assertTrue("独立规则校验: ${XlsxTestSupport.violations(bytes)}", XlsxTestSupport.violations(bytes).isEmpty())
    val values = XlsxTestSupport.values(bytes).getValue("健壮性")
    assertEquals(special, values["A1"])
    assertEquals("换行原样保留", multiline, values["B1"])
    assertEquals(10000, (values["C1"] as String).length)
    assertEquals("超限文本截断到 Excel 上限", 32767, (values["D1"] as String).length)
  }

  @Test
  fun nonFiniteNumbersFallBackToText() {
    val nanCell = SheetCell("NaN原文", ValueKind.NUMBER, Double.NaN, false, 1.0, false)
    val infCell = SheetCell("Infinity", ValueKind.DATE, Double.POSITIVE_INFINITY, false, 1.0, false)
    val wb = WorkbookSpec(
      "nonfinite.xlsx",
      mutableListOf(ws("t", mutableListOf(row(nanCell, infCell, numCell(1.5))))),
      mutableListOf()
    )
    val bytes = XlsxWriter.buildWorkbook(wb)
    val sheet1 = XlsxTestSupport.entry(bytes, "xl/worksheets/sheet1.xml")
    assertFalse(Regex("<v>NaN</v>").containsMatchIn(sheet1))
    assertFalse(Regex("<v>Infinity</v>").containsMatchIn(sheet1))
    assertTrue(sheet1.contains("<v>1.5</v>"))
    XlsxTestSupport.writeSample("nonfinite.xlsx", bytes)
    assertTrue("独立规则校验: ${XlsxTestSupport.violations(bytes)}", XlsxTestSupport.violations(bytes).isEmpty())
    assertEquals("NaN原文", XlsxTestSupport.values(bytes).getValue("t")["A1"])
  }

  @Test
  fun sheetNameConstraintsAreSanitizedAndUnique() {
    // TS 版经 MultiImagePlanner 规划；这里直接按"每图一个工作表"构造工作簿（工作表名约束由写出层保证）
    val names = listOf(
      "IMG_20240101_123456789_这是一个非常非常长的图片文件名.jpg", // > 31
      "a/b[c]:d?e*f\\g", // 非法字符
      "a/b[c]:d?e*f\\g", // 清洗后重复
      "'quoted name'",
      "History",
      "   ",
      "sheet", "SHEET" // 大小写不同的重复
    )
    val sheets = names.map { name ->
      WorksheetSpec(name, "", false, mutableListOf(row(sc("v"))), mutableListOf(), 1)
    }.toMutableList()
    val wb = WorkbookSpec("约束.xlsx", sheets, mutableListOf())
    val bytes = XlsxWriter.buildWorkbook(wb)
    val sheetNames = XlsxTestSupport.sheetNames(bytes)
    assertTrue(sheetNames.joinToString(","), sheetNames.all { it.length <= 31 && it.isNotEmpty() })
    assertTrue(
      sheetNames.joinToString(","),
      sheetNames.all { n -> n.none { it in "[]:*?/\\" } && n == n.trim() && !n.startsWith("'") }
    )
    val lower = sheetNames.map { it.lowercase() }
    assertEquals("去重后不得重名（不区分大小写）", sheetNames.size, lower.toSet().size)
    assertFalse(lower.contains("history"))
    assertTrue(sheetNames[2].length <= 31)
    assertTrue("重复名追加 _2: ${sheetNames[2]}", sheetNames[2].endsWith("_2"))
    // 精确结果（与 TS 版 MultiImagePlanner + 写出层组合的最终名称相同）：
    // 31 字符截断、非法字符逐个替换为空格（相邻的 ] 与 : 产生两个空格）、Sheet 已占用 sheet → sheet_2、SHEET → SHEET_3
    assertEquals(
      listOf(
        "IMG_20240101_123456789_这是一个非常非常", "a b c  d e f g", "a b c  d e f g_2", "quoted name",
        "History_", "Sheet", "sheet_2", "SHEET_3"
      ),
      sheetNames
    )
    assertEquals(31, Geom.sanitizeSheetName("x".repeat(40)).length)
    assertEquals("Sheet", Geom.sanitizeSheetName("'''"))

    XlsxTestSupport.writeSample("robust_names.xlsx", bytes)
    assertEquals(listOf("1/1"), verifySummary(bytes))
  }

  @Test
  fun writerDefendsAgainstIllegalSheetNames() {
    val wb = WorkbookSpec(
      "defensive.xlsx",
      mutableListOf(
        ws("bad/name[1]", mutableListOf(row(sc("a")))),
        ws("bad/name[1]", mutableListOf(row(sc("b")))),
        ws("", mutableListOf(row(sc("c"))))
      ),
      mutableListOf()
    )
    val bytes = XlsxWriter.buildWorkbook(wb)
    val wbXml = XlsxTestSupport.entry(bytes, "xl/workbook.xml")
    assertFalse(wbXml, wbXml.contains("bad/name"))
    assertEquals(listOf("bad name 1", "bad name 1_2", "Sheet"), XlsxTestSupport.sheetNames(bytes))
    XlsxTestSupport.writeSample("defensive.xlsx", bytes)
    assertEquals(listOf("1/1"), verifySummary(bytes))
  }

  @Test
  fun emptyGridExportsValidWorkbook() {
    // 空网格（0 行，列数按 1 处理）→ 合法的空工作簿
    val empty = WorksheetSpec("空表", "", false, mutableListOf(), mutableListOf(), 1)
    val bytes = XlsxWriter.buildWorkbook(WorkbookSpec("空.xlsx", mutableListOf(empty), mutableListOf()))
    XlsxTestSupport.writeSample("empty.xlsx", bytes)
    assertEquals(listOf("1/1"), verifySummary(bytes))
    assertEquals(listOf("空表"), XlsxTestSupport.sheetNames(bytes))
    assertEquals(0, XlsxTestSupport.sheets(bytes)[0].cellTotal)
  }

  @Test
  fun largeWorkbookIsGeneratedInReasonableTime() {
    val rows = mutableListOf<MutableList<SheetCell?>>()
    for (r in 0 until 2000) {
      val row = mutableListOf<SheetCell?>()
      for (c in 0 until 30) {
        row.add(if ((r + c) % 3 == 0) sc("文本" + r + "_" + c) else numCell(r * 30.0 + c + 0.5, (r + c) % 5 == 0))
      }
      rows.add(row)
    }
    val wb = WorkbookSpec("large.xlsx", mutableListOf(ws("大数据", rows)), mutableListOf())
    lateinit var bytes: ByteArray
    val ms = measureTimeMillis { bytes = XlsxWriter.buildWorkbook(wb) }
    println("[PERF] 60000 单元格 XLSX 生成耗时 ${"%.1f".format(ms.toDouble())} ms，体积 ${bytes.size / 1024} KB")
    assertTrue("生成耗时过长: $ms ms", ms < 15000)
    assertTrue(bytes.size > 100000)
    XlsxTestSupport.writeSample("large.xlsx", bytes)
    assertEquals(listOf("1/1"), verifySummary(bytes))
    val infos = XlsxTestSupport.sheets(bytes)
    assertEquals("单元格总数=60000", 60000, infos[0].cellTotal)
    val values = infos[0].values
    assertEquals(60000, values.size)
    assertEquals("文本0_0", values["A1"])
    assertEquals(59998.5, values["AC2000"])
    assertEquals("文本1999_29", values["AD2000"])
  }

  /** 等价于 Python 验证器的汇总行"结果: N/N 个文件通过验证" */
  private fun verifySummary(bytes: ByteArray): List<String> {
    val errs = XlsxTestSupport.violations(bytes)
    assertTrue("独立验证失败:\n${errs.joinToString("\n")}", errs.isEmpty())
    return listOf("1/1")
  }
}

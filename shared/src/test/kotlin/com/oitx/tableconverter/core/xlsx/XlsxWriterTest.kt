package com.oitx.tableconverter.core.xlsx

import com.oitx.tableconverter.core.model.MergeRange
import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * XLSX 生成器单元测试（镜像 tests/unit/XlsxWriter.test.ts，6 个用例，输入与断言相同）。
 * TS 版通过 Python 验证器交叉校验的部分，这里用 JDK 自带 ZipFile / StAX 读回等价断言。
 */
class XlsxWriterTest {
  private fun sc(text: String): SheetCell {
    return SheetCell(text, ValueKind.TEXT, 0.0, false, 1.0, false)
  }

  private fun num(v: Double, percent: Boolean = false): SheetCell {
    return SheetCell("", ValueKind.NUMBER, v, percent, 1.0, false)
  }

  private fun date(v: Double): SheetCell {
    return SheetCell("", ValueKind.DATE, v, false, 1.0, false)
  }

  private fun row(vararg cells: SheetCell?): MutableList<SheetCell?> = cells.toMutableList()

  private fun spec(): WorksheetSpec {
    val rows = mutableListOf(
      row(sc("姓名"), sc("入职日期"), sc("奖金率"), sc("月薪")),
      row(sc("张三"), date(45296.0), num(0.15, true), num(12000.0)),
      row(sc("李四"), date(45359.0), num(0.2, true), num(9800.5)),
      row(sc("王五"), sc(""), sc(""), num(7000.0)) // 空白单元格
    )
    return WorksheetSpec(
      name = "员工表",
      title = "员工信息统计",
      hasHeader = true,
      rows = rows,
      merges = mutableListOf(MergeRange(2, 0, 2, 1)),
      colCount = 4
    )
  }

  @Test
  fun crc32KnownVector() {
    val data = "123456789".toByteArray(Charsets.UTF_8)
    assertEquals(0xCBF43926L, ZipWriter.crc32(data))
  }

  @Test
  fun packageStructureAndContent() {
    val wb = WorkbookSpec("basic.xlsx", mutableListOf(spec()), mutableListOf())
    val bytes = XlsxWriter.buildWorkbook(wb)
    assertTrue(bytes.isNotEmpty())
    // ZIP 头签名
    assertEquals(0x50, bytes[0].toInt() and 0xFF)
    assertEquals(0x4B, bytes[1].toInt() and 0xFF)

    val dir = XlsxTestSupport.entries(bytes)
    val names = dir.keys.toList()
    val required = listOf(
      "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
      "xl/styles.xml", "xl/worksheets/sheet1.xml", "docProps/core.xml"
    )
    for (part in required) {
      assertTrue("缺少部件: $part", names.contains(part))
    }

    val sheet1 = XlsxTestSupport.entry(bytes, "xl/worksheets/sheet1.xml")
    // inlineStr 中文
    assertTrue(sheet1.contains("t=\"inlineStr\""))
    assertTrue(sheet1.contains("张三"))
    assertTrue(sheet1.contains("员工信息统计"))
    // 数字与日期序列
    assertTrue(sheet1.contains("<v>12000</v>"))
    assertTrue(sheet1.contains("<v>45296</v>"))
    assertTrue(sheet1.contains("<v>9800.5</v>"))
    // 百分比样式引用（s="5"）
    assertTrue(sheet1.contains("s=\"5\""))
    // 行布局：第 1 行标题、第 2 行表头（rows[0]）、第 3 行起数据；不得出现多余空行
    assertTrue("表头应位于第 2 行", sheet1.contains("<row r=\"2\">"))
    assertFalse("表头行不得为空白", Regex("<row r=\"2\">\\s*</row>").containsMatchIn(sheet1))
    // 合并单元格：网格合并（rows[2] → 第 4 行）+ 标题行合并
    assertTrue(sheet1.contains("<mergeCells count=\"2\">"))
    assertTrue(sheet1.contains("A4:B4"))
    assertTrue(sheet1.contains("A1:D1"))

    val styles = XlsxTestSupport.entry(bytes, "xl/styles.xml")
    assertTrue(styles.contains("formatCode=\"yyyy-mm-dd\""))
    assertTrue(styles.contains("formatCode=\"0.00%\""))

    val wbXml = XlsxTestSupport.entry(bytes, "xl/workbook.xml")
    assertTrue(wbXml.contains("name=\"员工表\""))

    // 所有条目均可完整读取（CRC 与长度和中央目录记录自洽）
    val problems = XlsxTestSupport.zipConsistency(bytes)
    assertTrue("条目不一致: $problems", problems.isEmpty())
  }

  @Test
  fun multiSheetWorkbook() {
    val ws2 = WorksheetSpec("第二表", "", false, mutableListOf(row(sc("只此一格"))), mutableListOf(), 1)
    val wb = WorkbookSpec("multi.xlsx", mutableListOf(spec(), ws2), mutableListOf())
    val bytes = XlsxWriter.buildWorkbook(wb)
    val dir = XlsxTestSupport.entries(bytes)
    assertTrue(dir.containsKey("xl/worksheets/sheet2.xml"))
    val wbXml = XlsxTestSupport.entry(bytes, "xl/workbook.xml")
    assertTrue(wbXml.contains("name=\"第二表\""))
  }

  @Test
  fun writeSampleForIndependentVerifier() {
    val wb = WorkbookSpec("basic.xlsx", mutableListOf(spec()), mutableListOf())
    val bytes = XlsxWriter.buildWorkbook(wb)
    val file = XlsxTestSupport.writeSample("basic.xlsx", bytes)
    assertTrue(file.exists())
  }

  // ---- 最终审计补充：OOXML 结构合规 ----
  @Test
  fun stylesOrderFollowsEcma376AndNoThemeReference() {
    val wb = WorkbookSpec("basic.xlsx", mutableListOf(spec()), mutableListOf())
    val bytes = XlsxWriter.buildWorkbook(wb)
    val styles = XlsxTestSupport.entry(bytes, "xl/styles.xml")
    val order = listOf("<numFmts", "<fonts", "<fills", "<borders", "<cellStyleXfs", "<cellXfs", "<cellStyles")
    var last = -1
    for (tag in order) {
      val idx = styles.indexOf(tag)
      assertTrue("$tag 必须按规范顺序出现", idx > last)
      last = idx
    }
    assertFalse("未打包 theme1.xml 时不得引用 theme 颜色", styles.contains("theme="))
  }

  @Test
  fun headerOnFirstRowWithoutTitleAndMergesReadable() {
    val s1 = spec()
    val noTitle = WorksheetSpec("无标题", "", true, s1.rows, s1.merges, s1.colCount)
    val bytes = XlsxWriter.buildWorkbook(WorkbookSpec("notitle.xlsx", mutableListOf(noTitle), mutableListOf()))
    val sheet1 = XlsxTestSupport.entry(bytes, "xl/worksheets/sheet1.xml")
    assertTrue("表头应在第 1 行", sheet1.contains("<row r=\"1\"><c r=\"A1\" s=\"1\""))
    assertTrue("rows[2] → 第 3 行", sheet1.contains("A3:B3"))
    // 独立解析器（StAX）读出的合并区域
    assertEquals(listOf("A3:B3"), XlsxTestSupport.merges(bytes)["无标题"])
    XlsxTestSupport.writeSample("notitle.xlsx", bytes)
  }
}

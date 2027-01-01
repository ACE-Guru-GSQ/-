package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.image.GrayImage
import com.oitx.tableconverter.core.image.ImageAlgorithms
import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.xlsx.XlsxWriter
import com.oitx.tableconverter.core.xlsx.XlsxTestSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端到端（OCR 测试替身，镜像 tests/integration/OcrE2E.test.ts 的 2 个用例，去掉 XLSX/Python 与识别决策部分）：
 * 按 CoreVisionKit textRecognition 官方文档结构构造识别结果（blocks→lines→words，坐标仅在词级），
 * 归一化 + 真实线检测。识别决策（RecognitionLogic）与表格结构引擎由其它模块移植，这里不作依赖。
 */
class OcrE2eTest {
  /** 与 TS 用例的 word() 相同 */
  private fun word(value: String, x0: Int, y0: Int, x1: Int, y1: Int): String {
    return """{"value":"$value","cornerPoints":[{"x":$x0,"y":$y0},{"x":$x1,"y":$y0},{"x":$x1,"y":$y1},{"x":$x0,"y":$y1}]}"""
  }

  /** 模拟一张 1200×800 的有框表格照片：4 列 × 4 行（表头 + 3 数据行），线宽 3px */
  private val w = 1200
  private val h = 800
  private val cols = listOf(200, 420, 640, 860, 1080)
  private val rows = listOf(160, 240, 320, 400, 480)

  private fun pageJson(): String {
    val header = listOf(
      word("产品", 230, 185, 300, 215), word("单价", 450, 185, 520, 215),
      word("折扣", 670, 185, 740, 215), word("销售额", 890, 185, 990, 215)
    )
    val r1 = listOf(
      word("笔记本电脑", 215, 265, 400, 295), word("6999", 470, 265, 530, 295),
      word("15%", 700, 265, 740, 295), word("209970", 890, 265, 990, 295)
    )
    val r2 = listOf(
      word("无线鼠标", 215, 345, 340, 375), word("129", 480, 345, 520, 375),
      word("20%", 700, 345, 740, 375), word("12642", 890, 345, 970, 375)
    )
    val r3 = listOf(
      word("机械键盘", 215, 425, 340, 455), word("899", 480, 425, 520, 455),
      word("10%", 700, 425, 740, 455), word("8091", 890, 425, 970, 455)
    )
    fun line(words: List<String>) = """{"words":[${words.joinToString(",")}]}"""
    return """{"value":"产品 单价 折扣 销售额 ...","blocks":[{"lines":[${line(header)},${line(r1)},${line(r2)},${line(r3)}]}]}"""
  }

  /** 合成灰度图：仅表格线（与 pageJson() 几何一致），255=背景 0=墨迹 */
  private fun linesImage(): GrayImage {
    val data = ByteArray(w * h) { 255.toByte() }
    for (y in rows) {
      for (dy in 0 until 3) {
        for (x in cols[0]..cols[cols.size - 1]) {
          data[(y + dy) * w + x] = 0
        }
      }
    }
    for (x in cols) {
      for (dx in 0 until 3) {
        for (y in rows[0]..rows[rows.size - 1] + 2) {
          data[y * w + x + dx] = 0
        }
      }
    }
    return GrayImage(data, w, h)
  }

  @Test
  fun officialOcrStructureWithRealLineDetectionYieldsRunsAndLines() {
    // 1. 图像算法：从合成二值图检测表格线（真实算法，非预填）
    val bw = ImageAlgorithms.binarize(linesImage(), 128)
    val lines = ImageAlgorithms.detectLines(bw, 0.45)
    assertEquals("竖线 ${lines.xs}", 5, lines.xs.size)
    assertEquals("横线 ${lines.ys}", 5, lines.ys.size)
    for (i in cols.indices) {
      assertTrue("竖线 $i: ${lines.xs[i]}", Math.abs(lines.xs[i] - (cols[i] + 1)) <= 1)
      assertTrue("横线 $i: ${lines.ys[i]}", Math.abs(lines.ys[i] - (rows[i] + 1)) <= 1)
    }

    // 2. 归一化：词级坐标 → 文本段
    val ocr = OcrResultNormalizer.normalizeJson(pageJson(), w, h)
    assertFalse(ocr.degraded)
    assertEquals(16, ocr.items.size)
    assertEquals(listOf(185.0, 265.0, 345.0, 425.0), ocr.items.map { it.box.y0 }.distinct())
    assertEquals("产品", ocr.items[0].text)
    assertEquals("销售额", ocr.items[3].text)
  }

  @Test
  fun degradedPathWithoutCoordinatesStillExportsSingleColumnWorkbook() {
    val data = """{"blocks":[{"lines":[{"value":"姓名 数量"},{"value":"苹果 3"}]}]}""" // 仅有行文本
    val ocr = OcrResultNormalizer.normalizeJson(data, 800, 600)
    assertTrue(ocr.degraded)
    assertEquals(listOf("姓名 数量", "苹果 3"), ocr.items.map { it.text })
    assertEquals("降级为逐行模式：每行一个整行宽度的合成条目", 800.0, ocr.items[0].box.x1, 0.0)

    // 单列网格（每行一个单元格）仍可导出合法 XLSX；警告进入工作簿
    val tableRows = ocr.items.map { line ->
      mutableListOf<SheetCell?>(SheetCell(line.text, ValueKind.TEXT, 0.0, false, line.conf, false))
    }.toMutableList()
    val ws = WorksheetSpec("降级", "", false, tableRows, mutableListOf(), 1)
    val wb = WorkbookSpec("降级导出.xlsx", mutableListOf(ws), mutableListOf("OCR 引擎未提供文本坐标"))
    val bytes = XlsxWriter.buildWorkbook(wb)
    assertEquals(listOf("降级"), XlsxTestSupport.sheetNames(bytes))
    assertTrue(XlsxTestSupport.violations(bytes).isEmpty())
    assertEquals("姓名 数量", XlsxTestSupport.values(bytes).getValue("降级")["A1"])
    assertEquals("苹果 3", XlsxTestSupport.values(bytes).getValue("降级")["A2"])
  }
}

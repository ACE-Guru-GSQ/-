package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.model.TextItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OCR 结果归一化测试（镜像 tests/unit/OcrResultNormalizer.test.ts，13 个用例；输入为同样的 JSON 文本）。
 * 说明：这里验证的是「适配层对系统返回值的解析与重建逻辑」，不是系统 OCR 本身的识别效果。
 */
class OcrResultNormalizerTest {
  /** 与 TS 用例的 word() 相同：value + 四点 cornerPoints 的 JSON 文本 */
  private fun word(text: String, x0: Int, y0: Int, x1: Int, y1: Int): String {
    return """{"value":"$text","cornerPoints":[{"x":$x0,"y":$y0},{"x":$x1,"y":$y0},{"x":$x1,"y":$y1},{"x":$x0,"y":$y1}]}"""
  }

  /** 官方结构：value + blocks[].lines[].words[].cornerPoints；同一表格行的各单元格在同一条 line 内 */
  private fun salesTableOcr(): String {
    return """{"value":"姓名 数量 金额\n张三 10 1200.50\n李四 5 300","blocks":[
      {"value":"姓名 数量 金额","lines":[{"value":"姓名 数量 金额","words":[${word("姓名", 50, 100, 150, 130)},${word("数量", 400, 100, 500, 130)},${word("金额", 800, 100, 920, 130)}]}]},
      {"value":"张三 10 1200.50","lines":[{"value":"张三 10 1200.50","words":[${word("张三", 50, 145, 140, 175)},${word("10", 400, 145, 460, 175)},${word("1200.50", 800, 145, 900, 175)}]}]},
      {"value":"李四 5 300","lines":[{"value":"李四 5 300","words":[${word("李四", 50, 190, 140, 220)},${word("5", 400, 190, 460, 220)},${word("300", 800, 190, 880, 220)}]}]}
    ]}"""
  }

  /** 同一份销售表数据的类型化树（Android 侧由平台 OCR 对象直接构建，不经 JSON） */
  private fun salesTableTree(): OcrRawPage {
    fun w(text: String, x0: Int, y0: Int, x1: Int, y1: Int) = OcrRawWord(
      text, cornerPoints = listOf(OcrRawPoint(x0.toDouble(), y0.toDouble()), OcrRawPoint(x1.toDouble(), y0.toDouble()),
        OcrRawPoint(x1.toDouble(), y1.toDouble()), OcrRawPoint(x0.toDouble(), y1.toDouble()))
    )
    fun line(vararg words: OcrRawWord) = OcrRawLine(words = words.toList())
    return OcrRawPage(
      value = "姓名 数量 金额\n张三 10 1200.50\n李四 5 300",
      blocks = listOf(
        OcrRawBlock("姓名 数量 金额", listOf(line(w("姓名", 50, 100, 150, 130), w("数量", 400, 100, 500, 130), w("金额", 800, 100, 920, 130)))),
        OcrRawBlock("张三 10 1200.50", listOf(line(w("张三", 50, 145, 140, 175), w("10", 400, 145, 460, 175), w("1200.50", 800, 145, 900, 175)))),
        OcrRawBlock("李四 5 300", listOf(line(w("李四", 50, 190, 140, 220), w("5", 400, 190, 460, 220), w("300", 800, 190, 880, 220))))
      )
    )
  }

  @Test
  fun officialStructureWordBoxesAreExtractedAndNotDegraded() {
    val r = OcrResultNormalizer.normalizeJson(salesTableOcr(), 1000, 500)
    assertFalse("词级 cornerPoints 可用时应视为有坐标", r.degraded)
    assertEquals("3 行 × 3 个单元格文本段", 9, r.items.size)
    assertEquals("姓名 数量 金额\n张三 10 1200.50\n李四 5 300", r.fullText)
    // 类型化树入口与 JSON 入口结果一致
    assertEquals(r, OcrResultNormalizer.normalize(salesTableTree(), 1000, 500))
  }

  @Test
  fun cellsOnSameLineBecomeSeparateRuns() {
    val r = OcrResultNormalizer.normalizeJson(salesTableOcr(), 1000, 500)
    val firstRow = r.items.filter { it.box.y0 == 100.0 }
    assertEquals(listOf("姓名", "数量", "金额"), firstRow.map { it.text })
    assertEquals(listOf(listOf(50.0, 150.0), listOf(400.0, 500.0), listOf(800.0, 920.0)), firstRow.map { listOf(it.box.x0, it.box.x1) })
  }

  @Test
  fun adjacentWordsInOneCellAreMerged() {
    val data = """{"value":"New York 100","blocks":[{"lines":[{"value":"New York 100","words":[
      ${word("New", 50, 100, 90, 130)},${word("York", 96, 100, 140, 130)},${word("100", 400, 100, 460, 130)}]}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 800, 300)
    assertEquals(2, r.items.size)
    assertEquals("拉丁词之间以空格连接", "New York", r.items[0].text)
    assertEquals("合并后外接框覆盖全部词", 140.0, r.items[0].box.x1, 0.0)
    assertEquals("100", r.items[1].text)
  }

  @Test
  fun cjkWordsMergeWithoutSpace() {
    val data = """{"blocks":[{"lines":[{"words":[${word("无线", 50, 100, 90, 130)},${word("鼠标", 90, 100, 130, 130)}]}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 400, 300)
    assertEquals(1, r.items.size)
    assertEquals("无线鼠标", r.items[0].text)
  }

  @Test
  fun runsAreSortedByYThenX() {
    val data = """{"blocks":[{"lines":[{"words":[${word("B", 400, 100, 450, 130)},${word("A", 50, 100, 100, 130)}]}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 500, 300)
    assertEquals(listOf("A", "B"), r.items.map { it.text })
  }

  @Test
  fun lineTextOnlyIsHonestlyDegraded() {
    val data = """{"value":"第一行\n第二行","blocks":[{"lines":[{"value":"第一行"}]},{"lines":[{"value":"第二行"}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 500, 300)
    assertTrue(r.degraded)
    assertEquals(2, r.items.size)
    assertEquals(listOf("第一行", "第二行"), r.items.map { it.text })
  }

  @Test
  fun emptyResultIsEmptyAndNotDegraded() {
    assertEquals(emptyList<TextItem>(), OcrResultNormalizer.normalizeJson("""{"value":"","blocks":[]}""", 100, 100).items)
    val r = OcrResultNormalizer.normalize(null, 100, 100)
    assertEquals(0, r.items.size)
    assertFalse(r.degraded)
  }

  @Test
  fun wholeTextWithoutStructureIsSplitByNewline() {
    val r = OcrResultNormalizer.normalizeJson("""{"value":"甲\n乙\n丙"}""", 200, 200)
    assertTrue(r.degraded)
    assertEquals(listOf("甲", "乙", "丙"), r.items.map { it.text })
  }

  @Test
  fun lineLevelBoundingBoxIsAccepted() {
    val data = """{"lines":[{"value":"A","boundingBox":{"left":10,"top":20,"right":60,"bottom":50}},
      {"value":"B","boundingBox":{"x":100,"y":20,"width":40,"height":30}}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 300, 200)
    assertFalse(r.degraded)
    assertEquals(
      listOf(listOf("A", 10.0, 60.0), listOf("B", 100.0, 140.0)),
      r.items.map { listOf(it.text, it.box.x0, it.box.x1) }
    )
  }

  @Test
  fun illegalInputDoesNotCrash() {
    assertEquals(0, OcrResultNormalizer.normalizeJson("not-json", 10, 10).items.size)
    assertEquals(0, OcrResultNormalizer.normalizeJson("[1, 2, 3]", 10, 10).items.size)
    val bad = """{"blocks":[{"lines":[{"words":[{"value":"X","cornerPoints":[{"x":"a","y":1}]}]}]}]}"""
    val badRes = OcrResultNormalizer.normalizeJson(bad, 10, 10)
    assertTrue("词坐标非法时退回行文本降级（不得标记为有坐标）", badRes.degraded)
    assertEquals("已识别文字不得丢失", 1, badRes.items.size)
    assertEquals("X", badRes.items[0].text)
  }

  @Test
  fun normalizedRunsFormThreeByThreeLayout() {
    // TS 版把归一化结果交给 TableStructureEngine.buildFromFlow 并断言 3×3 网格；
    // 表格结构引擎不在本模块，这里断言驱动该还原的前提：9 个文本段构成 3 行 × 3 列
    val r = OcrResultNormalizer.normalizeJson(salesTableOcr(), 1000, 500)
    assertEquals(9, r.items.size)
    // 3 条基线 × 3 列左边界，按阅读顺序排列
    assertEquals(listOf(100.0, 145.0, 190.0), r.items.map { it.box.y0 }.distinct())
    assertEquals(listOf(50.0, 400.0, 800.0), r.items.map { it.box.x0 }.distinct())
    assertEquals(listOf("姓名", "数量", "金额", "张三", "10", "1200.50", "李四", "5", "300"), r.items.map { it.text })
    // 首行为非数值文本、其后各行含数值段（表头判定与数值解析的输入）
    val byRow = r.items.groupBy { it.box.y0 }
    assertEquals(listOf("姓名", "数量", "金额"), byRow.getValue(100.0).map { it.text })
    assertTrue(byRow.getValue(145.0).any { it.text.toDoubleOrNull() != null })
    assertTrue(byRow.getValue(190.0).any { it.text.toDoubleOrNull() != null })
  }

  @Test
  fun unboxedWordsAreAppendedBelowLineAndKept() {
    val data = """{"blocks":[{"lines":[{"words":[${word("A", 10, 10, 50, 30)},{"value":"B"},${word("C", 100, 10, 140, 30)}]}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 300, 200)
    assertEquals("缺坐标词以合成整行补录在该行之后", listOf("A", "C", "B"), r.items.map { it.text })
    assertFalse("仍有真实坐标，不整体降级", r.degraded)
    assertEquals(0.0, r.items[2].box.x0, 0.0)
    assertEquals(300.0, r.items[2].box.x1, 0.0)
    assertTrue("补录行位于已知坐标之下", r.items[2].box.y0 >= 30)
    assertTrue(r.warnings.any { it.contains("缺少坐标") })
  }

  @Test
  fun newRunThresholdUsesItsOwnWordHeight() {
    // Ag 高 40；B、C 高 20，间距 15 > 0.5×20=10 → 应各自成段
    val data = """{"blocks":[{"lines":[{"words":[${word("Ag", 10, 0, 60, 40)},${word("B", 400, 10, 420, 30)},${word("C", 435, 10, 455, 30)}]}]}]}"""
    val r = OcrResultNormalizer.normalizeJson(data, 600, 100)
    assertEquals(listOf("Ag", "B", "C"), r.items.map { it.text })
  }
}

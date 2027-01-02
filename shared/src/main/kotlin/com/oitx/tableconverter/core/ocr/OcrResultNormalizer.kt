package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TextItem
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.max
import kotlin.math.min

/** 原始 OCR 结果中的坐标点（缺失或非法坐标为 null） */
data class OcrRawPoint(val x: Double?, val y: Double?)

/**
 * 原始 OCR 结果中的"词"：坐标只存在于词级（HarmonyOS textRecognition 官方结构）。
 * 坐标候选依次为 cornerPoints → points → boundingBox（boundingBox 须为有限且 x1≥x0、y1≥y0 的矩形框）。
 */
data class OcrRawWord(
  val value: String? = null,
  val cornerPoints: List<OcrRawPoint?>? = null,
  val points: List<OcrRawPoint?>? = null,
  val boundingBox: Box? = null,
  val confidence: Double? = null,
  val score: Double? = null
)

/**
 * 原始 OCR 结果中的"行"。
 * boundingBox 对应行对象内的 boundingBox 字段；rect 对应行对象自身的 {left,top,right,bottom} / {x,y,width,height} 字段。
 */
data class OcrRawLine(
  val value: String? = null,
  val words: List<OcrRawWord?>? = null,
  val boundingBox: Box? = null,
  val cornerPoints: List<OcrRawPoint?>? = null,
  val rect: Box? = null,
  val confidence: Double? = null,
  val score: Double? = null
)

/** 原始 OCR 结果中的"文本块"；asLine 用于"块本身即一行"（缺少 lines）的形态 */
data class OcrRawBlock(
  val value: String? = null,
  val lines: List<OcrRawLine?>? = null,
  val asLine: OcrRawLine? = null
)

/** 原始 OCR 单页结果：value（整页文本）+ blocks（官方结构）或扁平 lines（兼容形态） */
data class OcrRawPage(
  val value: String? = null,
  val blocks: List<OcrRawBlock?>? = null,
  val lines: List<OcrRawLine?>? = null
)

/**
 * OCR 结果归一化（纯 Kotlin，无平台依赖）。与 HarmonyOS core/ocr/OcrResultNormalizer.ets 行为一致。
 *
 * 官方返回结构（CoreVisionKit textRecognition）：
 *   TextRecognitionResult { value: string; blocks: TextBlock[] }
 *   TextBlock { value: string; lines: TextLine[] }
 *   TextLine  { value: string; words: TextWord[] }
 *   TextWord  { value: string; cornerPoints: PixelPoint[] }   ← 坐标只存在于词级
 *
 * 由于表格同一行的多个单元格共享基线，系统会把整行识别为一条 line；
 * 因此必须以"词级坐标"为基础重建单元格文本段（run）：
 *   同一行内水平间距很小的相邻词合并为一个文本段（单元格内容），
 *   间距较大的词保持独立（不同单元格），再交给表格结构引擎做列分析。
 *
 * 对其它字段形态（行级 boundingBox / 扁平 lines）保留兼容解析；
 * 完全没有坐标时标记 degraded（诚实降级，不伪造结构）。
 */
object OcrResultNormalizer {
  /** 同一行内相邻词合并的最大间距（相对词高） */
  const val MERGE_GAP_RATIO: Double = 0.5

  private const val ENGINE: String = "CoreVisionKit(textRecognition)"

  private class WordBox(val text: String, val box: Box, val conf: Double)

  /**
   * 主入口：把系统 OCR 的原始返回值归一化为带坐标的文本段列表。
   * @param data      OCR 原始结果（类型化树）
   * @param pageWidth 页面宽（像素）
   * @param pageHeight 页面高（像素）
   */
  fun normalize(data: OcrRawPage?, pageWidth: Int, pageHeight: Int): OcrPageResult {
    val items = mutableListOf<TextItem>()
    val warnings = mutableListOf<String>()
    var sawBox = false
    var syntheticY = 0.0

    /** 合成整行（无坐标文本）；atY 为负时按顺序向下排列，否则放在指定 y 处 */
    fun pushSynthetic(text: String, conf: Double, atY: Double) {
      val t = trimJs(text)
      if (t.isEmpty()) {
        return
      }
      val h = 30
      val y = if (atY >= 0) atY else syntheticY
      val box = Box(0.0, y, pageWidth.toDouble(), y + h)
      if (atY < 0) {
        syntheticY = y + h + 4
      }
      items.add(TextItem(t, box, conf))
    }

    fun processLine(line: OcrRawLine?) {
      if (line == null) {
        return
      }
      val lineText = line.value ?: ""
      val lineConf = confidenceOf(line.confidence, line.score)
      val words = mutableListOf<WordBox>()
      val wordTexts = mutableListOf<String>()
      val unboxedTexts = mutableListOf<String>() // 有文字但无可用坐标的词（不得丢弃）
      for (w in line.words ?: emptyList()) {
        if (w == null) {
          continue
        }
        val text = w.value ?: ""
        if (trimJs(text).isEmpty()) {
          continue
        }
        wordTexts.add(trimJs(text))
        var box = boxFromPoints(w.cornerPoints)
        if (box == null) {
          box = boxFromPoints(w.points)
        }
        if (box == null) {
          box = validBox(w.boundingBox)
        }
        if (box == null) {
          unboxedTexts.add(trimJs(text))
          continue
        }
        words.add(WordBox(trimJs(text), box, confidenceOf(w.confidence, w.score)))
      }

      if (words.isNotEmpty() && unboxedTexts.isNotEmpty()) {
        // 部分词缺坐标：有坐标的词正常成段；缺坐标的词以合成整行补录在后面（不伪造位置、不丢文字）
        warnings.add("有 " + unboxedTexts.size + " 个识别词缺少坐标，已按行补录到该行之后，请核对")
      }
      if (words.isNotEmpty()) {
        // 词级坐标可用：按 x 排序后合并相邻词 → 文本段
        words.sortWith(Comparator { a, b -> signOf(a.box.x0 - b.box.x0) })
        var runText = words[0].text
        var runBox = copyBox(words[0].box)
        var runConf = words[0].conf
        var runH = max(1.0, words[0].box.y1 - words[0].box.y0)
        fun flush() {
          items.add(TextItem(runText, runBox, runConf))
        }
        for (i in 1 until words.size) {
          val w = words[i]
          val h = max(1.0, w.box.y1 - w.box.y0)
          val gap = w.box.x0 - runBox.x1
          val sameLine = verticalOverlapRatio(runBox, w.box) >= 0.5
          if (sameLine && gap <= MERGE_GAP_RATIO * max(runH, h)) {
            runText = joinText(runText, w.text)
            runBox = Box(runBox.x0, min(runBox.y0, w.box.y0), max(runBox.x1, w.box.x1), max(runBox.y1, w.box.y1))
            runConf = min(runConf, w.conf)
            runH = max(runH, h)
          } else {
            // 新文本段：间距阈值以新段自身词高为基准（不沿用上一段的高词，避免把相邻单元格合并）
            flush()
            runText = w.text
            runBox = Box(w.box.x0, w.box.y0, w.box.x0 + (w.box.x1 - w.box.x0), w.box.y1)
            runConf = w.conf
            runH = h
          }
        }
        flush()
        sawBox = true
        // 缺坐标的词：作为整行补录在该行已知坐标的正下方（保持阅读顺序，不伪造水平位置）
        var belowY = 0.0
        for (wb in words) {
          belowY = max(belowY, wb.box.y1)
        }
        belowY += 4
        for (t in unboxedTexts) {
          pushSynthetic(t, lineConf, belowY)
          belowY += 34
        }
        return
      }

      // 没有词级坐标：尝试行级坐标（其它系统版本形态）
      // 行对象缺少 value 时，用词文本拼接作为行文本，确保已识别文字不丢失
      var effectiveLineText = lineText
      if (trimJs(effectiveLineText).isEmpty() && wordTexts.isNotEmpty()) {
        effectiveLineText = wordTexts[0]
        for (i in 1 until wordTexts.size) {
          effectiveLineText = joinText(effectiveLineText, wordTexts[i])
        }
      }
      if (trimJs(effectiveLineText).isEmpty()) {
        return
      }
      var lineBox = boxFromPoints(line.cornerPoints)
      if (lineBox == null) {
        lineBox = validBox(line.boundingBox)
      }
      if (lineBox == null) {
        lineBox = validBox(line.rect)
      }
      if (lineBox != null) {
        items.add(TextItem(trimJs(effectiveLineText), lineBox, lineConf))
        sawBox = true
      } else {
        pushSynthetic(effectiveLineText, lineConf, -1.0)
      }
    }

    val blocks = data?.blocks ?: emptyList()
    if (blocks.isNotEmpty()) {
      for (blk in blocks) {
        val blockRec = blk ?: continue
        val lines = blockRec.lines ?: emptyList()
        if (lines.isEmpty()) {
          // 有些版本 block 本身即一行
          processLine(blockRec.asLine ?: OcrRawLine(value = blockRec.value))
          continue
        }
        for (ln in lines) {
          processLine(ln)
        }
      }
    } else {
      // 兼容扁平 lines 形态
      for (ln in data?.lines ?: emptyList()) {
        processLine(ln)
      }
    }

    // 完全没有结构但有整段文本 → 按换行降级为逐行文本
    if (items.isEmpty() && data != null) {
      val whole = data.value ?: ""
      if (trimJs(whole).isNotEmpty()) {
        for (p in whole.split('\n')) {
          pushSynthetic(p, 1.0, -1.0)
        }
      }
    }

    items.sortWith(compareByYX())

    var fullText = data?.value ?: ""
    if (fullText.isEmpty()) {
      fullText = items.joinToString("\n") { it.text }
    }

    return OcrPageResult(
      items = items,
      engine = ENGINE,
      fullText = fullText,
      pageWidth = pageWidth,
      pageHeight = pageHeight,
      degraded = items.isNotEmpty() && !sawBox,
      warnings = warnings
    )
  }

  /**
   * 便捷入口：从 JSON 字符串构建原始树再归一化（字段形态与 TS 版本一致：
   * blocks[].lines[].words[].cornerPoints / points / boundingBox、行级 cornerPoints / boundingBox、扁平 lines、
   * confidence / score）。非法 JSON 或顶层不是对象时按空结果处理。
   */
  fun normalizeJson(json: String, pageWidth: Int, pageHeight: Int): OcrPageResult {
    val root = try {
      JSONTokener(json).nextValue() as? JSONObject
    } catch (e: JSONException) {
      null
    }
    return normalize(root?.let { toPage(it) }, pageWidth, pageHeight)
  }

  // ------------------------------------------------------------------
  // 公共工具（与 TS 版同名静态方法对应）
  // ------------------------------------------------------------------

  /** 四点坐标 → 外接框；坐标缺失或非有限的点被忽略，无有效点返回 null */
  fun boxFromPoints(points: List<OcrRawPoint?>?): Box? {
    var minX = Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    var count = 0
    for (p in points ?: emptyList()) {
      if (p == null) {
        continue
      }
      val px = p.x
      val py = p.y
      if (px != null && py != null && px.isFinite() && py.isFinite()) {
        minX = min(minX, px)
        minY = min(minY, py)
        maxX = max(maxX, px)
        maxY = max(maxY, py)
        count++
      }
    }
    if (count == 0 || maxX < minX || maxY < minY) {
      return null
    }
    return Box(minX, minY, maxX, maxY)
  }

  /** 置信度：confidence（0~1）优先，其次 score（0~1），都没有则 1.0 */
  fun confidenceOf(confidence: Double?, score: Double?): Double {
    if (confidence != null && confidence >= 0 && confidence <= 1) {
      return confidence
    }
    if (score != null && score >= 0 && score <= 1) {
      return score
    }
    return 1.0
  }

  /** 合并相邻词文本：CJK 之间不加空格，其余以单空格连接 */
  fun joinText(left: String, right: String): String {
    if (left.isEmpty()) {
      return right
    }
    if (right.isEmpty()) {
      return left
    }
    val lastCh = left[left.length - 1]
    val firstCh = right[0]
    if (isCjk(lastCh) || isCjk(firstCh)) {
      return left + right
    }
    return "$left $right"
  }

  private fun isCjk(ch: Char): Boolean {
    val code = ch.code
    return code in 0x2E80..0x9FFF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF
  }

  private fun verticalOverlapRatio(a: Box, b: Box): Double {
    val ov = min(a.y1, b.y1) - max(a.y0, b.y0)
    val minH = min(max(1.0, a.y1 - a.y0), max(1.0, b.y1 - b.y0))
    return ov / minH
  }

  private fun copyBox(b: Box): Box = Box(b.x0, b.y0, b.x1, b.y1)

  /** 矩形框候选的合法性检查（与 TS boxFromRect 的接受条件一致） */
  private fun validBox(b: Box?): Box? {
    if (b == null || !b.x0.isFinite() || !b.y0.isFinite() || !b.x1.isFinite() || !b.y1.isFinite()) {
      return null
    }
    if (b.x1 < b.x0 || b.y1 < b.y0) {
      return null
    }
    return b
  }

  /** 与 TS 排序比较器 (a.y0 - b.y0) || (a.x0 - b.x0) 一致：相等时保持原顺序（稳定排序） */
  private fun compareByYX(): Comparator<TextItem> = Comparator { a, b ->
    val dy = a.box.y0 - b.box.y0
    if (dy != 0.0) signOf(dy) else signOf(a.box.x0 - b.box.x0)
  }

  private fun signOf(d: Double): Int {
    if (d > 0) return 1
    if (d < 0) return -1
    return 0
  }

  // ------------------------------------------------------------------
  // JSON → 类型化树
  // ------------------------------------------------------------------
  private fun toPage(o: JSONObject): OcrRawPage {
    return OcrRawPage(
      value = o.opt("value") as? String,
      blocks = toList(o.opt("blocks")) { toBlock(it) },
      lines = toList(o.opt("lines")) { toLine(it) }
    )
  }

  private fun toBlock(v: Any?): OcrRawBlock? {
    val o = toRecord(v) ?: return null
    return OcrRawBlock(
      value = o.opt("value") as? String,
      lines = toList(o.opt("lines")) { toLine(it) },
      asLine = toLine(o)
    )
  }

  private fun toLine(v: Any?): OcrRawLine? {
    val o = toRecord(v) ?: return null
    return OcrRawLine(
      value = o.opt("value") as? String,
      words = toList(o.opt("words")) { toWord(it) },
      boundingBox = boxFromRect(o.opt("boundingBox")),
      cornerPoints = toList(o.opt("cornerPoints")) { toPoint(it) },
      rect = boxFromRect(o),
      confidence = numOf(o, "confidence"),
      score = numOf(o, "score")
    )
  }

  private fun toWord(v: Any?): OcrRawWord? {
    val o = toRecord(v) ?: return null
    return OcrRawWord(
      value = o.opt("value") as? String,
      cornerPoints = toList(o.opt("cornerPoints")) { toPoint(it) },
      points = toList(o.opt("points")) { toPoint(it) },
      boundingBox = boxFromRect(o.opt("boundingBox")),
      confidence = numOf(o, "confidence"),
      score = numOf(o, "score")
    )
  }

  private fun toPoint(v: Any?): OcrRawPoint? {
    val o = toRecord(v) ?: return null
    return OcrRawPoint(numOf(o, "x"), numOf(o, "y"))
  }

  /** 与 TS toRecord 一致：对象原样返回；字符串按 JSON 解析；其它（含数组、null）→ null */
  private fun toRecord(v: Any?): JSONObject? {
    if (v is String) {
      return try {
        JSONTokener(v).nextValue() as? JSONObject
      } catch (e: JSONException) {
        null
      }
    }
    return v as? JSONObject
  }

  /** 与 TS toArray 一致：仅数组返回元素列表（JSON null 元素保留为 null），其它 → null */
  private fun <T> toList(v: Any?, map: (Any?) -> T): List<T?>? {
    val arr = v as? JSONArray ?: return null
    return (0 until arr.length()).map { map(arr.opt(it)) }
  }

  private fun numOf(o: JSONObject, key: String): Double? {
    return (o.opt(key) as? Number)?.toDouble()
  }

  /** 兼容形态：{left,top,right,bottom} 或 {x,y,width,height} → 矩形框 */
  private fun boxFromRect(v: Any?): Box? {
    val rec = v as? JSONObject ?: return null
    val l = numOf(rec, "left")
    val t = numOf(rec, "top")
    val r = numOf(rec, "right")
    val b = numOf(rec, "bottom")
    if (l != null && t != null && r != null && b != null && r >= l && b >= t) {
      return Box(l, t, r, b)
    }
    val x = numOf(rec, "x")
    val y = numOf(rec, "y")
    val w = numOf(rec, "width")
    val h = numOf(rec, "height")
    if (x != null && y != null && w != null && h != null && w >= 0 && h >= 0) {
      return Box(x, y, x + w, y + h)
    }
    return null
  }

  /**
   * 与 JavaScript String.prototype.trim() 一致的空白集合
   * （含不换行空格 U+00A0、全角空格 U+3000 等；OCR 文本中常见），JVM 的 String.trim() 不覆盖这些字符。
   */
  private fun trimJs(s: String): String {
    var start = 0
    var end = s.length
    while (start < end && isJsWhitespace(s[start])) {
      start++
    }
    while (end > start && isJsWhitespace(s[end - 1])) {
      end--
    }
    return s.substring(start, end)
  }

  private fun isJsWhitespace(c: Char): Boolean {
    return when (c) {
      '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', '\u0020', '\u00A0', '\u1680',
      '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF' -> true
      else -> c in '\u2000'..'\u200A'
    }
  }
}

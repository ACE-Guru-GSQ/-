package com.oitx.tableconverter.core.xlsx

import com.oitx.tableconverter.core.model.SheetCell
import com.oitx.tableconverter.core.model.ValueKind
import com.oitx.tableconverter.core.model.WorkbookSpec
import com.oitx.tableconverter.core.model.WorksheetSpec
import com.oitx.tableconverter.core.util.Geom
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 真正的 XLSX（OOXML SpreadsheetML）生成器（纯 Kotlin，零第三方依赖）。
 * 与 HarmonyOS core/xlsx/XlsxWriter.ets 行为一致，产出的各 XML 部件逐字节相同。
 *
 * 生成符合 ECMA-376 / Office Open XML 规范的电子表格包：
 *  - [Content_Types].xml / _rels/.rels
 *  - docProps/core.xml + app.xml
 *  - xl/workbook.xml + xl/_rels/workbook.xml.rels
 *  - xl/styles.xml（表头/正文/数字/日期/百分比/标题样式 + 边框）
 *  - xl/worksheets/sheetN.xml（inlineStr 文本 + 数字 + 日期序列 + 合并单元格）
 *
 * 目标兼容 Microsoft Excel 与 WPS Office。
 */
object XlsxWriter {
  /** 生成一个 .xlsx 文件的字节流 */
  fun buildWorkbook(wb: WorkbookSpec): ByteArray {
    val sheets = validSheetNames(if (wb.sheets.isNotEmpty()) wb.sheets else emptySheet())
    val entries = mutableListOf<ZipEntry>()

    // ---- [Content_Types].xml ----
    val ct = StringBuilder()
    ct.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    ct.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
    ct.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
    ct.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
    ct.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
    for (i in sheets.indices) {
      ct.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
        .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
    }
    ct.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
    ct.append("<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>")
    ct.append("<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>")
    ct.append("</Types>")
    entries.add(ZipEntry("[Content_Types].xml", bytes(ct.toString())))

    // ---- _rels/.rels ----
    val rels = StringBuilder()
    rels.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    rels.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
    rels.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>")
    rels.append("<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>")
    rels.append("<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>")
    rels.append("</Relationships>")
    entries.add(ZipEntry("_rels/.rels", bytes(rels.toString())))

    // ---- docProps/core.xml ----
    val nowIso = nowIsoString()
    val core = StringBuilder()
    core.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    core.append("<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\"")
    core.append(" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\"")
    core.append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">")
    core.append("<dc:title>").append(esc(wb.fileName)).append("</dc:title>")
    core.append("<dc:creator>离线表格转换器</dc:creator>")
    core.append("<cp:lastModifiedBy>离线表格转换器</cp:lastModifiedBy>")
    core.append("<dcterms:created xsi:type=\"dcterms:W3CDTF\">").append(nowIso).append("</dcterms:created>")
    core.append("<dcterms:modified xsi:type=\"dcterms:W3CDTF\">").append(nowIso).append("</dcterms:modified>")
    core.append("</cp:coreProperties>")
    entries.add(ZipEntry("docProps/core.xml", bytes(core.toString())))

    // ---- docProps/app.xml ----
    val app = StringBuilder()
    app.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    app.append("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"")
    app.append(" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">")
    app.append("<Application>离线表格转换器</Application>")
    app.append("</Properties>")
    entries.add(ZipEntry("docProps/app.xml", bytes(app.toString())))

    // ---- xl/workbook.xml ----
    val wbx = StringBuilder()
    wbx.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    wbx.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"")
    wbx.append(" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
    wbx.append("<bookViews><workbookView xWindow=\"0\" yWindow=\"0\" windowWidth=\"20000\" windowHeight=\"12000\"/></bookViews>")
    wbx.append("<sheets>")
    for (i in sheets.indices) {
      wbx.append("<sheet name=\"").append(esc(sheets[i].name)).append("\" sheetId=\"").append(i + 1)
        .append("\" r:id=\"rId").append(i + 1).append("\"/>")
    }
    wbx.append("</sheets></workbook>")
    entries.add(ZipEntry("xl/workbook.xml", bytes(wbx.toString())))

    // ---- xl/_rels/workbook.xml.rels ----
    val wbRels = StringBuilder()
    wbRels.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    wbRels.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
    for (i in sheets.indices) {
      wbRels.append("<Relationship Id=\"rId").append(i + 1)
        .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
        .append(i + 1).append(".xml\"/>")
    }
    wbRels.append("<Relationship Id=\"rId").append(sheets.size + 1)
      .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
    wbRels.append("</Relationships>")
    entries.add(ZipEntry("xl/_rels/workbook.xml.rels", bytes(wbRels.toString())))

    // ---- xl/styles.xml ----
    entries.add(ZipEntry("xl/styles.xml", bytes(stylesXml())))

    // ---- xl/worksheets/sheetN.xml ----
    for (i in sheets.indices) {
      entries.add(ZipEntry("xl/worksheets/sheet" + (i + 1) + ".xml", bytes(sheetXml(sheets[i]))))
    }

    return ZipWriter.zipStore(entries)
  }

  // ------------------------------------------------------------------
  // 工作表 XML
  // ------------------------------------------------------------------
  private fun sheetXml(ws: WorksheetSpec): String {
    val colCount = max(1, max(ws.colCount, if (ws.rows.isNotEmpty()) ws.rows[0].size else 1))
    // 行布局：标题行（可选）→ rows[0]（hasHeader 时为表头行）→ 其余数据行。
    // 表头就是 rows[0]，不再额外预留空行（历史缺陷：每张表导出后多出一行空白）。
    val dataStart = 1 + (if (ws.title.isNotEmpty()) 1 else 0)

    val s = StringBuilder()
    s.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    s.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
    s.append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>")
    s.append("<sheetFormatPr defaultRowHeight=\"18\" baseColWidth=\"10\"/>")

    // 列宽
    val widths = columnWidths(ws)
    s.append("<cols>")
    for (c in 0 until colCount) {
      s.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1).append("\" width=\"")
        .append(JsNumber.toString(widths[c])).append("\" customWidth=\"1\"/>")
    }
    s.append("</cols>")

    s.append("<sheetData>")

    if (ws.title.isNotEmpty()) {
      s.append("<row r=\"1\" ht=\"24\" customHeight=\"1\">")
      s.append("<c r=\"A1\" s=\"6\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(esc(clip(ws.title)))
        .append("</t></is></c>")
      s.append("</row>")
    }

    for (r in ws.rows.indices) {
      val sheetRow = dataStart + r
      val isHeader = ws.hasHeader && r == 0
      s.append("<row r=\"").append(sheetRow).append("\">")
      val row = ws.rows[r]
      val cellCount = min(colCount, row.size)
      for (c in 0 until cellCount) {
        val ref = colLetter(c) + sheetRow
        val colKind = ws.columnKinds.getOrNull(c) ?: ""
        s.append(cellXml(row[c], ref, isHeader, colKind))
      }
      s.append("</row>")
    }
    s.append("</sheetData>")

    // 合并单元格：网格合并 + 标题行合并
    val mergeRefs = mutableListOf<String>()
    if (ws.title.isNotEmpty() && colCount > 1) {
      mergeRefs.add("A1:" + colLetter(colCount - 1) + "1")
    }
    for (mg in ws.merges) {
      val r1 = mg.r1 + dataStart
      val r2 = mg.r2 + dataStart
      if (r1 != r2 || mg.c1 != mg.c2) {
        mergeRefs.add(colLetter(mg.c1) + r1 + ":" + colLetter(mg.c2) + r2)
      }
    }
    if (mergeRefs.isNotEmpty()) {
      s.append("<mergeCells count=\"").append(mergeRefs.size).append("\">")
      for (ref in mergeRefs) {
        s.append("<mergeCell ref=\"").append(ref).append("\"/>")
      }
      s.append("</mergeCells>")
    }

    s.append("<pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/>")
    s.append("</worksheet>")
    return s.toString()
  }

  /** Excel 单元格文本上限（UTF-16 代码单元） */
  private const val MAX_CELL_TEXT: Int = 32767

  private fun clip(text: String): String {
    return if (text.length > MAX_CELL_TEXT) text.substring(0, MAX_CELL_TEXT) else text
  }

  /**
   * 单个单元格；cell 为 null（Kotlin 模型允许的空白格）时按空文本处理。
   * @param colKind 列语义类型：code / text 强制 inlineStr（证券编码保留前导 0）；datetime 强制 yyyy-mm-dd hh:mm:ss 样式（s=7）
   */
  private fun cellXml(cell: SheetCell?, ref: String, isHeader: Boolean, colKind: String = ""): String {
    val text = clip(cell?.text ?: "")
    if (isHeader) {
      if (text.isEmpty()) {
        return "<c r=\"$ref\" s=\"1\"/>"
      }
      return "<c r=\"$ref\" s=\"1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + esc(text) + "</t></is></c>"
    }
    val forceText = colKind == "code" || colKind == "text"
    // 非有限数值（NaN/Infinity）不是合法的 OOXML 数值，退回为文本以保持文件可打开
    if (cell != null) {
      val finite = cell.num.isFinite()
      if (cell.kind == ValueKind.NUMBER && finite && !forceText) {
        val styleId = if (cell.percent) 5 else 3
        return "<c r=\"$ref\" s=\"$styleId\"><v>" + numStr(cell.num) + "</v></c>"
      }
      if (cell.kind == ValueKind.DATE && finite && !forceText) {
        // 带时间部分（或 datetime 列）用 s=7 yyyy-mm-dd hh:mm:ss，否则 s=4 yyyy-mm-dd
        val withTime = colKind == "datetime" || cell.hasTime || cell.num != floor(cell.num)
        return "<c r=\"$ref\" s=\"" + (if (withTime) 7 else 4) + "\"><v>" + numStr(cell.num) + "</v></c>"
      }
    }
    if (text.isEmpty()) {
      return "<c r=\"$ref\" s=\"2\"/>"
    }
    return "<c r=\"$ref\" s=\"2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + esc(text) + "</t></is></c>"
  }

  // ------------------------------------------------------------------
  // 样式
  // ------------------------------------------------------------------
  private fun stylesXml(): String {
    val x = StringBuilder()
    x.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
    x.append("<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
    // ECMA-376 规定的元素顺序：numFmts → fonts → fills → borders → cellStyleXfs → cellXfs → cellStyles
    x.append("<numFmts count=\"3\">")
    x.append("<numFmt numFmtId=\"164\" formatCode=\"yyyy-mm-dd\"/>")
    x.append("<numFmt numFmtId=\"165\" formatCode=\"0.00%\"/>")
    x.append("<numFmt numFmtId=\"166\" formatCode=\"yyyy-mm-dd hh:mm:ss\"/>")
    x.append("</numFmts>")
    x.append("<fonts count=\"3\">")
    x.append("<font><sz val=\"11\"/><color rgb=\"FF000000\"/><name val=\"Calibri\"/><family val=\"2\"/></font>")
    x.append("<font><b/><sz val=\"11\"/><color rgb=\"FF1F1F1F\"/><name val=\"Calibri\"/><family val=\"2\"/></font>")
    x.append("<font><b/><sz val=\"14\"/><color rgb=\"FF0B57D0\"/><name val=\"Calibri\"/><family val=\"2\"/></font>")
    x.append("</fonts>")
    x.append("<fills count=\"3\">")
    x.append("<fill><patternFill patternType=\"none\"/></fill>")
    x.append("<fill><patternFill patternType=\"gray125\"/></fill>")
    x.append("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFD3E3FD\"/><bgColor indexed=\"64\"/></patternFill></fill>")
    x.append("</fills>")
    x.append("<borders count=\"2\">")
    x.append("<border><left/><right/><top/><bottom/><diagonal/></border>")
    x.append("<border><left style=\"thin\"><color rgb=\"FFC4C7C5\"/></left><right style=\"thin\"><color rgb=\"FFC4C7C5\"/></right>")
    x.append("<top style=\"thin\"><color rgb=\"FFC4C7C5\"/></top><bottom style=\"thin\"><color rgb=\"FFC4C7C5\"/></bottom><diagonal/></border>")
    x.append("</borders>")
    x.append("<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>")
    x.append("<cellXfs count=\"8\">")
    x.append("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>")
    // 1 表头：加粗 + 填充 + 边框 + 居中
    x.append("<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">")
    x.append("<alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>")
    // 2 正文文本：边框
    x.append("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\">")
    x.append("<alignment vertical=\"center\" wrapText=\"1\"/></xf>")
    // 3 数字：右对齐
    x.append("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyBorder=\"1\" applyNumberFormat=\"1\" applyAlignment=\"1\">")
    x.append("<alignment horizontal=\"right\" vertical=\"center\"/></xf>")
    // 4 日期：yyyy-mm-dd
    x.append("<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\">")
    x.append("<alignment horizontal=\"center\" vertical=\"center\"/></xf>")
    // 5 百分比：0.00%
    x.append("<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\">")
    x.append("<alignment horizontal=\"right\" vertical=\"center\"/></xf>")
    // 6 标题：蓝色加粗大字
    x.append("<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\">")
    x.append("<alignment vertical=\"center\"/></xf>")
    // 7 日期时间：yyyy-mm-dd hh:mm:ss（v2.0，成交日期等带时间的列）
    x.append("<xf numFmtId=\"166\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>")
    x.append("</cellXfs>")
    x.append("<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>")
    x.append("</styleSheet>")
    return x.toString()
  }

  // ------------------------------------------------------------------
  // 工具
  // ------------------------------------------------------------------

  /** 最后一道防线：写出前保证工作表名合法且唯一（即使调用方未清洗） */
  private fun validSheetNames(sheets: List<WorksheetSpec>): List<WorksheetSpec> {
    val used = mutableListOf<String>() // 小写比较：Excel 工作表名不区分大小写
    val out = mutableListOf<WorksheetSpec>()
    for (ws in sheets) {
      var name = Geom.sanitizeSheetName(ws.name)
      if (used.contains(name.lowercase())) {
        var i = 2
        while (used.contains(dedupName(name, i).lowercase()) && i < 1000) {
          i++
        }
        name = dedupName(name, i)
      }
      used.add(name.lowercase())
      out.add(ws.copy(name = name, columnKinds = ws.columnKinds))
    }
    return out
  }

  /** 重名修正：截短到 31 字符以内后追加 "_序号" */
  private fun dedupName(name: String, i: Int): String {
    val suffix = "_" + i
    return name.substring(0, min(name.length, 31 - suffix.length)) + suffix
  }

  private fun emptySheet(): List<WorksheetSpec> {
    val emptyCell = SheetCell("", ValueKind.TEXT, 0.0, false, 1.0, false)
    val ws = WorksheetSpec("Sheet1", "", false, mutableListOf(mutableListOf(emptyCell)), mutableListOf(), 1)
    return listOf(ws)
  }

  /** XML 转义：&amp; &lt; &gt; &quot; &apos;，并移除 OOXML 不允许直接出现的控制字符 */
  private fun esc(text: String): String {
    return text
      .replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
      .replace("'", "&apos;")
      // 控制字符（OOXML 不允许直接出现）
      .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
  }

  private fun numStr(n: Double): String {
    if (!n.isFinite()) {
      return JsNumber.toString(n) // 调用方已保证有限；此处仅保持与 JS String() 相同的兜底文本
    }
    if (isJsInteger(n) && abs(n) < 1e15) {
      return n.toLong().toString()
    }
    // Number(n.toFixed(10))：四舍五入到 10 位小数后再取最短表示
    val fixed = BigDecimal(n).setScale(10, RoundingMode.HALF_UP).toDouble()
    return JsNumber.toString(fixed)
  }

  /** JavaScript Number.isInteger 的等价判断（有限且无小数部分） */
  private fun isJsInteger(n: Double): Boolean = n.isFinite() && n == floor(n)

  private fun colLetter(index: Int): String {
    var n = index
    var out = ""
    do {
      out = ('A'.code + (n % 26)).toChar() + out
      n = n / 26 - 1
    } while (n >= 0)
    return out
  }

  private fun columnWidths(ws: WorksheetSpec): DoubleArray {
    val colCount = max(1, max(ws.colCount, if (ws.rows.isNotEmpty()) ws.rows[0].size else 1))
    val maxLens = IntArray(colCount) { 6 }
    // 表头与数据计入列宽
    for (r in ws.rows.indices) {
      val row = ws.rows[r]
      for (c in 0 until min(row.size, colCount)) {
        val len = visualWidth(row[c]?.text ?: "")
        if (len > maxLens[c]) {
          maxLens[c] = len
        }
      }
    }
    val widths = DoubleArray(colCount)
    for (c in 0 until colCount) {
      val w = max(8.0, min(50.0, maxLens[c] + 3.0))
      widths[c] = Math.round(w * 100) / 100.0
    }
    return widths
  }

  private fun visualWidth(text: String): Int {
    var n = 0
    for (ch in text.codePoints()) {
      n += if (ch > 0x2E7F) 2 else 1
    }
    return n
  }

  private fun bytes(text: String): ByteArray {
    return text.toByteArray(Charsets.UTF_8)
  }

  /** 与 JS new Date().toISOString() 相同的格式（UTC，毫秒精度） */
  private fun nowIsoString(): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date())
  }
}

/**
 * 与 JavaScript Number.prototype.toString() 一致的数值字符串：
 * 取能唯一还原到该值的最短十进制数字，再按 JS 规则选择普通计数法 / 指数计数法。
 * （JVM 自带的 Double.toString 在 ≥1e7 时即切换为指数计数法，与 JS 输出不同，故单独实现。）
 */
private object JsNumber {
  fun toString(x: Double): String {
    if (x.isNaN()) return "NaN"
    if (x == 0.0) return "0" // 含 -0
    if (x == Double.POSITIVE_INFINITY) return "Infinity"
    if (x == Double.NEGATIVE_INFINITY) return "-Infinity"
    if (x < 0) return "-" + toString(-x)

    // 最短且能唯一还原到 x 的 k 位十进制数字（HALF_EVEN 取最接近 x 者，与 JS 的取舍规则一致）
    var p = 1
    var bd: BigDecimal
    while (true) {
      bd = BigDecimal(x).round(MathContext(p, RoundingMode.HALF_EVEN))
      if (bd.toDouble() == x || p == 17) break
      p++
    }
    bd = bd.stripTrailingZeros()
    val digits = bd.unscaledValue().toString()
    val k = digits.length
    val e = k - bd.scale() // 规范化后小数点前的位数
    if (e in k..21) return digits + "0".repeat(e - k)
    if (e in 1..21) return digits.substring(0, e) + "." + digits.substring(e)
    if (e in -5..0) return "0." + "0".repeat(-e) + digits
    val exp = e - 1
    val sign = if (exp >= 0) "+" else "-"
    val mantissa = if (k == 1) digits else digits[0] + "." + digits.substring(1)
    return mantissa + "e" + sign + abs(exp)
  }
}

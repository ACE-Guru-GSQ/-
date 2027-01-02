package com.oitx.tableconverter.core.xlsx

import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
import javax.xml.stream.XMLStreamException

/**
 * 测试辅助：读回 XLSX 包内容。
 *  - entries / entry：对应 TS 测试中的 zipReadDirectory + zipReadEntry（java.util.zip.ZipInputStream，读取到底即校验 CRC）
 *  - zipConsistency：写出临时文件后用 ZipFile 逐条目读回，核对长度与 CRC（TS："所有条目均可完整读取"）
 *  - sheetValues / merges / sheetNames：用 JDK 自带的 StAX 解析器独立读回单元格值 / 合并区域 / 工作表名
 *  - violations：对应 scripts/verify_xlsx.py 的结构 + OOXML 规则检查，返回违规列表（空表示通过）
 */
object XlsxTestSupport {
  private val REQUIRED_PARTS = listOf(
    "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml"
  )
  private val STYLES_ORDER = listOf("numFmts", "fonts", "fills", "borders", "cellStyleXfs", "cellXfs", "cellStyles")
  private val FORBIDDEN_SHEET_CHARS = "\\/?*[]:"

  /** 按写入顺序读出全部条目 */
  fun entries(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
      while (true) {
        val e = zis.nextEntry ?: break
        out[e.name] = zis.readBytes()
        zis.closeEntry()
      }
    }
    return out
  }

  fun entry(bytes: ByteArray, name: String): String {
    val data = entries(bytes)[name] ?: throw AssertionError("缺少部件: $name")
    return String(data, Charsets.UTF_8)
  }

  /** ZipFile（中央目录）逐条目读回：长度与 CRC 必须和目录记录一致；返回不一致的描述 */
  fun zipConsistency(bytes: ByteArray): List<String> {
    val problems = mutableListOf<String>()
    val tmp = File.createTempFile("oitx-xlsx-", ".zip")
    try {
      tmp.writeBytes(bytes)
      ZipFile(tmp).use { zf ->
        val en = zf.entries()
        while (en.hasMoreElements()) {
          val e = en.nextElement()
          val data = zf.getInputStream(e).use { it.readBytes() }
          if (data.size.toLong() != e.size) problems.add("条目长度不一致: ${e.name}")
          if (ZipWriter.crc32(data) != e.crc) problems.add("条目 CRC 不一致: ${e.name}")
        }
      }
    } finally {
      tmp.delete()
    }
    return problems
  }

  /** 样本输出目录（Gradle 通过系统属性 oitx.xlsxOutDir 指定） */
  fun outDir(): File {
    val dir = File(System.getProperty("oitx.xlsxOutDir") ?: "build/xlsx-samples")
    dir.mkdirs()
    return dir
  }

  fun writeSample(name: String, bytes: ByteArray): File {
    val file = File(outDir(), name)
    file.writeBytes(bytes)
    return file
  }

  private fun newReader(xml: ByteArray): XMLStreamReader {
    val f = XMLInputFactory.newInstance()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    f.setProperty(XMLInputFactory.IS_COALESCING, true)
    return f.createXMLStreamReader(ByteArrayInputStream(xml))
  }

  private fun readFully(xml: ByteArray, body: (XMLStreamReader) -> Unit) {
    val r = newReader(xml)
    try {
      while (r.hasNext()) {
        body(r)
        r.next()
      }
    } finally {
      r.close()
    }
  }

  /** 整个文档读完一遍（任何非良构内容都会抛出 XMLStreamException） */
  fun assertWellFormed(name: String, xml: ByteArray) {
    try {
      readFully(xml) { }
    } catch (e: XMLStreamException) {
      throw AssertionError("$name: XML 解析失败 ${e.message}", e)
    }
  }

  /** 工作表读回信息 */
  class SheetInfo(
    val values: Map<String, Any>,
    val cellTotal: Int,
    val inlineStrMissing: Int,
    val merges: List<String>,
    val paneErrors: List<String>
  )

  /** 单个工作表 XML → 单元格值（inlineStr 为文本；数值：整数→Long，否则 Double，再否则原文本） */
  fun sheetInfo(xml: ByteArray): SheetInfo {
    val values = LinkedHashMap<String, Any>()
    val merges = mutableListOf<String>()
    val paneErrors = mutableListOf<String>()
    var cellTotal = 0
    var inlineStrMissing = 0
    var ref = ""
    var type = ""
    var inV = false
    var inT = false
    var hasT = false
    val sb = StringBuilder()
    var vText: String? = null
    var tText: String? = null
    readFully(xml) { r ->
      when (r.eventType) {
        XMLStreamConstants.START_ELEMENT -> when (r.localName) {
          "c" -> {
            ref = r.getAttributeValue(null, "r") ?: ""
            type = r.getAttributeValue(null, "t") ?: ""
            cellTotal++
            vText = null
            tText = null
            hasT = false
          }
          "v" -> {
            inV = true
            sb.setLength(0)
          }
          "t" -> {
            inT = true
            hasT = true
            sb.setLength(0)
          }
          "mergeCell" -> merges.add(r.getAttributeValue(null, "ref") ?: "")
          "pane" -> {
            val xs = (r.getAttributeValue(null, "xSplit") ?: "0").toDoubleOrNull() ?: 0.0
            val ys = (r.getAttributeValue(null, "ySplit") ?: "0").toDoubleOrNull() ?: 0.0
            if (xs <= 0 && ys <= 0) paneErrors.add("含无意义的冻结窗格（xSplit/ySplit 均为 0）")
          }
        }
        XMLStreamConstants.CHARACTERS -> if (inV || inT) sb.append(r.text)
        XMLStreamConstants.END_ELEMENT -> when (r.localName) {
          "v" -> {
            vText = sb.toString()
            inV = false
          }
          "t" -> {
            tText = sb.toString()
            inT = false
          }
          "c" -> {
            if (type == "inlineStr") {
              if (!hasT) inlineStrMissing++
              values[ref] = tText ?: ""
            } else {
              val v = vText
              if (v != null) values[ref] = parseValue(v)
            }
          }
        }
      }
    }
    return SheetInfo(values, cellTotal, inlineStrMissing, merges, paneErrors)
  }

  private fun parseValue(txt: String): Any {
    txt.toLongOrNull()?.let { return it }
    txt.toDoubleOrNull()?.let { return it }
    return txt
  }

  /** 工作簿中各工作表（按顺序）：sheet1.xml、sheet2.xml… */
  fun sheets(bytes: ByteArray): List<SheetInfo> {
    val all = entries(bytes)
    return (1..Int.MAX_VALUE).takeWhile { "xl/worksheets/sheet$it.xml" in all }
      .map { sheetInfo(all.getValue("xl/worksheets/sheet$it.xml")) }
  }

  /** workbook.xml 中的工作表名（按顺序） */
  fun sheetNames(bytes: ByteArray): List<String> {
    val names = mutableListOf<String>()
    readFully(entries(bytes).getValue("xl/workbook.xml")) { r ->
      if (r.eventType == XMLStreamConstants.START_ELEMENT && r.localName == "sheet") {
        names.add(r.getAttributeValue(null, "name") ?: "")
      }
    }
    return names
  }

  /** 各工作表的合并区域（工作表名 → ref 列表） */
  fun merges(bytes: ByteArray): Map<String, List<String>> {
    val names = sheetNames(bytes)
    val infos = sheets(bytes)
    return names.indices.associate { names[it] to infos[it].merges }
  }

  /** 各工作表的单元格值（工作表名 → {ref: value}） */
  fun values(bytes: ByteArray): Map<String, Map<String, Any>> {
    val names = sheetNames(bytes)
    val infos = sheets(bytes)
    return names.indices.associate { names[it] to infos[it].values }
  }

  /** styles.xml 顶层子元素（去命名空间） */
  private fun styleChildTags(xml: ByteArray): List<String> {
    val tags = mutableListOf<String>()
    var depth = 0
    readFully(xml) { r ->
      when (r.eventType) {
        XMLStreamConstants.START_ELEMENT -> {
          depth++
          if (depth == 2) tags.add(r.localName)
        }
        XMLStreamConstants.END_ELEMENT -> depth--
      }
    }
    return tags
  }

  /**
   * 对应 scripts/verify_xlsx.py：ZIP 完整性、必需部件、全部部件为良构 XML、inlineStr 结构、
   * 工作表名约束、styles.xml 元素顺序、theme 引用自洽、冻结窗格合法性。返回违规描述。
   */
  fun violations(bytes: ByteArray): List<String> {
    val errs = mutableListOf<String>()
    errs.addAll(zipConsistency(bytes))
    val all = entries(bytes)
    for (part in REQUIRED_PARTS) {
      if (part !in all) errs.add("缺少部件 $part")
    }
    for ((name, data) in all) {
      if (name.endsWith(".xml") || name.endsWith(".rels")) {
        try {
          assertWellFormed(name, data)
        } catch (e: AssertionError) {
          errs.add(e.message ?: "$name: XML 解析失败")
        }
      }
    }
    if (!all.containsKey("xl/workbook.xml") || !all.containsKey("xl/styles.xml")) return errs
    if (errs.any { it.contains("XML 解析失败") }) return errs
    val names = sheetNames(bytes)
    if (names.isEmpty()) errs.add("workbook 无工作表")
    val seen = mutableSetOf<String>()
    for (nm in names) {
      if (nm.isEmpty()) errs.add("存在空工作表名")
      if (nm.length > 31) errs.add("工作表名超过 31 字符: '$nm'")
      if (nm.any { it in FORBIDDEN_SHEET_CHARS }) errs.add("工作表名含非法字符: '$nm'")
      if (nm != nm.trim() || nm.startsWith("'") || nm.endsWith("'")) errs.add("工作表名首尾为空白或单引号: '$nm'")
      if (nm.equals("history", ignoreCase = true)) errs.add("工作表名使用了保留名 History")
      if (!seen.add(nm.lowercase())) errs.add("工作表名重复（不区分大小写）: '$nm'")
    }
    for ((i, info) in sheets(bytes).withIndex()) {
      repeat(info.inlineStrMissing) { errs.add("sheet${i + 1} inlineStr 单元格缺少 <is><t>") }
      errs.addAll(info.paneErrors)
    }
    val styles = all.getValue("xl/styles.xml")
    val orderIdx = styleChildTags(styles).mapNotNull { STYLES_ORDER.indexOf(it).takeIf { i -> i >= 0 } }
    if (orderIdx != orderIdx.sorted()) errs.add("styles.xml 子元素顺序不符合规范: $orderIdx")
    if (all.keys.none { it.startsWith("xl/theme/") } && String(styles, Charsets.UTF_8).contains("theme=")) {
      errs.add("未打包 theme 部件却引用了 theme 颜色")
    }
    return errs
  }
}

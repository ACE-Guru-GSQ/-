package com.oitx.tableconverter.core.history

import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.core.model.FieldConflict
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.floor
import kotlin.math.max

/**
 * 历史任务编解码（纯 Kotlin，JSON 使用 org.json）：
 *   - serialize：HistoryPayload → JSON 字符串
 *   - deserialize：JSON → 校验并修复后的 HistoryPayload（损坏返回 null）
 *   - isValidTaskId：任务 ID 必须是 UUID（防止路径穿越）
 * 旧版本（v1.0.0）写入的数据缺少 thumbPaths / warnings 字段，读取时自动补齐。
 * 与 HarmonyOS core/history/HistoryCodec.ets 行为一致（文件格式相同）。
 */
object HistoryCodec {
  private val TASK_ID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

  fun isValidTaskId(id: String): Boolean {
    return TASK_ID_RE.matches(id)
  }

  fun serialize(payload: HistoryPayload): String {
    return toJson(payload).toString()
  }

  /** 解析并修复；任何无法修复的损坏都返回 null */
  fun deserialize(text: String): HistoryPayload? {
    val rec = parseTopLevel(text) as? JSONObject ?: return null
    val meta = repairMeta(rec.opt("meta")) ?: return null
    val grids = mutableListOf<TableGrid>()
    val gridsRaw = rec.opt("grids")
    if (gridsRaw is JSONArray) {
      for (i in 0 until gridsRaw.length()) {
        grids.add(repairGrid(gridsRaw.opt(i)))
      }
    }
    val names = stringArray(rec.opt("names"), grids.size, meta.name)
    val degraded = booleanArray(rec.opt("degraded"), grids.size)
    val sourcePaths = stringArray(rec.opt("sourcePaths"), grids.size, "")
    val thumbPaths = stringArray(rec.opt("thumbPaths"), grids.size, "")
    val warnings = stringList(rec.opt("warnings"))
    return HistoryPayload(
      meta = meta,
      grids = grids,
      names = names,
      degraded = degraded,
      sourcePaths = sourcePaths,
      thumbPaths = thumbPaths,
      warnings = warnings,
      colWidths = mutableListOf()
    )
  }

  /** 索引文件（HistoryTaskMeta 列表）解析：丢弃非法条目，ID 非法一律剔除 */
  fun parseIndex(text: String): MutableList<HistoryTaskMeta> {
    val out = mutableListOf<HistoryTaskMeta>()
    val root = parseTopLevel(text)
    if (root is JSONArray) {
      val seen = mutableListOf<String>()
      for (i in 0 until root.length()) {
        val meta = repairMeta(root.opt(i))
        if (meta != null && !seen.contains(meta.id)) {
          seen.add(meta.id)
          out.add(meta)
        }
      }
    }
    return out
  }

  fun serializeIndex(list: List<HistoryTaskMeta>): String {
    val arr = JSONArray()
    for (m in list) {
      arr.put(toJson(m))
    }
    return arr.toString()
  }

  // ------------------------------------------------------------------
  // 序列化
  // ------------------------------------------------------------------
  private fun toJson(payload: HistoryPayload): JSONObject {
    val grids = JSONArray()
    for (g in payload.grids) {
      grids.put(toJson(g))
    }
    return JSONObject()
      .put("meta", toJson(payload.meta))
      .put("grids", grids)
      .put("names", toStringArray(payload.names))
      .put("degraded", toBooleanArray(payload.degraded))
      .put("sourcePaths", toStringArray(payload.sourcePaths))
      .put("thumbPaths", toStringArray(payload.thumbPaths))
      .put("warnings", toStringArray(payload.warnings))
      .put("colWidths", toIntMatrix(payload.colWidths))
  }

  private fun toJson(meta: HistoryTaskMeta): JSONObject {
    return JSONObject()
      .put("id", meta.id)
      .put("name", meta.name)
      .put("createdAt", meta.createdAt)
      .put("imageCount", meta.imageCount)
      .put("sheetCount", meta.sheetCount)
      .put("hasXlsx", meta.hasXlsx)
  }

  private fun toJson(grid: TableGrid): JSONObject {
    val cells = JSONArray()
    for (c in grid.cells) {
      cells.put(toJson(c))
    }
    return JSONObject()
      .put("rowCount", grid.rowCount)
      .put("colCount", grid.colCount)
      .put("cells", cells)
      .put("hasHeader", grid.hasHeader)
      .put("title", grid.title)
      .put("mode", when (grid.mode) {
        TableMode.LINES -> "lines"
        TableMode.TEMPLATE -> "template"
        else -> "flow"
      })
      .put("warnings", toStringArray(grid.warnings))
      .apply {
        // v2.0 模板网格元数据
        if (grid.templateId.isNotEmpty()) put("templateId", grid.templateId)
        if (grid.columnKinds.isNotEmpty()) put("columnKinds", toStringArray(grid.columnKinds))
        if (grid.conflicts.isNotEmpty()) {
          val arr = JSONArray()
          for (c in grid.conflicts) arr.put(JSONObject().put("field", c.field).put("candidates", toStringArray(c.candidates)))
          put("conflicts", arr)
        }
      }
  }

  private fun toJson(cell: TableCell): JSONObject {
    return JSONObject()
      .put("row", cell.row)
      .put("col", cell.col)
      .put("rowSpan", cell.rowSpan)
      .put("colSpan", cell.colSpan)
      .put("text", cell.text)
      .put("conf", finiteOrJsonNull(cell.conf))
      .put("lowConfidence", cell.lowConfidence)
      .apply {
        // v2.0 复核元数据
        if (cell.review.isNotEmpty()) put("review", cell.review)
        if (cell.reviewNote.isNotEmpty()) put("reviewNote", cell.reviewNote)
        if (cell.direction.isNotEmpty()) put("direction", cell.direction)
      }
  }

  private fun toStringArray(values: List<String>): JSONArray {
    val arr = JSONArray()
    for (v in values) {
      arr.put(v)
    }
    return arr
  }

  private fun toBooleanArray(values: List<Boolean>): JSONArray {
    val arr = JSONArray()
    for (v in values) {
      arr.put(v)
    }
    return arr
  }

  private fun toIntMatrix(widths: List<List<Int>>): JSONArray {
    val arr = JSONArray()
    for (row in widths) {
      val inner = JSONArray()
      for (w in row) {
        inner.put(w)
      }
      arr.put(inner)
    }
    return arr
  }

  /** 与 JSON.stringify 一致：非有限数值写成 null（读取时按缺省值修复） */
  private fun finiteOrJsonNull(d: Double): Any {
    return if (d.isFinite()) d else JSONObject.NULL
  }

  // ------------------------------------------------------------------
  // 解析与修复
  // ------------------------------------------------------------------

  /** 与 JSON.parse 一致：整体文本只能包含一个 JSON 值，损坏返回 null */
  private fun parseTopLevel(text: String): Any? {
    return try {
      val tokener = JSONTokener(text)
      val value = tokener.nextValue()
      if (tokener.nextClean() != '\u0000') null else value
    } catch (e: JSONException) {
      null
    }
  }

  private fun repairMeta(raw: Any?): HistoryTaskMeta? {
    val rec = raw as? JSONObject ?: return null
    val id = rec.opt("id") as? String ?: return null
    if (!isValidTaskId(id)) {
      return null
    }
    return HistoryTaskMeta(
      id = id,
      name = rec.opt("name") as? String ?: "未命名任务",
      createdAt = numOf(rec, "createdAt")?.toLong() ?: 0L,
      imageCount = numOf(rec, "imageCount")?.toInt() ?: 0,
      sheetCount = numOf(rec, "sheetCount")?.toInt() ?: 0,
      hasXlsx = rec.opt("hasXlsx") == true
    )
  }

  private fun repairGrid(raw: Any?): TableGrid {
    val rec = raw as? JSONObject
      ?: return TableGrid(0, 0, mutableListOf(), false, "", TableMode.FLOW, mutableListOf())
    val cells = mutableListOf<TableCell>()
    var maxRow = -1
    var maxCol = -1
    val cellsRaw = rec.opt("cells")
    if (cellsRaw is JSONArray) {
      for (i in 0 until cellsRaw.length()) {
        val cell = repairCell(cellsRaw.opt(i))
        if (cell != null) {
          cells.add(cell)
          maxRow = max(maxRow, cell.row + cell.rowSpan - 1)
          maxCol = max(maxCol, cell.col + cell.colSpan - 1)
        }
      }
    }
    val rowCount = max(numOf(rec, "rowCount")?.toInt() ?: 0, maxRow + 1)
    val colCount = max(numOf(rec, "colCount")?.toInt() ?: 0, maxCol + 1)
    return TableGrid(
      rowCount = rowCount,
      colCount = colCount,
      cells = cells,
      hasHeader = rec.opt("hasHeader") == true,
      title = rec.opt("title") as? String ?: "",
      mode = when (rec.opt("mode")) {
        "lines" -> TableMode.LINES
        "template" -> TableMode.TEMPLATE
        else -> TableMode.FLOW
      },
      warnings = stringList(rec.opt("warnings")),
      templateId = rec.opt("templateId") as? String ?: "",
      columnKinds = (rec.opt("columnKinds") as? JSONArray)?.let { stringList(it) }?.toMutableList() ?: mutableListOf(),
      conflicts = (rec.opt("conflicts") as? JSONArray)?.let { arr ->
        val out = mutableListOf<FieldConflict>()
        for (i in 0 until arr.length()) {
          val c = arr.opt(i) as? JSONObject ?: continue
          val field = c.opt("field") as? String ?: continue
          out.add(FieldConflict(field, (c.opt("candidates") as? JSONArray)?.let { stringList(it) }?.toMutableList() ?: mutableListOf()))
        }
        out
      } ?: mutableListOf()
    )
  }

  private fun repairCell(raw: Any?): TableCell? {
    val rec = raw as? JSONObject ?: return null
    val rowRaw = numOf(rec, "row") ?: return null
    val colRaw = numOf(rec, "col") ?: return null
    val row = clampIndex(floor(rowRaw))
    val col = clampIndex(floor(colRaw))
    val rowSpanRaw = numOf(rec, "rowSpan")
    val colSpanRaw = numOf(rec, "colSpan")
    val rowSpan = if (rowSpanRaw != null) clampIndex(floor(rowSpanRaw)).coerceAtLeast(1) else 1
    val colSpan = if (colSpanRaw != null) clampIndex(floor(colSpanRaw)).coerceAtLeast(1) else 1
    val conf = numOf(rec, "conf") ?: 1.0
    return TableCell(
      row = row,
      col = col,
      rowSpan = rowSpan,
      colSpan = colSpan,
      text = rec.opt("text") as? String ?: "",
      conf = conf,
      lowConfidence = rec.opt("lowConfidence") == true || conf < 0.75,
      review = rec.opt("review") as? String ?: "",
      reviewNote = rec.opt("reviewNote") as? String ?: "",
      direction = rec.opt("direction") as? String ?: ""
    )
  }

  /** Math.max(0, x) 的整数版本（NaN / 超出 Int 范围时收敛到合法下标） */
  private fun clampIndex(v: Double): Int {
    if (v.isNaN()) return 0
    return v.toLong().coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
  }

  /** 字段值必须是 JSON 数值（字符串形式的数字不算），与 TS 的 typeof === 'number' 对应 */
  private fun numOf(rec: JSONObject, key: String): Double? {
    return (rec.opt(key) as? Number)?.toDouble()
  }

  /** 定长字符串数组：缺失/过短补默认值，忽略多余项 */
  private fun stringArray(raw: Any?, len: Int, fill: String): MutableList<String> {
    val out = mutableListOf<String>()
    val arr = raw as? JSONArray
    for (i in 0 until len) {
      val v = if (arr != null && i < arr.length()) arr.opt(i) else null
      out.add(v as? String ?: fill)
    }
    return out
  }

  private fun booleanArray(raw: Any?, len: Int): MutableList<Boolean> {
    val out = mutableListOf<Boolean>()
    val arr = raw as? JSONArray
    for (i in 0 until len) {
      out.add(arr != null && i < arr.length() && arr.opt(i) == true)
    }
    return out
  }

  private fun stringList(raw: Any?): MutableList<String> {
    val out = mutableListOf<String>()
    val arr = raw as? JSONArray ?: return out
    for (i in 0 until arr.length()) {
      val v = arr.opt(i) as? String
      if (v != null) {
        out.add(v)
      }
    }
    return out
  }
}

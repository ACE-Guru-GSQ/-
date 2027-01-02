package com.oitx.tableconverter.core.history

import com.oitx.tableconverter.core.model.HistoryPayload
import com.oitx.tableconverter.core.model.HistoryTaskMeta
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 历史任务编解码测试（镜像 tests/unit/HistoryCodec.test.ts，7 个用例）：
 * 往返一致性、损坏数据、旧版本数据修复、路径安全。
 */
class HistoryCodecTest {
  private val id = "3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b"

  private fun grid(): TableGrid {
    return TableGrid(
      rowCount = 2, colCount = 2, hasHeader = true, title = "标题", mode = TableMode.LINES, warnings = mutableListOf("w1"),
      cells = mutableListOf(
        TableCell(0, 0, 1, 2, "合并", 1.0, false),
        TableCell(1, 0, 1, 1, "A", 0.5, true),
        TableCell(1, 1, 1, 1, "B", 1.0, false)
      )
    )
  }

  private fun payload(): HistoryPayload {
    return HistoryPayload(
      meta = HistoryTaskMeta(id, "IMG_01.jpg", 1700000000000L, 1, 1, false),
      grids = mutableListOf(grid()),
      names = mutableListOf("IMG_01.jpg"),
      degraded = mutableListOf(false),
      sourcePaths = mutableListOf("/data/sources/a.jpg"),
      thumbPaths = mutableListOf("/data/thumbs/a.png"),
      warnings = mutableListOf("按无边框文本布局还原"),
      colWidths = mutableListOf()
    )
  }

  @Test
  fun roundTripKeepsMergesLowConfidenceAndChinese() {
    val back = HistoryCodec.deserialize(HistoryCodec.serialize(payload()))
    assertNotNull(back)
    assertEquals(payload(), back)
  }

  @Test
  fun legacyDataWithoutThumbPathsAndWarningsIsRepaired() {
    val obj = JSONObject(HistoryCodec.serialize(payload()))
    val legacy = JSONObject()
      .put("meta", obj.getJSONObject("meta"))
      .put("grids", obj.getJSONArray("grids"))
      .put("names", JSONArray().put("a.jpg"))
      .put("degraded", JSONArray().put(false))
      .put("sourcePaths", JSONArray().put("/s/a.jpg"))
      .put("colWidths", JSONArray())
      .toString()
    val back = HistoryCodec.deserialize(legacy)
    assertNotNull(back)
    assertEquals(mutableListOf(""), back!!.thumbPaths)
    assertEquals(mutableListOf<String>(), back.warnings)
    assertEquals(2, back.grids[0].cells[0].colSpan)
  }

  @Test
  fun corruptJsonReturnsNull() {
    assertNull(HistoryCodec.deserialize("{not json"))
    assertNull(HistoryCodec.deserialize(""))
    assertNull(HistoryCodec.deserialize("123"))
    assertNull(HistoryCodec.deserialize("null"))
  }

  @Test
  fun illegalTaskIdIsRejected() {
    assertTrue(HistoryCodec.isValidTaskId(id))
    val bad = listOf("../../etc", "abc", "", "$id/../x", "3F2A9C1E-5B7D-4E8F-9A0B-1C2D3E4F5A6B ")
    for (b in bad) {
      assertFalse(b, HistoryCodec.isValidTaskId(b))
    }
    val hijacked = HistoryCodec.serialize(payload()).replace(id, "../../x")
    assertNull(HistoryCodec.deserialize(hijacked))
  }

  @Test
  fun brokenCellFieldsAreRepairedOrDropped() {
    // 与 TS 用例相同：向序列化结果中混入非法单元格（负坐标/非数字列、null、越界、小数坐标）
    val obj = JSONObject(HistoryCodec.serialize(payload()))
    val cells = obj.getJSONArray("grids").getJSONObject(0).getJSONArray("cells")
    cells.put(JSONObject().put("row", -3).put("col", "x").put("text", "bad"))
    cells.put(JSONObject.NULL)
    cells.put(JSONObject().put("row", 5).put("col", 7).put("text", "ok"))
    cells.put(JSONObject().put("row", 3.7).put("col", 2.2).put("text", "frac"))
    val back = HistoryCodec.deserialize(obj.toString())
    assertNotNull(back)
    val texts = back!!.grids[0].cells.map { it.text }
    assertEquals(mutableListOf("合并", "A", "B", "ok", "frac"), texts) // 非法单元格被丢弃，小数 row/col 向下取整修正
    val frac = back.grids[0].cells[4]
    assertEquals(3, frac.row)
    assertEquals(2, frac.col)
    assertTrue("网格尺寸覆盖所有单元格", back.grids[0].rowCount >= 6 && back.grids[0].colCount >= 8)
  }

  @Test
  fun decodedGridIsDirectlyEditable() {
    // TS 版通过 EditOps.setCellText / coveringCell 编辑；EditOps 不在本模块，这里直接按覆盖关系编辑解码后的网格
    val back = HistoryCodec.deserialize(HistoryCodec.serialize(payload()))
    assertNotNull(back)
    val grid = back!!.grids[0]
    val target = grid.cells.first { c -> (1 in c.row until c.row + c.rowSpan) && (1 in c.col until c.col + c.colSpan) }
    target.text = "修改后"
    assertEquals("修改后", grid.cells.first { c -> (1 in c.row until c.row + c.rowSpan) && (1 in c.col until c.col + c.colSpan) }.text)
  }

  @Test
  fun parseIndexDropsIllegalEntriesAndKeepsValidOnes() {
    val good = JSONArray(HistoryCodec.serializeIndex(listOf(payload().meta))).getJSONObject(0)
    val second = JSONObject(good.toString()).put("id", "1f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6c").put("name", "第二个")
    val text = JSONArray()
      .put(good)
      .put(JSONObject().put("id", "../../etc").put("name", "x"))
      .put(JSONObject.NULL)
      .put("str")
      .put(JSONObject(good.toString()))
      .put(second)
      .toString()
    val list = HistoryCodec.parseIndex(text)
    assertEquals(2, list.size)
    assertEquals(id, list[0].id)
    assertEquals("第二个", list[1].name)
    assertEquals(mutableListOf<HistoryTaskMeta>(), HistoryCodec.parseIndex("{bad"))
    assertEquals(mutableListOf<HistoryTaskMeta>(), HistoryCodec.parseIndex("{\"a\":1}"))
    assertEquals(1, HistoryCodec.parseIndex(HistoryCodec.serializeIndex(listOf(payload().meta))).size)
  }
}

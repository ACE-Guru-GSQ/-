package com.oitx.tableconverter.core.rapidtable

import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** RapidTable 移植的纯算法测试（词表合并、解码、逻辑坐标、匹配、选择门） */
class RapidTableCoreTest {

    private val rawDict = listOf("<thead>", "</thead>", "<tbody>", "</tbody>", "<tr>", "</tr>",
        "<td>", "<td", ">", "</td>", " colspan=\"2\"", " colspan=\"3\"", " rowspan=\"2\"", " rowspan=\"3\"")

    // ---------- 词表 ----------

    @Test
    fun vocabMergeRemovesTdAndAddsSelfClosed() {
        val vocab = TableVocab.build(rawDict)
        assertFalse("merge 后不得包含 <td>", vocab.contains("<td>"))
        assertTrue("merge 后必须包含 <td></td>", vocab.contains("<td></td>"))
        assertEquals("sos", vocab.first())
        assertEquals("eos", vocab.last())
        // 原词表 14 项 + 追加 <td></td> - 移除 <td> + sos/eos = 16
        assertEquals(16, vocab.size)
    }

    // ---------- 解码 ----------

    /** 构造一个 2×2 表格的结构输出（token 序列 + 每格 4 角点 bbox，归一化坐标） */
    private fun synthTable(vocab: List<String>, timeSteps: Int): Pair<FloatArray, FloatArray> {
        val idx = vocab.withIndex().associate { (i, s) -> s to i }
        val tokens = listOf("sos", "<tr>", "<td", ">", "</td>", "<td", ">", "</td>", "</tr>",
            "<tr>", "<td", ">", "</td>", "<td", ">", "</td>", "</tr>", "eos")
        // 4 个单元格的 4 角点（原图 220×120 坐标）
        val corners = listOf(
            listOf(10.0 to 20.0, 110.0 to 20.0, 110.0 to 45.0, 10.0 to 45.0),
            listOf(110.0 to 20.0, 210.0 to 20.0, 210.0 to 45.0, 110.0 to 45.0),
            listOf(10.0 to 70.0, 110.0 to 70.0, 110.0 to 95.0, 10.0 to 95.0),
            listOf(110.0 to 70.0, 210.0 to 70.0, 210.0 to 95.0, 110.0 to 95.0)
        )
        val probs = FloatArray(timeSteps * vocab.size)
        val bbox = FloatArray(timeSteps * 8)
        var cell = 0
        for (t in tokens.indices) {
            probs[t * vocab.size + idx[tokens[t]]!!] = 0.99f
            if (tokens[t] == "<td" && cell < 4) {
                for (k in 0 until 4) {
                    bbox[t * 8 + 2 * k] = (corners[cell][k].first / 220.0).toFloat()
                    bbox[t * 8 + 2 * k + 1] = (corners[cell][k].second / 120.0).toFloat()
                }
                cell++
            }
        }
        return Pair(probs, bbox)
    }

    @Test
    fun decodeProducesTokensBoxesAndScore() {
        val vocab = TableVocab.build(rawDict)
        val decode = TableLabelDecode(rawDict)
        val (probs, bbox) = synthTable(vocab, timeSteps = 40)
        val result = decode.decode(probs, 40, bbox, origWidth = 220, origHeight = 120)
        // sos 被忽略、eos 终止：token 序列从 <tr> 开始、</tr> 结束
        assertEquals("<tr>", result.tokens.first())
        assertEquals("</tr>", result.tokens.last())
        assertEquals("4 个 td → 4 个框", 4, result.cellBoxes.size)
        assertTrue(result.score in 0.0..1.0)
        // bbox 还原到原图坐标
        val first = result.cellBoxes[0]
        assertEquals(10.0, first[0], 1e-6)
        assertEquals(20.0, first[1], 1e-6)
        assertEquals(10.0, first[6], 1e-6)
        assertEquals(45.0, first[7], 1e-6)
    }

    // ---------- 逻辑坐标 ----------

    @Test
    fun logicPointsFollowOccupancy() {
        val tokens = listOf("<tr>", "<td", " colspan=\"2\"", ">", "</td>", "<td", ">", "</td>", "</tr>",
            "<tr>", "<td", ">", "</td>", "<td", " rowspan=\"2\"", ">", "</td>", "</tr>",
            "<tr>", "<td></td>", "</tr>")
        val points = TableLogicPoints.decode(tokens)
        assertEquals("共 5 个 td", 5, points.size)
        // 第 1 行：cell0 跨 2 列 (0,0)-(0,1)；cell1 落到列 2
        assertEquals(listOf(0, 0, 0, 1), listOf(points[0].rowStart, points[0].rowEnd, points[0].colStart, points[0].colEnd))
        assertEquals(2, points[1].colStart)
        // 第 2 行：cell2 在 (1,0)；cell3 从 (1,1) 起跨 2 行
        assertEquals(1, points[2].rowStart)
        assertEquals(0, points[2].colStart)
        assertEquals(2, points[3].rowSpan)
        assertEquals(1, points[3].colStart)
        // 第 3 行：<td></td> → (2,0)（cell3 只占用 (2,1)，不挡列 0）
        assertEquals(2, points[4].rowStart)
        assertEquals(0, points[4].colStart)
        assertEquals(1, points[4].rowSpan)
        assertEquals(1, points[4].colSpan)
    }

    // ---------- 匹配 ----------

    @Test
    fun matcherAssignsOcrByIou() {
        val cells = listOf(
            doubleArrayOf(0.0, 0.0, 100.0, 50.0),   // cell0: [0,0,100,50]（8 值四点会取 min/max）
            doubleArrayOf(100.0, 0.0, 200.0, 50.0)
        )
        val cellBoxes = cells.map { c -> doubleArrayOf(c[0], c[1], c[2], c[1], c[2], c[3], c[0], c[3]) }
        val ocrBoxes = listOf(
            doubleArrayOf(2.0, 2.0, 98.0, 48.0),    // → cell0
            doubleArrayOf(105.0, 1.0, 195.0, 49.0), // → cell1
            doubleArrayOf(500.0, 500.0, 600.0, 600.0) // 与任何 cell 无交叠 → 不匹配
        )
        val matched = TableMatcher.match(cellBoxes, ocrBoxes)
        assertEquals(listOf(0), matched[0])
        assertEquals(listOf(1), matched[1])
        assertFalse(matched.containsKey(2))
    }

    @Test
    fun distanceAndIouMatchReference() {
        // distance((0,0,10,10),(1,1,11,11)) = (1+1+1+1) + min(2, 2) = 6
        assertEquals(6.0, TableMatcher.distance(doubleArrayOf(0.0, 0.0, 10.0, 10.0), doubleArrayOf(1.0, 1.0, 11.0, 11.0)), 1e-9)
        // IoU：两个相同框 → 1.0
        assertEquals(1.0, TableMatcher.computeIou(doubleArrayOf(0.0, 0.0, 10.0, 10.0), doubleArrayOf(0.0, 0.0, 10.0, 10.0)), 1e-9)
        // 无交叠 → 0
        assertEquals(0.0, TableMatcher.computeIou(doubleArrayOf(0.0, 0.0, 10.0, 10.0), doubleArrayOf(20.0, 20.0, 30.0, 30.0)), 1e-9)
    }

    // ---------- 选择门 ----------

    private fun grid(rows: Int, cols: Int, texts: List<String>) = TableGrid(
        rowCount = rows, colCount = cols,
        cells = texts.mapIndexed { i, t -> TableCell(i / cols, i % cols, 1, 1, t, 1.0, false) }.toMutableList(),
        hasHeader = false, title = "", mode = TableMode.LINES, warnings = mutableListOf()
    )

    @Test
    fun acceptGate() {
        assertTrue(RapidTableEngine.accept(grid(2, 2, listOf("A", "B", "C", "D")), 0.95))
        // 置信度不足 → 拒绝
        assertFalse(RapidTableEngine.accept(grid(2, 2, listOf("A", "B", "C", "D")), 0.5))
        // 文本命中率不足（4 格仅 1 格有字）→ 拒绝
        assertFalse(RapidTableEngine.accept(grid(2, 2, listOf("A", "", "", "")), 0.95))
        // 单格 → 拒绝
        assertFalse(RapidTableEngine.accept(grid(1, 1, listOf("A")), 0.99))
        // 3 格中 1 格有字（0.33 < 0.34）→ 拒绝；2 格有字（0.67）→ 接受
        assertFalse(RapidTableEngine.accept(grid(1, 3, listOf("A", "", "")), 0.95))
        assertTrue(RapidTableEngine.accept(grid(1, 3, listOf("A", "B", "")), 0.95))
    }

    // ---------- OCR 项工具 ----------

    private fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double) =
        TextItem(text, com.oitx.tableconverter.core.model.Box(x0, y0, x1, y1), 1.0)
}

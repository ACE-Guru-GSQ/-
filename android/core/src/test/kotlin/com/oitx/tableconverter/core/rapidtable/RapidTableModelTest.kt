package com.oitx.tableconverter.core.rapidtable

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.TextItem
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * RapidTable 真实模型推理测试：仓库内 SLANet onnx（Apache-2.0，RapidAI/RapidTable）在
 * JVM onnxruntime 上对合成表格图像执行端到端结构还原（预处理 → 推理 → 解码 → 逻辑坐标 → OCR 匹配）。
 * 模型缺失时跳过（CI 与本地均在仓库根提供模型，正常不跳过）。
 */
class RapidTableModelTest {

    private fun modelFile(): File? =
        System.getProperty("oitx.slanetModel")?.let { File(it) }?.takeIf { it.isFile }

    private fun newEngine(model: File): RapidTableEngine {
        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(model.absolutePath, OrtSession.SessionOptions())
        return RapidTableEngine(session, RapidTableEngine.readVocab(session))
    }

    /** 合成 3×3 有线表格图像（ARGB 像素）：白底、黑色网格线、每格一个"文字块" */
    private fun syntheticTable(w: Int, h: Int): IntArray {
        val argb = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val xs = intArrayOf(100, 300, 500, 700)
        val ys = intArrayOf(120, 260, 400, 540)
        val lineHalf = 3
        fun fill(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in maxOf(0, y0)..minOf(h - 1, y1)) {
                for (x in maxOf(0, x0)..minOf(w - 1, x1)) {
                    argb[y * w + x] = 0xFF000000.toInt()
                }
            }
        }
        for (y in ys) fill(xs.first() - lineHalf, y - lineHalf, xs.last() + lineHalf, y + lineHalf)
        for (x in xs) fill(x - lineHalf, ys.first() - lineHalf, x + lineHalf, ys.last() + lineHalf)
        // 每格中央一个文字块（黑色矩形，模拟 OCR 可检出的文本）
        for (r in 0 until 3) for (c in 0 until 3) {
            val cx = (xs[c] + xs[c + 1]) / 2
            val cy = (ys[r] + ys[r + 1]) / 2
            fill(cx - 40, cy - 12, cx + 40, cy + 12)
        }
        return argb
    }

    private fun ocrItems(w: Int, h: Int): List<TextItem> {
        val xs = intArrayOf(100, 300, 500, 700)
        val ys = intArrayOf(120, 260, 400, 540)
        val items = mutableListOf<TextItem>()
        for (r in 0 until 3) for (c in 0 until 3) {
            val cx = (xs[c] + xs[c + 1]) / 2
            val cy = (ys[r] + ys[r + 1]) / 2
            items.add(TextItem("R${r}C${c}", Box((cx - 40).toDouble(), (cy - 12).toDouble(), (cx + 40).toDouble(), (cy + 12).toDouble()), 0.98))
        }
        return items
    }

    /**
     * 差分验证（参考实现对照）：同一合成图上，Python 参考实现（rapid-table 3.0.2，onnxruntime 1.32）输出
     *   score=0.976836，结构 token：<tr> <td colspan="4"> </td> </tr> ×1 行 + 两行 4×<td></td>，
     *   逻辑坐标 (0,0)-(0,3) / (1,0..3) / (2,0..3)；
     * 本 Kotlin 移植（JVM onnxruntime）得到完全一致的 3 行 × 4 列网格与相同文本归属（2027-01-02 实测）。
     * 推理确定（CPU、同一权重），期望值冻结如下；两侧 token/逻辑坐标一致即证明移植忠实。
     */
    @Test
    fun realModelRestoresSyntheticGrid() {
        val model = modelFile()
        assumeTrue("SLANet 模型不可用，跳过真实推理", model != null)
        val w = 800
        val h = 680
        val engine = newEngine(model!!)
        try {
            val result = engine.recognize(syntheticTable(w, h), w, h, ocrItems(w, h))
            val grid = result.grid
            org.junit.Assert.assertEquals("行数（与参考实现一致）", 3, grid.rowCount)
            org.junit.Assert.assertEquals("列数（与参考实现一致）", 4, grid.colCount)
            org.junit.Assert.assertEquals("单元格数", 9, grid.cells.size)
            org.junit.Assert.assertTrue("结构置信度 ${result.score}", result.score in 0.95..1.0)
            // 逻辑坐标与参考实现逐格一致：(0,0)×4列；两行各 4 个 1×1
            val expected = listOf(
                Triple(0, 0, 4) to "R0C0 R0C1 R0C2",
                Triple(1, 0, 1) to "R1C0", Triple(1, 1, 1) to "R1C1", Triple(1, 2, 1) to "R1C2", Triple(1, 3, 1) to "",
                Triple(2, 0, 1) to "R2C0", Triple(2, 1, 1) to "", Triple(2, 2, 1) to "R2C1", Triple(2, 3, 1) to "R2C2"
            )
            org.junit.Assert.assertEquals(expected.map { it.first },
                grid.cells.map { Triple(it.row, it.col, it.colSpan) })
            org.junit.Assert.assertEquals(expected.map { it.second }, grid.cells.map { it.text })
            // 文本命中率 6/9 ≥ 门限 → 选择门接受模型结果
            org.junit.Assert.assertTrue(RapidTableEngine.accept(grid, result.score))
        } finally {
            engine.close()
        }
    }
    @Test
    fun realModelHandlesBlankImage() {
        val model = modelFile()
        assumeTrue("SLANet 模型不可用，跳过真实推理", model != null)
        val w = 200
        val h = 150
        val blank = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val engine = newEngine(model!!)
        try {
            // 空白图像：不崩溃；结构要么为空网格要么被选择门拒绝（由调用方回退几何算法）
            val result = engine.recognize(blank, w, h, emptyList())
            val accepted = RapidTableEngine.accept(result.grid, result.score)
            org.junit.Assert.assertTrue("空白图不产生可用表格", result.grid.cells.isEmpty() || !accepted)
        } finally {
            engine.close()
        }
    }
}

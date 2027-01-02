package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.image.GrayImage
import com.oitx.tableconverter.core.image.ImageAlgorithms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.0 其余核心模块（Kotlin）：ModelRouter、隐式网格、文本框倾斜、右对齐数字归列 */
class V2ModulesTest {
    private fun item(text: String, x0: Double, y0: Double, x1: Double, y1: Double) = TextItem(text, Box(x0, y0, x1, y1), 1.0)

    @Test
    fun modelRouterClassifiesAndRoutes() {
        assertEquals(TableKind.LIST, ModelRouter.classify(GridLines(), true))
        assertEquals(TableKind.WIRED, ModelRouter.classify(GridLines(mutableListOf(10, 50, 90), mutableListOf(10, 40, 80)), false))
        assertEquals(TableKind.LINELESS, ModelRouter.classify(GridLines(), false))
        assertEquals(TableKind.LINELESS, ModelRouter.classify(GridLines(mutableListOf(10, 50), mutableListOf(10, 40), true), false))
        val cfg = ModelRouter.defaultConfig()
        assertEquals("template", ModelRouter.route(TableKind.LIST, cfg).engine)
        assertEquals("slanet", ModelRouter.route(TableKind.WIRED, cfg).engine)
        cfg.wiredModel = "slanet-plus"
        assertEquals("geometric", ModelRouter.route(TableKind.WIRED, cfg).engine)
        cfg.available = mutableListOf("slanet", "slanet-plus")
        assertEquals("slanet-plus", ModelRouter.route(TableKind.WIRED, cfg).engine)
        assertTrue(ModelRouter.accept(0.95, 0.5, cfg))
        assertFalse(ModelRouter.accept(0.89, 0.5, cfg))
        assertFalse(ModelRouter.accept(0.95, 0.2, cfg))
        assertFalse(ModelRouter.accept(Double.NaN, 0.5, cfg))
        assertEquals(3, ModelRouter.registry().size)
        assertEquals(64, ModelRouter.SLANET.sha256.length)
    }

    @Test
    fun implicitGridFromBlankBands() {
        val w = 12
        val h = 10
        val data = ByteArray(w * h)
        fun ink(x: Int, y: Int) {
            data[y * w + x] = 1
        }
        for (y in 1..2) {
            for (x in 1..3) ink(x, y)
            for (x in 8..10) ink(x, y)
        }
        for (y in 7..8) {
            for (x in 1..3) ink(x, y)
            for (x in 8..10) ink(x, y)
        }
        val grid = ImageAlgorithms.inferImplicitGrid(GrayImage(data, w, h), 2)
        assertTrue(grid.implicit)
        assertEquals(listOf(5), grid.ys)
        assertEquals(listOf(6), grid.xs)
        val empty = ImageAlgorithms.inferImplicitGrid(GrayImage(ByteArray(w * h), w, h))
        assertTrue(empty.xs.isEmpty() && empty.ys.isEmpty())
    }

    @Test
    fun textSkewFromBoxCenters() {
        val flat = listOf(item("A", 0.0, 100.0, 50.0, 130.0), item("B", 400.0, 100.0, 450.0, 130.0), item("C", 800.0, 100.0, 850.0, 130.0))
        assertEquals(0.0, ImageAlgorithms.estimateTextSkew(flat), 1e-9)
        val skewed = listOf(item("A", 0.0, 100.0, 50.0, 130.0), item("B", 400.0, 107.0, 450.0, 137.0), item("C", 800.0, 114.0, 850.0, 144.0))
        assertEquals(1.0, ImageAlgorithms.estimateTextSkew(skewed), 0.1)
        assertEquals(0.0, ImageAlgorithms.estimateTextSkew(listOf(item("A", 0.0, 0.0, 10.0, 10.0))), 1e-9)
    }

    @Test
    fun rightAlignedWideNumberStaysSingleColumn() {
        val items = listOf(
            item("名称", 40.0, 100.0, 140.0, 130.0), item("数量", 300.0, 100.0, 340.0, 130.0),
            item("甲", 40.0, 150.0, 100.0, 180.0), item("1,000,000", 250.0, 150.0, 340.0, 180.0),
            item("乙", 40.0, 200.0, 100.0, 230.0), item("5", 320.0, 200.0, 340.0, 230.0)
        )
        val g = TableStructureEngine.buildFromFlow(items, 600, 300)[0]
        val big = g.cells.first { it.row == 1 && it.text == "1,000,000" }
        assertEquals(1, big.colSpan)
        assertEquals(g.cells.first { it.row == 2 && it.text == "5" }.col, big.col)
        assertTrue(TableStructureEngine.isNumericText("¥1,234.50"))
        assertTrue(TableStructureEngine.isNumericText("12%"))
        assertFalse(TableStructureEngine.isNumericText("A1"))
        assertFalse(TableStructureEngine.isNumericText(""))
    }
}

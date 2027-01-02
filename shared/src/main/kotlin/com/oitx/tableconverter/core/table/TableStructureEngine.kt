package com.oitx.tableconverter.core.table

import com.oitx.tableconverter.core.model.Box
import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.util.Geom
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 表格结构还原引擎（纯 Kotlin，OCR 与结构分析相互独立）。
 * 与 HarmonyOS core/table/TableStructureEngine.ets 行为一致。
 *
 * 两种模式：
 *  1. lines 模式：预处理阶段从图像中检测出水平/垂直分隔线（GridLines），
 *     由线段交叉构成网格，文本按重叠率归入单元格；跨格文本识别为合并单元格。
 *  2. flow 模式：无边框表格。基于行聚类 + 全局列带分析还原结构；
 *     行间距显著大于典型行间距处拆分出一图多表。
 *
 * 空白单元格被显式重建（不是用空格或换行伪造）。
 *
 * 类型约定：pageWidth / pageHeight 为页面像素尺寸，与 OcrPageResult.pageWidth 保持一致使用 Int
 * （TS 中这两个参数未被使用，仅用于签名）。
 */
object TableStructureEngine {
    /** 置信度低于该值的文本会被标记为“需人工核对” */
    const val LOW_CONF_THRESHOLD = 0.75

    /** 归入某一带/格所需的最小重叠比例 */
    private const val BAND_OVERLAP = 0.55

    private val DIGIT = Regex("\\d")

    /** JS String.trim() 的等价实现（ECMAScript WhiteSpace ∪ LineTerminator，含 NBSP / 全角空格 / FEFF） */
    private val JS_TRIM = Regex("^[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+|[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+$")

    private class RowGroup(var items: MutableList<TextItem>, var y0: Double, var y1: Double)

    /** 与区间 from..to 重叠的带范围 */
    private data class BandSpan(val first: Int, val last: Int)

    /** 单个行组的还原结果 */
    private data class GroupResult(val grid: TableGrid?, val title: String, val notes: MutableList<String>)

    // ------------------------------------------------------------------
    // 公共入口
    // ------------------------------------------------------------------

    /** 边框模式：由检测到的表格线 + OCR 文本还原 */
    fun buildFromLines(items: List<TextItem>, lines: GridLines, pageWidth: Int, pageHeight: Int): List<TableGrid> {
        val xs = Geom.dedupeSorted(lines.xs.map { it.toDouble() }, 4.0)
        val ys = Geom.dedupeSorted(lines.ys.map { it.toDouble() }, 4.0)
        if (xs.size < 2 || ys.size < 2) {
            // 线条不足以构成网格 → 退化为无框模式
            return TableStructureEngine.buildFromFlow(items, pageWidth, pageHeight)
        }
        val warnings = mutableListOf<String>()
        val minX = xs[0]
        val maxX = xs[xs.size - 1]
        val minY = ys[0]
        val maxY = ys[ys.size - 1]

        val inTable = mutableListOf<TextItem>()
        val above = mutableListOf<TextItem>()
        for (it in items) {
            val cy = Geom.centerY(it.box)
            val cx = Geom.centerX(it.box)
            if (jsTrim(it.text).isEmpty()) {
                continue
            }
            if (cy < minY && cx >= minX && cx <= maxX) {
                above.add(it)
            } else if (cy > minY && cy < maxY) {
                inTable.add(it)
            }
        }

        val rowCount = ys.size - 1
        val colCount = xs.size - 1
        val cells = mutableListOf<TableCell>()
        val coverage = TableStructureEngine.makeCoverage(rowCount, colCount)

        for (it in inTable) {
            val rSpan = TableStructureEngine.spanBands(it.box.y0, it.box.y1, ys)
            val cSpan = TableStructureEngine.spanBands(it.box.x0, it.box.x1, xs)
            val rowSpan = minOf(rSpan.last, rowCount - 1) - minOf(rSpan.first, rowCount - 1) + 1
            val colSpan = minOf(cSpan.last, colCount - 1) - minOf(cSpan.first, colCount - 1) + 1
            val row = minOf(rSpan.first, rowCount - 1)
            val col = minOf(cSpan.first, colCount - 1)
            TableStructureEngine.placeCell(cells, coverage, row, col, rowSpan, colSpan, jsTrim(it.text), it.conf, warnings)
        }

        // 补空白单元格
        TableStructureEngine.fillEmptyCells(cells, coverage, rowCount, colCount)

        val grid = TableGrid(
            rowCount = rowCount,
            colCount = colCount,
            cells = cells,
            hasHeader = false,
            title = if (above.isNotEmpty()) TableStructureEngine.joinAbove(above) else "",
            mode = TableMode.LINES,
            warnings = warnings
        )
        grid.hasHeader = TableStructureEngine.detectHeader(grid)
        TableStructureEngine.attachLowConfWarning(grid)
        return listOf(grid)
    }

    /** 无框模式：纯文本布局还原 */
    fun buildFromFlow(items: List<TextItem>, pageWidth: Int, pageHeight: Int): List<TableGrid> {
        val valid = mutableListOf<TextItem>()
        for (it in items) {
            if (jsTrim(it.text).isNotEmpty()) {
                valid.add(it)
            }
        }
        if (valid.isEmpty()) {
            return emptyList()
        }
        val sorted = valid.sortedWith(compareBy({ it.box.y0 }, { it.box.x0 }))
        val heights = mutableListOf<Double>()
        for (it in sorted) {
            heights.add(max(1.0, it.box.y1 - it.box.y0))
        }
        val charH = Geom.median(heights)

        // 1. 行聚类
        val rows = mutableListOf<RowGroup>()
        for (it in sorted) {
            val g = rows.lastOrNull()
            if (g != null) {
                val ov = Geom.overlap1d(it.box.y0, it.box.y1, g.y0, g.y1)
                val minH = min(max(1.0, it.box.y1 - it.box.y0), max(1.0, g.y1 - g.y0))
                if (ov / minH >= 0.5) {
                    g.items.add(it)
                    g.y0 = min(g.y0, it.box.y0)
                    g.y1 = max(g.y1, it.box.y1)
                    continue
                }
            }
            rows.add(RowGroup(mutableListOf(it), it.box.y0, it.box.y1))
        }
        rows.sortBy { it.y0 }

        val rowHeights = mutableListOf<Double>()
        for (r in rows) {
            rowHeights.add(max(1.0, r.y1 - r.y0))
        }
        val rowHMedian = Geom.median(rowHeights)
        val rowH = if (rowHMedian == 0.0 || rowHMedian.isNaN()) charH else rowHMedian

        // 2. 拆表：行间距显著大于“典型行间距”处视为表间分隔。
        //    典型行间距取小于 1.5 倍行高的间隙中位数（无足够样本时用行高兜底），
        //    阈值 = max(2.2 × 行高, 2.6 × 典型间隙)，兼顾稀疏行距与真实分表。
        val gaps = mutableListOf<Double>()
        for (i in 1 until rows.size) {
            gaps.add(rows[i].y0 - rows[i - 1].y1)
        }
        val smallGaps = gaps.filter { it < 1.5 * rowH }
        val typicalGap = if (smallGaps.size >= 2) Geom.median(smallGaps) else rowH
        val splitThreshold = max(2.2 * rowH, 2.6 * typicalGap)

        val groups = mutableListOf<MutableList<RowGroup>>()
        var cur = mutableListOf<RowGroup>()
        for (i in rows.indices) {
            if (cur.isNotEmpty()) {
                val gap = rows[i].y0 - cur[cur.size - 1].y1
                if (gap > splitThreshold) {
                    groups.add(cur)
                    cur = mutableListOf()
                }
            }
            cur.add(rows[i])
        }
        if (cur.isNotEmpty()) {
            groups.add(cur)
        }

        // 3. 每组独立还原；组内首尾孤立单文本行作为标题/备注
        val grids = mutableListOf<TableGrid>()
        val strayNotes = mutableListOf<String>()
        var pendingTitle = ""
        for (grp in groups) {
            val res = TableStructureEngine.gridFromRowGroup(grp, charH, strayNotes)
            if (res.title.isNotEmpty()) {
                if (grids.isEmpty()) {
                    pendingTitle = if (pendingTitle.isNotEmpty()) pendingTitle + " " + res.title else res.title
                } else {
                    strayNotes.add(res.title)
                }
            }
            if (res.grid != null) {
                if (grids.isEmpty() && pendingTitle.isNotEmpty()) {
                    res.grid.title = pendingTitle
                    pendingTitle = ""
                }
                grids.add(res.grid)
            }
        }
        if (pendingTitle.isNotEmpty() && grids.isEmpty()) {
            // 全部内容都不是表格
            val empty = TableGrid(
                rowCount = 0,
                colCount = 0,
                cells = mutableListOf(),
                hasHeader = false,
                title = pendingTitle,
                mode = TableMode.FLOW,
                warnings = mutableListOf("未能从该图片中还原出表格结构")
            )
            return listOf(empty)
        }
        for (g in grids) {
            TableStructureEngine.attachLowConfWarning(g)
        }
        return grids
    }

    // ------------------------------------------------------------------
    // flow 模式内部
    // ------------------------------------------------------------------

    private fun gridFromRowGroup(grp: List<RowGroup>, charH: Double, notes: MutableList<String>): GroupResult {
        if (grp.isEmpty()) {
            return GroupResult(null, "", mutableListOf())
        }
        // 首尾连续的"单条目行"作为标题/备注剥离
        var start = 0
        var end = grp.size
        while (start < end && grp[start].items.size == 1) {
            start++
        }
        while (end > start && grp[end - 1].items.size == 1) {
            end--
        }
        val titleParts = mutableListOf<String>()
        for (i in 0 until start) {
            titleParts.add(jsTrim(grp[i].items[0].text))
        }
        for (i in end until grp.size) {
            notes.add(jsTrim(grp[i].items[0].text))
        }
        val core = grp.subList(start, end)
        val title = titleParts.joinToString(" ")

        if (core.isEmpty()) {
            // 全部都是孤立文本（非表格）
            return GroupResult(null, title, mutableListOf())
        }

        val rowCount = core.size
        val allItems = mutableListOf<TextItem>()
        for (r in core) {
            allItems.addAll(r.items)
        }

        // 列带分析：按 x 排序聚合，间隔超过阈值处切分
        val sorted = allItems.sortedBy { it.box.x0 }
        val gapThreshold = max(0.6 * charH, 8.0)
        val bands = mutableListOf<Box>()
        var bx0 = sorted[0].box.x0
        var bx1 = sorted[0].box.x1
        for (i in 1 until sorted.size) {
            val b = sorted[i].box
            if (b.x0 - bx1 >= gapThreshold) {
                bands.add(Box(x0 = bx0, y0 = 0.0, x1 = bx1, y1 = 0.0))
                bx0 = b.x0
                bx1 = b.x1
            } else {
                bx1 = max(bx1, b.x1)
            }
        }
        bands.add(Box(x0 = bx0, y0 = 0.0, x1 = bx1, y1 = 0.0))
        val colCount = bands.size
        if (rowCount < 2 && colCount < 2) {
            return GroupResult(null, title, mutableListOf())
        }

        val cells = mutableListOf<TableCell>()
        val coverage = TableStructureEngine.makeCoverage(rowCount, colCount)
        val warnings = mutableListOf<String>()
        val cuts = TableStructureEngine.bandCuts(bands)
        for (r in 0 until rowCount) {
            val rowItems = core[r].items.sortedBy { it.box.x0 }
            for (it in rowItems) {
                val cSpan = TableStructureEngine.spanBands(it.box.x0, it.box.x1, cuts)
                var col = minOf(cSpan.first, colCount - 1)
                var colSpan = minOf(cSpan.last, colCount - 1) - col + 1
                val text = jsTrim(it.text)
                // v2.0 右对齐数字归列：较宽的右对齐数字会向左探入相邻列带，此时按「右边界最接近的列带」归列
                if (colSpan > 1 && TableStructureEngine.isNumericText(text)) {
                    var best = col
                    var bestD = Double.MAX_VALUE
                    var b = col
                    while (b < col + colSpan && b < colCount) {
                        val d = abs(cuts[b + 1] - it.box.x1)
                        if (d < bestD) {
                            bestD = d
                            best = b
                        }
                        b++
                    }
                    col = best
                    colSpan = 1
                }
                TableStructureEngine.placeCell(cells, coverage, r, col, 1, colSpan, text, it.conf, warnings)
            }
        }
        TableStructureEngine.fillEmptyCells(cells, coverage, rowCount, colCount)

        val grid = TableGrid(
            rowCount = rowCount,
            colCount = colCount,
            cells = cells,
            hasHeader = false,
            title = title,
            mode = TableMode.FLOW,
            warnings = warnings
        )
        grid.hasHeader = TableStructureEngine.detectHeader(grid)
        return GroupResult(grid, "", mutableListOf())
    }

    private val NUMERIC_TEXT = Regex("^[\\s¥￥\$€£(（]*[\\d,\\s]+(\\.\\d+)?%?[\\s)）元股]*$")

    /** 右对齐数字文本（含货币符号、千分位、小数、百分号、单位） */
    fun isNumericText(text: String): Boolean {
        return NUMERIC_TEXT.matches(text) && DIGIT.containsMatchIn(text)
    }

    private fun bandCuts(bands: List<Box>): List<Double> {
        val cuts = mutableListOf<Double>()
        for (b in bands) {
            cuts.add(b.x0)
        }
        if (bands.isNotEmpty()) {
            cuts.add(bands[bands.size - 1].x1)
        }
        return cuts
    }

    // ------------------------------------------------------------------
    // 通用部件
    // ------------------------------------------------------------------

    /**
     * 给定分割线位置 cuts（n+1 个 → n 个带），返回与区间 from..to 重叠率
     * 超过 55% 的带范围。用于文本→单元格归属与跨格检测。
     */
    private fun spanBands(from: Double, to: Double, cuts: List<Double>): BandSpan {
        var first = -1
        var last = -1
        for (i in 0 until cuts.size - 1) {
            val bandLen = max(1.0, cuts[i + 1] - cuts[i])
            val ov = Geom.overlap1d(from, to, cuts[i], cuts[i + 1])
            if (ov / bandLen >= TableStructureEngine.BAND_OVERLAP) {
                if (first < 0) {
                    first = i
                }
                last = i
            }
        }
        if (first < 0) {
            // 都不满足时归入中心点所在带
            val mid = (from + to) / 2
            var idx = 0
            for (i in 0 until cuts.size - 1) {
                if (mid >= cuts[i]) {
                    idx = i
                }
            }
            first = idx
            last = idx
        }
        return BandSpan(first = first, last = maxOf(last, first))
    }

    private fun makeCoverage(rowCount: Int, colCount: Int): Array<BooleanArray> =
        Array(rowCount) { BooleanArray(colCount) }

    /** 放置一个单元格，必要时按已占用网格裁剪跨行跨列 */
    private fun placeCell(
        cells: MutableList<TableCell>, coverage: Array<BooleanArray>, row: Int, col: Int,
        rowSpan: Int, colSpan: Int, text: String, conf: Double, warnings: MutableList<String>
    ): Unit {
        var rs = maxOf(1, rowSpan)
        var cs = maxOf(1, colSpan)
        while (rs > 1 && !TableStructureEngine.areaFree(coverage, row, col, rs - 1, cs)) {
            rs--
        }
        while (cs > 1 && !TableStructureEngine.areaFree(coverage, row, col, rs, cs - 1)) {
            cs--
        }
        if (!TableStructureEngine.areaFree(coverage, row, col, rs, cs)) {
            // 完全无空间：同一网格出现第二条文本 → 追加合并并告警
            val prev = TableStructureEngine.findCell(cells, row, col)
            if (prev != null) {
                prev.text = prev.text + " " + text
                prev.conf = min(prev.conf, conf)
                warnings.add("网格 (" + (row + 1) + "," + (col + 1) + ") 处多条文本被合并，请人工核对")
            }
            return
        }
        TableStructureEngine.markArea(coverage, row, col, rs, cs)
        cells.add(
            TableCell(
                row = row,
                col = col,
                rowSpan = rs,
                colSpan = cs,
                text = text,
                conf = conf,
                lowConfidence = conf < TableStructureEngine.LOW_CONF_THRESHOLD
            )
        )
    }

    private fun areaFree(coverage: Array<BooleanArray>, row: Int, col: Int, rowSpan: Int, colSpan: Int): Boolean {
        var r = row
        while (r < row + rowSpan && r < coverage.size) {
            var c = col
            while (c < col + colSpan && c < coverage[r].size) {
                if (coverage[r][c]) {
                    return false
                }
                c++
            }
            r++
        }
        return true
    }

    private fun markArea(coverage: Array<BooleanArray>, row: Int, col: Int, rowSpan: Int, colSpan: Int) {
        var r = row
        while (r < row + rowSpan && r < coverage.size) {
            var c = col
            while (c < col + colSpan && c < coverage[r].size) {
                coverage[r][c] = true
                c++
            }
            r++
        }
    }

    private fun findCell(cells: List<TableCell>, row: Int, col: Int): TableCell? {
        for (cell in cells) {
            if (cell.row == row && cell.col == col) {
                return cell
            }
        }
        return null
    }

    /** 未被任何文本覆盖的网格位置补空白单元格（真实空白，非空格伪造） */
    private fun fillEmptyCells(
        cells: MutableList<TableCell>, coverage: Array<BooleanArray>, rowCount: Int, colCount: Int
    ) {
        for (r in 0 until rowCount) {
            for (c in 0 until colCount) {
                if (!coverage[r][c]) {
                    cells.add(TableCell(row = r, col = c, rowSpan = 1, colSpan = 1, text = "", conf = 1.0, lowConfidence = false))
                    coverage[r][c] = true
                }
            }
        }
    }

    /** 表头启发式：首行几乎无数字，而后存在含数字的行 */
    private fun detectHeader(grid: TableGrid): Boolean {
        if (grid.rowCount < 2) {
            return false
        }
        val firstFrac = TableStructureEngine.numericFraction(grid, 0)
        if (firstFrac >= 0.34) {
            return false
        }
        for (r in 1 until grid.rowCount) {
            if (TableStructureEngine.numericFraction(grid, r) >= 0.34) {
                return true
            }
        }
        return false
    }

    private fun numericFraction(grid: TableGrid, row: Int): Double {
        var total = 0
        var numeric = 0
        for (cell in grid.cells) {
            if (cell.row == row && jsTrim(cell.text).isNotEmpty()) {
                total++
                if (DIGIT.containsMatchIn(cell.text)) {
                    numeric++
                }
            }
        }
        if (total == 0) {
            return 0.0
        }
        return numeric.toDouble() / total
    }

    private fun joinAbove(above: List<TextItem>): String =
        above.sortedBy { it.box.y0 }.joinToString(" ") { jsTrim(it.text) }

    private fun attachLowConfWarning(grid: TableGrid) {
        var low = 0
        for (cell in grid.cells) {
            if (cell.lowConfidence) {
                low++
            }
        }
        if (low > 0) {
            grid.warnings.add("有 " + low + " 个单元格置信度较低，已在编辑界面高亮提示，导出前请人工核对")
        }
    }

    /** 与 JS String.trim() 等价（Java/Kotlin 默认 trim 不处理 NBSP、FEFF 等） */
    private fun jsTrim(s: String): String = JS_TRIM.replace(s, "")
}

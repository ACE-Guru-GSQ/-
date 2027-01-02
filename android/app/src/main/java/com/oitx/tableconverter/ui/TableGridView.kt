package com.oitx.tableconverter.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.oitx.tableconverter.R
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.ReviewState
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.table.EditOps
import com.oitx.tableconverter.core.ocr.RecognitionLogic
import com.oitx.tableconverter.core.util.Geom
import kotlin.math.max
import kotlin.math.min

/**
 * 表格网格视图：合并块按原点尺寸绘制（跨行跨列），被覆盖的格子不绘制；
 * 表头/低置信/选中区域不同底色；点击回调 (row, col)。
 */
class TableGridView(context: Context) : View(context) {
    var grid: TableGrid = RecognitionLogic.emptyGrid()
        private set
    var selStart: Pair<Int, Int> = Pair(-1, -1)
        private set
    var selEnd: Pair<Int, Int> = Pair(-1, -1)
        private set
    var onCellTap: ((Int, Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val rowH = (42 * density).toInt()
    private val border = Paint().apply { style = Paint.Style.STROKE; strokeWidth = density; color = 0xCCCCCC }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * density }
    private val headerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14 * density; isFakeBoldText = true
        color = if (isDark()) Color.WHITE else Color.BLACK
    }
    private val fill = Paint().apply { style = Paint.Style.FILL }
    private val pad = (6 * density).toInt()
    private var colWidths = IntArray(0)
    private var colOffsets = IntArray(0)

    init {
        textPaint.color = if (isDark()) Color.WHITE else Color.BLACK
    }

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun setData(grid: TableGrid, start: Pair<Int, Int>, end: Pair<Int, Int>) {
        this.grid = grid
        selStart = start
        selEnd = end
        computeColumns()
        requestLayout()
        invalidate()
    }

    private fun computeColumns() {
        val n = grid.colCount
        colWidths = IntArray(n)
        colOffsets = IntArray(n)
        var x = 0
        for (c in 0 until n) {
            var maxLen = 3
            for (cell in grid.cells) if (cell.col == c) maxLen = max(maxLen, Geom.visualLen(cell.text))
            val w = (max(64.0, min(240.0, maxLen * 12.0 + 26.0)) * density).toInt()
            colWidths[c] = w
            colOffsets[c] = x
            x += w
        }
    }

    private fun contentWidth(): Int = if (colCount0() == 0) 0 else colOffsets[colCount0() - 1] + colWidths[colCount0() - 1]

    private fun colCount0(): Int = grid.colCount

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = max(suggestedMinimumWidth, contentWidth())
        val h = max(suggestedMinimumHeight, grid.rowCount * rowH)
        setMeasuredDimension(w, h)
    }

    private class View4(val r: Int, val c: Int, val spanR: Int, val spanC: Int, val text: String, val low: Boolean, val header: Boolean, val rect: RectF, val review: String = "")

    private fun buildViews(): List<View4> {
        val out = mutableListOf<View4>()
        if (grid.rowCount <= 0 || grid.colCount <= 0) return out
        val covered = HashSet<Long>()
        for (cell in grid.cells) {
            for (rr in cell.row until cell.row + cell.rowSpan) for (cc in cell.col until cell.col + cell.colSpan) {
                if (rr != cell.row || cc != cell.col) covered.add(rr.toLong() * 100000L + cc)
            }
        }
        for (r in 0 until grid.rowCount) for (c in 0 until grid.colCount) {
            if (covered.contains(r.toLong() * 100000L + c)) continue
            val cell: TableCell? = EditOps.coveringCell(grid, r, c)
            val spanR = cell?.let { max(1, min(it.rowSpan, grid.rowCount - r)) } ?: 1
            val spanC = cell?.let { max(1, min(it.colSpan, grid.colCount - c)) } ?: 1
            var w = 0
            for (i in c until c + spanC) if (i < grid.colCount) w += colWidths[i]
            val left = colOffsets[c].toFloat()
            val top = (r * rowH).toFloat()
            out.add(View4(r, c, spanR, spanC, cell?.text ?: "", cell?.lowConfidence == true, grid.hasHeader && r == 0,
                RectF(left, top, left + w, top + rowH * spanR), cell?.review ?: ""))
        }
        return out
    }

    private fun inSelection(r: Int, c: Int): Boolean {
        if (selStart.first < 0 || selEnd.first < 0) return false
        return r in min(selStart.first, selEnd.first)..max(selStart.first, selEnd.first) &&
            c in min(selStart.second, selEnd.second)..max(selStart.second, selEnd.second)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lowColor = context.getColor(R.color.oitx_low_conf)
        for (v in buildViews()) {
            fill.color = when {
                inSelection(v.r, v.c) -> (if (isDark()) 0x1F3A5F else 0xD3E3FD)
                // v2.0 导入预览态：对账不符（红）/ 待处理（黄）/ 去重跳过（灰）
                v.review == ReviewState.MISMATCH -> (if (isDark()) 0x5A1F24 else 0xF8D7DA)
                v.review == ReviewState.DUPLICATE -> (if (isDark()) 0x1C2230 else 0xE5E7EB)
                v.low -> lowColor
                v.header -> (if (isDark()) 0x223047 else 0xE8EEF7)
                else -> (if (isDark()) 0x131C2B else Color.WHITE)
            }
            canvas.drawRoundRect(v.rect, 2f, 2f, fill)
            canvas.drawRoundRect(v.rect, 2f, 2f, border)
            if (v.text.isEmpty()) continue
            val tp = if (v.header) headerTextPaint else textPaint
            val width = (v.rect.width() - 2 * pad).toInt().coerceAtLeast(1)
            val maxLines = max(1, (v.rect.height() / (rowH / 2)).toInt()).coerceAtLeast(1)
            val sl = StaticLayout.Builder.obtain(v.text, 0, v.text.length, tp, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(maxLines)
                .setEllipsize(android.text.TextUtils.TruncateAt.END)
                .build()
            canvas.save()
            canvas.translate(v.rect.left + pad, v.rect.top + (v.rect.height() - sl.height) / 2)
            sl.draw(canvas)
            canvas.restore()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = event.x.toInt()
            val y = event.y.toInt()
            if (y < 0 || grid.rowCount <= 0) return true
            val r = (y / rowH).coerceIn(0, grid.rowCount - 1)
            var c = -1
            for (i in 0 until grid.colCount) if (x >= colOffsets[i] && x < colOffsets[i] + colWidths[i]) c = i
            if (c >= 0) onCellTap?.invoke(r, c)
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

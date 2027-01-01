package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.table.TableStructureEngine

/**
 * 识别决策逻辑（纯 Kotlin）：
 *   OCR 结果 + 表格线 → 选择还原分支（边框模式 / 无框模式 / 降级 / 空）
 *   并提供"一图多表堆叠"与"降级重建"。
 * 与 HarmonyOS core/ocr/RecognitionLogic.ets 行为一致。
 *
 * 流水线控制器与编辑页的"重新识别"共用此模块，保证两条路径行为一致。
 */
object RecognitionLogic {
    private const val LOW_CONF = 0.75

    /**
     * 单页识别结果。
     * [mode] 为字符串 "lines" | "flow" | "degraded" | "empty"（与 TS 一致），
     * 注意它与 TableGrid.mode（TableMode 枚举）不是一回事：degraded / empty 没有对应的网格模式。
     */
    data class PageRecognition(val grid: TableGrid, val warnings: List<String>, val mode: String)

    /** 是否检测到足以构成网格的表格线 */
    fun hasGridLines(lines: GridLines): Boolean {
        return lines.xs.size >= 2 && lines.ys.size >= 2
    }

    /**
     * 单页识别结果 → 编辑网格。
     * 分支优先级：降级(OCR 无坐标) → 边框模式 → 无框模式 → 空。
     */
    fun buildPageGrid(ocr: OcrPageResult, lines: GridLines, pageWidth: Int, pageHeight: Int): PageRecognition {
        val warnings = mutableListOf<String>()
        for (w in ocr.warnings) {
            warnings.add(w)
        }
        // 与 TS 一致：以下分支各自赋值
        var pageGrids: List<TableGrid>
        var mode: String

        if (ocr.items.isEmpty()) {
            mode = "empty"
            val empty = RecognitionLogic.emptyGrid()
            val hint = "未识别到任何文字，可手动添加行列或重新拍摄更清晰的图片"
            empty.warnings.add(hint)
            warnings.add(hint) // 页面级警告：进入流水线提示与历史记录
            return RecognitionLogic.PageRecognition(grid = empty, warnings = warnings, mode = mode)
        }

        if (ocr.degraded) {
            mode = "degraded"
            pageGrids = RecognitionLogic.degradedToGrids(ocr)
            warnings.add("系统 OCR 未提供文字坐标，已按识别行顺序降级重建（单列）；请人工核对或重新拍摄")
        } else if (RecognitionLogic.hasGridLines(lines)) {
            mode = "lines"
            pageGrids = TableStructureEngine.buildFromLines(ocr.items, lines, pageWidth, pageHeight)
            if (pageGrids.isEmpty()) {
                mode = "flow"
                pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight)
            }
        } else {
            mode = "flow"
            pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight)
        }

        if (pageGrids.isEmpty()) {
            mode = "empty"
            val empty = RecognitionLogic.emptyGrid()
            val hint = "未能从该图片还原出表格结构"
            empty.warnings.add(hint)
            warnings.add(hint)
            return RecognitionLogic.PageRecognition(grid = empty, warnings = warnings, mode = mode)
        }
        val merged = RecognitionLogic.mergePageGrids(pageGrids)
        if (mode == "flow") {
            warnings.add("按无边框文本布局还原，列归属可能存在偏差，请核对")
        }
        if (merged.cells.isNotEmpty()) {
            var low = 0
            for (c in merged.cells) {
                if (c.lowConfidence) {
                    low++
                }
            }
            var hasLowConfWarning = false
            for (w in merged.warnings) {
                if (w.indexOf("置信度") >= 0) {
                    hasLowConfWarning = true
                }
            }
            if (low > 0 && !hasLowConfWarning) {
                warnings.add("有 " + low + " 个低置信度单元格，已在编辑界面高亮")
            }
        }
        // 网格级警告（如"识别出多个表格"）同步到页面级，供流水线提示与历史记录展示
        for (w in merged.warnings) {
            if (warnings.indexOf(w) < 0) {
                warnings.add(w)
            }
        }
        return RecognitionLogic.PageRecognition(grid = merged, warnings = warnings, mode = mode)
    }

    fun emptyGrid(): TableGrid {
        return TableGrid(
            rowCount = 0, colCount = 0, cells = mutableListOf(),
            hasHeader = false, title = "", mode = TableMode.FLOW, warnings = mutableListOf()
        )
    }

    /** 一张图内多个网格 → 垂直堆叠为一个编辑网格（块间留一个空行，不强行对齐列） */
    fun mergePageGrids(pageGrids: List<TableGrid>): TableGrid {
        if (pageGrids.isEmpty()) {
            return RecognitionLogic.emptyGrid()
        }
        if (pageGrids.size == 1) {
            return pageGrids[0]
        }
        var maxCol = 0
        var totalRows = pageGrids.size - 1
        for (g in pageGrids) {
            maxCol = maxOf(maxCol, g.colCount)
            totalRows += g.rowCount
        }
        val cells = mutableListOf<TableCell>()
        var rowOffset = 0
        for (g in pageGrids) {
            for (c in g.cells) {
                cells.add(
                    TableCell(
                        row = c.row + rowOffset, col = c.col, rowSpan = c.rowSpan, colSpan = c.colSpan,
                        text = c.text, conf = c.conf, lowConfidence = c.lowConfidence
                    )
                )
            }
            rowOffset += g.rowCount + 1
        }
        val warnings = mutableListOf<String>()
        warnings.add("该图片中识别出 " + pageGrids.size + " 个表格，已按顺序上下排列（中间以空行分隔）")
        var allLines = true
        for (g in pageGrids) {
            if (g.mode != TableMode.LINES) {
                allLines = false
            }
            for (w in g.warnings) {
                warnings.add(w)
            }
        }
        return TableGrid(
            rowCount = totalRows,
            colCount = maxCol,
            cells = cells,
            hasHeader = pageGrids[0].hasHeader,
            title = pageGrids[0].title,
            mode = if (allLines) TableMode.LINES else TableMode.FLOW,
            warnings = warnings
        )
    }

    /** 降级：OCR 无坐标 → 每行一条文本的单列网格（诚实降级，不编造列结构） */
    fun degradedToGrids(ocr: OcrPageResult): List<TableGrid> {
        val sorted = ocr.items.sortedWith(compareBy({ it.box.y0 }, { it.box.x0 }))
        val cells = mutableListOf<TableCell>()
        for (i in sorted.indices) {
            cells.add(
                TableCell(
                    row = i, col = 0, rowSpan = 1, colSpan = 1,
                    text = sorted[i].text, conf = sorted[i].conf,
                    lowConfidence = sorted[i].conf < RecognitionLogic.LOW_CONF
                )
            )
        }
        val grid = TableGrid(
            rowCount = sorted.size,
            colCount = 1,
            cells = cells,
            hasHeader = false,
            title = "",
            mode = TableMode.FLOW,
            warnings = mutableListOf("OCR 结果不含文本坐标，已按识别行顺序降级重建")
        )
        return listOf(grid)
    }
}

package com.oitx.tableconverter.core.ocr

import com.oitx.tableconverter.core.model.GridLines
import com.oitx.tableconverter.core.model.OcrPageResult
import com.oitx.tableconverter.core.model.TableCell
import com.oitx.tableconverter.core.model.TableGrid
import com.oitx.tableconverter.core.model.TableMode
import com.oitx.tableconverter.core.model.TextItem
import com.oitx.tableconverter.core.table.TableStructureEngine
import com.oitx.tableconverter.core.template.ListLayoutParser
import com.oitx.tableconverter.core.template.ListTemplate
import com.oitx.tableconverter.core.template.TemplateOptions
import com.oitx.tableconverter.core.template.TemplateRegistry
import com.oitx.tableconverter.core.template.TemplateParseResult
import java.util.Date

/**
 * 识别决策逻辑（纯 Kotlin）。与 HarmonyOS core/ocr/RecognitionLogic.ets 行为一致。
 *
 * 分支优先级（规格 §4.2）：
 *   空 → 降级(OCR 无坐标) → 券商模板(列表/卡片) → 模型(可选注入，仅端侧有结构模型时) → 边框模式 → 无框模式
 * 模板不匹配 / 空网格时自动回退，疑似成交列表但解析失败时把原因写入 warnings。
 */
object RecognitionLogic {
    private const val LOW_CONF = 0.75

    /**
     * 单页识别结果。
     * [mode] 为 "lines" | "flow" | "template" | "model" | "degraded" | "empty"（与 TS 一致），
     * 注意它与 TableGrid.mode（TableMode 枚举）不是一回事：degraded / empty / model 没有对应的网格模式。
     */
    data class PageRecognition(val grid: TableGrid, val warnings: List<String>, val mode: String)

    /** 识别选项（由设备层注入；缺省时仅使用内置模板与几何算法） */
    class RecognizeOptions(
        /** false = 关闭券商模板分支 */
        var template: Boolean = true,
        /** 模板定义（null = 内置 broker_trades_v1） */
        var templateDef: ListTemplate? = null,
        /** 模板解析选项（null = 默认：编码口径取模板默认值，参考时间为当前时间） */
        var templateOptions: TemplateOptions? = null,
        /** 端侧表格结构模型：返回 null 表示未命中（回退几何算法） */
        var model: ((ocr: OcrPageResult) -> TableGrid?)? = null
    )

    private var cachedTemplate: ListTemplate? = null

    /** 内置模板（broker_trades_v1，classpath 资源）的惰性缓存 */
    fun defaultTemplate(): ListTemplate {
        if (cachedTemplate == null) {
            cachedTemplate = TemplateRegistry.builtin().get("broker_trades_v1")
                ?: throw IllegalStateException("内置模板 broker_trades_v1 缺失")
        }
        return cachedTemplate!!
    }

    /** 是否检测到足以构成网格的表格线 */
    fun hasGridLines(lines: GridLines): Boolean {
        return lines.xs.size >= 2 && lines.ys.size >= 2
    }

    /**
     * 单页识别结果 → 编辑网格。
     * 分支优先级：降级(OCR 无坐标) → 券商模板 → 模型 → 边框模式 → 无框模式 → 空。
     */
    fun buildPageGrid(ocr: OcrPageResult, lines: GridLines, pageWidth: Int, pageHeight: Int, options: RecognizeOptions? = null): PageRecognition {
        val opts = options ?: RecognizeOptions()
        val warnings = mutableListOf<String>()
        for (w in ocr.warnings) {
            warnings.add(w)
        }
        var pageGrids: List<TableGrid> = emptyList()
        var mode = ""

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
        } else {
            // 券商模板分支：卡片 / 成交列表始终优先于几何算法
            val tpl = RecognitionLogic.tryTemplate(ocr.items, opts)
            if (tpl != null && tpl.grid != null) {
                mode = "template"
                pageGrids = listOf(tpl.grid)
                if (tpl.preset.isNotEmpty()) {
                    warnings.add("券商表头预设：${tpl.preset}（预设未经真实券商截图验证）")
                }
            } else if (tpl != null && tpl.suspected) {
                warnings.add("券商成交模板未匹配：${tpl.reason}，已回退通用表格还原")
            }
            // 端侧结构模型（可选）
            if (mode.isEmpty() && opts.model != null) {
                val modelGrid = RecognitionLogic.runModel(opts.model!!, ocr)
                if (modelGrid != null) {
                    mode = "model"
                    pageGrids = listOf(modelGrid)
                }
            }
            if (mode.isEmpty() && RecognitionLogic.hasGridLines(lines)) {
                mode = "lines"
                pageGrids = TableStructureEngine.buildFromLines(ocr.items, lines, pageWidth, pageHeight)
                if (pageGrids.isEmpty()) {
                    mode = "flow"
                    pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight)
                }
            } else if (mode.isEmpty()) {
                mode = "flow"
                pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight)
            }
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

    /** 券商模板匹配（供决策层与端侧流水线在模型之前调用）。返回 null 表示模板分支关闭；matched=false 时 grid 为 null。 */
    fun tryTemplate(items: List<TextItem>, opts: RecognizeOptions): TemplateParseResult? {
        if (!opts.template) {
            return null
        }
        val def = opts.templateDef ?: RecognitionLogic.defaultTemplate()
        val options = opts.templateOptions ?: TemplateRegistry.defaultOptions(Date(), def)
        return ListLayoutParser.parse(items, def, options)
    }

    private fun runModel(model: (ocr: OcrPageResult) -> TableGrid?, ocr: OcrPageResult): TableGrid? {
        val grid = try {
            model(ocr)
        } catch (e: Exception) {
            null // 模型异常 → 诚实回退几何算法
        } ?: return null
        if (grid.rowCount == 0 || grid.colCount == 0 || grid.cells.isEmpty()) {
            return null
        }
        return grid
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
                        text = c.text, conf = c.conf, lowConfidence = c.lowConfidence,
                        review = c.review, reviewNote = c.reviewNote, direction = c.direction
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

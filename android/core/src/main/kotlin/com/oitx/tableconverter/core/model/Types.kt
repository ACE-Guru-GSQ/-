package com.oitx.tableconverter.core.model

/** 边界框（图像坐标，像素，左上/右下） */
data class Box(var x0: Double, var y0: Double, var x1: Double, var y1: Double)

/** 单条 OCR 文本及其位置与置信度 */
data class TextItem(var text: String, var box: Box, var conf: Double)

/** 预处理阶段检测到的表格线（排序后的分隔线位置） */
data class GridLines(var xs: MutableList<Int> = mutableListOf(), var ys: MutableList<Int> = mutableListOf())

/** 表格识别模式：LINES=边框网格驱动，FLOW=无框文本流驱动 */
enum class TableMode { LINES, FLOW }

/** 单元格（含跨行跨列信息） */
data class TableCell(
    var row: Int,
    var col: Int,
    var rowSpan: Int,
    var colSpan: Int,
    var text: String,
    var conf: Double,
    var lowConfidence: Boolean
)

/** 还原出的表格网格 */
data class TableGrid(
    var rowCount: Int,
    var colCount: Int,
    var cells: MutableList<TableCell> = mutableListOf(),
    var hasHeader: Boolean = false,
    var title: String = "",
    var mode: TableMode = TableMode.FLOW,
    var warnings: MutableList<String> = mutableListOf()
)

enum class ValueKind { TEXT, NUMBER, DATE }

/** 数值/日期解析结果 */
data class ParsedValue(var kind: ValueKind, var num: Double, var percent: Boolean)

/** XLSX 单元格 */
data class SheetCell(
    var text: String,
    var kind: ValueKind,
    var num: Double,
    var percent: Boolean,
    var conf: Double,
    var lowConfidence: Boolean
)

data class MergeRange(var r1: Int, var c1: Int, var r2: Int, var c2: Int)

/** 工作表规格（表格网格 → XLSX 之间的中间表示） */
data class WorksheetSpec(
    var name: String,
    var title: String,
    var hasHeader: Boolean,
    var rows: MutableList<MutableList<SheetCell?>>,
    var merges: MutableList<MergeRange> = mutableListOf(),
    var colCount: Int
)

enum class ExportMode { PER_IMAGE_SHEETS, MERGED_SHEET, SEPARATE_FILES }

data class ExportOptions(var mode: ExportMode, var baseName: String)

/** 一个待生成的工作簿 */
data class WorkbookSpec(
    var fileName: String,
    var sheets: MutableList<WorksheetSpec>,
    var warnings: MutableList<String> = mutableListOf()
)

/** OCR 单页结果 */
data class OcrPageResult(
    var items: MutableList<TextItem> = mutableListOf(),
    var engine: String = "",
    var fullText: String = "",
    var pageWidth: Int = 0,
    var pageHeight: Int = 0,
    /** true 表示 OCR 引擎未提供文本坐标，表格还原降级为逐行模式 */
    var degraded: Boolean = false,
    /** 归一化阶段产生的提示，由识别决策层合并到页面警告 */
    var warnings: MutableList<String> = mutableListOf()
)

/** 历史任务元信息 */
data class HistoryTaskMeta(
    var id: String,
    var name: String,
    var createdAt: Long,
    var imageCount: Int,
    var sheetCount: Int,
    var hasXlsx: Boolean
)

/** 历史任务完整数据 */
data class HistoryPayload(
    var meta: HistoryTaskMeta,
    var grids: MutableList<TableGrid>,
    var names: MutableList<String>,
    var degraded: MutableList<Boolean>,
    /** 每张图片在应用私有目录内的原图副本路径（供"重新识别"），无副本为 "" */
    var sourcePaths: MutableList<String>,
    /** 每张图片的缩略图路径（删除任务时一并清理），无则为 "" */
    var thumbPaths: MutableList<String>,
    /** 识别阶段的整体警告（降级/失败原因），编辑页展示 */
    var warnings: MutableList<String>,
    var colWidths: MutableList<MutableList<Int>> = mutableListOf()
)

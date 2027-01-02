package com.oitx.tableconverter.core.model

/** 边界框（图像坐标，像素，左上/右下） */
data class Box(var x0: Double, var y0: Double, var x1: Double, var y1: Double)

/** 单条 OCR 文本及其位置与置信度 */
data class TextItem(
    var text: String,
    var box: Box,
    /** 0~1，引擎未提供时为 1.0 */
    var conf: Double,
    /**
     * v2.0 文本主色角色（预处理阶段对文本包围盒采样得出，如 red / blue / green）；
     * OCR 引擎本身不输出颜色，未采样时为 ""，由券商模板按 colorRoles 映射为买卖方向。
     */
    var colorRole: String = ""
)

/** 预处理阶段检测到的表格线（排序后的分隔线位置） */
data class GridLines(
    var xs: MutableList<Int> = mutableListOf(),
    var ys: MutableList<Int> = mutableListOf(),
    /** v2.0：true 表示这些线是由留白投影推断出的隐式网格（非真实边框） */
    var implicit: Boolean = false
)

/**
 * 表格识别模式：LINES=边框网格驱动，FLOW=无框文本流驱动，
 * TEMPLATE=券商成交模板驱动（v2.0 新增，卡片列表/成交列表专用分支）
 */
enum class TableMode { LINES, FLOW, TEMPLATE }

/** 导入预览态的行复核状态 */
object ReviewState {
    const val OK = "ok"
    const val PENDING = "pending"
    const val MISMATCH = "mismatch"
    const val DUPLICATE = "duplicate"
    const val INFERRED = "inferred"
}

/** 单元格（含跨行跨列信息） */
data class TableCell(
    var row: Int,
    var col: Int,
    var rowSpan: Int,
    var colSpan: Int,
    var text: String,
    var conf: Double,
    var lowConfidence: Boolean,
    /** v2.0 复核状态（模板网格使用；普通表格为 ""） */
    var review: String = "",
    /** v2.0 复核原因（人读），如「成交额对账不符：163.2 ≠ 32.6×5」 */
    var reviewNote: String = "",
    /** v2.0 内部方向权威 BUY | SELL（模板网格使用；"" 表示无） */
    var direction: String = ""
)

/** v2.0 列冲突：同一语义字段命中多个候选表头且优先级相同，必须由用户选定一列 */
data class FieldConflict(val field: String, val candidates: MutableList<String> = mutableListOf())

/** 还原出的表格网格 */
data class TableGrid(
    var rowCount: Int,
    var colCount: Int,
    var cells: MutableList<TableCell> = mutableListOf(),
    var hasHeader: Boolean = false,
    var title: String = "",
    var mode: TableMode = TableMode.FLOW,
    var warnings: MutableList<String> = mutableListOf(),
    /** v2.0 模板 id（mode=TEMPLATE 时有值） */
    var templateId: String = "",
    /** v2.0 各列语义类型（code / text / number / datetime / date），"" 表示按通用规则解析 */
    var columnKinds: MutableList<String> = mutableListOf(),
    /** v2.0 未解决的列冲突；非空时导出前必须由用户选定 */
    var conflicts: MutableList<FieldConflict> = mutableListOf()
)

enum class ValueKind { TEXT, NUMBER, DATE }

/** 数值/日期解析结果 */
data class ParsedValue(
    var kind: ValueKind,
    /** kind 为 number 时为数值，date 时为 Excel 日期序列值 */
    var num: Double,
    var percent: Boolean,
    /** v2.0 带时间部分（导出使用 yyyy-mm-dd hh:mm:ss 样式） */
    var hasTime: Boolean = false
)

/** XLSX 单元格 */
data class SheetCell(
    var text: String,
    var kind: ValueKind,
    /** kind 为 number 时为数值，date 时为 Excel 日期序列值 */
    var num: Double,
    var percent: Boolean,
    var conf: Double,
    var lowConfidence: Boolean,
    /** v2.0 带时间部分 */
    var hasTime: Boolean = false
)

data class MergeRange(var r1: Int, var c1: Int, var r2: Int, var c2: Int)

/** 工作表规格（表格网格 → XLSX 之间的中间表示） */
data class WorksheetSpec(
    var name: String,
    var title: String,
    var hasHeader: Boolean,
    var rows: MutableList<MutableList<SheetCell?>>,
    var merges: MutableList<MergeRange> = mutableListOf(),
    var colCount: Int,
    /** v2.0 各列语义类型；code/text 强制 inlineStr 文本，number 强制数值，datetime 用日期时间样式 */
    var columnKinds: MutableList<String> = mutableListOf()
)

enum class ExportMode { PER_IMAGE_SHEETS, MERGED_SHEET, SEPARATE_FILES }

data class ExportOptions(
    var mode: ExportMode,
    var baseName: String,
    /** v2.0 是否导出复核状态为 duplicate 的行（默认 false：去重跳过的行不导出） */
    var includeDuplicateRows: Boolean = false
)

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

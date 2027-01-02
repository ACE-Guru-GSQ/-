/**
 * 核心数据模型（纯 TypeScript，无 ArkUI 依赖）。
 * 本目录下所有文件必须保持"可擦除语法"（不含 enum / 命名空间 / 参数属性），
 * 以便同一份代码既能在 ArkTS 工程中编译，也能在 Node 环境下真实运行单元测试。
 */

/** 边界框（图像坐标，像素，左上/右下） */
export interface Box {
  x0: number;
  y0: number;
  x1: number;
  y1: number;
}

/** 单条 OCR 文本及其位置与置信度 */
export interface TextItem {
  text: string;
  box: Box;
  /** 0~1，引擎未提供时为 1.0 */
  conf: number;
  /**
   * v2.0 文本主色角色（预处理阶段对文本包围盒采样得出，如 red / blue / green）；
   * OCR 引擎本身不输出颜色，未采样时缺省，由券商模板按 colorRoles 映射为买卖方向。
   */
  colorRole?: string;
}

/** 预处理阶段检测到的表格线（排序后的分隔线位置） */
export interface GridLines {
  xs: number[];
  ys: number[];
  /** v2.0：true 表示这些线是由留白投影推断出的隐式网格（非真实边框线） */
  implicit?: boolean;
}

/**
 * 表格识别模式：lines=边框网格驱动，flow=无框文本流驱动，
 * template=券商成交模板驱动（v2.0 新增，卡片列表/成交列表专用分支）
 */
export type TableMode = 'lines' | 'flow' | 'template';

/** 导入预览态的行复核状态：ok 正常 / pending 待处理 / mismatch 对账不符 / duplicate 去重跳过 / inferred 缺省推断 */
export type ReviewState = 'ok' | 'pending' | 'mismatch' | 'duplicate' | 'inferred';

/** 单元格（含跨行跨列信息） */
export interface TableCell {
  row: number;
  col: number;
  rowSpan: number;
  colSpan: number;
  text: string;
  /** 0~1 */
  conf: number;
  lowConfidence: boolean;
  /** v2.0 复核状态（模板网格使用；普通表格缺省 ''） */
  review?: string;
  /** v2.0 复核原因（人读），如「成交额对账不符：163.2 ≠ 32.6×5」 */
  reviewNote?: string;
  /** v2.0 内部方向权威 BUY | SELL（模板网格使用；缺省 ''） */
  direction?: string;
}

/** v2.0 列冲突：同一语义字段命中多个候选表头且优先级相同，必须由用户选定一列 */
export interface FieldConflict {
  field: string;
  candidates: string[];
}

/** 还原出的表格网格 */
export interface TableGrid {
  rowCount: number;
  colCount: number;
  cells: TableCell[];
  hasHeader: boolean;
  title: string;
  mode: TableMode;
  warnings: string[];
  /** v2.0 模板 id（mode='template' 时有值） */
  templateId?: string;
  /** v2.0 各列语义类型（code / text / number / datetime / date），导出时按列强制单元格类型 */
  columnKinds?: string[];
  /** v2.0 未解决的列冲突；非空时导出前必须由用户选定 */
  conflicts?: FieldConflict[];
}

export type ValueKind = 'text' | 'number' | 'date';

/** 数值/日期解析结果 */
export interface ParsedValue {
  kind: ValueKind;
  /** kind 为 number 时为数值，date 时为 Excel 日期序列值 */
  num: number;
  percent: boolean;
  /** v2.0 带时间部分（导出使用 yyyy-mm-dd hh:mm:ss 样式） */
  hasTime?: boolean;
}

/** XLSX 单元格 */
export interface SheetCell {
  text: string;
  kind: ValueKind;
  /** kind 为 number 时为数值，date 时为 Excel 日期序列值 */
  num: number;
  percent: boolean;
  conf: number;
  lowConfidence: boolean;
  /** v2.0 带时间部分 */
  hasTime?: boolean;
}

export interface MergeRange {
  r1: number;
  c1: number;
  r2: number;
  c2: number;
}

/** 工作表规格（表格网格 → XLSX 之间的中间表示） */
export interface WorksheetSpec {
  name: string;
  title: string;
  hasHeader: boolean;
  rows: SheetCell[][];
  merges: MergeRange[];
  colCount: number;
  /** v2.0 各列语义类型；code/text 强制 inlineStr 文本，number 强制数值，datetime 用日期时间样式 */
  columnKinds?: string[];
}

export type ExportMode = 'perImageSheets' | 'mergedSheet' | 'separateFiles';

export interface ExportOptions {
  mode: ExportMode;
  baseName: string;
  /** v2.0 是否导出复核状态为 duplicate 的行（默认 false：去重跳过的行不导出） */
  includeDuplicateRows?: boolean;
}

/** 一个待生成的工作簿 */
export interface WorkbookSpec {
  fileName: string;
  sheets: WorksheetSpec[];
  warnings: string[];
}

/** OCR 单页结果 */
export interface OcrPageResult {
  items: TextItem[];
  engine: string;
  fullText: string;
  pageWidth: number;
  pageHeight: number;
  /** true 表示 OCR 引擎未提供文本坐标，表格还原降级为逐行模式 */
  degraded: boolean;
  /** 归一化阶段产生的提示（如部分词缺少坐标被按行补录），由识别决策层合并到页面警告 */
  warnings: string[];
}

/** 历史任务元信息 */
export interface HistoryTaskMeta {
  id: string;
  name: string;
  createdAt: number;
  imageCount: number;
  sheetCount: number;
  hasXlsx: boolean;
}

/** 历史任务完整数据 */
export interface HistoryPayload {
  meta: HistoryTaskMeta;
  grids: TableGrid[];
  names: string[];
  degraded: boolean[];
  /** 每张图片在应用沙箱内的原图副本路径（供"重新识别"），无副本为 '' */
  sourcePaths: string[];
  /** 每张图片的缩略图路径（删除任务时一并清理），无则为 '' */
  thumbPaths: string[];
  /** 识别阶段的整体警告（降级/失败原因），编辑页展示 */
  warnings: string[];
  colWidths: number[][];
}

/** 页面路由参数：打开指定历史任务的编辑页 */
export interface TaskRouteParam {
  taskId: string;
}

/** 页面路由参数：携带待识别图片 URI 列表 */
export interface UrisRouteParam {
  uris: string[];
}

/**
 * 识别模板类型（纯 TypeScript，无 ArkUI 依赖）。
 *
 * 「券商历史成交」类截图不是文档表格，而是带固定语义字段的列表/卡片：
 * 几何算法会把无框卡片判成"标题/备注"或把相邻数字并带，因此需要模板驱动的专用解析器。
 * 模板描述：表头别名（含券商预设）、买卖方向词、颜色角色、状态标签、汇总行过滤、
 * 输出列顺序、证券编码长度策略、成交额对账容差与去重键。
 *
 * 同一份模板以 JSON 资产形式随各端分发（assets/broker_trades_v1.json），
 * Kotlin 侧从 classpath 资源读取；本文件中的常量是 ArkTS 侧的同一来源，
 * 由一致性审计保证二者相等。
 */
export interface TemplateColumn {
  /** 语义字段：datetime | name | code | price | qty | amount | direction | status */
  field: string;
  /** 表头别名（归一化后精确匹配；带单位后缀如 "(股)" 的表头先剥离后缀再匹配） */
  aliases: string[];
  /** 同义候选冲突时的优先级（大者优先；相同优先级视为列冲突，必须由用户选定） */
  priority: number;
  /** 输出单元格类型：text | number | datetime | code */
  kind: string;
  /** 该字段是否为成交记录的必备字段 */
  required: boolean;
}

/** 买卖方向词（归一化后包含匹配；buy 词优先级高于 sell 词） */
export interface TemplateDirectionWords {
  buy: string[];
  sell: string[];
}

/** 文本颜色角色 → 方向（OCR 无颜色信息，由预处理对文本包围盒采样主色得出；默认红买蓝卖） */
export interface TemplateColorRole {
  role: string;
  direction: string;
}

/** 券商表头预设（列名集合；均未经真实券商文件逐一验证，仅作匹配候选） */
export interface TemplatePreset {
  name: string;
  headers: string[];
  note: string;
}

export interface TemplateOutput {
  /** 输出表头（默认六列） */
  header: string[];
  /** 输出字段顺序（与 header 一一对应；direction 为可选第七列） */
  fields: string[];
  /** 是否输出方向列（默认 false，方向通过带符号数量表达） */
  directionColumn: boolean;
}

export interface TemplateCodePolicy {
  /** 默认编码长度（A 股 6 位） */
  defaultLength: number;
  /** 允许的最短编码（港股 5 位及以下需用户选择口径） */
  minLength: number;
  /** 允许的最长编码 */
  maxLength: number;
}

export interface TemplateReconcile {
  /** 成交金额列绝对容差 */
  absTolerance: number;
  /** 成交金额列相对容差 */
  relTolerance: number;
  /** 发生金额（含费用）列相对容差 */
  netRelTolerance: number;
}

export interface TemplateDedup {
  /** 去重键字段 */
  fields: string[];
}

/** 列表型识别模板 */
export interface ListTemplate {
  id: string;
  version: number;
  name: string;
  description: string;
  kind: string;
  /** 判定为"疑似成交列表"所需的最少语义列信号数 */
  minSignals: number;
  columns: TemplateColumn[];
  direction: TemplateDirectionWords;
  colorRoles: TemplateColorRole[];
  /** 状态标签词（剥离，不参与字段） */
  statusWords: string[];
  /** 汇总行 / 噪声行正则（命中则整行丢弃） */
  dropRowPatterns: string[];
  output: TemplateOutput;
  code: TemplateCodePolicy;
  reconcile: TemplateReconcile;
  dedup: TemplateDedup;
  presets: TemplatePreset[];
}

/** 模板解析选项（由设置页 / 设备层注入） */
export interface TemplateOptions {
  /** 证券编码长度策略：默认 6 */
  codeLength: number;
  /** 是否输出方向列 */
  directionColumn: boolean;
  /** 缺年份时的参考年份（截图文件时间或当前年份）；0 表示用当前年份 */
  referenceYear: number;
  /** 缺年份时的参考月/日（用于判断"晚于参考日期则取上一年"） */
  referenceMonth: number;
  referenceDay: number;
  /** 用户为列冲突选定的表头文本：字段名 → 选定的候选表头 */
  chosen: TemplateChoice[];
}

export interface TemplateChoice {
  field: string;
  header: string;
}

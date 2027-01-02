/**
 * 券商成交列表 / 卡片解析器（纯 TypeScript，模板驱动）。
 *
 * 两种版式：
 *  1. 表头 + 数据行（表格型）：表头别名 → 语义字段 → 列锚点（按中心点最近归属）；
 *     同字段多候选按优先级选定，最高优先级并列 → 列冲突（必须由用户选定后才允许导出）；
 *     长截图中重复出现的表头行自动跳过。
 *  2. 无表头卡片：以成交时间 / 编码行作为记录起点切分记录块；
 *     块内数字按「子行 × 横向簇」聚成槽位，再用词法先验 + 全页成交额对账一致率
 *     为槽位指派 编码 / 价格 / 数量 / 成交额（规格 §4.3 第 1 条：列内上下行拆分）。
 *
 * 语义规则（规格 §4.3）：
 *   2. 日期时间归一为真 Excel 序列；缺年份按参考时间推断并标注
 *   3. 成交额剥离方向词后必须是合法数值，否则待复核并保留原文
 *   4. 成交额对账：|成交额 − 价格×|数量|| ≤ max(绝对容差, 相对容差×|成交额|)，超出标「待复核」不改数
 *   5. 方向唯一化：文字 > 颜色 > 数量符号；数量带符号；方向列可选
 *   6. 颜色角色由预处理采样，模板可配置（默认红买蓝卖），OCR 无颜色信息时缺省
 *
 * 诚实回退：信号不足或解析不出记录时返回 matched=false，由决策层回退到几何算法并写明原因。
 */
import type { FieldConflict, TableGrid, TableCell, TextItem } from '../model/Types';
import type { ListTemplate, TemplateOptions } from './TemplateTypes';
import { TemplateRegistry, ValueParserLite } from './TemplateRegistry';
import type { HeaderMatch } from './TemplateRegistry';
import { DateTimeParser } from '../text/DateTimeParser';
import type { DateTimeParts, TimeParts } from '../text/DateTimeParser';
import { Geom } from '../util/Geom';

export interface TemplateParseResult {
  /** 解析出的网格（含表头行）；未匹配为 null */
  grid: TableGrid | null;
  /** 是否按模板命中（true 时决策层应采用 grid，即使记录数为 0） */
  matched: boolean;
  /** 未命中 / 回退原因（存在疑似信号时写入页面警告） */
  reason: string;
  /** 是否存在疑似成交列表信号 */
  suspected: boolean;
  /** 命中的券商表头预设（'' = 未命中预设或无表头） */
  preset: string;
  recordCount: number;
}

/** 文本行（同一基线的 OCR 条目，按 x 升序） */
interface TextLine {
  items: TextItem[];
  y0: number;
  y1: number;
}

/** 列锚点（表头条目的中心与横向范围，数据条目只在所属范围内归属） */
interface Anchor {
  field: string;
  cx: number;
  x0: number;
  x1: number;
}

/** 表头行识别结果 */
interface HeaderInfo {
  anchors: Anchor[];
  conflicts: FieldConflict[];
  headerTexts: string[];
  /** 价格/数量是否来自委托类列（非成交列） */
  fromOrderColumns: boolean;
}

/** 数字候选条目 */
interface NumCand {
  text: string;
  x0: number;
  x1: number;
  lineIdx: number;
  conf: number;
  colorRole: string;
  /** 由方向词剥离得到的方向提示（如「证券卖出163.2」→ SELL） */
  directionHint: string;
}

/** 数字槽位：同一子行内横向相邻的一簇数字（跨记录块聚合） */
interface Slot {
  lineIdx: number;
  x0: number;
  x1: number;
  /** 全局候选编号：block × 10000 + index */
  members: number[];
}

/** 记录块（一张卡片或一行表格） */
interface Block {
  lines: TextLine[];
}

/** 成交记录（字段值 + 复核信息） */
interface RecordFields {
  dateTime: DateTimeParts | null;
  timeOnly: TimeParts | null;
  dateOnly: DateTimeParts | null;
  name: string;
  code: string;
  price: string;
  qty: string;
  amount: string;
  amountFromNet: boolean;
  direction: string;
  colorRole: string;
  conf: number;
  /** 阻塞性问题（待处理） */
  blocking: boolean;
  /** 对账不符 */
  mismatch: boolean;
  /** 与前序记录重复（去重跳过） */
  duplicate: boolean;
  notes: string[];
}

/** 方向词剥离结果 */
interface Stripped {
  text: string;
  direction: string;
}

/** 名称 / 编码拆分结果 */
interface NameCode {
  name: string;
  code: string;
}

const FIELDS: string[] = ['code', 'price', 'qty', 'amount', 'netAmount'];
const CODE_INDEX: number = 0;
const PRICE_INDEX: number = 1;
const QTY_INDEX: number = 2;
const AMOUNT_INDEX: number = 3;

export class ListLayoutParser {
  /** 表头至少命中的语义字段数 */
  static readonly MIN_HEADER_FIELDS: number = 3;

  /**
   * 主入口：OCR 文本条目 → 成交记录网格。
   * 返回 matched=false 表示未命中模板，调用方应回退几何算法。
   */
  static parse(items: TextItem[], template: ListTemplate, opt: TemplateOptions): TemplateParseResult {
    const fail = (reason: string, suspected: boolean): TemplateParseResult => {
      const r: TemplateParseResult = { grid: null, matched: false, reason: reason, suspected: suspected, preset: '', recordCount: 0 };
      return r;
    };
    const valid: TextItem[] = [];
    for (const it of items) {
      if (ValueParserLite.toHalfWidth(it.text).trim().length > 0) {
        valid.push(it);
      }
    }
    if (valid.length < 4) {
      return fail('文本条目不足', false);
    }
    const lines = ListLayoutParser.buildLines(valid);
    if (lines.length === 0) {
      return fail('未形成文本行', false);
    }
    const keep: boolean[] = [];
    for (const ln of lines) {
      keep.push(!ListLayoutParser.isDropLine(ln, template));
    }

    // 1. 表头识别（长截图中的首个表头行）
    let header: HeaderInfo | null = null;
    let headerLine = -1;
    for (let i = 0; i < lines.length && header === null; i++) {
      if (!keep[i] || lines[i].items.length < 2) {
        continue;
      }
      const info = ListLayoutParser.headerOfLine(lines[i], template, opt);
      if (info !== null) {
        header = info;
        headerLine = i;
      }
    }

    // 2. 记录解析
    let records: RecordFields[] = [];
    let conflicts: FieldConflict[] = [];
    let preset = '';
    let fromOrderColumns = false;
    if (header !== null) {
      conflicts = header.conflicts;
      fromOrderColumns = header.fromOrderColumns;
      preset = TemplateRegistry.presetFor(header.headerTexts, template);
      records = ListLayoutParser.parseWithHeader(lines, keep, headerLine, header, template, opt);
      if (records.length === 0) {
        // 表头命中但无记录：返回仅含表头的网格（如实反映「0 条成交」）
        const warn = '按「' + template.name + '」模板匹配到表头' + (preset.length > 0 ? '（预设：' + preset + '）' : '') + '，但未解析出成交记录，请核对';
        const gridOnly = ListLayoutParser.buildGrid([], template, opt, conflicts, [warn]);
        const r: TemplateParseResult = { grid: gridOnly, matched: true, reason: '', suspected: true, preset: preset, recordCount: 0 };
        return r;
      }
    } else {
      records = ListLayoutParser.parseHeaderless(lines, keep, template, opt);
      // 无表头版式必须表现出成交记录的结构特征（编码 / 方向词 / 三项数字对账），
      // 否则普通「名称 + 金额」列表会被误判为成交
      let strong = 0;
      for (const rec of records) {
        if (ListLayoutParser.isStrongRecord(rec)) {
          strong++;
        }
      }
      if (records.length === 0 || strong < Math.min(2, records.length) || !ListLayoutParser.hasTradeTimeEvidence(records)) {
        const suspected = ListLayoutParser.hasTradeSignals(lines, keep, template);
        return fail(suspected ? '检测到疑似成交列表，但未能按模板解析出记录' : '未检测到成交列表信号', suspected);
      }
    }

    // 3. 同一截图内去重
    const dupCount = ListLayoutParser.markDuplicates(records, template);

    // 4. 汇总警告
    let pending = 0;
    let mismatch = 0;
    let inferred = 0;
    let noDirection = 0;
    for (const rec of records) {
      const st = ListLayoutParser.reviewState(rec);
      if (st === 'mismatch') {
        mismatch++;
      } else if (st === 'pending') {
        pending++;
        if (rec.direction.length === 0) {
          noDirection++;
        }
      } else if (st === 'inferred') {
        inferred++;
      }
    }
    const warnings: string[] = [];
    warnings.push('按「' + template.name + '」模板还原 ' + records.length + ' 条成交'
      + (preset.length > 0 ? '（表头预设：' + preset + '；预设未经真实券商截图验证）'
        : header === null ? '（无表头卡片版式，字段归属由对账校验推断，请核对）' : ''));
    if (mismatch > 0) {
      warnings.push(mismatch + ' 条成交额对账不符，已标「待复核」，原始数值未改写');
    }
    if (pending > 0) {
      warnings.push(pending + ' 条记录待处理' + (noDirection > 0 ? '（其中 ' + noDirection + ' 条无法判定买卖方向，数量未带符号）' : ''));
    }
    if (inferred > 0) {
      warnings.push(inferred + ' 条成交日期缺年份，已按参考时间推断年份并标注');
    }
    if (dupCount > 0) {
      warnings.push(dupCount + ' 条重复记录已标「去重跳过」，默认不导出');
    }
    if (fromOrderColumns) {
      warnings.push('未找到「成交」列，已按「委托」列还原价格/数量，请核对');
    }
    for (const c of conflicts) {
      warnings.push('列冲突：「' + ListLayoutParser.fieldLabel(c.field) + '」同时命中 ' + c.candidates.join(' / ') + '，请在模板设置中选定一列后再导出');
    }
    const grid = ListLayoutParser.buildGrid(records, template, opt, conflicts, warnings);
    const result: TemplateParseResult = { grid: grid, matched: true, reason: '', suspected: true, preset: preset, recordCount: records.length };
    return result;
  }

  // ------------------------------------------------------------------
  // 行构建与过滤
  // ------------------------------------------------------------------

  static buildLines(items: TextItem[]): TextLine[] {
    const sorted = items.slice().sort((a: TextItem, b: TextItem): number => {
      const dy = a.box.y0 - b.box.y0;
      return dy !== 0 ? dy : a.box.x0 - b.box.x0;
    });
    const lines: TextLine[] = [];
    for (const it of sorted) {
      const g = lines.length > 0 ? lines[lines.length - 1] : null;
      if (g !== null) {
        const ov = Geom.overlap1d(it.box.y0, it.box.y1, g.y0, g.y1);
        const minH = Math.min(Math.max(1, it.box.y1 - it.box.y0), Math.max(1, g.y1 - g.y0));
        if (ov / minH >= 0.5) {
          g.items.push(it);
          g.y0 = Math.min(g.y0, it.box.y0);
          g.y1 = Math.max(g.y1, it.box.y1);
          continue;
        }
      }
      const ln: TextLine = { items: [it], y0: it.box.y0, y1: it.box.y1 };
      lines.push(ln);
    }
    for (const ln of lines) {
      ln.items.sort((a: TextItem, b: TextItem): number => a.box.x0 - b.box.x0);
    }
    return lines;
  }

  /** 汇总行 / 噪声行：整行文本命中模板丢弃正则 */
  static isDropLine(line: TextLine, template: ListTemplate): boolean {
    const parts: string[] = [];
    for (const it of line.items) {
      parts.push(ValueParserLite.toHalfWidth(it.text).trim());
    }
    const joined = parts.join(' ').replace(/\s+/g, ' ').trim();
    for (const p of template.dropRowPatterns) {
      if (new RegExp(p).test(joined)) {
        return true;
      }
    }
    return false;
  }

  /** 是否存在疑似成交列表信号：≥2 行含日期时间或编码形态的条目 */
  static hasTradeSignals(lines: TextLine[], keep: boolean[], template: ListTemplate): boolean {
    let hits = 0;
    for (let i = 0; i < lines.length; i++) {
      if (!keep[i]) {
        continue;
      }
      for (const it of lines[i].items) {
        const s = ListLayoutParser.cleanFieldText(it.text, template);
        if (DateTimeParser.looksLikeDateTime(s) || ListLayoutParser.isCodeText(s, template)) {
          hits++;
          break;
        }
      }
    }
    return hits >= 2;
  }

  // ------------------------------------------------------------------
  // 表头模式
  // ------------------------------------------------------------------

  /** 判断某行是否为表头；返回锚点（已按优先级选定，并列记为冲突） */
  static headerOfLine(line: TextLine, template: ListTemplate, opt: TemplateOptions): HeaderInfo | null {
    const fields: string[] = [];
    const matchesByField: HeaderMatch[][] = [];
    const itemsByField: TextItem[][] = [];
    const headerTexts: string[] = [];
    for (const it of line.items) {
      headerTexts.push(ValueParserLite.toHalfWidth(it.text).trim());
      const ms = TemplateRegistry.matchHeader(it.text, template);
      for (const m of ms) {
        let idx = fields.indexOf(m.field);
        if (idx < 0) {
          fields.push(m.field);
          matchesByField.push([]);
          itemsByField.push([]);
          idx = fields.length - 1;
        }
        matchesByField[idx].push(m);
        itemsByField[idx].push(it);
      }
    }
    // 「忽略列」（手续费 / 备注 / 编号等）只吞掉对应数据，不计入表头信号
    const signalFields: string[] = [];
    for (const f of fields) {
      if (f !== 'ignore') {
        signalFields.push(f);
      }
    }
    if (signalFields.length < ListLayoutParser.MIN_HEADER_FIELDS) {
      return null;
    }
    // 强信号要求：证券编码 / 方向 / 状态列，或 ≥2 个「成交」优先级字段，避免普通「日期|名称|金额」表被误判
    let strong = 0;
    let top = 0;
    for (let i = 0; i < fields.length; i++) {
      const f = fields[i];
      if (f === 'code' || f === 'direction' || f === 'status') {
        strong++;
      }
      if (f === 'datetime' || f === 'price' || f === 'qty' || f === 'amount' || f === 'name') {
        for (const m of matchesByField[i]) {
          if (m.priority >= 5) {
            top++;
            break;
          }
        }
      }
    }
    if (strong === 0 && top < 2) {
      return null;
    }
    const anchors: Anchor[] = [];
    const conflicts: FieldConflict[] = [];
    let fromOrderColumns = false;
    for (let i = 0; i < fields.length; i++) {
      const field = fields[i];
      let chosen: HeaderMatch | null = null;
      let chosenItem: TextItem | null = null;
      let userPick = '';
      for (const ch of opt.chosen) {
        if (ch.field === field) {
          userPick = TemplateRegistry.normalizeHeader(ch.header);
        }
      }
      for (let k = 0; k < matchesByField[i].length; k++) {
        if (userPick.length > 0 && TemplateRegistry.normalizeHeader(itemsByField[i][k].text) === userPick) {
          chosen = matchesByField[i][k];
          chosenItem = itemsByField[i][k];
        }
      }
      if (chosen === null) {
        const pick = TemplateRegistry.pickByPriority(matchesByField[i]);
        if (pick !== null) {
          for (let k = 0; k < matchesByField[i].length; k++) {
            if (matchesByField[i][k].priority === pick.priority) {
              chosen = matchesByField[i][k];
              chosenItem = itemsByField[i][k];
            }
          }
        } else {
          // 最高优先级并列 → 列冲突，暂取最左一列，导出前必须由用户选定
          const cands: string[] = [];
          for (let k = 0; k < matchesByField[i].length; k++) {
            cands.push(ValueParserLite.toHalfWidth(itemsByField[i][k].text).trim());
          }
          const fc: FieldConflict = { field: field, candidates: cands };
          conflicts.push(fc);
          chosen = matchesByField[i][0];
          chosenItem = itemsByField[i][0];
        }
      }
      if (chosenItem !== null && chosen !== null) {
        if ((field === 'price' || field === 'qty') && chosen.priority < 5) {
          fromOrderColumns = true;
        }
        const a: Anchor = { field: field, cx: Geom.centerX(chosenItem.box), x0: chosenItem.box.x0, x1: chosenItem.box.x1 };
        anchors.push(a);
      }
    }
    const info: HeaderInfo = { anchors: anchors, conflicts: conflicts, headerTexts: headerTexts, fromOrderColumns: fromOrderColumns };
    return info;
  }

  /** 表头模式下逐行归属（锚点中心最近）；与表头签名相同的后续行视为重复表头跳过 */
  static parseWithHeader(lines: TextLine[], keep: boolean[], headerLine: number, header: HeaderInfo, template: ListTemplate, opt: TemplateOptions): RecordFields[] {
    const records: RecordFields[] = [];
    for (let i = 0; i < lines.length; i++) {
      if (i <= headerLine || !keep[i]) {
        continue;
      }
      if (lines[i].items.length >= 2 && ListLayoutParser.headerOfLine(lines[i], template, opt) !== null) {
        continue;
      }
      const rec = ListLayoutParser.newRecord();
      const perField: string[][] = [];
      const perFieldColor: string[][] = [];
      const perFieldConf: number[][] = [];
      for (let k = 0; k < header.anchors.length; k++) {
        perField.push([]);
        perFieldColor.push([]);
        perFieldConf.push([]);
      }
      for (const it of lines[i].items) {
        const idx = ListLayoutParser.nearestAnchor(it, header.anchors);
        if (idx < 0) {
          continue;
        }
        perField[idx].push(ListLayoutParser.cleanFieldText(it.text, template));
        perFieldColor[idx].push(it.colorRole === undefined ? '' : it.colorRole);
        perFieldConf[idx].push(it.conf);
      }
      let assigned = 0;
      for (let k = 0; k < header.anchors.length; k++) {
        if (perField[k].length === 0) {
          continue;
        }
        assigned++;
        const joined = ListLayoutParser.joinFieldTexts(perField[k]);
        ListLayoutParser.assignField(rec, header.anchors[k].field, joined, template, opt,
          ListLayoutParser.minOf(perFieldConf[k]), ListLayoutParser.firstNonEmpty(perFieldColor[k]));
      }
      if (assigned < 2 && records.length > 0) {
        // 续行（卡片第二行等）：字段并入上一条记录
        ListLayoutParser.mergeInto(records[records.length - 1], rec);
        continue;
      }
      if (ListLayoutParser.isRecordLike(rec)) {
        records.push(rec);
      }
    }
    return ListLayoutParser.finalize(records, template, opt);
  }

  /**
   * 数据条目 → 列锚点：取中心最近的锚点，但条目中心必须落在该锚点的列范围内
   * （范围边界取相邻锚点间隙的中点；首尾锚点向外延伸 0.75 个表头宽度）。
   * 未识别表头的列（如「手续费」）若没有对应锚点，其数据不会泄漏进相邻列。
   */
  static nearestAnchor(it: TextItem, anchors: Anchor[]): number {
    let best = -1;
    let bestD = Number.MAX_VALUE;
    const cx = Geom.centerX(it.box);
    for (let i = 0; i < anchors.length; i++) {
      const d = Math.abs(cx - anchors[i].cx);
      if (d < bestD) {
        bestD = d;
        best = i;
      }
    }
    if (best < 0) {
      return -1;
    }
    const a = anchors[best];
    const width = Math.max(1, a.x1 - a.x0);
    const left = best > 0 ? (anchors[best - 1].x1 + a.x0) / 2 : a.x0 - 0.75 * width;
    const right = best < anchors.length - 1 ? (a.x1 + anchors[best + 1].x0) / 2 : a.x1 + 0.75 * width;
    if (cx < left || cx > right) {
      return -1;
    }
    return best;
  }

  // ------------------------------------------------------------------
  // 无表头（卡片）模式
  // ------------------------------------------------------------------

  static parseHeaderless(lines: TextLine[], keep: boolean[], template: ListTemplate, opt: TemplateOptions): RecordFields[] {
    // 1. 记录块切分（「含日期时间的行收尾」规则）：
    //    - 只含一个日期的行作为分组日期（其后的仅时间行与之组合）
    //    - 其余行依次累积，遇到含日期时间 / 仅时间的行即收尾成块；
    //      因此卡片的上行（名称/编码/方向）与下行（时间 + 数字）落入同一块，
    //      而每行都带时间的表格型列表自然成为每行一块
    //    - 不含日期时间也不含编码的残余块并入上一块（卡片的第三行等续行）
    const blocks: Block[] = [];
    const blockDates: (DateTimeParts | null)[] = [];
    let sectionDate: DateTimeParts | null = null;
    let cur: Block | null = null;
    let curHasDate = false;
    let curHasCode = false;
    const closeBlock = (): void => {
      if (cur === null) {
        return;
      }
      if (!curHasDate && !curHasCode && blocks.length > 0) {
        // 续行：并入上一块
        for (const ln of cur.lines) {
          blocks[blocks.length - 1].lines.push(ln);
        }
      } else {
        blocks.push(cur);
        blockDates.push(sectionDate);
      }
      cur = null;
      curHasDate = false;
      curHasCode = false;
    };
    for (let i = 0; i < lines.length; i++) {
      if (!keep[i]) {
        continue;
      }
      const ln = lines[i];
      let dateItems = 0;
      let timeItems = 0;
      let codeItems = 0;
      let other = 0;
      for (const it of ln.items) {
        const s = ListLayoutParser.cleanFieldText(it.text, template);
        if (s.length === 0) {
          continue;
        }
        if (DateTimeParser.isTimeOnly(s)) {
          timeItems++;
        } else if (DateTimeParser.looksLikeDateTime(s)) {
          dateItems++;
        } else if (ListLayoutParser.isCodeText(s, template)) {
          codeItems++;
        } else {
          other++;
        }
      }
      if (dateItems === 1 && timeItems === 0 && other === 0 && codeItems === 0) {
        for (const it of ln.items) {
          const d = DateTimeParser.parse(ListLayoutParser.cleanFieldText(it.text, template), 0, 0, 0);
          if (d !== null) {
            sectionDate = d;
          }
        }
        continue;
      }
      if (cur === null) {
        cur = { lines: [] };
      }
      cur.lines.push(ln);
      if (dateItems + timeItems > 0) {
        curHasDate = true;
      }
      if (codeItems > 0) {
        curHasCode = true;
      }
      if (curHasDate) {
        closeBlock();
      }
    }
    closeBlock();
    if (blocks.length === 0) {
      return [];
    }

    // 2. 数字候选（含方向词粘连）
    const numCands: NumCand[][] = [];
    for (let b = 0; b < blocks.length; b++) {
      const cands: NumCand[] = [];
      for (let li = 0; li < blocks[b].lines.length; li++) {
        for (const it of blocks[b].lines[li].items) {
          const c = ListLayoutParser.numericCandidate(it, li, template);
          if (c !== null) {
            cands.push(c);
          }
        }
      }
      numCands.push(cands);
    }

    // 3. 槽位聚类与字段指派
    const charH = ListLayoutParser.medianHeight(lines);
    const slots = ListLayoutParser.clusterSlots(numCands, charH);
    const assign = ListLayoutParser.assignSlots(numCands, slots, template, opt);

    // 4. 组装记录
    const records: RecordFields[] = [];
    for (let b = 0; b < blocks.length; b++) {
      const rec = ListLayoutParser.newRecord();
      if (blockDates[b] !== null && blockDates[b] !== undefined) {
        rec.dateOnly = blockDates[b];
      }
      for (let li = 0; li < blocks[b].lines.length; li++) {
        for (const it of blocks[b].lines[li].items) {
          const s = ListLayoutParser.cleanFieldText(ValueParserLite.toHalfWidth(it.text).trim(), template);
          if (s.length === 0) {
            continue;
          }
          const role = it.colorRole === undefined ? '' : it.colorRole;
          if (role.length > 0 && rec.colorRole.length === 0) {
            rec.colorRole = role;
          }
          if (ListLayoutParser.isNumeric(s)) {
            continue; // 数字由槽位指派统一处理
          }
          if (DateTimeParser.isTimeOnly(s)) {
            const t = DateTimeParser.parseTimeOnly(s);
            if (t !== null) {
              rec.timeOnly = t;
            }
            continue;
          }
          if (DateTimeParser.looksLikeDateTime(s)) {
            const dt = DateTimeParser.parse(s, opt.referenceYear, opt.referenceMonth, opt.referenceDay);
            if (dt !== null) {
              if (dt.hasTime) {
                rec.dateTime = dt;
              } else if (rec.dateOnly === null) {
                rec.dateOnly = dt;
              }
            }
            continue;
          }
          const stripped = ListLayoutParser.stripDirectionWords(s, template);
          if (stripped.direction.length > 0 && rec.direction.length === 0) {
            rec.direction = stripped.direction;
          }
          if (stripped.text.length === 0 || ListLayoutParser.isNumeric(stripped.text)) {
            continue; // 纯数字（含方向词粘连的数字）由槽位指派统一处理
          }
          const nc = ListLayoutParser.splitNameCode(stripped.text, template);
          if (nc.code.length > 0 && rec.code.length === 0) {
            rec.code = nc.code;
          }
          if (nc.name.length > 0 && rec.name.length === 0) {
            rec.name = nc.name;
          }
        }
      }
      for (let s = 0; s < slots.length; s++) {
        const f = assign[s];
        if (f < 0) {
          continue;
        }
        for (const id of slots[s].members) {
          const bIdx = Math.floor(id / 10000);
          if (bIdx !== b) {
            continue;
          }
          const c = numCands[bIdx][id % 10000];
          if (c.directionHint.length > 0 && rec.direction.length === 0) {
            rec.direction = c.directionHint;
          }
          ListLayoutParser.assignField(rec, FIELDS[f], c.text, template, opt, c.conf, c.colorRole);
        }
      }
      if (ListLayoutParser.isRecordLike(rec)) {
        records.push(rec);
      }
    }
    return ListLayoutParser.finalize(records, template, opt);
  }

  /** 数字条目候选（「证券卖出163.2」剥离方向词后仍是数字） */
  static numericCandidate(it: TextItem, lineIdx: number, template: ListTemplate): NumCand | null {
    const stripped = ListLayoutParser.stripDirectionWords(ValueParserLite.toHalfWidth(it.text).trim(), template);
    const cleaned = ListLayoutParser.cleanFieldText(stripped.text, template);
    if (!ListLayoutParser.isNumeric(cleaned)) {
      return null;
    }
    const c: NumCand = {
      text: cleaned, x0: it.box.x0, x1: it.box.x1, lineIdx: lineIdx, conf: it.conf,
      colorRole: it.colorRole === undefined ? '' : it.colorRole, directionHint: stripped.direction
    };
    return c;
  }

  /** 同一子行内：按 x 排序，间隔超过阈值处切分（与 flow 模式列带阈值一致） */
  static clusterSlots(numCands: NumCand[][], charH: number): Slot[] {
    interface CandRef {
      id: number;
      c: NumCand;
    }
    const lineIdxs: number[] = [];
    for (const list of numCands) {
      for (const c of list) {
        if (lineIdxs.indexOf(c.lineIdx) < 0) {
          lineIdxs.push(c.lineIdx);
        }
      }
    }
    lineIdxs.sort((a: number, b: number): number => a - b);
    const gapTol = Math.max(0.6 * charH, 8);
    const slots: Slot[] = [];
    for (const li of lineIdxs) {
      const refs: CandRef[] = [];
      for (let b = 0; b < numCands.length; b++) {
        for (let i = 0; i < numCands[b].length; i++) {
          if (numCands[b][i].lineIdx === li) {
            const r: CandRef = { id: b * 10000 + i, c: numCands[b][i] };
            refs.push(r);
          }
        }
      }
      refs.sort((a: CandRef, b: CandRef): number => a.c.x0 - b.c.x0);
      let cur: Slot | null = null;
      for (const r of refs) {
        if (cur === null || r.c.x0 - cur.x1 > gapTol) {
          const s: Slot = { lineIdx: li, x0: r.c.x0, x1: r.c.x1, members: [] };
          slots.push(s);
          cur = s;
        }
        cur.members.push(r.id);
        cur.x0 = Math.min(cur.x0, r.c.x0);
        cur.x1 = Math.max(cur.x1, r.c.x1);
      }
    }
    slots.sort((a: Slot, b: Slot): number => (a.lineIdx - b.lineIdx) || (a.x0 - b.x0));
    return slots;
  }

  /** 为槽位指派字段（FIELDS 下标，-1 = 不用）：穷举 ≤5 字段的排列，取评分最高者 */
  static assignSlots(numCands: NumCand[][], slots: Slot[], template: ListTemplate, opt: TemplateOptions): number[] {
    const n = slots.length;
    const none: number[] = [];
    for (let i = 0; i < n; i++) {
      none.push(-1);
    }
    if (n === 0) {
      return none;
    }
    const memberTexts: string[][] = [];
    const memberBlock: number[][] = [];
    for (const s of slots) {
      const ts: string[] = [];
      const bs: number[] = [];
      for (const id of s.members) {
        const b = Math.floor(id / 10000);
        ts.push(numCands[b][id % 10000].text);
        bs.push(b);
      }
      memberTexts.push(ts);
      memberBlock.push(bs);
    }
    const fieldCount = FIELDS.length;
    const best = none.slice();
    const cur = none.slice();
    const used: boolean[] = [];
    for (let i = 0; i < fieldCount; i++) {
      used.push(false);
    }
    let bestScore = -Number.MAX_VALUE;
    // 槽位过多（噪声）时限制搜索规模：最多前 6 个槽位参与指派
    const limit = Math.min(n, 6);
    const evaluate = (): void => {
      const score = ListLayoutParser.scoreAssignment(memberTexts, memberBlock, cur, slots, template, opt);
      if (score > bestScore) {
        bestScore = score;
        for (let i = 0; i < n; i++) {
          best[i] = cur[i];
        }
      }
    };
    const recurse = (slotIdx: number): void => {
      if (slotIdx === limit) {
        evaluate();
        return;
      }
      for (let f = -1; f < fieldCount; f++) {
        if (f >= 0 && used[f]) {
          continue;
        }
        cur[slotIdx] = f;
        if (f >= 0) {
          used[f] = true;
        }
        recurse(slotIdx + 1);
        if (f >= 0) {
          used[f] = false;
        }
      }
    };
    recurse(0);
    return best;
  }

  /**
   * 指派评分：
   *  - 词法：编码 = 3~6 位纯数字；价格 = 含小数；数量 = 整数；成交额 / 发生金额 = 任意
   *  - 结构：成交额在其子行最右槽位 +1
   *  - 对账：每条同时具备价格/数量/成交额的记录，|成交额 − 价格×|数量|| 在容差内计正分，否则负分
   */
  static scoreAssignment(memberTexts: string[][], memberBlock: number[][], assign: number[], slots: Slot[], template: ListTemplate, opt: TemplateOptions): number {
    void opt;
    let score = 0;
    const values: (number | null)[][] = [];
    for (let s = 0; s < slots.length; s++) {
      const row: (number | null)[] = [];
      for (let k = 0; k < memberTexts[s].length; k++) {
        row.push(ListLayoutParser.parseNumber(memberTexts[s][k]));
      }
      values.push(row);
    }
    for (let s = 0; s < slots.length; s++) {
      const f = assign[s];
      const n = memberTexts[s].length;
      if (f < 0 || n === 0) {
        continue;
      }
      let ints = 0;
      let decs = 0;
      let codeLike = 0;
      for (let k = 0; k < n; k++) {
        const t = memberTexts[s][k].replace(/,/g, '').replace(/[-+]/g, '');
        if (t.indexOf('.') >= 0) {
          decs++;
        } else {
          ints++;
        }
        if (ListLayoutParser.isCodeText(t, template)) {
          codeLike++;
        }
      }
      if (f === CODE_INDEX) {
        score += (codeLike / n) * 4 - (decs / n) * 4;
      } else if (f === PRICE_INDEX) {
        score += (decs / n) * 1.5 - (ints / n) * 0.5;
      } else if (f === QTY_INDEX) {
        score += (ints / n) * 1.5 - (decs / n) * 4;
      } else if (f === AMOUNT_INDEX) {
        let rightmost = true;
        for (let s2 = 0; s2 < slots.length; s2++) {
          if (s2 !== s && assign[s2] >= 0 && slots[s2].lineIdx === slots[s].lineIdx && slots[s2].x0 > slots[s].x1) {
            rightmost = false;
          }
        }
        if (rightmost) {
          score += 1;
        }
      }
    }
    // 对账一致率（跨全部记录块）
    let maxBlock = 0;
    for (let s = 0; s < slots.length; s++) {
      for (let k = 0; k < memberBlock[s].length; k++) {
        maxBlock = Math.max(maxBlock, memberBlock[s][k] + 1);
      }
    }
    let reconciled = 0;
    let total = 0;
    for (let b = 0; b < maxBlock; b++) {
      const byField: (number | null)[] = [null, null, null, null, null];
      for (let s = 0; s < slots.length; s++) {
        const f = assign[s];
        if (f < 0) {
          continue;
        }
        const pos = memberBlock[s].indexOf(b);
        if (pos >= 0 && values[s][pos] !== null && byField[f] === null) {
          byField[f] = values[s][pos];
        }
      }
      const price = byField[PRICE_INDEX];
      const qty = byField[QTY_INDEX];
      const amount = byField[AMOUNT_INDEX];
      if (price !== null && qty !== null && amount !== null) {
        total++;
        const diff = Math.abs(amount - price * Math.abs(qty));
        const tol = Math.max(template.reconcile.absTolerance, template.reconcile.relTolerance * Math.abs(amount));
        if (diff <= tol) {
          reconciled++;
        }
      }
    }
    if (total > 0) {
      score += ((reconciled - (total - reconciled)) / total) * 6;
    }
    return score;
  }

  // ------------------------------------------------------------------
  // 字段级清洗与赋值
  // ------------------------------------------------------------------

  static newRecord(): RecordFields {
    const r: RecordFields = {
      dateTime: null, timeOnly: null, dateOnly: null, name: '', code: '', price: '', qty: '', amount: '',
      amountFromNet: false, direction: '', colorRole: '', conf: 1, blocking: false, mismatch: false, duplicate: false, notes: []
    };
    return r;
  }

  /** 去状态标签 / 前导字段标签 / 零宽字符；保留其余原文 */
  static cleanFieldText(raw: string, template: ListTemplate): string {
    let s = ValueParserLite.toHalfWidth(raw).replace(/\s+/g, ' ').trim();
    if (s.length === 0) {
      return '';
    }
    // 整段就是状态词（已成 / 部成 …）或字段标签本身 → 清空
    for (const w of template.statusWords) {
      if (s === w) {
        return '';
      }
    }
    for (const col of template.columns) {
      for (const alias of col.aliases) {
        if (s === alias) {
          return '';
        }
        if (s.startsWith(alias + ':')) {
          s = s.substring(alias.length + 1).trim();
        }
      }
    }
    return s;
  }

  /** 剥离买卖方向词（买词优先于卖词，长词优先于短词），返回剩余文本与首个方向 */
  static stripDirectionWords(raw: string, template: ListTemplate): Stripped {
    const buys = template.direction.buy.slice().sort((a: string, b: string): number => b.length - a.length);
    const sells = template.direction.sell.slice().sort((a: string, b: string): number => b.length - a.length);
    let text = raw;
    let direction = '';
    for (const w of buys) {
      if (text.indexOf(w) >= 0) {
        if (direction.length === 0) {
          direction = 'BUY';
        }
        text = ListLayoutParser.replaceAll(text, w, ' ');
      }
    }
    for (const w of sells) {
      if (text.indexOf(w) >= 0) {
        if (direction.length === 0) {
          direction = 'SELL';
        }
        text = ListLayoutParser.replaceAll(text, w, ' ');
      }
    }
    if (direction.length === 0) {
      const r0: Stripped = { text: raw, direction: '' };
      return r0;
    }
    const r: Stripped = { text: text.replace(/\s+/g, ' ').trim(), direction: direction };
    return r;
  }

  /** 名称与编码粘连（「中国平安601318」/「601318中国平安」）拆分 */
  static splitNameCode(text: string, template: ListTemplate): NameCode {
    const none: NameCode = { name: text, code: '' };
    // 交易所前缀形式：SH600519 贵州茅台 / SZ.000001平安银行
    const pref = text.match(/^(?:SH|SZ|BJ)\.?(\d{3,6})(?![\d.])\s*(.*)$/i);
    if (pref) {
      const r0: NameCode = { name: pref[2].trim(), code: pref[1] };
      return r0;
    }
    const m = text.match(/^(.*?)(\d{3,6})(?:\.(?:SH|SZ|BJ|HK))?(?![\d.])(.*)$/i);
    if (!m) {
      return none;
    }
    const digits = m[2];
    if (!ListLayoutParser.isCodeText(digits, template)) {
      return none;
    }
    const head = m[1].trim();
    const tail = m[3].trim();
    if (head.length > 0 && tail.length === 0) {
      const r: NameCode = { name: head, code: digits };
      return r;
    }
    if (head.length === 0 && tail.length > 0) {
      const r: NameCode = { name: tail, code: digits };
      return r;
    }
    return none;
  }

  /** 编码形态：3~6 位纯数字（允许范围内的短码，口径问题在复核说明中提示） */
  static isCodeText(s: string, template: ListTemplate): boolean {
    const t = s.replace(/\s+/g, '').replace(/,(?=\d{3})/g, '');
    if (!/^\d+$/.test(t)) {
      return false;
    }
    return t.length >= template.code.minLength && t.length <= template.code.maxLength;
  }

  static isNumeric(s: string): boolean {
    return ListLayoutParser.parseNumber(s) !== null;
  }

  /** 数字内空格归一（「30 4」→「304」，先于校验） */
  static collapseDigitSpaces(s: string): string {
    let t = s;
    for (let i = 0; i < 8; i++) {
      const next = t.replace(/(\d)[ ]+(\d)/g, '$1$2');
      if (next === t) {
        break;
      }
      t = next;
    }
    return t;
  }

  /** 金额 / 价格 / 数量解析：货币符号、「元」「股」、千分位、数字内空格、括号负数 */
  static parseNumber(s: string): number | null {
    const t = ListLayoutParser.normalizeNumericText(s);
    if (t.length === 0) {
      return null;
    }
    let body = t;
    let negative = false;
    if (body.length > 2 && body.charAt(0) === '(' && body.charAt(body.length - 1) === ')') {
      negative = true;
      body = body.substring(1, body.length - 1);
    }
    if (body.length > 1 && (body.charAt(0) === '-' || body.charAt(0) === '−' || body.charAt(0) === '－')) {
      negative = true;
      body = body.substring(1);
    } else if (body.length > 1 && body.charAt(0) === '+') {
      body = body.substring(1);
    }
    if (!/^\d+(\.\d+)?$/.test(body)) {
      return null;
    }
    const n = Number(body);
    if (!Number.isFinite(n)) {
      return null;
    }
    return negative ? -n : n;
  }

  /** 数值文本规范化（去货币/单位/千分位/数字内空格），保留原文精度 */
  static normalizeNumericText(s: string): string {
    let t = ValueParserLite.toHalfWidth(s);
    t = t.replace(/[¥￥$€£元股]/g, '').replace(/,/g, '');
    t = ListLayoutParser.collapseDigitSpaces(t).trim();
    return t;
  }

  static assignField(rec: RecordFields, field: string, text: string, template: ListTemplate, opt: TemplateOptions, conf: number, colorRole: string): void {
    const stripped = ListLayoutParser.stripDirectionWords(text, template);
    const s = stripped.text;
    if (stripped.direction.length > 0 && rec.direction.length === 0) {
      rec.direction = stripped.direction;
    }
    if (colorRole.length > 0 && rec.colorRole.length === 0) {
      rec.colorRole = colorRole;
    }
    rec.conf = Math.min(rec.conf, conf);
    if (field === 'datetime') {
      if (DateTimeParser.isTimeOnly(s)) {
        const t = DateTimeParser.parseTimeOnly(s);
        if (t !== null) {
          rec.timeOnly = t;
        }
        return;
      }
      const dt = DateTimeParser.parse(s, opt.referenceYear, opt.referenceMonth, opt.referenceDay);
      if (dt !== null) {
        if (dt.hasTime) {
          rec.dateTime = dt;
        } else if (rec.dateOnly === null) {
          rec.dateOnly = dt;
        }
      }
      return;
    }
    if (s.length === 0 || field === 'ignore' || field === 'status' || field === 'direction') {
      return;
    }
    if (field === 'name') {
      if (rec.name.length === 0) {
        rec.name = s;
      }
      return;
    }
    if (field === 'code') {
      if (rec.code.length > 0) {
        return;
      }
      const compact = ListLayoutParser.collapseDigitSpaces(s).toUpperCase();
      const digits = compact.replace(/^(?:SH|SZ|BJ)\.?/, '').replace(/\.(?:SH|SZ|BJ|HK)$/, '');
      rec.code = /^\d+$/.test(digits) ? digits : s;
      return;
    }
    if (field === 'price' || field === 'qty' || field === 'amount' || field === 'netAmount') {
      // 规范化后必须是合法数值，否则保留清洗后的原文（规则 3：不静默改数）
      const norm = ListLayoutParser.normalizeNumericText(s);
      const value = ListLayoutParser.parseNumber(norm) !== null ? norm : s;
      if (field === 'price' && rec.price.length === 0) {
        rec.price = value;
      } else if (field === 'qty' && rec.qty.length === 0) {
        rec.qty = value;
      } else if (field === 'amount' && rec.amount.length === 0) {
        rec.amount = value;
        rec.amountFromNet = false;
      } else if (field === 'netAmount' && rec.amount.length === 0) {
        rec.amount = value;
        rec.amountFromNet = true;
      }
    }
  }

  static mergeInto(prev: RecordFields, rec: RecordFields): void {
    if (prev.name.length === 0) {
      prev.name = rec.name;
    }
    if (prev.code.length === 0) {
      prev.code = rec.code;
    }
    if (prev.price.length === 0) {
      prev.price = rec.price;
    }
    if (prev.qty.length === 0) {
      prev.qty = rec.qty;
    }
    if (prev.amount.length === 0) {
      prev.amount = rec.amount;
      prev.amountFromNet = rec.amountFromNet;
    }
    if (prev.direction.length === 0) {
      prev.direction = rec.direction;
    }
    if (prev.colorRole.length === 0) {
      prev.colorRole = rec.colorRole;
    }
    if (rec.dateTime !== null && (prev.dateTime === null || rec.dateTime.hasTime)) {
      prev.dateTime = rec.dateTime;
    }
    if (rec.timeOnly !== null && prev.timeOnly === null) {
      prev.timeOnly = rec.timeOnly;
    }
    if (rec.dateOnly !== null && prev.dateOnly === null) {
      prev.dateOnly = rec.dateOnly;
    }
    prev.conf = Math.min(prev.conf, rec.conf);
  }

  /** 是否构成一条成交记录：有名称或编码，且有成交额或（价格与数量） */
  static isRecordLike(rec: RecordFields): boolean {
    const hasIdentity = rec.name.length > 0 || rec.code.length > 0;
    const hasNumbers = rec.amount.length > 0 || (rec.price.length > 0 && rec.qty.length > 0);
    return hasIdentity && hasNumbers;
  }

  /**
   * 结构特征明显的记录：有证券编码、或带方向词、或价格/数量/成交额三项齐全。
   * 无表头版式还要求至少一半的记录带成交时间（或出现方向词），
   * 否则「产品 | 单价 | 折扣 | 销售额」这类普通数字表会被误判。
   */
  static isStrongRecord(rec: RecordFields): boolean {
    if (rec.code.length > 0 || rec.direction.length > 0) {
      return true;
    }
    return rec.price.length > 0 && rec.qty.length > 0 && rec.amount.length > 0;
  }

  static hasTradeTimeEvidence(records: RecordFields[]): boolean {
    let withTime = 0;
    let withDirection = 0;
    for (const rec of records) {
      if (rec.dateTime !== null) {
        withTime++;
      }
      if (rec.direction.length > 0) {
        withDirection++;
      }
    }
    return withDirection > 0 || withTime * 2 >= records.length;
  }

  /** 组装最终日期时间、方向与复核说明 */
  static finalize(records: RecordFields[], template: ListTemplate, opt: TemplateOptions): RecordFields[] {
    for (const rec of records) {
      // 日期时间组合：仅时间 + 分组日期；仅日期 + 仅时间
      if (rec.dateTime === null && rec.timeOnly !== null && rec.dateOnly !== null) {
        rec.dateTime = DateTimeParser.combine(rec.dateOnly, rec.timeOnly);
      } else if (rec.dateTime !== null && !rec.dateTime.hasTime && rec.timeOnly !== null) {
        rec.dateTime = DateTimeParser.combine(rec.dateTime, rec.timeOnly);
      } else if (rec.dateTime === null && rec.timeOnly === null && rec.dateOnly !== null) {
        rec.dateTime = rec.dateOnly;
      }
      // 方向：颜色回退（文字优先级更高，已在剥离时确定）
      if (rec.direction.length === 0 && rec.colorRole.length > 0) {
        rec.direction = ListLayoutParser.directionForColor(rec.colorRole, template);
      }
      if (rec.direction.length === 0) {
        // 数量符号：负数视为卖出
        const q = ListLayoutParser.parseNumber(rec.qty);
        if (q !== null && q < 0) {
          rec.direction = 'SELL';
          rec.qty = ListLayoutParser.normalizeNumericText(rec.qty).replace(/^[-−－]/, '');
        }
      }
      const price = ListLayoutParser.parseNumber(rec.price);
      const qty = ListLayoutParser.parseNumber(rec.qty);
      const amount = ListLayoutParser.parseNumber(rec.amount);
      if (rec.price.length > 0 && price === null) {
        rec.notes.push('价格「' + rec.price + '」不是合法数值');
        rec.blocking = true;
      }
      if (rec.qty.length > 0 && qty === null) {
        rec.notes.push('数量「' + rec.qty + '」不是合法数值');
        rec.blocking = true;
      }
      if (rec.amount.length > 0 && amount === null) {
        rec.notes.push('成交额「' + rec.amount + '」不是合法数值');
        rec.blocking = true;
      }
      if ((rec.price.length > 0 && rec.qty.length === 0) || (rec.qty.length > 0 && rec.price.length === 0)) {
        rec.notes.push('价格/数量配对失败');
        rec.blocking = true;
      }
      if (price !== null && qty !== null && amount !== null) {
        const expected = price * Math.abs(qty);
        const diff = Math.abs(amount - expected);
        const rel = rec.amountFromNet ? template.reconcile.netRelTolerance : template.reconcile.relTolerance;
        const tol = Math.max(template.reconcile.absTolerance, rel * Math.abs(amount));
        if (diff > tol) {
          rec.mismatch = true;
          rec.notes.push('成交额对账不符：' + rec.amount + ' ≠ ' + rec.price + '×' + ListLayoutParser.absText(rec.qty) + '（差 ' + ListLayoutParser.roundText(diff) + '）');
        }
      }
      if (rec.direction.length === 0) {
        rec.notes.push('无法判定买卖方向，数量未带符号');
        rec.blocking = true;
      }
      if (rec.code.length > 0) {
        const digits = rec.code.replace(/\D/g, '');
        if (digits.length < opt.codeLength) {
          rec.notes.push('证券编码仅 ' + digits.length + ' 位（当前口径 ' + opt.codeLength + ' 位），请确认 A 股/港股口径');
          rec.blocking = true;
        }
      }
      if (rec.dateTime !== null && rec.dateTime.yearInferred) {
        rec.notes.push('成交日期缺年份，已按参考时间推断为 ' + rec.dateTime.year + ' 年');
      }
      if (rec.dateTime === null) {
        rec.notes.push('缺少成交日期');
        rec.blocking = true;
      }
      if (rec.conf < 0.75) {
        rec.notes.push('OCR 置信度较低');
        rec.blocking = true;
      }
    }
    return records;
  }

  static absText(qty: string): string {
    return ListLayoutParser.normalizeNumericText(qty).replace(/^[-−－+]/, '').replace(/^\((.*)\)$/, '$1');
  }

  static directionForColor(role: string, template: ListTemplate): string {
    for (const cr of template.colorRoles) {
      if (cr.role === role) {
        return cr.direction;
      }
    }
    return '';
  }

  static reviewState(rec: RecordFields): string {
    if (rec.duplicate) {
      return 'duplicate';
    }
    if (rec.mismatch) {
      return 'mismatch';
    }
    if (rec.blocking) {
      return 'pending';
    }
    if (rec.dateTime !== null && rec.dateTime.yearInferred) {
      return 'inferred';
    }
    return 'ok';
  }

  /** 同一截图内重复记录（去重键：日期时间 / 编码 / 价格 / 数量 / 成交额）→ 标记 duplicate */
  static markDuplicates(records: RecordFields[], template: ListTemplate): number {
    const seen: string[] = [];
    let dup = 0;
    for (const rec of records) {
      const parts: string[] = [];
      for (const f of template.dedup.fields) {
        parts.push(ListLayoutParser.fieldKey(rec, f));
      }
      const key = parts.join('|');
      const idx = seen.indexOf(key);
      if (idx >= 0) {
        dup++;
        rec.duplicate = true;
        rec.notes.push('与第 ' + (idx + 1) + ' 条记录重复，去重跳过');
      } else {
        seen.push(key);
      }
    }
    return dup;
  }

  static fieldKey(rec: RecordFields, field: string): string {
    if (field === 'datetime') {
      return rec.dateTime === null ? '' : rec.dateTime.text;
    }
    if (field === 'code') {
      return rec.code;
    }
    if (field === 'price') {
      return rec.price;
    }
    if (field === 'qty') {
      return rec.qty;
    }
    if (field === 'amount') {
      return rec.amount;
    }
    if (field === 'name') {
      return rec.name;
    }
    return '';
  }

  // ------------------------------------------------------------------
  // 网格组装
  // ------------------------------------------------------------------

  static buildGrid(records: RecordFields[], template: ListTemplate, opt: TemplateOptions, conflicts: FieldConflict[], warnings: string[]): TableGrid {
    const fields = template.output.fields.slice();
    if (opt.directionColumn) {
      fields.push('direction');
    }
    const colCount = fields.length;
    const cells: TableCell[] = [];
    for (let c = 0; c < colCount; c++) {
      const label = fields[c] === 'direction' ? '方向' : template.output.header[c];
      const hc: TableCell = { row: 0, col: c, rowSpan: 1, colSpan: 1, text: label, conf: 1, lowConfidence: false };
      cells.push(hc);
    }
    const columnKinds: string[] = [];
    for (const f of fields) {
      columnKinds.push(ListLayoutParser.kindOf(f));
    }
    for (let r = 0; r < records.length; r++) {
      const rec = records[r];
      const st = ListLayoutParser.reviewState(rec);
      const low = st === 'pending' || st === 'mismatch';
      for (let c = 0; c < colCount; c++) {
        const cell: TableCell = {
          row: r + 1, col: c, rowSpan: 1, colSpan: 1, text: ListLayoutParser.outputText(rec, fields[c]),
          conf: rec.conf, lowConfidence: low, review: st, reviewNote: c === 0 ? rec.notes.join('；') : '', direction: rec.direction
        };
        cells.push(cell);
      }
    }
    const grid: TableGrid = {
      rowCount: records.length + 1, colCount: colCount, cells: cells, hasHeader: true, title: '', mode: 'template',
      warnings: warnings, templateId: template.id, columnKinds: columnKinds, conflicts: conflicts
    };
    return grid;
  }

  static kindOf(field: string): string {
    if (field === 'datetime') {
      return 'datetime';
    }
    if (field === 'code') {
      return 'code';
    }
    if (field === 'price' || field === 'qty' || field === 'amount') {
      return 'number';
    }
    return 'text';
  }

  static outputText(rec: RecordFields, field: string): string {
    if (field === 'datetime') {
      return rec.dateTime === null ? '' : rec.dateTime.text;
    }
    if (field === 'name') {
      return rec.name;
    }
    if (field === 'code') {
      return rec.code;
    }
    if (field === 'price') {
      return rec.price;
    }
    if (field === 'qty') {
      return ListLayoutParser.signedQty(rec);
    }
    if (field === 'amount') {
      return rec.amount;
    }
    if (field === 'direction') {
      return rec.direction === 'BUY' ? '买入' : rec.direction === 'SELL' ? '卖出' : '';
    }
    return '';
  }

  /** 数量带符号：卖出为负 */
  static signedQty(rec: RecordFields): string {
    if (rec.qty.length === 0) {
      return '';
    }
    return rec.direction === 'SELL' ? '-' + ListLayoutParser.absText(rec.qty) : ListLayoutParser.absText(rec.qty);
  }

  static fieldLabel(field: string): string {
    if (field === 'datetime') {
      return '成交日期';
    }
    if (field === 'code') {
      return '证券编码';
    }
    if (field === 'name') {
      return '证券名称';
    }
    if (field === 'price') {
      return '价格';
    }
    if (field === 'qty') {
      return '数量';
    }
    if (field === 'amount') {
      return '成交额';
    }
    if (field === 'netAmount') {
      return '发生金额';
    }
    if (field === 'direction') {
      return '方向';
    }
    return field;
  }

  // ------------------------------------------------------------------
  // 小工具
  // ------------------------------------------------------------------

  static joinFieldTexts(texts: string[]): string {
    let out = '';
    for (const t of texts) {
      if (t.length === 0) {
        continue;
      }
      if (out.length === 0) {
        out = t;
        continue;
      }
      const numericJoin = /^[\d,.]+$/.test(out) && /^[\d,.]+$/.test(t);
      out += (numericJoin ? '' : ' ') + t;
    }
    return out.trim();
  }

  static replaceAll(text: string, needle: string, replacement: string): string {
    return text.split(needle).join(replacement);
  }

  static roundText(n: number): string {
    return String(Math.round(n * 100) / 100);
  }

  static minOf(values: number[]): number {
    let m = 1;
    for (const v of values) {
      m = Math.min(m, v);
    }
    return m;
  }

  static firstNonEmpty(values: string[]): string {
    for (const v of values) {
      if (v.length > 0) {
        return v;
      }
    }
    return '';
  }

  static medianHeight(lines: TextLine[]): number {
    const hs: number[] = [];
    for (const ln of lines) {
      for (const it of ln.items) {
        hs.push(Math.max(1, it.box.y1 - it.box.y0));
      }
    }
    return Geom.median(hs);
  }
}

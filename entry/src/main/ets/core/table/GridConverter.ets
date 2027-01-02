/**
 * TableGrid → WorksheetSpec 转换器（纯 TypeScript）。
 * 负责把还原出的网格转换为 XLSX 生成所需的规格：
 * 数值/日期/百分比在此分类，空白单元格保持真实空白。
 *
 * v2.0：按列语义类型强制单元格类型（规格 §3.3 / §4.2）：
 *   code / text → 强制 inlineStr 文本（证券编码保留前导 0，不会被 Excel 当成数值）
 *   number     → 强制数值（去货币符号/千分位/数字内空格），解析失败则保留原文并标低置信
 *   datetime   → 真 Excel 日期序列 + 时间小数（缺年份按参考时间推断并标注）
 *   date       → 真 Excel 日期序列
 * 模板网格中复核状态为 duplicate 的行默认不导出（去重跳过）。
 */
import type { MergeRange, SheetCell, TableCell, TableGrid, WorksheetSpec } from '../model/Types';
import { ValueParser } from '../text/ValueParser';
import { DateTimeParser } from '../text/DateTimeParser';

/** 列类型强制后的单元格分类结果 */
export interface CellKindResult {
  text: string;
  kind: 'text' | 'number' | 'date';
  num: number;
  percent: boolean;
  hasTime: boolean;
  /** 解析失败（保留原文并标低置信） */
  invalid: boolean;
}

export interface ConvertOptions {
  /** 是否导出复核状态为 duplicate 的行（默认 false） */
  includeDuplicateRows?: boolean;
  /** 日期时间缺年份时的参考日期 */
  referenceYear?: number;
  referenceMonth?: number;
  referenceDay?: number;
}

export class GridConverter {
  static toWorksheet(grid: TableGrid, name: string, options?: ConvertOptions): WorksheetSpec {
    const opt: ConvertOptions = options === undefined ? {} : options;
    const colCount = Math.max(grid.colCount, 1);
    const rowCount = Math.max(grid.rowCount, 0);
    const rows: (SheetCell | null)[][] = [];
    const rowDup: boolean[] = [];
    for (let r = 0; r < rowCount; r++) {
      const rowArr: (SheetCell | null)[] = [];
      for (let c = 0; c < colCount; c++) {
        rowArr.push(null);
      }
      rows.push(rowArr);
      rowDup.push(false);
    }
    const kinds = GridConverter.columnKinds(grid, colCount);
    const merges: MergeRange[] = [];
    const refYear = opt.referenceYear === undefined ? new Date().getFullYear() : opt.referenceYear;
    const refMonth = opt.referenceMonth === undefined ? new Date().getMonth() + 1 : opt.referenceMonth;
    const refDay = opt.referenceDay === undefined ? new Date().getDate() : opt.referenceDay;
    let skipDup = opt.includeDuplicateRows !== true;
    if (grid.mode !== 'template') {
      skipDup = false; // 普通表格没有复核状态
    }
    for (const cell of grid.cells) {
      const r = cell.row;
      const c = cell.col;
      if (r >= rowCount || c >= colCount) {
        continue;
      }
      const parsed = GridConverter.classify(cell, kinds[c], refYear, refMonth, refDay);
      const sc: SheetCell = {
        text: parsed.text,
        kind: parsed.kind,
        num: parsed.num,
        percent: parsed.percent,
        conf: cell.conf,
        lowConfidence: cell.lowConfidence || parsed.invalid,
        hasTime: parsed.hasTime
      };
      if (rows[r][c] === null || (rows[r][c] as SheetCell).text.length === 0) {
        rows[r][c] = sc;
      } else {
        // 冲突时保留已有内容（placeCell 阶段已尽量避免）
        const existing = rows[r][c] as SheetCell;
        if (sc.text.length > existing.text.length) {
          rows[r][c] = sc;
        }
      }
      if (skipDup && cell.review === 'duplicate') {
        rowDup[r] = true;
      }
      if (cell.rowSpan > 1 || cell.colSpan > 1) {
        const mg: MergeRange = {
          r1: r,
          c1: c,
          r2: Math.min(r + cell.rowSpan - 1, rowCount - 1),
          c2: Math.min(c + cell.colSpan - 1, colCount - 1)
        };
        merges.push(mg);
      }
    }

    // 残余空白 + 去重行剔除（行号重映射，合并区域同步平移）
    const remap: number[] = [];
    const finalRows: SheetCell[][] = [];
    for (let r = 0; r < rowCount; r++) {
      if (rowDup[r]) {
        remap.push(-1);
        continue;
      }
      remap.push(finalRows.length);
      const rowArr: SheetCell[] = [];
      for (let c = 0; c < colCount; c++) {
        const v = rows[r][c];
        if (v === null) {
          const empty: SheetCell = {
            text: '',
            kind: 'text',
            num: 0,
            percent: false,
            conf: 1,
            lowConfidence: false
          };
          rowArr.push(empty);
        } else {
          rowArr.push(v);
        }
      }
      finalRows.push(rowArr);
    }
    const finalMerges: MergeRange[] = [];
    for (const mg of merges) {
      const r1 = remap[mg.r1];
      const r2 = remap[mg.r2];
      if (r1 < 0 || r2 < 0) {
        continue;
      }
      const nm: MergeRange = { r1: r1, c1: mg.c1, r2: r2, c2: mg.c2 };
      finalMerges.push(nm);
    }

    const ws: WorksheetSpec = {
      name: name,
      title: grid.title,
      hasHeader: grid.hasHeader,
      rows: finalRows,
      merges: finalMerges,
      colCount: colCount,
      columnKinds: kinds
    };
    return ws;
  }

  /** 各列语义类型：模板网格自带，普通表格为 ''（按通用规则解析） */
  static columnKinds(grid: TableGrid, colCount: number): string[] {
    const kinds: string[] = [];
    for (let c = 0; c < colCount; c++) {
      const k = grid.columnKinds !== undefined && c < grid.columnKinds.length ? grid.columnKinds[c] : '';
      kinds.push(k === undefined ? '' : k);
    }
    return kinds;
  }

  private static classify(cell: TableCell, kind: string, refYear: number, refMonth: number, refDay: number): CellKindResult {
    const raw = cell.text;
    const fallback = (): CellKindResult => {
      const p = ValueParser.parseWithTime(raw);
      const res: CellKindResult = { text: raw, kind: p.kind, num: p.num, percent: p.percent, hasTime: p.hasTime === true, invalid: false };
      return res;
    };
    if (raw.trim().length === 0 || kind === '') {
      return fallback();
    }
    if (kind === 'code' || kind === 'text') {
      const res: CellKindResult = { text: raw, kind: 'text', num: 0, percent: false, hasTime: false, invalid: false };
      return res;
    }
    if (kind === 'number') {
      const n = GridConverter.strictNumber(raw);
      if (n === null) {
        // 解析失败：保留原文并标低置信（不静默改数）
        const res: CellKindResult = { text: raw, kind: 'text', num: 0, percent: false, hasTime: false, invalid: true };
        return res;
      }
      const res: CellKindResult = { text: raw, kind: 'number', num: n, percent: false, hasTime: false, invalid: false };
      return res;
    }
    if (kind === 'datetime' || kind === 'date') {
      const dt = DateTimeParser.parse(raw, refYear, refMonth, refDay);
      if (dt === null) {
        const p = ValueParser.parseWithTime(raw);
        if (p.kind === 'date') {
          const res: CellKindResult = { text: raw, kind: 'date', num: p.num, percent: false, hasTime: kind === 'datetime', invalid: false };
          return res;
        }
        const res: CellKindResult = { text: raw, kind: 'text', num: 0, percent: false, hasTime: false, invalid: raw.trim().length > 0 };
        return res;
      }
      const res: CellKindResult = { text: dt.text, kind: 'date', num: dt.serial, percent: false, hasTime: kind === 'datetime' && dt.hasTime, invalid: false };
      return res;
    }
    return fallback();
  }

  /** 严格数值：货币符号 / 千分位 / 数字内空格 / 括号负数 → number；否则 null */
  static strictNumber(raw: string): number | null {
    let t = ValueParser.normalize(raw);
    t = t.replace(/[¥￥$€£元股]/g, '').replace(/,/g, '');
    for (let i = 0; i < 8; i++) {
      const next = t.replace(/(\d) (\d)/g, '$1$2');
      if (next === t) {
        break;
      }
      t = next;
    }
    t = t.trim();
    let negative = false;
    if (t.length > 2 && t.charAt(0) === '(' && t.charAt(t.length - 1) === ')') {
      negative = true;
      t = t.substring(1, t.length - 1);
    }
    if (t.length > 1 && (t.charAt(0) === '-' || t.charAt(0) === '−' || t.charAt(0) === '－')) {
      negative = true;
      t = t.substring(1);
    } else if (t.length > 1 && t.charAt(0) === '+') {
      t = t.substring(1);
    }
    if (!/^\d+(\.\d+)?$/.test(t)) {
      return null;
    }
    const n = Number(t);
    if (!Number.isFinite(n)) {
      return null;
    }
    return negative ? -n : n;
  }

  /** 网格中低置信度单元格数量 */
  static lowConfCount(grid: TableGrid): number {
    let n = 0;
    for (const cell of grid.cells) {
      if (cell.lowConfidence) {
        n++;
      }
    }
    return n;
  }
}

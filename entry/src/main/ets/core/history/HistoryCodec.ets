/**
 * 历史任务编解码（纯 TypeScript）：
 *   - serialize：HistoryPayload → JSON 字符串
 *   - deserialize：JSON → 校验并修复后的 HistoryPayload（损坏返回 null）
 *   - isValidTaskId：任务 ID 必须是 UUID（防止路径穿越）
 * 旧版本（v1.0.0）写入的数据缺少 thumbPaths / warnings 字段，读取时自动补齐。
 */
import type { FieldConflict, HistoryPayload, HistoryTaskMeta, TableCell, TableGrid } from '../model/Types';

export class HistoryCodec {
  static isValidTaskId(id: string): boolean {
    return /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(id);
  }

  static serialize(payload: HistoryPayload): string {
    return JSON.stringify(payload);
  }

  /** 解析并修复；任何无法修复的损坏都返回 null */
  static deserialize(text: string): HistoryPayload | null {
    let root: Object | null = null;
    try {
      root = JSON.parse(text) as Object;
    } catch (e) {
      return null;
    }
    if (root === null || typeof root !== 'object') {
      return null;
    }
    const rec = root as Record<string, Object>;
    const meta = HistoryCodec.repairMeta(rec['meta']);
    if (meta === null) {
      return null;
    }
    const gridsRaw = rec['grids'];
    const grids: TableGrid[] = [];
    if (gridsRaw instanceof Array) {
      for (const g of gridsRaw as Object[]) {
        grids.push(HistoryCodec.repairGrid(g));
      }
    }
    const names = HistoryCodec.stringArray(rec['names'], grids.length, meta.name);
    const degraded = HistoryCodec.booleanArray(rec['degraded'], grids.length);
    const sourcePaths = HistoryCodec.stringArray(rec['sourcePaths'], grids.length, '');
    const thumbPaths = HistoryCodec.stringArray(rec['thumbPaths'], grids.length, '');
    const warnings = HistoryCodec.stringList(rec['warnings']);
    const payload: HistoryPayload = {
      meta: meta,
      grids: grids,
      names: names,
      degraded: degraded,
      sourcePaths: sourcePaths,
      thumbPaths: thumbPaths,
      warnings: warnings,
      colWidths: []
    };
    return payload;
  }

  /** 索引文件（HistoryTaskMeta 列表）解析：丢弃非法条目，ID 非法一律剔除 */
  static parseIndex(text: string): HistoryTaskMeta[] {
    let root: Object | null = null;
    try {
      root = JSON.parse(text) as Object;
    } catch (e) {
      return [];
    }
    const out: HistoryTaskMeta[] = [];
    if (root instanceof Array) {
      const seen: string[] = [];
      for (const raw of root as Object[]) {
        const meta = HistoryCodec.repairMeta(raw);
        if (meta !== null && seen.indexOf(meta.id) < 0) {
          seen.push(meta.id);
          out.push(meta);
        }
      }
    }
    return out;
  }

  static serializeIndex(list: HistoryTaskMeta[]): string {
    return JSON.stringify(list);
  }

  private static repairMeta(raw: Object | undefined): HistoryTaskMeta | null {
    if (raw === null || raw === undefined || typeof raw !== 'object') {
      return null;
    }
    const rec = raw as Record<string, Object>;
    const id = rec['id'];
    if (typeof id !== 'string' || !HistoryCodec.isValidTaskId(id as string)) {
      return null;
    }
    const meta: HistoryTaskMeta = {
      id: id as string,
      name: typeof rec['name'] === 'string' ? (rec['name'] as string) : '未命名任务',
      createdAt: typeof rec['createdAt'] === 'number' ? (rec['createdAt'] as number) : 0,
      imageCount: typeof rec['imageCount'] === 'number' ? (rec['imageCount'] as number) : 0,
      sheetCount: typeof rec['sheetCount'] === 'number' ? (rec['sheetCount'] as number) : 0,
      hasXlsx: rec['hasXlsx'] === true
    };
    return meta;
  }

  private static repairGrid(raw: Object): TableGrid {
    if (raw === null || typeof raw !== 'object') {
      const blank: TableGrid = { rowCount: 0, colCount: 0, cells: [], hasHeader: false, title: '', mode: 'flow', warnings: [] };
      return blank;
    }
    const rec = raw as Record<string, Object>;
    const cellsRaw = rec['cells'];
    const cells: TableCell[] = [];
    let maxRow = -1;
    let maxCol = -1;
    if (cellsRaw instanceof Array) {
      for (const c of cellsRaw as Object[]) {
        const cell = HistoryCodec.repairCell(c);
        if (cell !== null) {
          cells.push(cell);
          maxRow = Math.max(maxRow, cell.row + cell.rowSpan - 1);
          maxCol = Math.max(maxCol, cell.col + cell.colSpan - 1);
        }
      }
    }
    let rowCount = typeof rec['rowCount'] === 'number' ? (rec['rowCount'] as number) : 0;
    let colCount = typeof rec['colCount'] === 'number' ? (rec['colCount'] as number) : 0;
    rowCount = Math.max(rowCount, maxRow + 1);
    colCount = Math.max(colCount, maxCol + 1);
    const grid: TableGrid = {
      rowCount: rowCount,
      colCount: colCount,
      cells: cells,
      hasHeader: rec['hasHeader'] === true,
      title: typeof rec['title'] === 'string' ? (rec['title'] as string) : '',
      mode: rec['mode'] === 'lines' ? 'lines' : rec['mode'] === 'template' ? 'template' : 'flow',
      warnings: HistoryCodec.stringList(rec['warnings'])
    };
    // v2.0 模板网格元数据（旧版本数据缺失时保持缺省）
    if (typeof rec['templateId'] === 'string' && (rec['templateId'] as string).length > 0) {
      grid.templateId = rec['templateId'] as string;
    }
    if (rec['columnKinds'] instanceof Array) {
      grid.columnKinds = HistoryCodec.stringList(rec['columnKinds']);
    }
    if (rec['conflicts'] instanceof Array) {
      const conflicts: FieldConflict[] = [];
      for (const cf of rec['conflicts'] as Object[]) {
        const cRec = cf as Record<string, Object>;
        if (typeof cRec['field'] === 'string') {
          const fc: FieldConflict = { field: cRec['field'] as string, candidates: HistoryCodec.stringList(cRec['candidates']) };
          conflicts.push(fc);
        }
      }
      grid.conflicts = conflicts;
    }
    return grid;
  }

  private static repairCell(raw: Object): TableCell | null {
    if (raw === null || typeof raw !== 'object') {
      return null;
    }
    const rec = raw as Record<string, Object>;
    if (typeof rec['row'] !== 'number' || typeof rec['col'] !== 'number') {
      return null;
    }
    const row = Math.max(0, Math.floor(rec['row'] as number));
    const col = Math.max(0, Math.floor(rec['col'] as number));
    const rowSpan = typeof rec['rowSpan'] === 'number' ? Math.max(1, Math.floor(rec['rowSpan'] as number)) : 1;
    const colSpan = typeof rec['colSpan'] === 'number' ? Math.max(1, Math.floor(rec['colSpan'] as number)) : 1;
    const conf = typeof rec['conf'] === 'number' ? (rec['conf'] as number) : 1;
    const cell: TableCell = {
      row: row,
      col: col,
      rowSpan: rowSpan,
      colSpan: colSpan,
      text: typeof rec['text'] === 'string' ? (rec['text'] as string) : '',
      conf: conf,
      lowConfidence: rec['lowConfidence'] === true || conf < 0.75
    };
    // v2.0 复核元数据
    if (typeof rec['review'] === 'string' && (rec['review'] as string).length > 0) {
      cell.review = rec['review'] as string;
    }
    if (typeof rec['reviewNote'] === 'string' && (rec['reviewNote'] as string).length > 0) {
      cell.reviewNote = rec['reviewNote'] as string;
    }
    if (typeof rec['direction'] === 'string' && (rec['direction'] as string).length > 0) {
      cell.direction = rec['direction'] as string;
    }
    return cell;
  }

  /** 定长字符串数组：缺失/过短补默认值，忽略多余项 */
  private static stringArray(raw: Object | undefined, len: number, fill: string): string[] {
    const out: string[] = [];
    const arr = raw instanceof Array ? (raw as Object[]) : [];
    for (let i = 0; i < len; i++) {
      const v = i < arr.length ? arr[i] : undefined;
      out.push(typeof v === 'string' ? (v as string) : fill);
    }
    return out;
  }

  private static booleanArray(raw: Object | undefined, len: number): boolean[] {
    const out: boolean[] = [];
    const arr = raw instanceof Array ? (raw as Object[]) : [];
    for (let i = 0; i < len; i++) {
      out.push(i < arr.length && arr[i] === true);
    }
    return out;
  }

  private static stringList(raw: Object | undefined): string[] {
    const out: string[] = [];
    const arr = raw instanceof Array ? (raw as Object[]) : [];
    for (const v of arr) {
      if (typeof v === 'string') {
        out.push(v as string);
      }
    }
    return out;
  }
}

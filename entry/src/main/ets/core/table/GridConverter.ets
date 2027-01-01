/**
 * TableGrid → WorksheetSpec 转换器（纯 TypeScript）。
 * 负责把还原出的网格转换为 XLSX 生成所需的规格：
 * 数值/日期/百分比在此分类，空白单元格保持真实空白。
 */
import type { MergeRange, SheetCell, TableGrid, WorksheetSpec } from '../model/Types';
import { ValueParser } from '../text/ValueParser';

export class GridConverter {
  static toWorksheet(grid: TableGrid, name: string): WorksheetSpec {
    const colCount = Math.max(grid.colCount, 1);
    const rowCount = Math.max(grid.rowCount, 0);
    const rows: (SheetCell | null)[][] = [];
    for (let r = 0; r < rowCount; r++) {
      const rowArr: (SheetCell | null)[] = [];
      for (let c = 0; c < colCount; c++) {
        rowArr.push(null);
      }
      rows.push(rowArr);
    }
    const merges: MergeRange[] = [];
    for (const cell of grid.cells) {
      const r = cell.row;
      const c = cell.col;
      if (r >= rowCount || c >= colCount) {
        continue;
      }
      const parsed = ValueParser.parseWithTime(cell.text);
      const sc: SheetCell = {
        text: cell.text,
        kind: parsed.kind,
        num: parsed.num,
        percent: parsed.percent,
        conf: cell.conf,
        lowConfidence: cell.lowConfidence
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

    // 残余空白
    const finalRows: SheetCell[][] = [];
    for (let r = 0; r < rowCount; r++) {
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

    const ws: WorksheetSpec = {
      name: name,
      title: grid.title,
      hasHeader: grid.hasHeader,
      rows: finalRows,
      merges: merges,
      colCount: colCount
    };
    return ws;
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

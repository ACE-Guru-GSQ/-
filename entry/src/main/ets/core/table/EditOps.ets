/**
 * 表格编辑纯函数集（纯 TypeScript，可单元测试）。
 * 编辑界面（ArkUI）持有不可变副本并调用这些函数生成新网格，
 * 配合快照栈实现撤销/恢复。
 */
import type { TableGrid, TableCell, TableMode } from '../model/Types';

export class EditOps {
  static clone(grid: TableGrid): TableGrid {
    const cells: TableCell[] = [];
    for (const c of grid.cells) {
      const nc: TableCell = {
        row: c.row, col: c.col, rowSpan: c.rowSpan, colSpan: c.colSpan,
        text: c.text, conf: c.conf, lowConfidence: c.lowConfidence
      };
      EditOps.copyMeta(c, nc);
      cells.push(nc);
    }
    const warnings: string[] = [];
    for (const w of grid.warnings) {
      warnings.push(w);
    }
    const g: TableGrid = {
      rowCount: grid.rowCount,
      colCount: grid.colCount,
      cells: cells,
      hasHeader: grid.hasHeader,
      title: grid.title,
      mode: grid.mode,
      warnings: warnings,
      templateId: grid.templateId,
      columnKinds: grid.columnKinds,
      conflicts: grid.conflicts
    };
    return g;
  }

  /** v2.0：复制复核状态 / 方向等元数据（克隆、插入行列时保持） */
  private static copyMeta(from: TableCell, to: TableCell): void {
    if (from.review !== undefined) {
      to.review = from.review;
    }
    if (from.reviewNote !== undefined) {
      to.reviewNote = from.reviewNote;
    }
    if (from.direction !== undefined) {
      to.direction = from.direction;
    }
  }

  /** 找到覆盖 (r,c) 的单元格（考虑跨行跨列，返回原点） */
  static coveringCell(grid: TableGrid, r: number, c: number): TableCell | null {
    for (const cell of grid.cells) {
      if (r >= cell.row && r < cell.row + cell.rowSpan && c >= cell.col && c < cell.col + cell.colSpan) {
        return cell;
      }
    }
    return null;
  }

  static setCellText(grid: TableGrid, r: number, c: number, text: string): TableGrid {
    const g = EditOps.clone(grid);
    const target = EditOps.coveringCell(g, r, c);
    if (target === null) {
      const cell: TableCell = { row: r, col: c, rowSpan: 1, colSpan: 1, text: text, conf: 1, lowConfidence: false };
      g.cells.push(cell);
      if (r + 1 > g.rowCount) {
        g.rowCount = r + 1;
      }
      if (c + 1 > g.colCount) {
        g.colCount = c + 1;
      }
    } else {
      target.text = text;
      target.lowConfidence = false; // 人工修正后取消低置信标记
      // v2.0：人工修正即视为已复核；对账不符 / 待处理状态清除（重复标记保留，由去重逻辑维护）
      if (target.review !== undefined && target.review !== 'duplicate') {
        target.review = 'ok';
        target.reviewNote = '';
      }
    }
    return g;
  }

  static clearCell(grid: TableGrid, r: number, c: number): TableGrid {
    return EditOps.setCellText(grid, r, c, '');
  }

  static insertRow(grid: TableGrid, at: number): TableGrid {
    const g = EditOps.clone(grid);
    const pos = Math.max(0, Math.min(at, g.rowCount));
    for (const cell of g.cells) {
      if (cell.row >= pos) {
        cell.row += 1;
      }
    }
    const cell: TableCell = { row: pos, col: 0, rowSpan: 1, colSpan: 1, text: '', conf: 1, lowConfidence: false };
    g.cells.push(cell);
    g.rowCount += 1;
    if (g.colCount === 0) {
      g.colCount = 1;
    }
    return g;
  }

  static deleteRow(grid: TableGrid, at: number): TableGrid {
    if (grid.rowCount <= 1) {
      return EditOps.clone(grid);
    }
    const g = EditOps.clone(grid);
    const survivors: TableCell[] = [];
    for (const cell of g.cells) {
      if (cell.row + cell.rowSpan - 1 < at) {
        survivors.push(cell);
      } else if (cell.row > at) {
        cell.row -= 1;
        survivors.push(cell);
      } else if (cell.row === at && cell.rowSpan === 1) {
        // 被删除行上的普通单元格：丢弃
      } else {
        // 跨行单元格：压缩
        if (cell.row === at) {
          cell.row = Math.max(0, cell.row - 0);
          cell.rowSpan -= 1;
          if (cell.rowSpan >= 1) {
            survivors.push(cell);
          }
        } else {
          cell.rowSpan -= 1;
          survivors.push(cell);
        }
      }
    }
    g.cells = survivors;
    g.rowCount -= 1;
    return g;
  }

  static insertCol(grid: TableGrid, at: number): TableGrid {
    const g = EditOps.clone(grid);
    const pos = Math.max(0, Math.min(at, g.colCount));
    for (const cell of g.cells) {
      if (cell.col >= pos) {
        cell.col += 1;
      }
    }
    const cell: TableCell = { row: 0, col: pos, rowSpan: 1, colSpan: 1, text: '', conf: 1, lowConfidence: false };
    g.cells.push(cell);
    g.colCount += 1;
    if (g.rowCount === 0) {
      g.rowCount = 1;
    }
    return g;
  }

  static deleteCol(grid: TableGrid, at: number): TableGrid {
    if (grid.colCount <= 1) {
      return EditOps.clone(grid);
    }
    const g = EditOps.clone(grid);
    const survivors: TableCell[] = [];
    for (const cell of g.cells) {
      if (cell.col + cell.colSpan - 1 < at) {
        survivors.push(cell);
      } else if (cell.col > at) {
        cell.col -= 1;
        survivors.push(cell);
      } else if (cell.col === at && cell.colSpan === 1) {
        // 被删除列上的普通单元格：丢弃
      } else {
        if (cell.col === at) {
          cell.colSpan -= 1;
          if (cell.colSpan >= 1) {
            survivors.push(cell);
          }
        } else {
          cell.colSpan -= 1;
          survivors.push(cell);
        }
      }
    }
    g.cells = survivors;
    g.colCount -= 1;
    return g;
  }

  /** 合并 [r1..r2] x [c1..c2]（含范围内原点单元格内容合并） */
  static mergeRange(grid: TableGrid, r1: number, c1: number, r2: number, c2: number): TableGrid {
    const top = Math.min(r1, r2);
    const bottom = Math.max(r1, r2);
    const left = Math.min(c1, c2);
    const right = Math.max(c1, c2);
    const g = EditOps.clone(grid);
    let origin = EditOps.coveringCell(g, top, left);
    if (origin === null) {
      const cell: TableCell = { row: top, col: left, rowSpan: 1, colSpan: 1, text: '', conf: 1, lowConfidence: false };
      g.cells.push(cell);
      origin = cell;
    }
    if (top < origin.row || left < origin.col) {
      // 原点被别的合并块覆盖：拒绝（避免破坏现有合并）
      return grid;
    }
    if (bottom > origin.row + origin.rowSpan - 1 || right > origin.col + origin.colSpan - 1) {
      origin.rowSpan = bottom - origin.row + 1;
      origin.colSpan = right - origin.col + 1;
    }
    // 吸收被覆盖的其他单元格
    const kept: TableCell[] = [];
    for (const cell of g.cells) {
      if (cell === origin) {
        kept.push(cell);
        continue;
      }
      const covered = cell.row >= top && cell.row + cell.rowSpan - 1 <= bottom
        && cell.col >= left && cell.col + cell.colSpan - 1 <= right;
      if (covered) {
        if (origin.text.length === 0 && cell.text.length > 0) {
          origin.text = cell.text;
        } else if (origin.text.length > 0 && cell.text.length > 0) {
          origin.text = origin.text + ' ' + cell.text;
        }
      } else {
        kept.push(cell);
      }
    }
    g.cells = kept;
    return g;
  }

  static splitCell(grid: TableGrid, r: number, c: number): TableGrid {
    const g = EditOps.clone(grid);
    const target = EditOps.coveringCell(g, r, c);
    if (target !== null && (target.rowSpan > 1 || target.colSpan > 1)) {
      target.rowSpan = 1;
      target.colSpan = 1;
    }
    return g;
  }

  static toggleHeader(grid: TableGrid): TableGrid {
    const g = EditOps.clone(grid);
    g.hasHeader = !g.hasHeader;
    return g;
  }

  static setTitle(grid: TableGrid, title: string): TableGrid {
    const g = EditOps.clone(grid);
    g.title = title;
    return g;
  }

  /** 列宽估算（字符视觉宽 → px），供编辑界面使用 */
  static defaultColWidth(grid: TableGrid, col: number): number {
    let maxLen = 4;
    for (const cell of grid.cells) {
      if (cell.col === col) {
        const len = EditOps.visualLen(cell.text);
        if (len > maxLen) {
          maxLen = len;
        }
      }
    }
    return Math.max(64, Math.min(260, maxLen * 14 + 28));
  }

  static visualLen(text: string): number {
    let n = 0;
    for (const ch of text) {
      const code = ch.codePointAt(0);
      if (code !== undefined && code > 0x2E7F) {
        n += 2;
      } else {
        n += 1;
      }
    }
    return n;
  }
}

/**
 * 导入预览态 / 复核队列纯函数（纯 TypeScript）。
 *  - 跨网格去重：多张截图（含重叠的长截图）之间重复的成交行标记 duplicate
 *  - 复核统计：ok / pending / mismatch / duplicate / inferred
 *  - 导出门禁：模板网格存在未解决的列冲突时不得导出（规格 §3.3「列冲突必须选定一列」）
 *  - 冲突解决：记录用户选定的列（设备层持久化后按「表头格式」记忆，重新识别时生效）
 */
import type { FieldConflict, TableGrid, TableCell } from '../model/Types';

export interface ReviewCounts {
  ok: number;
  pending: number;
  mismatch: number;
  duplicate: number;
  inferred: number;
  /** 参与统计的数据行数（不含表头） */
  rows: number;
}

/** 跨网格去重结果 */
export interface DedupResult {
  grids: TableGrid[];
  duplicates: number;
}

/** 列冲突解决结果：selected 持久化后作为 TemplateOptions.chosen 传入 */
export interface ResolveResult {
  grid: TableGrid;
  selected: FieldConflict;
}

export class ReviewOps {
  static readonly REVIEW_STATES: string[] = ['ok', 'pending', 'mismatch', 'duplicate', 'inferred'];

  static reviewLabel(state: string): string {
    if (state === 'pending') {
      return '待处理';
    }
    if (state === 'mismatch') {
      return '对账不符';
    }
    if (state === 'duplicate') {
      return '去重跳过';
    }
    if (state === 'inferred') {
      return '年份推断';
    }
    return '正常';
  }

  /** 某行的复核状态（以首列单元格为准；普通表格返回 ''） */
  static rowState(grid: TableGrid, row: number): string {
    for (const cell of grid.cells) {
      if (cell.row === row && cell.review !== undefined && cell.review.length > 0) {
        return cell.review;
      }
    }
    return '';
  }

  static counts(grid: TableGrid): ReviewCounts {
    const c: ReviewCounts = { ok: 0, pending: 0, mismatch: 0, duplicate: 0, inferred: 0, rows: 0 };
    const start = grid.hasHeader ? 1 : 0;
    for (let r = start; r < grid.rowCount; r++) {
      const st = ReviewOps.rowState(grid, r);
      if (st.length === 0) {
        continue;
      }
      c.rows++;
      if (st === 'pending') {
        c.pending++;
      } else if (st === 'mismatch') {
        c.mismatch++;
      } else if (st === 'duplicate') {
        c.duplicate++;
      } else if (st === 'inferred') {
        c.inferred++;
      } else {
        c.ok++;
      }
    }
    return c;
  }

  /** 跨网格去重：返回新网格数组（不修改入参）；仅处理模板网格 */
  static dedupAcrossGrids(grids: TableGrid[]): DedupResult {
    const out: TableGrid[] = [];
    const seen: string[] = [];
    let duplicates = 0;
    for (const g of grids) {
      if (g.mode !== 'template') {
        out.push(g);
        continue;
      }
      const cells: TableCell[] = [];
      for (const cell of g.cells) {
        const nc: TableCell = {
          row: cell.row, col: cell.col, rowSpan: cell.rowSpan, colSpan: cell.colSpan,
          text: cell.text, conf: cell.conf, lowConfidence: cell.lowConfidence,
          review: cell.review, reviewNote: cell.reviewNote, direction: cell.direction
        };
        cells.push(nc);
      }
      const copy: TableGrid = {
        rowCount: g.rowCount, colCount: g.colCount, cells: cells, hasHeader: g.hasHeader, title: g.title,
        mode: g.mode, warnings: g.warnings, templateId: g.templateId, columnKinds: g.columnKinds, conflicts: g.conflicts
      };
      for (let r = 1; r < g.rowCount; r++) {
        const key = ReviewOps.rowKey(g, r);
        if (key.length === 0) {
          continue;
        }
        const idx = seen.indexOf(key);
        if (idx >= 0) {
          duplicates++;
          for (const cell of copy.cells) {
            if (cell.row === r) {
              cell.review = 'duplicate';
              if (cell.col === 0) {
                cell.reviewNote = (cell.reviewNote === undefined ? '' : cell.reviewNote + '；') + '与其他截图中的记录重复，去重跳过';
              }
            }
          }
        } else {
          seen.push(key);
        }
      }
      out.push(copy);
    }
    const result: DedupResult = { grids: out, duplicates: duplicates };
    return result;
  }

  /** 行去重键：全部单元格文本（表头行与无状态行返回 ''） */
  private static rowKey(grid: TableGrid, row: number): string {
    const parts: string[] = [];
    for (let c = 0; c < grid.colCount; c++) {
      let text = '';
      for (const cell of grid.cells) {
        if (cell.row === row && cell.col === c) {
          text = cell.text;
          break;
        }
      }
      if (text.length === 0) {
        return '';
      }
      parts.push(text);
    }
    return parts.join('|');
  }

  /** 导出门禁：存在未解决列冲突的网格说明；空数组表示允许导出 */
  static exportBlockers(grids: TableGrid[]): string[] {
    const out: string[] = [];
    for (let i = 0; i < grids.length; i++) {
      const cs = grids[i].conflicts;
      if (cs === undefined) {
        continue;
      }
      for (const c of cs) {
        out.push('第 ' + (i + 1) + ' 张图片的「' + ReviewOps.fieldLabel(c.field) + '」列冲突未解决（' + c.candidates.join(' / ') + '），请先选定一列');
      }
    }
    return out;
  }

  /**
   * 解决列冲突：移除该字段的冲突标记并返回选定结果（设备层应把 selected 持久化，
   * 重新识别时作为 TemplateOptions.chosen 传入，使解析真正按选定列进行）。
   */
  static resolveConflict(grid: TableGrid, field: string, header: string): ResolveResult {
    const remaining: FieldConflict[] = [];
    if (grid.conflicts !== undefined) {
      for (const c of grid.conflicts) {
        if (c.field !== field) {
          remaining.push(c);
        }
      }
    }
    const copy: TableGrid = {
      rowCount: grid.rowCount, colCount: grid.colCount, cells: grid.cells, hasHeader: grid.hasHeader, title: grid.title,
      mode: grid.mode, warnings: grid.warnings, templateId: grid.templateId, columnKinds: grid.columnKinds, conflicts: remaining
    };
    const selected: FieldConflict = { field: field, candidates: [header] };
    const result: ResolveResult = { grid: copy, selected: selected };
    return result;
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
}

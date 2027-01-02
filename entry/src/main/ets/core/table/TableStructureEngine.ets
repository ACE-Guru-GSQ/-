/**
 * 表格结构还原引擎（纯 TypeScript，OCR 与结构分析相互独立）。
 *
 * 两种模式：
 *  1. lines 模式：预处理阶段从图像中检测出水平/垂直分隔线（GridLines），
 *     由线段交叉构成网格，文本按重叠率归入单元格；跨格文本识别为合并单元格。
 *  2. flow 模式：无边框表格。基于行聚类 + 全局列带分析还原结构；
 *     行间距显著大于典型行间距处拆分出一图多表。
 *
 * 空白单元格被显式重建（不是用空格或换行伪造）。
 */
import type { Box, GridLines, TableGrid, TableCell, TextItem } from '../model/Types';
import { Geom } from '../util/Geom';

interface RowGroup {
  items: TextItem[];
  y0: number;
  y1: number;
}

interface BandSpan {
  first: number;
  last: number;
}

/** 单个行组的还原结果 */
interface GroupResult {
  grid: TableGrid | null;
  title: string;
  notes: string[];
}

export class TableStructureEngine {
  /** 置信度低于该值的文本会被标记为“需人工核对” */
  static readonly LOW_CONF_THRESHOLD = 0.75;
  /** 归入某一带/格所需的最小重叠比例 */
  private static readonly BAND_OVERLAP = 0.55;

  // ------------------------------------------------------------------
  // 公共入口
  // ------------------------------------------------------------------

  /** 边框模式：由检测到的表格线 + OCR 文本还原 */
  static buildFromLines(items: TextItem[], lines: GridLines, pageWidth: number, pageHeight: number): TableGrid[] {
    const xs = Geom.dedupeSorted(lines.xs, 4);
    const ys = Geom.dedupeSorted(lines.ys, 4);
    if (xs.length < 2 || ys.length < 2) {
      // 线条不足以构成网格 → 退化为无框模式
      return TableStructureEngine.buildFromFlow(items, pageWidth, pageHeight);
    }
    const warnings: string[] = [];
    const minX = xs[0];
    const maxX = xs[xs.length - 1];
    const minY = ys[0];
    const maxY = ys[ys.length - 1];

    const inTable: TextItem[] = [];
    const above: TextItem[] = [];
    for (const it of items) {
      const cy = Geom.centerY(it.box);
      const cx = Geom.centerX(it.box);
      if (it.text.trim().length === 0) {
        continue;
      }
      if (cy < minY && cx >= minX && cx <= maxX) {
        above.push(it);
      } else if (cy > minY && cy < maxY) {
        inTable.push(it);
      }
    }

    const rowCount = ys.length - 1;
    const colCount = xs.length - 1;
    const cells: TableCell[] = [];
    const coverage: boolean[][] = TableStructureEngine.makeCoverage(rowCount, colCount);

    for (const it of inTable) {
      const rSpan = TableStructureEngine.spanBands(it.box.y0, it.box.y1, ys);
      const cSpan = TableStructureEngine.spanBands(it.box.x0, it.box.x1, xs);
      const rowSpan = Math.min(rSpan.last, rowCount - 1) - Math.min(rSpan.first, rowCount - 1) + 1;
      const colSpan = Math.min(cSpan.last, colCount - 1) - Math.min(cSpan.first, colCount - 1) + 1;
      const row = Math.min(rSpan.first, rowCount - 1);
      const col = Math.min(cSpan.first, colCount - 1);
      TableStructureEngine.placeCell(cells, coverage, row, col, rowSpan, colSpan, it.text.trim(), it.conf, warnings);
    }

    // 补空白单元格
    TableStructureEngine.fillEmptyCells(cells, coverage, rowCount, colCount);

    const grid: TableGrid = {
      rowCount: rowCount,
      colCount: colCount,
      cells: cells,
      hasHeader: false,
      title: above.length > 0 ? TableStructureEngine.joinAbove(above) : '',
      mode: 'lines',
      warnings: warnings
    };
    grid.hasHeader = TableStructureEngine.detectHeader(grid);
    TableStructureEngine.attachLowConfWarning(grid);
    return [grid];
  }

  /** 无框模式：纯文本布局还原 */
  static buildFromFlow(items: TextItem[], pageWidth: number, pageHeight: number): TableGrid[] {
    const valid: TextItem[] = [];
    for (const it of items) {
      if (it.text.trim().length > 0) {
        valid.push(it);
      }
    }
    if (valid.length === 0) {
      return [];
    }
    const sorted = valid.slice().sort((a, b) => (a.box.y0 - b.box.y0) || (a.box.x0 - b.box.x0));
    const heights: number[] = [];
    for (const it of sorted) {
      heights.push(Math.max(1, it.box.y1 - it.box.y0));
    }
    const charH = Geom.median(heights);

    // 1. 行聚类
    const rows: RowGroup[] = [];
    for (const it of sorted) {
      const g = rows.length > 0 ? rows[rows.length - 1] : null;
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
      const rg: RowGroup = { items: [it], y0: it.box.y0, y1: it.box.y1 };
      rows.push(rg);
    }
    rows.sort((a, b) => a.y0 - b.y0);

    const rowHeights: number[] = [];
    for (const r of rows) {
      rowHeights.push(Math.max(1, r.y1 - r.y0));
    }
    const rowH = Geom.median(rowHeights) || charH;

    // 2. 拆表：行间距显著大于“典型行间距”处视为表间分隔。
    //    典型行间距取小于 1.5 倍行高的间隙中位数（无足够样本时用行高兜底），
    //    阈值 = max(2.2 × 行高, 2.6 × 典型间隙)，兼顾稀疏行距与真实分表。
    const gaps: number[] = [];
    for (let i = 1; i < rows.length; i++) {
      gaps.push(rows[i].y0 - rows[i - 1].y1);
    }
    const smallGaps = gaps.filter(g => g < 1.5 * rowH);
    const typicalGap = smallGaps.length >= 2 ? Geom.median(smallGaps) : rowH;
    const splitThreshold = Math.max(2.2 * rowH, 2.6 * typicalGap);

    const groups: RowGroup[][] = [];
    let cur: RowGroup[] = [];
    for (let i = 0; i < rows.length; i++) {
      if (cur.length > 0) {
        const gap = rows[i].y0 - cur[cur.length - 1].y1;
        if (gap > splitThreshold) {
          groups.push(cur);
          cur = [];
        }
      }
      cur.push(rows[i]);
    }
    if (cur.length > 0) {
      groups.push(cur);
    }

    // 3. 每组独立还原；组内首尾孤立单文本行作为标题/备注
    const grids: TableGrid[] = [];
    const strayNotes: string[] = [];
    let pendingTitle = '';
    for (const grp of groups) {
      const res = TableStructureEngine.gridFromRowGroup(grp, charH, strayNotes);
      if (res.title.length > 0) {
        if (grids.length === 0) {
          pendingTitle = pendingTitle.length > 0 ? pendingTitle + ' ' + res.title : res.title;
        } else {
          strayNotes.push(res.title);
        }
      }
      if (res.grid !== null) {
        if (grids.length === 0 && pendingTitle.length > 0) {
          res.grid.title = pendingTitle;
          pendingTitle = '';
        }
        grids.push(res.grid);
      }
    }
    if (pendingTitle.length > 0 && grids.length === 0) {
      // 全部内容都不是表格
      const empty: TableGrid = {
        rowCount: 0,
        colCount: 0,
        cells: [],
        hasHeader: false,
        title: pendingTitle,
        mode: 'flow',
        warnings: ['未能从该图片中还原出表格结构']
      };
      return [empty];
    }
    for (const g of grids) {
      TableStructureEngine.attachLowConfWarning(g);
    }
    return grids;
  }

  // ------------------------------------------------------------------
  // flow 模式内部
  // ------------------------------------------------------------------

  private static gridFromRowGroup(grp: RowGroup[], charH: number, notes: string[]): GroupResult {
    if (grp.length === 0) {
      const res: GroupResult = { grid: null, title: '', notes: [] };
      return res;
    }
    // 首尾连续的"单条目行"作为标题/备注剥离
    let start = 0;
    let end = grp.length;
    while (start < end && grp[start].items.length === 1) {
      start++;
    }
    while (end > start && grp[end - 1].items.length === 1) {
      end--;
    }
    const titleParts: string[] = [];
    for (let i = 0; i < start; i++) {
      titleParts.push(grp[i].items[0].text.trim());
    }
    for (let i = end; i < grp.length; i++) {
      notes.push(grp[i].items[0].text.trim());
    }
    const core = grp.slice(start, end);
    const title = titleParts.join(' ');

    if (core.length === 0) {
      // 全部都是孤立文本（非表格）
      const res: GroupResult = { grid: null, title: title, notes: [] };
      return res;
    }

    const rowCount = core.length;
    const allItems: TextItem[] = [];
    for (const r of core) {
      for (const it of r.items) {
        allItems.push(it);
      }
    }

    // 列带分析：按 x 排序聚合，间隔超过阈值处切分
    const sorted = allItems.slice().sort((a, b) => a.box.x0 - b.box.x0);
    const gapThreshold = Math.max(0.6 * charH, 8);
    const bands: Box[] = [];
    let bx0 = sorted[0].box.x0;
    let bx1 = sorted[0].box.x1;
    for (let i = 1; i < sorted.length; i++) {
      const b = sorted[i].box;
      if (b.x0 - bx1 >= gapThreshold) {
        const band: Box = { x0: bx0, y0: 0, x1: bx1, y1: 0 };
        bands.push(band);
        bx0 = b.x0;
        bx1 = b.x1;
      } else {
        bx1 = Math.max(bx1, b.x1);
      }
    }
    const lastBand: Box = { x0: bx0, y0: 0, x1: bx1, y1: 0 };
    bands.push(lastBand);
    const colCount = bands.length;
    if (rowCount < 2 && colCount < 2) {
      const res: GroupResult = { grid: null, title: title, notes: [] };
      return res;
    }

    const cells: TableCell[] = [];
    const coverage: boolean[][] = TableStructureEngine.makeCoverage(rowCount, colCount);
    const warnings: string[] = [];
    for (let r = 0; r < rowCount; r++) {
      const rowItems = core[r].items.slice().sort((a, b) => a.box.x0 - b.box.x0);
      const cuts = TableStructureEngine.bandCuts(bands);
      for (const it of rowItems) {
        const cSpan = TableStructureEngine.spanBands(it.box.x0, it.box.x1, cuts);
        let col = Math.min(cSpan.first, colCount - 1);
        let colSpan = Math.min(cSpan.last, colCount - 1) - col + 1;
        const text = it.text.trim();
        // v2.0 右对齐数字归列：价格 / 数量 / 金额多为右对齐，较宽的数字会向左探入相邻列带；
        // 此时按「右边界最接近的列带」归列，避免把两列并成一个跨列单元格（扭曲列心）
        if (colSpan > 1 && TableStructureEngine.isNumericText(text)) {
          let best = col;
          let bestD = Number.MAX_VALUE;
          for (let b = col; b < col + colSpan && b < colCount; b++) {
            const d = Math.abs(cuts[b + 1] - it.box.x1);
            if (d < bestD) {
              bestD = d;
              best = b;
            }
          }
          col = best;
          colSpan = 1;
        }
        TableStructureEngine.placeCell(cells, coverage, r, col, 1, colSpan, text, it.conf, warnings);
      }
    }
    TableStructureEngine.fillEmptyCells(cells, coverage, rowCount, colCount);

    const grid: TableGrid = {
      rowCount: rowCount,
      colCount: colCount,
      cells: cells,
      hasHeader: false,
      title: title,
      mode: 'flow',
      warnings: warnings
    };
    grid.hasHeader = TableStructureEngine.detectHeader(grid);
    const res: GroupResult = { grid: grid, title: '', notes: [] };
    return res;
  }

  /** 右对齐数字文本（含货币符号、千分位、小数、百分号、单位） */
  static isNumericText(text: string): boolean {
    return /^[\s¥￥$€£(（]*[\d,\s]+(\.\d+)?%?[\s)）元股]*$/.test(text) && /\d/.test(text);
  }

  private static bandCuts(bands: Box[]): number[] {
    const cuts: number[] = [];
    for (const b of bands) {
      cuts.push(b.x0);
    }
    if (bands.length > 0) {
      cuts.push(bands[bands.length - 1].x1);
    }
    return cuts;
  }

  // ------------------------------------------------------------------
  // 通用部件
  // ------------------------------------------------------------------

  /**
   * 给定分割线位置 cuts（n+1 个 → n 个带），返回与 [from,to] 重叠率
   * 超过 55% 的带范围。用于文本→单元格归属与跨格检测。
   */
  private static spanBands(from: number, to: number, cuts: number[]): BandSpan {
    let first = -1;
    let last = -1;
    for (let i = 0; i < cuts.length - 1; i++) {
      const bandLen = Math.max(1, cuts[i + 1] - cuts[i]);
      const ov = Geom.overlap1d(from, to, cuts[i], cuts[i + 1]);
      if (ov / bandLen >= TableStructureEngine.BAND_OVERLAP) {
        if (first < 0) {
          first = i;
        }
        last = i;
      }
    }
    if (first < 0) {
      // 都不满足时归入中心点所在带
      const mid = (from + to) / 2;
      let idx = 0;
      for (let i = 0; i < cuts.length - 1; i++) {
        if (mid >= cuts[i]) {
          idx = i;
        }
      }
      first = idx;
      last = idx;
    }
    const bs: BandSpan = { first: first, last: Math.max(last, first) };
    return bs;
  }

  private static makeCoverage(rowCount: number, colCount: number): boolean[][] {
    const cov: boolean[][] = [];
    for (let r = 0; r < rowCount; r++) {
      const rowArr: boolean[] = [];
      for (let c = 0; c < colCount; c++) {
        rowArr.push(false);
      }
      cov.push(rowArr);
    }
    return cov;
  }

  /** 放置一个单元格，必要时按已占用网格裁剪跨行跨列 */
  private static placeCell(
    cells: TableCell[], coverage: boolean[][], row: number, col: number,
    rowSpan: number, colSpan: number, text: string, conf: number, warnings: string[]
  ): void {
    let rs = Math.max(1, rowSpan);
    let cs = Math.max(1, colSpan);
    while (rs > 1 && !TableStructureEngine.areaFree(coverage, row, col, rs - 1, cs)) {
      rs--;
    }
    while (cs > 1 && !TableStructureEngine.areaFree(coverage, row, col, rs, cs - 1)) {
      cs--;
    }
    if (!TableStructureEngine.areaFree(coverage, row, col, rs, cs)) {
      // 完全无空间：同一网格出现第二条文本 → 追加合并并告警
      const prev = TableStructureEngine.findCell(cells, row, col);
      if (prev !== null) {
        prev.text = prev.text + ' ' + text;
        prev.conf = Math.min(prev.conf, conf);
        warnings.push('网格 (' + (row + 1) + ',' + (col + 1) + ') 处多条文本被合并，请人工核对');
      }
      return;
    }
    TableStructureEngine.markArea(coverage, row, col, rs, cs);
    const cell: TableCell = {
      row: row,
      col: col,
      rowSpan: rs,
      colSpan: cs,
      text: text,
      conf: conf,
      lowConfidence: conf < TableStructureEngine.LOW_CONF_THRESHOLD
    };
    cells.push(cell);
  }

  private static areaFree(coverage: boolean[][], row: number, col: number, rowSpan: number, colSpan: number): boolean {
    for (let r = row; r < row + rowSpan && r < coverage.length; r++) {
      for (let c = col; c < col + colSpan && c < coverage[r].length; c++) {
        if (coverage[r][c]) {
          return false;
        }
      }
    }
    return true;
  }

  private static markArea(coverage: boolean[][], row: number, col: number, rowSpan: number, colSpan: number): void {
    for (let r = row; r < row + rowSpan && r < coverage.length; r++) {
      for (let c = col; c < col + colSpan && c < coverage[r].length; c++) {
        coverage[r][c] = true;
      }
    }
  }

  private static findCell(cells: TableCell[], row: number, col: number): TableCell | null {
    for (const cell of cells) {
      if (cell.row === row && cell.col === col) {
        return cell;
      }
    }
    return null;
  }

  /** 未被任何文本覆盖的网格位置补空白单元格（真实空白，非空格伪造） */
  private static fillEmptyCells(cells: TableCell[], coverage: boolean[][], rowCount: number, colCount: number): void {
    for (let r = 0; r < rowCount; r++) {
      for (let c = 0; c < colCount; c++) {
        if (!coverage[r][c]) {
          const cell: TableCell = {
            row: r,
            col: c,
            rowSpan: 1,
            colSpan: 1,
            text: '',
            conf: 1,
            lowConfidence: false
          };
          cells.push(cell);
          coverage[r][c] = true;
        }
      }
    }
  }

  /** 表头启发式：首行几乎无数字，而后存在含数字的行 */
  private static detectHeader(grid: TableGrid): boolean {
    if (grid.rowCount < 2) {
      return false;
    }
    const firstFrac = TableStructureEngine.numericFraction(grid, 0);
    if (firstFrac >= 0.34) {
      return false;
    }
    for (let r = 1; r < grid.rowCount; r++) {
      if (TableStructureEngine.numericFraction(grid, r) >= 0.34) {
        return true;
      }
    }
    return false;
  }

  private static numericFraction(grid: TableGrid, row: number): number {
    let total = 0;
    let numeric = 0;
    for (const cell of grid.cells) {
      if (cell.row === row && cell.text.trim().length > 0) {
        total++;
        if (/\d/.test(cell.text)) {
          numeric++;
        }
      }
    }
    if (total === 0) {
      return 0;
    }
    return numeric / total;
  }

  private static joinAbove(above: TextItem[]): string {
    const sorted = above.slice().sort((a, b) => a.box.y0 - b.box.y0);
    const parts: string[] = [];
    for (const it of sorted) {
      parts.push(it.text.trim());
    }
    return parts.join(' ');
  }

  private static attachLowConfWarning(grid: TableGrid): void {
    let low = 0;
    for (const cell of grid.cells) {
      if (cell.lowConfidence) {
        low++;
      }
    }
    if (low > 0) {
      grid.warnings.push('有 ' + low + ' 个单元格置信度较低，已在编辑界面高亮提示，导出前请人工核对');
    }
  }
}

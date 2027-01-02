/**
 * 多图导出规划器（纯 TypeScript）。
 *
 * 三种导出方式：
 *  - perImageSheets：一个 XLSX，每张图片一个工作表（默认）
 *  - mergedSheet   ：多图合并为一个工作表（列数不同则拒绝合并并回退）
 *  - separateFiles ：每张图片一个独立 XLSX 文件
 */
import type { ExportOptions, MergeRange, SheetCell, TableGrid, WorkbookSpec, WorksheetSpec } from '../model/Types';
import { GridConverter } from './GridConverter';
import type { ConvertOptions } from './GridConverter';
import { ReviewOps } from './ReviewOps';
import { Geom } from '../util/Geom';

export class MultiImagePlanner {
  static plan(grids: TableGrid[], names: string[], opt: ExportOptions): WorkbookSpec[] {
    // v2.0：跨截图去重（重叠长截图 / 重复导入）；模板网格中重复行标 duplicate，默认不导出
    const dedup = ReviewOps.dedupAcrossGrids(grids);
    const work = dedup.grids;
    const convert: ConvertOptions = { includeDuplicateRows: opt.includeDuplicateRows === true };
    if (opt.mode === 'separateFiles') {
      return MultiImagePlanner.separateFiles(work, names, opt.baseName, convert);
    }
    if (opt.mode === 'mergedSheet') {
      const merged = MultiImagePlanner.tryMergeSingleSheet(work, opt.baseName, convert);
      if (merged !== null) {
        if (dedup.duplicates > 0) {
          merged.warnings.push(dedup.duplicates + ' 条与其他截图重复的记录已去重跳过');
        }
        return [merged];
      }
      // 结构不一致 → 回退为每图一表（不强行合并）
      const fallback = MultiImagePlanner.perImageSheets(work, names, opt.baseName, convert);
      if (fallback.length > 0) {
        fallback[0].warnings.unshift('各图片表格列数不一致，已回退为“每图一个工作表”导出');
      }
      return fallback;
    }
    const out = MultiImagePlanner.perImageSheets(work, names, opt.baseName, convert);
    if (dedup.duplicates > 0 && out.length > 0) {
      out[0].warnings.push(dedup.duplicates + ' 条与其他截图重复的记录已去重跳过');
    }
    return out;
  }

  /** 一个工作簿，每图一个工作表 */
  static perImageSheets(grids: TableGrid[], names: string[], baseName: string, convert?: ConvertOptions): WorkbookSpec[] {
    const sheets: WorksheetSpec[] = [];
    const usedNames: string[] = [];
    const warnings: string[] = [];
    for (let i = 0; i < grids.length; i++) {
      let sheetName = names[i] && names[i].length > 0 ? names[i] : '图' + (i + 1);
      sheetName = Geom.sanitizeSheetName(sheetName);
      sheetName = MultiImagePlanner.uniqueName(sheetName, usedNames);
      usedNames.push(sheetName);
      sheets.push(GridConverter.toWorksheet(grids[i], sheetName, convert));
    }
    const wb: WorkbookSpec = {
      fileName: MultiImagePlanner.safeFileName(baseName) + '.xlsx',
      sheets: sheets,
      warnings: warnings
    };
    return [wb];
  }

  /** 合并为一个工作表；列数不一致返回 null */
  static tryMergeSingleSheet(grids: TableGrid[], baseName: string, convert?: ConvertOptions): WorkbookSpec | null {
    if (grids.length === 0) {
      return null;
    }
    const colCount = grids[0].colCount;
    for (const g of grids) {
      if (g.colCount !== colCount) {
        return null;
      }
    }
    const rows: SheetCell[][] = [];
    const merges: MergeRange[] = [];
    let rowOffset = 0;
    for (let i = 0; i < grids.length; i++) {
      const ws = GridConverter.toWorksheet(grids[i], '', convert);
      let headerRows = 0;
      let contributed = 0;
      for (const row of ws.rows) {
        // 模板网格合并时跳过第 2 张及以后网格的表头行（普通表格保持原有拼接行为）
        if (i > 0 && ws.hasHeader && headerRows === 0 && grids[i].mode === 'template') {
          headerRows++;
          continue;
        }
        // 分隔行：仅在该网格确实贡献了数据行时才在其首个数据行前插入（避免尾部多余空行）
        if (contributed === 0 && rows.length > 0 && i > 0) {
          const sepRow: SheetCell[] = [];
          for (let c = 0; c < colCount; c++) {
            const sep: SheetCell = { text: '', kind: 'text', num: 0, percent: false, conf: 1, lowConfidence: false };
            sepRow.push(sep);
          }
          rows.push(sepRow);
        }
        rows.push(row);
        contributed++;
      }
      for (const mg of ws.merges) {
        merges.push({ r1: mg.r1 + rowOffset, c1: mg.c1, r2: mg.r2 + rowOffset, c2: mg.c2 });
      }
      rowOffset = rows.length;
    }
    const sheet: WorksheetSpec = {
      name: '合并结果',
      title: '',
      hasHeader: grids[0].hasHeader,
      rows: rows,
      merges: merges,
      colCount: colCount,
      columnKinds: grids[0].columnKinds
    };
    const wb: WorkbookSpec = {
      fileName: MultiImagePlanner.safeFileName(baseName) + '.xlsx',
      sheets: [sheet],
      warnings: []
    };
    return wb;
  }

  /** 每图一个文件 */
  static separateFiles(grids: TableGrid[], names: string[], baseName: string, convert?: ConvertOptions): WorkbookSpec[] {
    const out: WorkbookSpec[] = [];
    for (let i = 0; i < grids.length; i++) {
      let sheetName = names[i] && names[i].length > 0 ? names[i] : '图' + (i + 1);
      sheetName = Geom.sanitizeSheetName(sheetName);
      const ws = GridConverter.toWorksheet(grids[i], sheetName, convert);
      const idx = (i + 1) < 10 ? '0' + (i + 1) : String(i + 1);
      const wb: WorkbookSpec = {
        fileName: MultiImagePlanner.safeFileName(baseName) + '_' + idx + '.xlsx',
        sheets: [ws],
        warnings: []
      };
      out.push(wb);
    }
    return out;
  }

  static safeFileName(base: string): string {
    let name = base.replace(/[\\\/\?\*\[\]:\"<>|]/g, '_').trim();
    if (name.length === 0) {
      name = '表格转换';
    }
    if (name.length > 80) {
      name = name.substring(0, 80);
    }
    return name;
  }

  /** 去重并保持总长 ≤31（否则追加后缀会超出 Excel 限制） */
  private static uniqueName(name: string, used: string[]): string {
    const lowerUsed = used.map((u: string): string => u.toLowerCase());
    if (lowerUsed.indexOf(name.toLowerCase()) < 0) {
      return name;
    }
    for (let i = 2; i < 1000; i++) {
      const suffix = '_' + i;
      const base = name.length + suffix.length > 31 ? name.substring(0, 31 - suffix.length) : name;
      const candidate = Geom.sanitizeSheetName(base) + suffix;
      if (lowerUsed.indexOf(candidate.toLowerCase()) < 0) {
        return candidate;
      }
    }
    const last = '_' + used.length;
    return Geom.sanitizeSheetName(name.substring(0, 31 - last.length)) + last;
  }
}

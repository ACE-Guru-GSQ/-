/**
 * CSV(Excel) 附加导出（纯 TypeScript，零依赖）。
 * 规格 §3.1：Windows 端在 .xlsx 主交付之外提供 csv(Excel) 附加选项。
 *   - UTF-8 + BOM：Excel 直接双击打开不乱码
 *   - 含逗号 / 引号 / 换行的文本按 RFC 4180 加引号并转义引号
 *   - 数值按 XlsxWriter 同一套 numStr 规则输出；日期时间输出规范化文本（yyyy-mm-dd hh:mm:ss）
 *   - 复核状态为 duplicate 的行已在 GridConverter 阶段剔除
 */
import type { SheetCell, WorkbookSpec, WorksheetSpec } from '../model/Types';
import { Utf8 } from '../util/Utf8';

export interface CsvSheet {
  name: string;
  data: Uint8Array;
}

export class CsvWriter {
  static readonly BOM: number[] = [0xEF, 0xBB, 0xBF];

  static buildSheets(wb: WorkbookSpec): CsvSheet[] {
    const out: CsvSheet[] = [];
    for (const ws of wb.sheets) {
      const text = CsvWriter.buildSheet(ws);
      const bom = new Uint8Array(CsvWriter.BOM.length);
      for (let i = 0; i < CsvWriter.BOM.length; i++) {
        bom[i] = CsvWriter.BOM[i];
      }
      const body = Utf8.encode(text);
      const data = new Uint8Array(bom.length + body.length);
      data.set(bom, 0);
      data.set(body, bom.length);
      const sheet: CsvSheet = { name: ws.name, data: data };
      out.push(sheet);
    }
    return out;
  }

  /** 单个工作表 → CSV 文本（不含 BOM） */
  static buildSheet(ws: WorksheetSpec): string {
    const lines: string[] = [];
    if (ws.title.length > 0) {
      lines.push(CsvWriter.escape(ws.title));
    }
    for (const row of ws.rows) {
      const parts: string[] = [];
      for (const cell of row) {
        parts.push(CsvWriter.cellText(cell));
      }
      lines.push(parts.join(','));
    }
    return lines.join('\r\n') + '\r\n';
  }

  static cellText(cell: SheetCell): string {
    if (cell.kind === 'number' && Number.isFinite(cell.num)) {
      return CsvWriter.numStr(cell.num);
    }
    if (cell.kind === 'date' && Number.isFinite(cell.num) && cell.text.length > 0) {
      return cell.text; // GridConverter 已写入规范化日期时间文本
    }
    return CsvWriter.escape(cell.text);
  }

  /** RFC 4180：含 , " \r \n 时加引号，引号加倍 */
  static escape(text: string): string {
    if (/[",\r\n]/.test(text)) {
      return '"' + text.replace(/"/g, '""') + '"';
    }
    return text;
  }

  /** 与 XlsxWriter.numStr 相同的数值字符串规则 */
  private static numStr(n: number): string {
    if (Number.isInteger(n) && Math.abs(n) < 1e15) {
      return String(n);
    }
    return String(Number(n.toFixed(10)));
  }
}

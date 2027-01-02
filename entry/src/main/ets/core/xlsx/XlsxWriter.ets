/**
 * 真正的 XLSX（OOXML SpreadsheetML）生成器（纯 TypeScript，零依赖）。
 *
 * 生成符合 ECMA-376 / Office Open XML 规范的电子表格包：
 *  - [Content_Types].xml / _rels/.rels
 *  - docProps/core.xml + app.xml
 *  - xl/workbook.xml + xl/_rels/workbook.xml.rels
 *  - xl/styles.xml（表头/正文/数字/日期/百分比/标题样式 + 边框）
 *  - xl/worksheets/sheetN.xml（inlineStr 文本 + 数字 + 日期序列 + 合并单元格）
 *
 * 目标兼容 Microsoft Excel 与 WPS Office。
 */
import { Geom } from '../util/Geom';
import type { SheetCell, WorkbookSpec, WorksheetSpec } from '../model/Types';
import type { ZipEntry } from './ZipTypes';
import { zipStore } from './ZipWriter';
import { Utf8 } from '../util/Utf8';

export class XlsxWriter {
  /** 生成一个 .xlsx 文件的字节流 */
  static buildWorkbook(wb: WorkbookSpec): Uint8Array {
    const sheets = XlsxWriter.validSheetNames(wb.sheets.length > 0 ? wb.sheets : XlsxWriter.emptySheet());
    const entries: ZipEntry[] = [];

    // ---- [Content_Types].xml ----
    let ct = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    ct += '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">';
    ct += '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>';
    ct += '<Default Extension="xml" ContentType="application/xml"/>';
    ct += '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>';
    for (let i = 0; i < sheets.length; i++) {
      ct += '<Override PartName="/xl/worksheets/sheet' + (i + 1) + '.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>';
    }
    ct += '<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>';
    ct += '<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>';
    ct += '<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>';
    ct += '</Types>';
    entries.push({ name: '[Content_Types].xml', data: XlsxWriter.bytes(ct) });

    // ---- _rels/.rels ----
    let rels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    rels += '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">';
    rels += '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>';
    rels += '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>';
    rels += '<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>';
    rels += '</Relationships>';
    entries.push({ name: '_rels/.rels', data: XlsxWriter.bytes(rels) });

    // ---- docProps/core.xml ----
    const nowIso = new Date().toISOString();
    let core = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    core += '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"';
    core += ' xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/"';
    core += ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">';
    core += '<dc:title>' + XlsxWriter.esc(wb.fileName) + '</dc:title>';
    core += '<dc:creator>离线表格转换器</dc:creator>';
    core += '<cp:lastModifiedBy>离线表格转换器</cp:lastModifiedBy>';
    core += '<dcterms:created xsi:type="dcterms:W3CDTF">' + nowIso + '</dcterms:created>';
    core += '<dcterms:modified xsi:type="dcterms:W3CDTF">' + nowIso + '</dcterms:modified>';
    core += '</cp:coreProperties>';
    entries.push({ name: 'docProps/core.xml', data: XlsxWriter.bytes(core) });

    // ---- docProps/app.xml ----
    let app = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    app += '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"';
    app += ' xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">';
    app += '<Application>离线表格转换器</Application>';
    app += '</Properties>';
    entries.push({ name: 'docProps/app.xml', data: XlsxWriter.bytes(app) });

    // ---- xl/workbook.xml ----
    let wbx = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    wbx += '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"';
    wbx += ' xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">';
    wbx += '<bookViews><workbookView xWindow="0" yWindow="0" windowWidth="20000" windowHeight="12000"/></bookViews>';
    wbx += '<sheets>';
    for (let i = 0; i < sheets.length; i++) {
      wbx += '<sheet name="' + XlsxWriter.esc(sheets[i].name) + '" sheetId="' + (i + 1) + '" r:id="rId' + (i + 1) + '"/>';
    }
    wbx += '</sheets></workbook>';
    entries.push({ name: 'xl/workbook.xml', data: XlsxWriter.bytes(wbx) });

    // ---- xl/_rels/workbook.xml.rels ----
    let wbRels = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    wbRels += '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">';
    for (let i = 0; i < sheets.length; i++) {
      wbRels += '<Relationship Id="rId' + (i + 1) + '" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet' + (i + 1) + '.xml"/>';
    }
    wbRels += '<Relationship Id="rId' + (sheets.length + 1) + '" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>';
    wbRels += '</Relationships>';
    entries.push({ name: 'xl/_rels/workbook.xml.rels', data: XlsxWriter.bytes(wbRels) });

    // ---- xl/styles.xml ----
    entries.push({ name: 'xl/styles.xml', data: XlsxWriter.bytes(XlsxWriter.stylesXml()) });

    // ---- xl/worksheets/sheetN.xml ----
    for (let i = 0; i < sheets.length; i++) {
      entries.push({
        name: 'xl/worksheets/sheet' + (i + 1) + '.xml',
        data: XlsxWriter.bytes(XlsxWriter.sheetXml(sheets[i]))
      });
    }

    return zipStore(entries);
  }

  // ------------------------------------------------------------------
  // 工作表 XML
  // ------------------------------------------------------------------

  private static sheetXml(ws: WorksheetSpec): string {
    const colCount = Math.max(1, ws.colCount, ws.rows.length > 0 ? ws.rows[0].length : 1);
    // 行布局：标题行（可选）→ rows[0]（hasHeader 时为表头行）→ 其余数据行。
    // 表头就是 rows[0]，不再额外预留空行（历史缺陷：每张表导出后多出一行空白）。
    const dataStart = 1 + (ws.title.length > 0 ? 1 : 0);

    let s = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    s += '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">';
    s += '<sheetViews><sheetView workbookViewId="0"/></sheetViews>';
    s += '<sheetFormatPr defaultRowHeight="18" baseColWidth="10"/>';

    // 列宽
    const widths = XlsxWriter.columnWidths(ws);
    s += '<cols>';
    for (let c = 0; c < colCount; c++) {
      const letter = XlsxWriter.colLetter(c);
      s += '<col min="' + (c + 1) + '" max="' + (c + 1) + '" width="' + widths[c] + '" customWidth="1"/>';
    }
    s += '</cols>';

    s += '<sheetData>';

    if (ws.title.length > 0) {
      s += '<row r="1" ht="24" customHeight="1">';
      s += '<c r="A1" s="6" t="inlineStr"><is><t xml:space="preserve">' + XlsxWriter.esc(XlsxWriter.clip(ws.title)) + '</t></is></c>';
      s += '</row>';
    }

    for (let r = 0; r < ws.rows.length; r++) {
      const sheetRow = dataStart + r;
      const isHeader = ws.hasHeader && r === 0;
      s += '<row r="' + sheetRow + '">';
      for (let c = 0; c < colCount && c < ws.rows[r].length; c++) {
        const cell = ws.rows[r][c];
        const ref = XlsxWriter.colLetter(c) + sheetRow;
        const colKind = ws.columnKinds !== undefined && c < ws.columnKinds.length ? ws.columnKinds[c] : '';
        s += XlsxWriter.cellXml(cell, ref, isHeader, colKind);
      }
      s += '</row>';
    }
    s += '</sheetData>';

    // 合并单元格：网格合并 + 标题行合并
    const mergeRefs: string[] = [];
    if (ws.title.length > 0 && colCount > 1) {
      mergeRefs.push('A1:' + XlsxWriter.colLetter(colCount - 1) + '1');
    }
    for (const mg of ws.merges) {
      const r1 = mg.r1 + dataStart;
      const r2 = mg.r2 + dataStart;
      if (r1 !== r2 || mg.c1 !== mg.c2) {
        mergeRefs.push(XlsxWriter.colLetter(mg.c1) + r1 + ':' + XlsxWriter.colLetter(mg.c2) + r2);
      }
    }
    if (mergeRefs.length > 0) {
      s += '<mergeCells count="' + mergeRefs.length + '">';
      for (const ref of mergeRefs) {
        s += '<mergeCell ref="' + ref + '"/>';
      }
      s += '</mergeCells>';
    }

    s += '<pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/>';
    s += '</worksheet>';
    return s;
  }

  /** Excel 单元格文本上限（UTF-16 代码单元） */
  private static readonly MAX_CELL_TEXT: number = 32767;

  private static clip(text: string): string {
    return text.length > XlsxWriter.MAX_CELL_TEXT ? text.substring(0, XlsxWriter.MAX_CELL_TEXT) : text;
  }

  /**
   * 单元格 XML。
   * @param colKind 列语义类型：code / text 强制 inlineStr（证券编码保留前导 0）；
   *                datetime 强制 yyyy-mm-dd hh:mm:ss 样式（s=7）
   */
  private static cellXml(cell: SheetCell, ref: string, isHeader: boolean, colKind: string = ''): string {
    const text = XlsxWriter.clip(cell.text);
    if (isHeader) {
      if (text.length === 0) {
        return '<c r="' + ref + '" s="1"/>';
      }
      return '<c r="' + ref + '" s="1" t="inlineStr"><is><t xml:space="preserve">' + XlsxWriter.esc(text) + '</t></is></c>';
    }
    const forceText = colKind === 'code' || colKind === 'text';
    // 非有限数值（NaN/Infinity）不是合法的 OOXML 数值，退回为文本以保持文件可打开
    const finite = Number.isFinite(cell.num);
    if (cell.kind === 'number' && finite && !forceText) {
      const styleId = cell.percent ? 5 : 3;
      return '<c r="' + ref + '" s="' + styleId + '"><v>' + XlsxWriter.numStr(cell.num) + '</v></c>';
    }
    if (cell.kind === 'date' && finite && !forceText) {
      // 带时间部分（或 datetime 列）用 s=7 yyyy-mm-dd hh:mm:ss，否则 s=4 yyyy-mm-dd
      const withTime = colKind === 'datetime' || cell.hasTime === true || !Number.isInteger(cell.num);
      return '<c r="' + ref + '" s="' + (withTime ? 7 : 4) + '"><v>' + XlsxWriter.numStr(cell.num) + '</v></c>';
    }
    if (text.length === 0) {
      return '<c r="' + ref + '" s="2"/>';
    }
    return '<c r="' + ref + '" s="2" t="inlineStr"><is><t xml:space="preserve">' + XlsxWriter.esc(text) + '</t></is></c>';
  }

  // ------------------------------------------------------------------
  // 样式
  // ------------------------------------------------------------------

  private static stylesXml(): string {
    let x = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';
    x += '<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">';
    // ECMA-376 规定的元素顺序：numFmts → fonts → fills → borders → cellStyleXfs → cellXfs → cellStyles
    x += '<numFmts count="3">';
    x += '<numFmt numFmtId="164" formatCode="yyyy-mm-dd"/>';
    x += '<numFmt numFmtId="165" formatCode="0.00%"/>';
    x += '<numFmt numFmtId="166" formatCode="yyyy-mm-dd hh:mm:ss"/>';
    x += '</numFmts>';
    x += '<fonts count="3">';
    x += '<font><sz val="11"/><color rgb="FF000000"/><name val="Calibri"/><family val="2"/></font>';
    x += '<font><b/><sz val="11"/><color rgb="FF1F1F1F"/><name val="Calibri"/><family val="2"/></font>';
    x += '<font><b/><sz val="14"/><color rgb="FF0B57D0"/><name val="Calibri"/><family val="2"/></font>';
    x += '</fonts>';
    x += '<fills count="3">';
    x += '<fill><patternFill patternType="none"/></fill>';
    x += '<fill><patternFill patternType="gray125"/></fill>';
    x += '<fill><patternFill patternType="solid"><fgColor rgb="FFD3E3FD"/><bgColor indexed="64"/></patternFill></fill>';
    x += '</fills>';
    x += '<borders count="2">';
    x += '<border><left/><right/><top/><bottom/><diagonal/></border>';
    x += '<border><left style="thin"><color rgb="FFC4C7C5"/></left><right style="thin"><color rgb="FFC4C7C5"/></right><top style="thin"><color rgb="FFC4C7C5"/></top><bottom style="thin"><color rgb="FFC4C7C5"/></bottom><diagonal/></border>';
    x += '</borders>';
    x += '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>';
    x += '<cellXfs count="8">';
    x += '<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>';
    // 1 表头：加粗 + 填充 + 边框 + 居中
    x += '<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>';
    // 2 正文文本：边框
    x += '<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>';
    // 3 数字：右对齐
    x += '<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyNumberFormat="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>';
    // 4 日期：yyyy-mm-dd
    x += '<xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>';
    // 5 百分比：0.00%
    x += '<xf numFmtId="165" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>';
    // 6 标题：蓝色加粗大字
    x += '<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment vertical="center"/></xf>';
    // 7 日期时间：yyyy-mm-dd hh:mm:ss（v2.0，成交日期等带时间的列）
    x += '<xf numFmtId="166" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>';
    x += '</cellXfs>';
    x += '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>';
    x += '</styleSheet>';
    return x;
  }

  // ------------------------------------------------------------------
  // 工具
  // ------------------------------------------------------------------

  /** 最后一道防线：写出前保证工作表名合法且唯一（即使调用方未清洗） */
  private static validSheetNames(sheets: WorksheetSpec[]): WorksheetSpec[] {
    const used: string[] = []; // 小写比较：Excel 工作表名不区分大小写
    const out: WorksheetSpec[] = [];
    for (const ws of sheets) {
      let name = Geom.sanitizeSheetName(ws.name);
      if (used.indexOf(name.toLowerCase()) >= 0) {
        let i = 2;
        while (used.indexOf((name.substring(0, 31 - ('_' + i).length) + '_' + i).toLowerCase()) >= 0 && i < 1000) {
          i++;
        }
        const suffix = '_' + i;
        name = name.substring(0, 31 - suffix.length) + suffix;
      }
      used.push(name.toLowerCase());
      const copy: WorksheetSpec = {
        name: name, title: ws.title, hasHeader: ws.hasHeader, rows: ws.rows, merges: ws.merges, colCount: ws.colCount,
        columnKinds: ws.columnKinds
      };
      out.push(copy);
    }
    return out;
  }

  private static emptySheet(): WorksheetSpec[] {
    const emptyCell: SheetCell = { text: '', kind: 'text', num: 0, percent: false, conf: 1, lowConfidence: false };
    const row: SheetCell[] = [emptyCell];
    const ws: WorksheetSpec = { name: 'Sheet1', title: '', hasHeader: false, rows: [row], merges: [], colCount: 1 };
    return [ws];
  }

  private static esc(text: string): string {
    return text
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&apos;')
      // 控制字符（OOXML 不允许直接出现）
      .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '');
  }

  private static numStr(n: number): string {
    if (Number.isInteger(n) && Math.abs(n) < 1e15) {
      return String(n);
    }
    const fixed = Number(n.toFixed(10));
    return String(fixed);
  }

  private static colLetter(index: number): string {
    let n = index;
    let out = '';
    do {
      out = String.fromCharCode(65 + (n % 26)) + out;
      n = Math.floor(n / 26) - 1;
    } while (n >= 0);
    return out;
  }

  private static columnWidths(ws: WorksheetSpec): number[] {
    const colCount = Math.max(1, ws.colCount, ws.rows.length > 0 ? ws.rows[0].length : 1);
    const maxLens: number[] = [];
    for (let c = 0; c < colCount; c++) {
      maxLens.push(6);
    }
    // 表头与数据计入列宽
    for (let r = 0; r < ws.rows.length; r++) {
      for (let c = 0; c < ws.rows[r].length && c < colCount; c++) {
        const len = XlsxWriter.visualWidth(ws.rows[r][c].text);
        if (len > maxLens[c]) {
          maxLens[c] = len;
        }
      }
    }
    const widths: number[] = [];
    for (let c = 0; c < colCount; c++) {
      const w = Math.max(8, Math.min(50, maxLens[c] + 3));
      widths.push(Math.round(w * 100) / 100);
    }
    return widths;
  }

  private static visualWidth(text: string): number {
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

  private static bytes(text: string): Uint8Array {
    return Utf8.encode(text);
  }
}

/**
 * XLSX 健壮性集成测试：特殊字符、超长文本、非法数值、工作表名约束、空网格、大数据量性能，
 * 产物全部交给独立 Python 验证器（zipfile + xml.etree + openpyxl）交叉校验。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { XlsxWriter } from '../.core/xlsx/XlsxWriter.ts';
import { MultiImagePlanner } from '../.core/table/MultiImagePlanner.ts';
import { Geom } from '../.core/util/Geom.ts';
import { zipReadDirectory, zipReadEntry } from '../.core/xlsx/ZipWriter.ts';
import type { SheetCell, TableGrid, WorkbookSpec, WorksheetSpec } from '../.core/model/Types.ts';

function sc(text: string): SheetCell {
  return { text, kind: 'text', num: 0, percent: false, conf: 1, lowConfidence: false };
}

function numCell(v: number, percent = false): SheetCell {
  return { text: '', kind: 'number', num: v, percent, conf: 1, lowConfidence: false };
}

function ws(name: string, rows: SheetCell[][]): WorksheetSpec {
  return { name, title: '', hasHeader: false, rows, merges: [], colCount: rows[0].length };
}

function outDir(): string {
  const d = path.join(process.cwd(), 'tests/out');
  fs.mkdirSync(d, { recursive: true });
  return d;
}

function pyVerify(file: string): string {
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--strict', file], { encoding: 'utf8' });
  console.log(py.stdout);
  assert.equal(py.status, 0, '独立验证失败:\n' + py.stdout + py.stderr);
  return py.stdout;
}

function pyValues(file: string): Record<string, Record<string, string | number>> {
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--dump-values', file], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  assert.equal(py.status, 0, py.stderr);
  return JSON.parse(py.stdout) as Record<string, Record<string, string | number>>;
}

test('特殊字符、换行、超长文本：XML 转义正确且可被独立解析器原样读回', () => {
  const special = `A&B <tag> "q" 'a' &lt;已转义?`;
  const multiline = '第一行\n第二行';
  const long10k = '长'.repeat(10000);
  const overLimit = 'X'.repeat(40000); // 超过 Excel 32767 上限 → 写出时截断
  const wb: WorkbookSpec = {
    fileName: 'robust.xlsx',
    sheets: [ws('健壮性', [[sc(special), sc(multiline), sc(long10k), sc(overLimit)]])],
    warnings: []
  };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const dir = zipReadDirectory(bytes);
  const sheet1 = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/worksheets/sheet1.xml')));
  assert.ok(!sheet1.includes('<tag>'), '原始尖括号不得泄漏为 XML 标记');
  assert.ok(sheet1.includes('&amp;B &lt;tag&gt; &quot;q&quot; &apos;a&apos; &amp;lt;已转义?'));
  assert.ok(!sheet1.includes('NaN'), '不得出现非法数值 NaN');

  const file = path.join(outDir(), 'robust.xlsx');
  fs.writeFileSync(file, bytes);
  pyVerify(file);
  const values = pyValues(file)['健壮性'];
  assert.equal(values['A1'], special);
  assert.equal(values['B1'], multiline, '换行原样保留');
  assert.equal((values['C1'] as string).length, 10000);
  assert.equal((values['D1'] as string).length, 32767, '超限文本截断到 Excel 上限');
});

test('非有限数值（NaN/Infinity）退回文本，不产生非法 <v>', () => {
  const nanCell: SheetCell = { text: 'NaN原文', kind: 'number', num: Number.NaN, percent: false, conf: 1, lowConfidence: false };
  const infCell: SheetCell = { text: 'Infinity', kind: 'date', num: Number.POSITIVE_INFINITY, percent: false, conf: 1, lowConfidence: false };
  const wb: WorkbookSpec = { fileName: 'nonfinite.xlsx', sheets: [ws('t', [[nanCell, infCell, numCell(1.5)]])], warnings: [] };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const dir = zipReadDirectory(bytes);
  const sheet1 = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/worksheets/sheet1.xml')));
  assert.ok(!/<v>NaN<\/v>/.test(sheet1));
  assert.ok(!/<v>Infinity<\/v>/.test(sheet1));
  assert.ok(sheet1.includes('<v>1.5</v>'));
  const file = path.join(outDir(), 'nonfinite.xlsx');
  fs.writeFileSync(file, bytes);
  pyVerify(file);
  assert.equal(pyValues(file)['t']['A1'], 'NaN原文');
});

test('工作表名约束：超长/非法字符/重复/单引号/保留名 全部被清洗并保持唯一', () => {
  const grid: TableGrid = {
    rowCount: 1, colCount: 1, hasHeader: false, title: '', mode: 'flow', warnings: [],
    cells: [{ row: 0, col: 0, rowSpan: 1, colSpan: 1, text: 'v', conf: 1, lowConfidence: false }]
  };
  const names = [
    'IMG_20240101_123456789_这是一个非常非常长的图片文件名.jpg', // > 31
    'a/b[c]:d?e*f\\g', // 非法字符
    'a/b[c]:d?e*f\\g', // 清洗后重复
    "'quoted name'",
    'History',
    '   ',
    'sheet', 'SHEET' // 大小写不同的重复
  ];
  const [wb] = MultiImagePlanner.plan(new Array(names.length).fill(grid), names, { mode: 'perImageSheets', baseName: '约束' });
  const sheetNames = wb.sheets.map(s => s.name);
  assert.ok(sheetNames.every(n => n.length <= 31 && n.length > 0), sheetNames.join(','));
  assert.ok(sheetNames.every(n => !/[\[\]:*?/\\]/.test(n) && n === n.trim() && !n.startsWith("'")), sheetNames.join(','));
  const lower = sheetNames.map(n => n.toLowerCase());
  assert.equal(new Set(lower).size, sheetNames.length, '去重后不得重名（不区分大小写）');
  assert.ok(!lower.includes('history'));
  assert.equal(sheetNames[2].length <= 31, true);
  assert.ok(sheetNames[2].endsWith('_2'), '重复名追加 _2: ' + sheetNames[2]);
  assert.equal(Geom.sanitizeSheetName('x'.repeat(40)).length, 31);
  assert.equal(Geom.sanitizeSheetName("'''"), 'Sheet');

  const file = path.join(outDir(), 'robust_names.xlsx');
  fs.writeFileSync(file, XlsxWriter.buildWorkbook(wb));
  const out = pyVerify(file);
  assert.ok(out.includes('1/1'), out);
});

test('写出层最后一道防线：调用方传入非法工作表名也会被修正', () => {
  const wb: WorkbookSpec = {
    fileName: 'defensive.xlsx',
    sheets: [ws('bad/name[1]', [[sc('a')]]), ws('bad/name[1]', [[sc('b')]]), ws('', [[sc('c')]])],
    warnings: []
  };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const dir = zipReadDirectory(bytes);
  const wbXml = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/workbook.xml')));
  assert.ok(!wbXml.includes('bad/name'), wbXml);
  const file = path.join(outDir(), 'defensive.xlsx');
  fs.writeFileSync(file, bytes);
  pyVerify(file);
});

test('空网格导出：生成合法的空工作簿', () => {
  const empty: TableGrid = { rowCount: 0, colCount: 0, hasHeader: false, title: '', mode: 'flow', warnings: [], cells: [] };
  const [wb] = MultiImagePlanner.plan([empty], ['空表'], { mode: 'perImageSheets', baseName: '空' });
  const file = path.join(outDir(), 'empty.xlsx');
  fs.writeFileSync(file, XlsxWriter.buildWorkbook(wb));
  pyVerify(file);
});

test('大数据量：2000 行 × 30 列（6 万单元格）在合理时间内生成且通过验证', () => {
  const rows: SheetCell[][] = [];
  for (let r = 0; r < 2000; r++) {
    const row: SheetCell[] = [];
    for (let c = 0; c < 30; c++) {
      row.push((r + c) % 3 === 0 ? sc('文本' + r + '_' + c) : numCell(r * 30 + c + 0.5, (r + c) % 5 === 0));
    }
    rows.push(row);
  }
  const wb: WorkbookSpec = { fileName: 'large.xlsx', sheets: [ws('大数据', rows)], warnings: [] };
  const t0 = process.hrtime.bigint();
  const bytes = XlsxWriter.buildWorkbook(wb);
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  console.log(`[PERF] 60000 单元格 XLSX 生成耗时 ${ms.toFixed(1)} ms，体积 ${(bytes.length / 1024).toFixed(0)} KB`);
  assert.ok(ms < 15000, `生成耗时过长: ${ms.toFixed(0)} ms`);
  assert.ok(bytes.length > 100000);
  const file = path.join(outDir(), 'large.xlsx');
  fs.writeFileSync(file, bytes);
  const out = pyVerify(file);
  assert.ok(out.includes('单元格总数=60000'), out);
  const values = pyValues(file)['大数据'];
  assert.equal(Object.keys(values).length, 60000);
  assert.equal(values['A1'], '文本0_0');
  assert.equal(values['AC2000'], 59998.5);
  assert.equal(values['AD2000'], '文本1999_29');
});

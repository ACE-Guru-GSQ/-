import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { crc32, zipReadDirectory, zipReadEntry } from '../.core/xlsx/ZipWriter.ts';
import { XlsxWriter } from '../.core/xlsx/XlsxWriter.ts';
import type { SheetCell, WorkbookSpec, WorksheetSpec } from '../.core/model/Types.ts';

function sc(text: string): SheetCell {
  return { text: text, kind: 'text', num: 0, percent: false, conf: 1, lowConfidence: false };
}

function num(v: number, percent = false): SheetCell {
  return { text: '', kind: 'number', num: v, percent: percent, conf: 1, lowConfidence: false };
}

function date(v: number): SheetCell {
  return { text: '', kind: 'date', num: v, percent: false, conf: 1, lowConfidence: false };
}

function spec(): WorksheetSpec {
  const rows: SheetCell[][] = [
    [sc('姓名'), sc('入职日期'), sc('奖金率'), sc('月薪')],
    [sc('张三'), date(45296), num(0.15, true), num(12000)],
    [sc('李四'), date(45359), num(0.2, true), num(9800.5)],
    [sc('王五'), sc(''), sc(''), num(7000)] // 空白单元格
  ];
  return {
    name: '员工表',
    title: '员工信息统计',
    hasHeader: true,
    rows: rows,
    merges: [{ r1: 2, c1: 0, r2: 2, c2: 1 }],
    colCount: 4
  };
}

test('CRC32 已知向量', () => {
  const data = new TextEncoder().encode('123456789');
  assert.equal(crc32(data), 0xCBF43926);
});

test('XLSX 包结构与内容', () => {
  const wb: WorkbookSpec = { fileName: 'basic.xlsx', sheets: [spec()], warnings: [] };
  const bytes = XlsxWriter.buildWorkbook(wb);
  assert.ok(bytes.length > 0);
  // ZIP 头签名
  assert.equal(bytes[0], 0x50);
  assert.equal(bytes[1], 0x4B);

  const dir = zipReadDirectory(bytes);
  const names = dir.map(d => d.name);
  for (const required of ['[Content_Types].xml', '_rels/.rels', 'xl/workbook.xml', 'xl/_rels/workbook.xml.rels', 'xl/styles.xml', 'xl/worksheets/sheet1.xml', 'docProps/core.xml']) {
    assert.ok(names.includes(required), '缺少部件: ' + required);
  }

  const sheet1 = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/worksheets/sheet1.xml')));
  // inlineStr 中文
  assert.ok(sheet1.includes('t="inlineStr"'));
  assert.ok(sheet1.includes('张三'));
  assert.ok(sheet1.includes('员工信息统计'));
  // 数字与日期序列
  assert.ok(sheet1.includes('<v>12000</v>'));
  assert.ok(sheet1.includes('<v>45296</v>'));
  assert.ok(sheet1.includes('<v>9800.5</v>'));
  // 百分比样式引用（s="5"）
  assert.ok(sheet1.includes('s="5"'));
  // 行布局：第 1 行标题、第 2 行表头（rows[0]）、第 3 行起数据；不得出现多余空行
  assert.ok(sheet1.includes('<row r="2">'), '表头应位于第 2 行');
  assert.ok(!/<row r="2">\s*<\/row>/.test(sheet1), '表头行不得为空白');
  // 合并单元格：网格合并（rows[2] → 第 4 行）+ 标题行合并
  assert.ok(sheet1.includes('<mergeCells count="2">'));
  assert.ok(sheet1.includes('A4:B4'));
  assert.ok(sheet1.includes('A1:D1'));

  const styles = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/styles.xml')));
  assert.ok(styles.includes('formatCode="yyyy-mm-dd"'));
  assert.ok(styles.includes('formatCode="0.00%"'));

  const wbXml = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/workbook.xml')));
  assert.ok(wbXml.includes('name="员工表"'));

  // 所有条目均可完整读取（隐含 CRC 与长度自洽）
  for (const info of dir) {
    const data = zipReadEntry(bytes, info);
    assert.equal(data.length, info.size, '条目长度不一致: ' + info.name);
  }
});

test('多工作表工作簿', () => {
  const ws2: WorksheetSpec = {
    name: '第二表',
    title: '',
    hasHeader: false,
    rows: [[sc('只此一格')]],
    merges: [],
    colCount: 1
  };
  const wb: WorkbookSpec = { fileName: 'multi.xlsx', sheets: [spec(), ws2], warnings: [] };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const dir = zipReadDirectory(bytes);
  assert.ok(dir.some(d => d.name === 'xl/worksheets/sheet2.xml'));
  const wbXml = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/workbook.xml')));
  assert.ok(wbXml.includes('name="第二表"'));
});

test('写出文件供独立 Python 验证器交叉校验', () => {
  const wb: WorkbookSpec = { fileName: 'basic.xlsx', sheets: [spec()], warnings: [] };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const outDir = path.join(process.cwd(), 'tests/out');
  fs.mkdirSync(outDir, { recursive: true });
  fs.writeFileSync(path.join(outDir, 'basic.xlsx'), bytes);
  assert.ok(fs.existsSync(path.join(outDir, 'basic.xlsx')));
});

// ---- 最终审计补充：OOXML 结构合规 ----
test('styles.xml 元素顺序符合 ECMA-376 且不引用缺失的 theme', () => {
  const wb: WorkbookSpec = { fileName: 'basic.xlsx', sheets: [spec()], warnings: [] };
  const bytes = XlsxWriter.buildWorkbook(wb);
  const dir = zipReadDirectory(bytes);
  const styles = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/styles.xml')));
  const order = ['<numFmts', '<fonts', '<fills', '<borders', '<cellStyleXfs', '<cellXfs', '<cellStyles'];
  let last = -1;
  for (const tag of order) {
    const idx = styles.indexOf(tag);
    assert.ok(idx > last, `${tag} 必须按规范顺序出现`);
    last = idx;
  }
  assert.ok(!styles.includes('theme='), '未打包 theme1.xml 时不得引用 theme 颜色');
});

test('无标题时表头位于第 1 行且合并区域与 openpyxl 读出的一致', () => {
  const s1 = spec();
  const noTitle: WorksheetSpec = { name: '无标题', title: '', hasHeader: true, rows: s1.rows, merges: s1.merges, colCount: s1.colCount };
  const bytes = XlsxWriter.buildWorkbook({ fileName: 'notitle.xlsx', sheets: [noTitle], warnings: [] });
  const dir = zipReadDirectory(bytes);
  const sheet1 = new TextDecoder().decode(zipReadEntry(bytes, dir.find(d => d.name === 'xl/worksheets/sheet1.xml')));
  assert.ok(sheet1.includes('<row r="1"><c r="A1" s="1"'), '表头应在第 1 行');
  assert.ok(sheet1.includes('A3:B3'), 'rows[2] → 第 3 行');
  const file = path.join(process.cwd(), 'tests/out/notitle.xlsx');
  fs.writeFileSync(file, bytes);
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--dump-merges', file], { encoding: 'utf8' });
  assert.equal(py.status, 0, py.stderr);
  assert.deepEqual(JSON.parse(py.stdout)['无标题'], ['A3:B3']);
});

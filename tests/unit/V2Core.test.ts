/**
 * v2.0 核心链路测试：券商模板分支接入识别决策 → 列类型强制 → XLSX 日期时间样式 / 强制文本 →
 * 复核队列（去重 / 导出门禁）→ 历史持久化 → CSV 附加导出。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { RecognitionLogic } from '../.core/ocr/RecognitionLogic.ts';
import { DateTimeParser } from '../.core/text/DateTimeParser.ts';
import { ValueParser } from '../.core/text/ValueParser.ts';
import { GridConverter } from '../.core/table/GridConverter.ts';
import { MultiImagePlanner } from '../.core/table/MultiImagePlanner.ts';
import { ReviewOps } from '../.core/table/ReviewOps.ts';
import { HistoryCodec } from '../.core/history/HistoryCodec.ts';
import { EditOps } from '../.core/table/EditOps.ts';
import { XlsxWriter } from '../.core/xlsx/XlsxWriter.ts';
import { CsvWriter } from '../.core/xlsx/CsvWriter.ts';
import { zipReadDirectory, zipReadEntry } from '../.core/xlsx/ZipWriter.ts';
import type { OcrPageResult, TableGrid, TextItem } from '../.core/model/Types.ts';

function item(text: string, x0: number, y0: number, x1: number, y1: number, conf = 1): TextItem {
  return { text, box: { x0, y0, x1, y1 }, conf };
}

function ocr(items: TextItem[]): OcrPageResult {
  return { items, engine: 'test-double', fullText: items.map(i => i.text).join('\n'), pageWidth: 1200, pageHeight: 600, degraded: false, warnings: [] };
}

/** 规格样例截图（无表头卡片 + 表头版式混合的长截图） */
function brokerPage(): TextItem[] {
  const items: TextItem[] = [];
  const header = ['成交日期', '证券代码', '证券名称', '买卖标志', '成交数量', '成交价格', '成交金额'];
  const colX = [40, 200, 340, 500, 640, 780, 920];
  header.forEach((t, c) => items.push(item(t, colX[c], 100, colX[c] + 90, 130)));
  const rows = [
    ['2026-12-11 09:35:24', '601318', '中国平安', '卖出', '100', '32.6', '3,260.00'],
    ['2026-12-11 09:36:10', '000001', '平安银行', '买入', '30 4', '2', '608']
  ];
  rows.forEach((r, i) => r.forEach((t, c) => items.push(item(t, colX[c], 150 + i * 50, colX[c] + 90, 180 + i * 50))));
  items.push(item('合计', 40, 260, 130, 290));
  items.push(item('3,868.00', 920, 260, 1010, 290));
  return items;
}

test('决策入口：券商成交列表走模板分支（mode=template），普通表格不受影响', () => {
  const page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600);
  assert.equal(page.mode, 'template');
  const grid = page.grid;
  assert.equal(grid.rowCount, 3);
  assert.deepEqual(grid.columnKinds, ['datetime', 'text', 'code', 'number', 'number', 'number']);
  assert.ok(page.warnings.some(w => w.indexOf('预设') >= 0));
  // 关闭模板分支 → 回退几何算法
  const off = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600, { template: false });
  assert.notEqual(off.mode, 'template');
  // 普通表格仍为无框模式
  const plain = RecognitionLogic.buildPageGrid(ocr([item('姓名', 50, 100, 150, 130), item('数量', 400, 100, 500, 130), item('张三', 50, 145, 140, 175), item('10', 400, 145, 460, 175)]), { xs: [], ys: [] }, 1000, 500);
  assert.equal(plain.mode, 'flow');
});

test('决策入口：模板分支优先于端侧模型；模型异常 / 空结果回退几何算法', () => {
  let called = 0;
  const model = (): TableGrid | null => {
    called++;
    return null;
  };
  const page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600, { model: model });
  assert.equal(page.mode, 'template');
  assert.equal(called, 0, '模板命中后不再调用模型');
  const throwing = (): TableGrid | null => {
    throw new Error('model failed');
  };
  const fallback = RecognitionLogic.buildPageGrid(ocr([item('姓名', 50, 100, 150, 130), item('数量', 400, 100, 500, 130), item('张三', 50, 145, 140, 175), item('10', 400, 145, 460, 175)]), { xs: [], ys: [] }, 1000, 500, { model: throwing });
  assert.equal(fallback.mode, 'flow');
  const good = (): TableGrid => ({ rowCount: 1, colCount: 1, cells: [{ row: 0, col: 0, rowSpan: 1, colSpan: 1, text: '模型', conf: 1, lowConfidence: false }], hasHeader: false, title: '', mode: 'flow', warnings: [] });
  const modelPage = RecognitionLogic.buildPageGrid(ocr([item('甲', 50, 100, 150, 130), item('乙', 400, 100, 500, 130)]), { xs: [], ys: [] }, 1000, 500, { model: good });
  assert.equal(modelPage.mode, 'model');
});

test('DateTimeParser：美式日期 + AM/PM、缺年份推断、非法日期', () => {
  const am = DateTimeParser.parse('12/11/2026 9:35:24 AM', 2027, 1, 2);
  assert.ok(am !== null);
  assert.equal(am.text, '2026-12-11 09:35:24');
  const pm = DateTimeParser.parse('12/11/2026 1:05 PM', 2027, 1, 2);
  assert.equal(pm !== null ? pm.text : '', '2026-12-11 13:05:00');
  const midnight = DateTimeParser.parse('12/11/2026 12:05 AM', 2027, 1, 2);
  assert.equal(midnight !== null ? midnight.text : '', '2026-12-11 00:05:00');
  const noYear = DateTimeParser.parse('12-28 09:35', 2027, 1, 2);
  assert.equal(noYear !== null ? noYear.text : '', '2026-12-28 09:35:00');
  assert.equal(noYear !== null ? noYear.yearInferred : false, true);
  const future = DateTimeParser.parse('01-05 09:35', 2027, 1, 2);
  assert.equal(future !== null ? future.year : 0, 2026, '晚于参考日期 → 上一年');
  assert.equal(DateTimeParser.parse('2026-02-30', 2027, 1, 2), null);
  assert.equal(DateTimeParser.parse('25:00', 2027, 1, 2), null);
  assert.equal(DateTimeParser.parse('hello', 2027, 1, 2), null);
  assert.equal(DateTimeParser.parseTimeOnly('9:35') !== null, true);
  // Excel 序列与 ValueParser 一致
  const d = DateTimeParser.parse('2026-12-11', 2027, 1, 2);
  assert.equal(d !== null ? d.serial : 0, ValueParser.serialOf(2026, 12, 11));
});

test('ValueParser.parseWithTime：M/D/YYYY H:MM 识别为带时间的日期时间', () => {
  const p = ValueParser.parseWithTime('12/11/2026 9:35');
  assert.equal(p.kind, 'date');
  assert.equal(p.hasTime, true);
  assert.equal(p.num, ValueParser.serialOf(2026, 12, 11) + 9 * 3600 / 86400 + 35 * 60 / 86400);
});

test('XlsxWriter：datetime 列用 yyyy-mm-dd hh:mm:ss（s=7），编码列强制 inlineStr 文本', () => {
  const page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600);
  const ws = GridConverter.toWorksheet(page.grid, '成交', { referenceYear: 2027, referenceMonth: 1, referenceDay: 2 });
  const wb = XlsxWriter.buildWorkbook({ fileName: 'broker.xlsx', sheets: [ws], warnings: [] });
  const dir = zipReadDirectory(wb);
  const sheet1 = new TextDecoder().decode(zipReadEntry(wb, dir.find(d => d.name === 'xl/worksheets/sheet1.xml')));
  const styles = new TextDecoder().decode(zipReadEntry(wb, dir.find(d => d.name === 'xl/styles.xml')));
  assert.ok(styles.includes('numFmtId="166" formatCode="yyyy-mm-dd hh:mm:ss"'));
  assert.ok(styles.includes('<cellXfs count="8">'));
  assert.ok(/<c r="A2" s="7"><v>/.test(sheet1), '成交日期为 s=7 日期时间样式');
  assert.ok(sheet1.includes('t="inlineStr"><is><t xml:space="preserve">000001</t></is>'), '证券编码强制文本，前导 0 保留');
  assert.ok(!/<c r="C3"[^>]*><v>1<\/v><\/c>/.test(sheet1), '编码不得被写成数值 1');
  assert.ok(/<c r="E2" s="3"><v>-100<\/v><\/c>/.test(sheet1), '卖出数量带负号并保持数值');
  assert.ok(/<c r="E3" s="3"><v>304<\/v><\/c>/.test(sheet1), '买入数量为正');
  assert.ok(/<c r="D2" s="3"><v>32.6<\/v><\/c>/.test(sheet1), "价格为数值");
  fs.mkdirSync(path.join(process.cwd(), 'tests/out'), { recursive: true });
  fs.writeFileSync(path.join(process.cwd(), 'tests/out/broker.xlsx'), wb);
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--dump-values', path.join(process.cwd(), 'tests/out/broker.xlsx')], { encoding: 'utf8' });
  assert.equal(py.status, 0, py.stderr);
  const values = JSON.parse(py.stdout)['成交'];
  assert.equal(values['C3'], '000001', '独立解析器读出文本 000001');
  assert.equal(values['E2'], -100);
  assert.ok(typeof values['A2'] === 'number' && values['A2'] > 46000, '日期为数值序列');
});

test('GridConverter：duplicate 行默认不导出，includeDuplicateRows 时保留', () => {
  const page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600);
  const grid = page.grid;
  // 复制第 1 行为重复行
  const dupCells = grid.cells.filter(c => c.row === 1).map(c => Object.assign({}, c, { row: 3, review: 'duplicate' }));
  grid.cells = grid.cells.concat(dupCells);
  grid.rowCount = 4;
  const skipped = GridConverter.toWorksheet(grid, 'a');
  assert.equal(skipped.rows.length, 3);
  const kept = GridConverter.toWorksheet(grid, 'a', { includeDuplicateRows: true });
  assert.equal(kept.rows.length, 4);
  assert.equal(ReviewOps.counts(grid).duplicate, 1);
});

test('ReviewOps：跨网格去重与列冲突导出门禁', () => {
  const g1 = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600).grid;
  const g2 = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600).grid;
  const r = ReviewOps.dedupAcrossGrids([g1, g2]);
  assert.equal(r.duplicates, 2);
  assert.equal(ReviewOps.rowState(r.grids[1], 1), 'duplicate');
  assert.equal(ReviewOps.rowState(r.grids[0], 1), 'ok');
  const planned = MultiImagePlanner.plan([g1, g2], ['a', 'b'], { mode: 'mergedSheet', baseName: 'x' });
  const merged = planned[0].sheets[0];
  assert.equal(merged.rows.length, 3, '合并表：表头 + 2 条，重复行与第 2 张表头被剔除');
  assert.ok(planned[0].warnings.some(w => w.indexOf('去重') >= 0));
  assert.deepEqual(ReviewOps.exportBlockers([g1]), []);
  const conflicted: TableGrid = Object.assign({}, g1, { conflicts: [{ field: 'datetime', candidates: ['日期', '时间'] }] });
  const blockers = ReviewOps.exportBlockers([conflicted]);
  assert.equal(blockers.length, 1);
  assert.ok(blockers[0].indexOf('日期 / 时间') >= 0);
  const resolved = ReviewOps.resolveConflict(conflicted, 'datetime', '时间');
  assert.deepEqual(resolved.grid.conflicts, []);
  assert.deepEqual(resolved.selected, { field: 'datetime', candidates: ['时间'] });
});

test('HistoryCodec：模板网格的 mode / columnKinds / 复核状态 / 方向可往返', () => {
  const grid = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600).grid;
  const json = HistoryCodec.serialize({
    meta: { id: '00000000-0000-0000-0000-000000000001', name: 't', createdAt: 0, imageCount: 1, sheetCount: 1, hasXlsx: false },
    grids: [grid], names: ['a'], degraded: [false], sourcePaths: [''], thumbPaths: [''], warnings: [], colWidths: []
  });
  const back = HistoryCodec.deserialize(json);
  assert.ok(back !== null);
  const g = back !== null ? back.grids[0] : RecognitionLogic.emptyGrid();
  assert.equal(g.mode, 'template');
  assert.equal(g.templateId, 'broker_trades_v1');
  assert.deepEqual(g.columnKinds, ['datetime', 'text', 'code', 'number', 'number', 'number']);
  const first = g.cells.find(c => c.row === 1 && c.col === 0);
  assert.equal(first !== undefined ? first.review : '', 'ok');
  assert.equal(first !== undefined ? first.direction : '', 'SELL');
  // 旧数据（无模板字段）仍可读取
  const legacy = HistoryCodec.deserialize('{"meta":{"id":"00000000-0000-0000-0000-000000000001","name":"t","createdAt":0,"imageCount":1,"sheetCount":1,"hasXlsx":false},"grids":[{"rowCount":1,"colCount":1,"cells":[{"row":0,"col":0,"text":"x","conf":1}],"mode":"lines"}]}');
  assert.ok(legacy !== null);
  assert.equal(legacy !== null ? legacy.grids[0].mode : '', 'lines');
});

test('EditOps：人工修正单元格后复核状态回到 ok；克隆保留元数据', () => {
  const grid = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600).grid;
  const edited = EditOps.setCellText(grid, 1, 5, '33');
  const cell = edited.cells.find(c => c.row === 1 && c.col === 5);
  assert.equal(cell !== undefined ? cell.review : '', 'ok');
  const clone = EditOps.clone(grid);
  assert.equal(clone.templateId, 'broker_trades_v1');
  assert.equal(clone.cells.find(c => c.row === 1 && c.col === 0) !== undefined ? clone.cells.find(c => c.row === 1 && c.col === 0)!.direction : '', 'SELL');
});

test('CsvWriter：UTF-8 BOM、RFC 4180 转义、数值与日期文本', () => {
  const page = RecognitionLogic.buildPageGrid(ocr(brokerPage()), { xs: [], ys: [] }, 1200, 600);
  const ws = GridConverter.toWorksheet(page.grid, '成交', { referenceYear: 2027, referenceMonth: 1, referenceDay: 2 });
  const sheets = CsvWriter.buildSheets({ fileName: 'b', sheets: [ws], warnings: [] });
  assert.equal(sheets[0].data[0], 0xEF);
  const text = new TextDecoder().decode(sheets[0].data);
  const lines = text.replace(/^\uFEFF/, '').split('\r\n');
  assert.equal(lines[0], '成交日期,证券名称,证券编码,价格,数量,成交额');
  assert.equal(lines[1], '2026-12-11 09:35:24,中国平安,601318,32.6,-100,3260');
  assert.equal(lines[2], '2026-12-11 09:36:10,平安银行,000001,2,304,608');
  assert.equal(CsvWriter.escape('a,b'), '"a,b"');
  assert.equal(CsvWriter.escape('say "hi"'), '"say ""hi"""');
  assert.equal(CsvWriter.escape('plain'), 'plain');
});

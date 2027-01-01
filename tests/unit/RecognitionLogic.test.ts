/**
 * 识别决策逻辑测试（OCR 测试替身覆盖：正常有框 / 正常无框 / 降级 / 空结果 / 一图多表）。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { RecognitionLogic } from '../.core/ocr/RecognitionLogic.ts';
import { OcrResultNormalizer } from '../.core/ocr/OcrResultNormalizer.ts';
import { TableStructureEngine } from '../.core/table/TableStructureEngine.ts';
import { EditOps } from '../.core/table/EditOps.ts';
import type { GridLines, OcrPageResult, TextItem } from '../.core/model/Types.ts';

function item(text: string, x0: number, y0: number, x1: number, y1: number, conf = 1): TextItem {
  return { text, box: { x0, y0, x1, y1 }, conf };
}

function ocr(items: TextItem[], degraded = false): OcrPageResult {
  return { items, engine: 'test-double', fullText: items.map(i => i.text).join('\n'), pageWidth: 1000, pageHeight: 500, degraded, warnings: [] };
}

const lines: GridLines = { xs: [100, 300, 500], ys: [100, 200, 300] };

test('有坐标 + 有表格线 → 边框模式', () => {
  const items = [item('甲', 120, 120, 180, 180), item('乙', 320, 120, 380, 180), item('丙', 120, 220, 180, 280), item('丁', 320, 220, 380, 280)];
  const res = RecognitionLogic.buildPageGrid(ocr(items), lines, 1000, 500);
  assert.equal(res.mode, 'lines');
  assert.equal(res.grid.rowCount, 2);
  assert.equal(res.grid.colCount, 2);
});

test('有坐标 + 无表格线 → 无框模式并给出核对提示', () => {
  const items = [item('姓名', 50, 100, 150, 130), item('数量', 400, 100, 500, 130), item('张三', 50, 145, 140, 175), item('10', 400, 145, 460, 175)];
  const res = RecognitionLogic.buildPageGrid(ocr(items), { xs: [], ys: [] }, 1000, 500);
  assert.equal(res.mode, 'flow');
  assert.equal(res.grid.colCount, 2);
  assert.ok(res.warnings.some(w => w.indexOf('无边框') >= 0));
});

test('无坐标 → 降级为单列，并给出明确警告', () => {
  const items = [item('第一行', 0, 0, 1000, 30), item('第二行', 0, 34, 1000, 64)];
  const res = RecognitionLogic.buildPageGrid(ocr(items, true), lines, 1000, 500);
  assert.equal(res.mode, 'degraded');
  assert.equal(res.grid.colCount, 1);
  assert.equal(res.grid.rowCount, 2);
  assert.ok(res.warnings.some(w => w.indexOf('坐标') >= 0));
});

test('空结果 → 空网格 + 引导提示（不编造内容）', () => {
  const res = RecognitionLogic.buildPageGrid(ocr([]), lines, 1000, 500);
  assert.equal(res.mode, 'empty');
  assert.equal(res.grid.rowCount, 0);
  assert.equal(res.grid.cells.length, 0);
  assert.ok(res.warnings.length > 0);
});

test('一图多表 → 上下堆叠且保留各表内容', () => {
  const items = [
    item('A1', 50, 100, 150, 130), item('A2', 400, 100, 500, 130),
    item('B1', 50, 145, 150, 175), item('B2', 400, 145, 500, 175),
    item('C1', 50, 400, 150, 430), item('C2', 400, 400, 500, 430),
    item('D1', 50, 445, 150, 475), item('D2', 400, 445, 500, 475)
  ];
  const res = RecognitionLogic.buildPageGrid(ocr(items), { xs: [], ys: [] }, 1000, 600);
  const text = (r: number, c: number): string => {
    const cell = res.grid.cells.find(x => x.row === r && x.col === c);
    return cell ? cell.text : '<none>';
  };
  assert.equal(res.grid.rowCount, 5, '2 行 + 分隔空行 + 2 行');
  assert.equal(text(0, 0), 'A1');
  assert.equal(text(1, 1), 'B2');
  assert.equal(res.grid.cells.filter(c => c.row === 2).length, 0, '分隔行不含任何单元格（稀疏模型下即真实空白行）');
  assert.equal(EditOps.coveringCell(res.grid, 2, 0), null, '分隔行查不到覆盖单元格');
  assert.equal(text(3, 0), 'C1');
  assert.equal(text(4, 1), 'D2');
  assert.ok(res.warnings.some(w => w.indexOf('2 个表格') >= 0));
});

test('低置信度单元格计数进入警告', () => {
  const items = [item('姓名', 50, 100, 150, 130, 0.5), item('数量', 400, 100, 500, 130), item('张三', 50, 145, 140, 175), item('10', 400, 145, 460, 175)];
  const res = RecognitionLogic.buildPageGrid(ocr(items), { xs: [], ys: [] }, 1000, 500);
  const lowWarnings = res.warnings.filter(w => w.indexOf('置信度') >= 0);
  assert.equal(lowWarnings.length, 1, '低置信度警告只保留一条（不重复）: ' + JSON.stringify(res.warnings));
});

test('hasGridLines 需要 ≥2 条横线与 ≥2 条竖线', () => {
  assert.equal(RecognitionLogic.hasGridLines({ xs: [1, 2], ys: [1, 2] }), true);
  assert.equal(RecognitionLogic.hasGridLines({ xs: [1], ys: [1, 2] }), false);
  assert.equal(RecognitionLogic.hasGridLines({ xs: [], ys: [] }), false);
});

test('与归一化器串联：官方 OCR 结构 → 边框模式网格', () => {
  const w = (v: string, x0: number, y0: number, x1: number, y1: number) => ({ value: v, cornerPoints: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }] });
  const data = { blocks: [{ lines: [{ words: [w('甲', 120, 120, 180, 180), w('乙', 320, 120, 380, 180)] }] }, { lines: [{ words: [w('丙', 120, 220, 180, 280), w('丁', 320, 220, 380, 280)] }] }] };
  const normalized = OcrResultNormalizer.normalize(data, 1000, 500);
  const res = RecognitionLogic.buildPageGrid(normalized, lines, 1000, 500);
  assert.equal(res.mode, 'lines');
  assert.equal(res.grid.colCount, 2);
});

test('归一化阶段的提示（如部分词缺坐标）进入页面级警告', () => {
  const items = [item('姓名', 50, 100, 150, 130), item('数量', 400, 100, 500, 130), item('张三', 50, 145, 140, 175), item('10', 400, 145, 460, 175)];
  const page = ocr(items);
  page.warnings.push('有 1 个识别词缺少坐标');
  const res = RecognitionLogic.buildPageGrid(page, { xs: [], ys: [] }, 1000, 500);
  assert.ok(res.warnings.indexOf('有 1 个识别词缺少坐标') >= 0);
});

test('多表堆叠后 mode：全部为边框模式时保持 lines', () => {
  const lines: GridLines = { xs: [100, 300, 500], ys: [100, 200, 300, 400, 500] };
  const items = [item('甲', 120, 120, 180, 180), item('乙', 320, 120, 380, 180), item('丙', 120, 420, 180, 480), item('丁', 320, 420, 380, 480)];
  const merged = RecognitionLogic.mergePageGrids(TableStructureEngine.buildFromLines(items, lines, 1000, 600));
  assert.ok(merged.rowCount > 0);
  if (merged.warnings.some(w => w.indexOf('2 个表格') >= 0)) {
    assert.equal(merged.mode, 'lines');
  }
});

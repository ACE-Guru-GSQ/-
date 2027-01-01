import { test } from 'node:test';
import assert from 'node:assert/strict';
import { TableStructureEngine } from '../.core/table/TableStructureEngine.ts';
import { GridConverter } from '../.core/table/GridConverter.ts';
import { EditOps } from '../.core/table/EditOps.ts';
import type { TextItem, TableGrid } from '../.core/model/Types.ts';

function item(text: string, x0: number, y0: number, x1: number, y1: number, conf = 1): TextItem {
  return { text: text, box: { x0: x0, y0: y0, x1: x1, y1: y1 }, conf: conf };
}

function cellAt(grid: TableGrid, r: number, c: number): string {
  const cell = EditOps.coveringCell(grid, r, c);
  return cell === null ? '<void>' : cell.text;
}

const flowTable = (): TextItem[] => [
  item('姓名', 50, 100, 150, 130),
  item('数量', 400, 100, 500, 130),
  item('金额', 800, 100, 920, 130),
  item('张三', 50, 145, 140, 175),
  item('10', 400, 145, 460, 175),
  item('1200.50', 800, 145, 900, 175),
  item('李四', 50, 190, 140, 220),
  item('5', 400, 190, 460, 220),
  item('300', 800, 190, 880, 220),
  item('王五', 50, 235, 140, 265),
  item('88', 800, 235, 880, 265) // 第二列为真实空白单元格
];

test('无框表格：行列还原与空白单元格', () => {
  const grids = TableStructureEngine.buildFromFlow(flowTable(), 1000, 500);
  assert.equal(grids.length, 1);
  const g = grids[0];
  assert.equal(g.rowCount, 4);
  assert.equal(g.colCount, 3);
  assert.equal(g.mode, 'flow');
  assert.equal(g.hasHeader, true); // 首行无数字，其余有
  assert.equal(cellAt(g, 0, 0), '姓名');
  assert.equal(cellAt(g, 1, 2), '1200.50');
  assert.equal(cellAt(g, 2, 0), '李四');
  assert.equal(cellAt(g, 3, 1), ''); // 空白单元格真实还原
  assert.equal(cellAt(g, 3, 2), '88');
});

test('无框表格：标题识别', () => {
  const items = [item('销售统计表', 50, 20, 260, 45), ...flowTable()];
  const grids = TableStructureEngine.buildFromFlow(items, 1000, 500);
  assert.equal(grids.length, 1);
  assert.equal(grids[0].title, '销售统计表');
});

test('无框表格：一图两表自动拆分', () => {
  const items = [
    item('名称', 50, 100, 150, 130),
    item('数量', 400, 100, 500, 130),
    item('苹果', 50, 145, 140, 175),
    item('10', 400, 145, 460, 175),
    // 大空隙（230 → 400，超过 1.8 倍行高 54）
    item('月份', 50, 400, 150, 430),
    item('金额', 400, 400, 500, 430),
    item('一月', 50, 445, 140, 475),
    item('999', 400, 445, 460, 475)
  ];
  const grids = TableStructureEngine.buildFromFlow(items, 1000, 600);
  assert.equal(grids.length, 2);
  assert.equal(grids[0].rowCount, 2);
  assert.equal(grids[1].rowCount, 2);
  assert.equal(cellAt(grids[1], 1, 1), '999');
});

test('边框模式：网格归属与合并单元格', () => {
  const items = [
    item('甲', 120, 110, 180, 140),
    item('乙', 320, 110, 380, 140),
    item('丙', 520, 110, 580, 140),
    item('跨列合并', 120, 210, 480, 240),
    item('A3', 120, 310, 180, 340),
    item('B3', 320, 310, 380, 340),
    item('C3', 520, 310, 580, 340)
  ];
  const lines = { xs: [100, 300, 500, 700], ys: [100, 200, 300, 400] };
  const grids = TableStructureEngine.buildFromLines(items, lines, 800, 500);
  assert.equal(grids.length, 1);
  const g = grids[0];
  assert.equal(g.mode, 'lines');
  assert.equal(g.rowCount, 3);
  assert.equal(g.colCount, 3);
  assert.equal(cellAt(g, 0, 1), '乙');
  // 合并单元格：第 2 行第 1~2 列
  const origin = EditOps.coveringCell(g, 1, 0);
  assert.ok(origin !== null);
  assert.equal(origin.text, '跨列合并');
  assert.equal(origin.colSpan, 2);
  const right = EditOps.coveringCell(g, 1, 1);
  assert.equal(right, origin); // 同一合并块
  assert.equal(cellAt(g, 2, 2), 'C3');
});

test('边框模式：标题识别', () => {
  const items = [
    item('员工信息', 150, 40, 400, 70),
    item('姓名', 120, 110, 180, 140),
    item('年龄', 320, 110, 380, 140),
    item('张三', 120, 210, 180, 240),
    item('30', 320, 210, 380, 240)
  ];
  const lines = { xs: [100, 300, 500], ys: [100, 200, 300] };
  const grids = TableStructureEngine.buildFromLines(items, lines, 600, 400);
  assert.equal(grids.length, 1);
  assert.equal(grids[0].title, '员工信息');
  assert.equal(grids[0].hasHeader, true);
});

test('线条不足时退化为无框模式', () => {
  const grids = TableStructureEngine.buildFromLines(flowTable(), { xs: [100], ys: [100, 200] }, 1000, 500);
  assert.equal(grids.length, 1);
  assert.equal(grids[0].mode, 'flow');
  assert.equal(grids[0].rowCount, 4);
});

test('低置信度标记', () => {
  const items = [
    item('姓名', 50, 100, 150, 130),
    item('数量', 400, 100, 500, 130),
    item('张三', 50, 145, 140, 175, 0.55), // 低置信度
    item('9', 400, 145, 460, 175)
  ];
  const grids = TableStructureEngine.buildFromFlow(items, 1000, 300);
  assert.equal(grids.length, 1);
  const lowCells = grids[0].cells.filter(c => c.lowConfidence);
  assert.equal(lowCells.length, 1);
  assert.equal(lowCells[0].text, '张三');
  assert.ok(grids[0].warnings.some(w => w.indexOf('置信度') >= 0));
});

test('网格 → 工作表：数值类型分类', () => {
  const grids = TableStructureEngine.buildFromFlow(flowTable(), 1000, 500);
  const ws = GridConverter.toWorksheet(grids[0], '测试');
  assert.equal(ws.colCount, 3);
  assert.equal(ws.rows[1][2].kind, 'number');
  assert.equal(ws.rows[1][2].num, 1200.5);
  assert.equal(ws.rows[2][1].kind, 'number');
  assert.equal(ws.rows[2][1].num, 5);
  assert.equal(ws.rows[0][0].kind, 'text');
  assert.equal(ws.rows[3][1].text, ''); // 空白保持空白
});

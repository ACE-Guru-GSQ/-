import { test } from 'node:test';
import assert from 'node:assert/strict';
import { EditOps } from '../.core/table/EditOps.ts';
import type { TableCell, TableGrid } from '../.core/model/Types.ts';

function makeGrid(): TableGrid {
  // 3x3：第 2 行 0~1 列合并
  const cells: TableCell[] = [
    { row: 0, col: 0, rowSpan: 1, colSpan: 1, text: '甲', conf: 1, lowConfidence: false },
    { row: 0, col: 1, rowSpan: 1, colSpan: 1, text: '乙', conf: 1, lowConfidence: false },
    { row: 0, col: 2, rowSpan: 1, colSpan: 1, text: '丙', conf: 1, lowConfidence: false },
    { row: 1, col: 0, rowSpan: 1, colSpan: 2, text: '合并块', conf: 1, lowConfidence: false },
    { row: 1, col: 2, rowSpan: 1, colSpan: 1, text: 'X', conf: 1, lowConfidence: false },
    { row: 2, col: 0, rowSpan: 1, colSpan: 1, text: 'A3', conf: 1, lowConfidence: false },
    { row: 2, col: 1, rowSpan: 1, colSpan: 1, text: 'B3', conf: 1, lowConfidence: false },
    { row: 2, col: 2, rowSpan: 1, colSpan: 1, text: 'C3', conf: 1, lowConfidence: false }
  ];
  return {
    rowCount: 3, colCount: 3, cells: cells, hasHeader: true,
    title: '', mode: 'lines', warnings: []
  };
}

function textAt(g: TableGrid, r: number, c: number): string {
  const cell = EditOps.coveringCell(g, r, c);
  return cell === null ? '<void>' : cell.text;
}

test('单元格编辑与低置信取消', () => {
  let g = makeGrid();
  const low: TableCell = { row: 2, col: 0, rowSpan: 1, colSpan: 1, text: 'A3', conf: 0.5, lowConfidence: true };
  g.cells[5] = low;
  g = EditOps.setCellText(g, 2, 0, '人工修正');
  assert.equal(textAt(g, 2, 0), '人工修正');
  const cell = EditOps.coveringCell(g, 2, 0);
  assert.equal(cell?.lowConfidence, false); // 人工修正后取消高亮
});

test('插入行与删除行', () => {
  let g = makeGrid();
  g = EditOps.insertRow(g, 1);
  assert.equal(g.rowCount, 4);
  assert.equal(textAt(g, 2, 2), 'X'); // 原第 2 行下移
  assert.equal(textAt(g, 0, 0), '甲');
  g = EditOps.deleteRow(g, 1);
  assert.equal(g.rowCount, 3);
  assert.equal(textAt(g, 1, 2), 'X');
});

test('删除行时压缩跨行合并', () => {
  let g = makeGrid();
  // 把第 1 行合并块扩展为跨 1~2 行
  g = EditOps.mergeRange(g, 1, 0, 2, 1);
  let cell = EditOps.coveringCell(g, 1, 0);
  assert.equal(cell?.rowSpan, 2);
  g = EditOps.deleteRow(g, 1);
  cell = EditOps.coveringCell(g, 1, 0);
  assert.equal(cell?.rowSpan, 1);
});

test('插入列与删除列', () => {
  let g = makeGrid();
  g = EditOps.insertCol(g, 1);
  assert.equal(g.colCount, 4);
  assert.equal(textAt(g, 0, 1), ''); // 新空列
  assert.equal(textAt(g, 0, 2), '乙');
  g = EditOps.deleteCol(g, 1);
  assert.equal(g.colCount, 3);
  assert.equal(textAt(g, 0, 1), '乙');
});

test('删除列时压缩跨列合并', () => {
  let g = makeGrid();
  g = EditOps.deleteCol(g, 1); // 删除合并块的第二列
  const cell = EditOps.coveringCell(g, 1, 0);
  assert.equal(cell?.colSpan, 1);
  assert.equal(cell?.text, '合并块');
});

test('合并与拆分', () => {
  let g = makeGrid();
  g = EditOps.mergeRange(g, 2, 0, 2, 1); // A3+B3 → 合并
  const cell = EditOps.coveringCell(g, 2, 0);
  assert.equal(cell?.colSpan, 2);
  assert.equal(cell?.text, 'A3 B3'); // 内容保留
  g = EditOps.splitCell(g, 2, 0);
  const after = EditOps.coveringCell(g, 2, 0);
  assert.equal(after?.colSpan, 1);
  assert.equal(textAt(g, 2, 0), 'A3 B3');
});

test('清空单元格', () => {
  const g = EditOps.clearCell(makeGrid(), 0, 0);
  assert.equal(textAt(g, 0, 0), '');
});

test('不可变性：原网格不被修改', () => {
  const original = makeGrid();
  const snapshot = JSON.stringify(original);
  EditOps.insertRow(original, 1);
  EditOps.mergeRange(original, 0, 0, 1, 1);
  EditOps.setCellText(original, 2, 2, '改');
  assert.equal(JSON.stringify(original), snapshot);
});

test('表头切换与标题设置', () => {
  let g = makeGrid();
  assert.equal(g.hasHeader, true);
  g = EditOps.toggleHeader(g);
  assert.equal(g.hasHeader, false);
  g = EditOps.setTitle(g, '测试标题');
  assert.equal(g.title, '测试标题');
});

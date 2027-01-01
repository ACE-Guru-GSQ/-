/**
 * 历史任务编解码测试：往返一致性、损坏数据、旧版本数据修复、路径安全。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HistoryCodec } from '../.core/history/HistoryCodec.ts';
import { EditOps } from '../.core/table/EditOps.ts';
import type { HistoryPayload, TableGrid } from '../.core/model/Types.ts';

const ID = '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b';

function grid(): TableGrid {
  return {
    rowCount: 2, colCount: 2, hasHeader: true, title: '标题', mode: 'lines', warnings: ['w1'],
    cells: [
      { row: 0, col: 0, rowSpan: 1, colSpan: 2, text: '合并', conf: 1, lowConfidence: false },
      { row: 1, col: 0, rowSpan: 1, colSpan: 1, text: 'A', conf: 0.5, lowConfidence: true },
      { row: 1, col: 1, rowSpan: 1, colSpan: 1, text: 'B', conf: 1, lowConfidence: false }
    ]
  };
}

function payload(): HistoryPayload {
  return {
    meta: { id: ID, name: 'IMG_01.jpg', createdAt: 1700000000000, imageCount: 1, sheetCount: 1, hasXlsx: false },
    grids: [grid()],
    names: ['IMG_01.jpg'],
    degraded: [false],
    sourcePaths: ['/data/sources/a.jpg'],
    thumbPaths: ['/data/thumbs/a.png'],
    warnings: ['按无边框文本布局还原'],
    colWidths: []
  };
}

test('往返一致性（含合并格、低置信、中文）', () => {
  const back = HistoryCodec.deserialize(HistoryCodec.serialize(payload()));
  assert.ok(back !== null);
  assert.deepEqual(back, payload());
});

test('v1.0.0 旧数据缺少 thumbPaths/warnings → 自动补齐而不丢失表格', () => {
  const legacy = JSON.stringify({ meta: payload().meta, grids: payload().grids, names: ['a.jpg'], degraded: [false], sourcePaths: ['/s/a.jpg'], colWidths: [] });
  const back = HistoryCodec.deserialize(legacy);
  assert.ok(back !== null);
  assert.deepEqual(back.thumbPaths, ['']);
  assert.deepEqual(back.warnings, []);
  assert.equal(back.grids[0].cells[0].colSpan, 2);
});

test('损坏 JSON → null', () => {
  assert.equal(HistoryCodec.deserialize('{not json'), null);
  assert.equal(HistoryCodec.deserialize(''), null);
  assert.equal(HistoryCodec.deserialize('123'), null);
  assert.equal(HistoryCodec.deserialize('null'), null);
});

test('非法任务 ID（路径穿越）→ 拒绝', () => {
  assert.equal(HistoryCodec.isValidTaskId(ID), true);
  for (const bad of ['../../etc', 'abc', '', '3f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6b/../x', '3F2A9C1E-5B7D-4E8F-9A0B-1C2D3E4F5A6B ']) {
    assert.equal(HistoryCodec.isValidTaskId(bad), false, bad);
  }
  const hijacked = JSON.stringify(payload()).replace(ID, '../../x');
  assert.equal(HistoryCodec.deserialize(hijacked), null);
});

test('单元格字段异常 → 修复或丢弃，不崩溃', () => {
  const g = payload();
  (g.grids[0] as unknown as { cells: unknown[] }).cells.push({ row: -3, col: 'x', text: 'bad' }, null, { row: 5, col: 7, text: 'ok' }, { row: 3.7, col: 2.2, text: 'frac' });
  const back = HistoryCodec.deserialize(HistoryCodec.serialize(g));
  assert.ok(back !== null);
  const texts = back.grids[0].cells.map(c => c.text);
  assert.deepEqual(texts, ['合并', 'A', 'B', 'ok', 'frac'], '非法单元格被丢弃，小数 row/col 向下取整修正');
  const frac = back.grids[0].cells[4];
  assert.equal(frac.row, 3);
  assert.equal(frac.col, 2);
  assert.ok(back.grids[0].rowCount >= 6 && back.grids[0].colCount >= 8, '网格尺寸覆盖所有单元格');
});

test('解码后的网格可直接进入编辑操作', () => {
  const back = HistoryCodec.deserialize(HistoryCodec.serialize(payload()));
  assert.ok(back !== null);
  const edited = EditOps.setCellText(back.grids[0], 1, 1, '修改后');
  assert.equal(EditOps.coveringCell(edited, 1, 1)?.text, '修改后');
});

test('索引解析：损坏/非法 ID/重复 ID 的条目被剔除，合法条目保留', () => {
  const good = payload().meta;
  const text = JSON.stringify([good, { id: '../../etc', name: 'x' }, null, 'str', good, { ...good, id: '1f2a9c1e-5b7d-4e8f-9a0b-1c2d3e4f5a6c', name: '第二个' }]);
  const list = HistoryCodec.parseIndex(text);
  assert.equal(list.length, 2);
  assert.equal(list[0].id, ID);
  assert.equal(list[1].name, '第二个');
  assert.deepEqual(HistoryCodec.parseIndex('{bad'), []);
  assert.deepEqual(HistoryCodec.parseIndex('{"a":1}'), []);
  assert.equal(HistoryCodec.parseIndex(HistoryCodec.serializeIndex([good])).length, 1);
});

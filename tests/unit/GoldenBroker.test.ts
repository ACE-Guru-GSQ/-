/**
 * 券商成交 golden 集对拍（TS 侧）：tests/golden/broker_trades/*.json 中的每个夹具
 * 经 ListLayoutParser 解析后，输出行 / 复核状态 / 方向 / 列冲突必须与 expected 完全一致。
 * Kotlin 侧（shared/src/test/.../GoldenBrokerTradesTest.kt）读取同一批夹具做同样的断言，保证双核心一致。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { ListLayoutParser } from '../.core/template/ListLayoutParser.ts';
import { BrokerTradesV1 } from '../.core/template/BrokerTradesV1.ts';
import type { ListTemplate, TemplateOptions } from '../.core/template/TemplateTypes.ts';
import type { TableGrid, TextItem } from '../.core/model/Types.ts';

interface GoldenRow {
  cells: string[];
  review: string;
  direction: string;
}

interface GoldenFixture {
  name: string;
  description: string;
  options: TemplateOptions;
  items: { text: string; box: number[]; conf: number; colorRole?: string }[];
  expected: { matched: boolean; preset: string; conflicts: { field: string; candidates: string[] }[]; rows: GoldenRow[] };
}

const DIR = path.join(process.cwd(), 'tests/golden/broker_trades');
const files = fs.readdirSync(DIR).filter(f => f.endsWith('.json')).sort();
const template: ListTemplate = BrokerTradesV1.template();

test('golden 集至少包含 10 个夹具', () => {
  assert.ok(files.length >= 10, '实际 ' + files.length);
});

for (const file of files) {
  const fixture: GoldenFixture = JSON.parse(fs.readFileSync(path.join(DIR, file), 'utf8'));
  test('golden: ' + fixture.name, () => {
    const items: TextItem[] = fixture.items.map(it => {
      const t: TextItem = { text: it.text, box: { x0: it.box[0], y0: it.box[1], x1: it.box[2], y1: it.box[3] }, conf: it.conf };
      if (it.colorRole !== undefined && it.colorRole.length > 0) {
        t.colorRole = it.colorRole;
      }
      return t;
    });
    const res = ListLayoutParser.parse(items, template, fixture.options);
    assert.equal(res.matched, fixture.expected.matched, fixture.name + ': matched（' + res.reason + '）');
    if (!fixture.expected.matched) {
      assert.equal(res.grid, null);
      return;
    }
    const grid = res.grid as TableGrid;
    assert.equal(res.preset, fixture.expected.preset, 'preset');
    assert.deepEqual(grid.conflicts ?? [], fixture.expected.conflicts, 'conflicts');
    const rows: GoldenRow[] = [];
    for (let r = 1; r < grid.rowCount; r++) {
      const cells: string[] = [];
      let review = '';
      let direction = '';
      for (let c = 0; c < grid.colCount; c++) {
        const cell = grid.cells.find(x => x.row === r && x.col === c);
        cells.push(cell ? cell.text : '');
        if (c === 0) {
          review = cell && cell.review ? cell.review : '';
          direction = cell && cell.direction ? cell.direction : '';
        }
      }
      rows.push({ cells, review, direction });
    }
    assert.deepEqual(rows, fixture.expected.rows, 'rows');
  });
}

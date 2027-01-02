/**
 * v2.0 其余核心模块：ModelRouter（版面分类 / 路由 / 门限）、隐式网格、文本框倾斜对照、右对齐数字归列。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ModelRouter } from '../.core/table/ModelRouter.ts';
import { ImageAlgorithms } from '../.core/image/ImageAlgorithms.ts';
import { TableStructureEngine } from '../.core/table/TableStructureEngine.ts';
import type { TextItem } from '../.core/model/Types.ts';

function item(text: string, x0: number, y0: number, x1: number, y1: number): TextItem {
  return { text, box: { x0, y0, x1, y1 }, conf: 1 };
}

test('ModelRouter：版面分类（模板 / 有线 / 无线 / 隐式线视为无线）', () => {
  assert.equal(ModelRouter.classify({ xs: [], ys: [] }, true), 'list');
  assert.equal(ModelRouter.classify({ xs: [10, 50, 90], ys: [10, 40, 80] }, false), 'wired');
  assert.equal(ModelRouter.classify({ xs: [], ys: [] }, false), 'lineless');
  assert.equal(ModelRouter.classify({ xs: [10, 50], ys: [10, 40], implicit: true }, false), 'lineless');
});

test('ModelRouter：路由与诚实回退；门限与 RapidTableEngine 口径一致', () => {
  const cfg = ModelRouter.defaultConfig();
  assert.equal(ModelRouter.route('list', cfg).engine, 'template');
  assert.equal(ModelRouter.route('wired', cfg).engine, 'slanet');
  const upgraded = Object.assign({}, cfg, { wiredModel: 'slanet-plus' });
  assert.equal(ModelRouter.route('wired', upgraded).engine, 'geometric', '未登记可用的模型不得被采用');
  const available = Object.assign({}, cfg, { wiredModel: 'slanet-plus', available: ['slanet', 'slanet-plus'] });
  assert.equal(ModelRouter.route('wired', available).engine, 'slanet-plus');
  assert.equal(ModelRouter.accept(0.95, 0.5, cfg), true);
  assert.equal(ModelRouter.accept(0.89, 0.5, cfg), false);
  assert.equal(ModelRouter.accept(0.95, 0.2, cfg), false);
  assert.equal(ModelRouter.accept(Number.NaN, 0.5, cfg), false);
  const reg = ModelRouter.registry();
  assert.equal(reg.length, 3);
  assert.equal(reg[0].sha256.length, 64, '随包分发的模型必须登记 SHA256');
  assert.ok(reg.slice(1).every(m => m.sha256.length === 0 && m.note.indexOf('未随包分发') >= 0));
});

test('ImageAlgorithms.inferImplicitGrid：留白带 → 隐式行/列分隔线（implicit=true）', () => {
  // 12×10：两条文本行（y 1-2 与 y 7-8），两列文字块（x 1-3 与 x 8-10）
  const w = 12;
  const h = 10;
  const data = new Uint8Array(w * h);
  const ink = (x: number, y: number): void => {
    data[y * w + x] = 1;
  };
  for (let y = 1; y <= 2; y++) {
    for (let x = 1; x <= 3; x++) {
      ink(x, y);
    }
    for (let x = 8; x <= 10; x++) {
      ink(x, y);
    }
  }
  for (let y = 7; y <= 8; y++) {
    for (let x = 1; x <= 3; x++) {
      ink(x, y);
    }
    for (let x = 8; x <= 10; x++) {
      ink(x, y);
    }
  }
  const grid = ImageAlgorithms.inferImplicitGrid({ data, width: w, height: h }, 2);
  assert.equal(grid.implicit, true);
  assert.deepEqual(grid.ys, [5], 'y=3..6 为留白带，中心 5（取整）');
  assert.deepEqual(grid.xs, [6], 'x=4..7 为留白带，中心 5.5 取整为 6');
  // 真实边框线不是隐式线
  assert.notEqual(ImageAlgorithms.detectLines({ data, width: w, height: h }).implicit, true);
  const empty = ImageAlgorithms.inferImplicitGrid({ data: new Uint8Array(w * h), width: w, height: h });
  assert.deepEqual(empty.xs, []);
  assert.deepEqual(empty.ys, []);
});

test('ImageAlgorithms.estimateTextSkew：同一行文本框中心连线斜率 → 角度', () => {
  const flat = [item('A', 0, 100, 50, 130), item('B', 400, 100, 450, 130), item('C', 800, 100, 850, 130)];
  assert.equal(ImageAlgorithms.estimateTextSkew(flat), 0);
  // 每向右 400px 下降 7px ≈ 1°
  const skewed = [item('A', 0, 100, 50, 130), item('B', 400, 107, 450, 137), item('C', 800, 114, 850, 144)];
  const angle = ImageAlgorithms.estimateTextSkew(skewed);
  assert.ok(Math.abs(angle - 1.0) < 0.1, '角度约 1°，实际 ' + angle);
  assert.equal(ImageAlgorithms.estimateTextSkew([item('A', 0, 0, 10, 10)]), 0, '样本不足返回 0');
});

test('TableStructureEngine flow：右对齐的宽数字归入右边界最近的列带，不再并成跨列单元格', () => {
  // 列带：名称 [40,140]，数量 [300,340]（右边界 340），宽数字 "1,000,000" [250,340] 向左探入名称带与数量带之间
  const items = [
    item('名称', 40, 100, 140, 130), item('数量', 300, 100, 340, 130),
    item('甲', 40, 150, 100, 180), item('1,000,000', 250, 150, 340, 180),
    item('乙', 40, 200, 100, 230), item('5', 320, 200, 340, 230)
  ];
  const grids = TableStructureEngine.buildFromFlow(items, 600, 300);
  const g = grids[0];
  const big = g.cells.find(c => c.row === 1 && c.text === '1,000,000');
  assert.ok(big !== undefined);
  assert.equal(big.colSpan, 1, '右对齐数字不应跨列');
  assert.equal(big.col, g.cells.find(c => c.row === 2 && c.text === '5')!.col, '与同列其它数字归入同一列');
  assert.equal(TableStructureEngine.isNumericText('¥1,234.50'), true);
  assert.equal(TableStructureEngine.isNumericText('12%'), true);
  assert.equal(TableStructureEngine.isNumericText('A1'), false);
  assert.equal(TableStructureEngine.isNumericText(''), false);
});

test('ColorRoles：红 / 蓝 / 绿阈值分类；包围盒内主色（≥2 票）', async () => {
  const { ColorRoles } = await import('../.core/image/ColorRoles.ts');
  assert.equal(ColorRoles.classify(220, 40, 40), 'red');
  assert.equal(ColorRoles.classify(30, 60, 220), 'blue');
  assert.equal(ColorRoles.classify(30, 160, 60), 'green');
  assert.equal(ColorRoles.classify(30, 30, 30), '');
  assert.equal(ColorRoles.classify(200, 200, 200), '');
  // 8×8 图：左侧红色文字块 [0,0,4,8]，右侧灰色块
  const w = 8;
  const h = 8;
  const rgba = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4;
      if (x < 4) {
        rgba[i] = 220; rgba[i + 1] = 40; rgba[i + 2] = 40;
      } else {
        rgba[i] = 120; rgba[i + 1] = 120; rgba[i + 2] = 120;
      }
      rgba[i + 3] = 255;
    }
  }
  assert.equal(ColorRoles.dominant(rgba, w, h, { x0: 0, y0: 0, x1: 4, y1: 8 }), 'red');
  assert.equal(ColorRoles.dominant(rgba, w, h, { x0: 4, y0: 0, x1: 8, y1: 8 }), '');
  assert.equal(ColorRoles.dominant(rgba, w, h, { x0: 0, y0: 0, x1: 0, y1: 0 }), '');
  const items: TextItem[] = [{ text: 'a', box: { x0: 0, y0: 0, x1: 4, y1: 8 }, conf: 1 }, { text: 'b', box: { x0: 4, y0: 0, x1: 8, y1: 8 }, conf: 1 }];
  ColorRoles.apply(rgba, w, h, items);
  assert.equal(items[0].colorRole, 'red');
  assert.equal(items[1].colorRole, undefined);
});

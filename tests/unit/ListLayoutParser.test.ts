/**
 * 券商成交模板解析器测试（规格 §4.3 六条语义规则的正例 / 反例 + 版式用例）。
 * 坐标为合成 OCR 框（非真实截图），用于锁定解析器行为；真实截图 golden 集见 tests/golden。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { ListLayoutParser } from '../.core/template/ListLayoutParser.ts';
import { TemplateRegistry } from '../.core/template/TemplateRegistry.ts';
import { BrokerTradesV1 } from '../.core/template/BrokerTradesV1.ts';
import type { ListTemplate, TemplateOptions } from '../.core/template/TemplateTypes.ts';
import type { TableGrid, TextItem } from '../.core/model/Types.ts';

const template: ListTemplate = BrokerTradesV1.template();

function opt(over: Partial<TemplateOptions> = {}): TemplateOptions {
  const base = TemplateRegistry.defaultOptions(new Date(2027, 0, 2), template);
  return Object.assign(base, over);
}

function item(text: string, x0: number, y0: number, x1: number, y1: number, conf = 1, colorRole?: string): TextItem {
  const it: TextItem = { text, box: { x0, y0, x1, y1 }, conf };
  if (colorRole !== undefined) {
    it.colorRole = colorRole;
  }
  return it;
}

/** 一行文本：texts 按 x 位置排布（每个 60px 宽，间隔 20px） */
function line(texts: string[], y: number, x0 = 40, gap = 80, w = 60, colorRole?: string): TextItem[] {
  return texts.map((t, i) => item(t, x0 + i * (w + gap), y, x0 + i * (w + gap) + w, y + 30, 1, colorRole));
}

function rows(grid: TableGrid): string[][] {
  const out: string[][] = [];
  for (let r = 1; r < grid.rowCount; r++) {
    const row: string[] = [];
    for (let c = 0; c < grid.colCount; c++) {
      const cell = grid.cells.find(x => x.row === r && x.col === c);
      row.push(cell ? cell.text : '');
    }
    out.push(row);
  }
  return out;
}

function reviewOf(grid: TableGrid, r: number): string {
  const cell = grid.cells.find(x => x.row === r && x.col === 0);
  return cell && cell.review ? cell.review : '';
}

function noteOf(grid: TableGrid, r: number): string {
  const cell = grid.cells.find(x => x.row === r && x.col === 0);
  return cell && cell.reviewNote ? cell.reviewNote : '';
}

// ---------------------------------------------------------------- 版式 1：表头 + 数据行
const HEADER_Y = 100;
const headerItems = [
  item('成交日期', 40, HEADER_Y, 130, HEADER_Y + 30), item('证券代码', 200, HEADER_Y, 290, HEADER_Y + 30),
  item('证券名称', 340, HEADER_Y, 430, HEADER_Y + 30), item('买卖标志', 500, HEADER_Y, 580, HEADER_Y + 30),
  item('成交数量', 640, HEADER_Y, 720, HEADER_Y + 30), item('成交价格', 780, HEADER_Y, 860, HEADER_Y + 30),
  item('成交金额', 920, HEADER_Y, 1010, HEADER_Y + 30)
];
const dataRows: string[][] = [
  ['2026-12-11 09:35:24', '601318', '中国平安', '卖出', '100', '32.6', '3,260.00'],
  ['2026-12-11 09:36:10', '600519', '贵州茅台', '买入', '100', '1,632.5', '163,250.00'],
  ['2026-12-11 09:37:02', '000001', '平安银行', '买入', '30 4', '2', '608']
];
const colX = [40, 200, 340, 500, 640, 780, 920];
function tabular(extra: TextItem[] = [], withSummary = true): TextItem[] {
  const items = headerItems.slice();
  dataRows.forEach((r, i) => {
    const y = 150 + i * 50;
    r.forEach((t, c) => items.push(item(t, colX[c], y, colX[c] + 90, y + 30)));
  });
  if (withSummary) {
    const y = 150 + dataRows.length * 50 + 20;
    items.push(item('合计', 40, y, 130, y + 30));
    items.push(item('166,878.00', 920, y, 1010, y + 30));
  }
  return items.concat(extra);
}

test('规则5/2/4：表头版式 → 六列、卖出数量带负号、千分位与数字内空格归一、汇总行剔除', () => {
  const res = ListLayoutParser.parse(tabular(), template, opt());
  assert.equal(res.matched, true);
  assert.equal(res.preset, '同花顺');
  const grid = res.grid as TableGrid;
  assert.equal(grid.mode, 'template');
  assert.equal(grid.templateId, 'broker_trades_v1');
  assert.equal(grid.hasHeader, true);
  assert.deepEqual(grid.cells.filter(c => c.row === 0).map(c => c.text), ['成交日期', '证券名称', '证券编码', '价格', '数量', '成交额']);
  assert.deepEqual(grid.columnKinds, ['datetime', 'text', 'code', 'number', 'number', 'number']);
  const rs = rows(grid);
  assert.equal(rs.length, 3, '汇总行被剔除');
  assert.deepEqual(rs[0], ['2026-12-11 09:35:24', '中国平安', '601318', '32.6', '-100', '3260.00']);
  assert.deepEqual(rs[1], ['2026-12-11 09:36:10', '贵州茅台', '600519', '1632.5', '100', '163250.00']);
  assert.deepEqual(rs[2], ['2026-12-11 09:37:02', '平安银行', '000001', '2', '304', '608']);
  assert.equal(reviewOf(grid, 3), 'ok', '304×2=608 对账通过');
  assert.deepEqual(grid.conflicts, []);
});

test('规则4：成交额对账不符 → 标「待复核」且不改写原始数值', () => {
  const bad = tabular();
  bad.push(item('999', 920, 250, 1010, 280)); // 第三行成交额改为 999（304×2=608）
  const filtered = bad.filter(it => !(it.text === '608'));
  const res = ListLayoutParser.parse(filtered, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(reviewOf(grid, 3), 'mismatch');
  assert.ok(noteOf(grid, 3).indexOf('对账不符') >= 0);
  assert.equal(rows(grid)[2][5], '999', '原始数值保留，不静默修正为 608');
});

test('规则1：价格/数量配对失败 → 进复核队列', () => {
  const noQty = tabular().filter(it => it.text !== '30 4');
  const res = ListLayoutParser.parse(noQty, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(reviewOf(grid, 3), 'pending');
  assert.ok(noteOf(grid, 3).indexOf('配对失败') >= 0);
});

test('规格 §4.1 样例：32.6×5=163 与 163.2 差 0.2 → 待复核；600 保留文本', () => {
  const items = tabular();
  // 第二行：数量 5、成交额 163.2、价格 32.6
  const y = 200;
  const replaced = items.filter(it => !(it.box.y0 === y && ['100', '1,632.5', '163,250.00'].includes(it.text)));
  replaced.push(item('5', 640, y, 730, y + 30));
  replaced.push(item('32.6', 780, y, 870, y + 30));
  replaced.push(item('163.2', 920, y, 1010, y + 30));
  const res = ListLayoutParser.parse(replaced, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(reviewOf(grid, 2), 'mismatch');
  assert.ok(noteOf(grid, 2).indexOf('差 0.2') >= 0, noteOf(grid, 2));
  assert.equal(rows(grid)[1][5], '163.2');
});

test('规则3：成交额剥离方向文字后非法数值 → 低置信并保留原文', () => {
  const items = tabular().filter(it => it.text !== '3,260.00');
  const y = 150;
  items.push(item('卖出一百元', 920, y, 1010, y + 30));
  const res = ListLayoutParser.parse(items, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(reviewOf(grid, 1), 'pending');
  assert.equal(rows(grid)[0][5], '一百元', '剥离方向词后保留原文');
  assert.ok(noteOf(grid, 1).indexOf('不是合法数值') >= 0);
  const amountCell = grid.cells.find(c => c.row === 1 && c.col === 5) as TableGrid['cells'][number];
  assert.equal(amountCell.lowConfidence, true);
});

// ---------------------------------------------------------------- 版式 2：无表头卡片
function cards(): TextItem[] {
  const items: TextItem[] = [];
  // 卡片 1（规格样例）
  items.push(...['中国平安', '600', '卖出'].reduce((acc: TextItem[], t, i) => {
    acc.push(item(t, 40 + i * 140, 100, 40 + i * 140 + 70, 130));
    return acc;
  }, []));
  items.push(item('12/11/2026 9:35:24 AM', 40, 140, 270, 170));
  items.push(item('32.6', 300, 140, 350, 170));
  items.push(item('5', 400, 140, 460, 170));
  items.push(item('证券卖出163.2', 520, 140, 700, 170));
  // 卡片 2
  items.push(item('平安银行', 40, 220, 110, 250));
  items.push(item('000001', 180, 220, 250, 250));
  items.push(item('买入', 300, 220, 370, 250));
  items.push(item('12/11/2026 9:36:10 AM', 40, 260, 270, 290));
  items.push(item('2', 300, 260, 350, 290));
  items.push(item('30 4', 400, 260, 460, 290));
  items.push(item('608', 520, 260, 700, 290));
  return items;
}

test('规则1：无表头卡片 → 上下行拆分为名称/编码与价格/数量/成交额；美式日期 + AM/PM 归一', () => {
  const res = ListLayoutParser.parse(cards(), template, opt());
  assert.equal(res.matched, true, res.reason);
  const grid = res.grid as TableGrid;
  const rs = rows(grid);
  assert.equal(rs.length, 2);
  assert.deepEqual(rs[0], ['2026-12-11 09:35:24', '中国平安', '600', '32.6', '-5', '163.2']);
  assert.deepEqual(rs[1], ['2026-12-11 09:36:10', '平安银行', '000001', '2', '304', '608']);
  assert.equal(reviewOf(grid, 1), 'mismatch', '163.2 ≠ 32.6×5');
  assert.equal(reviewOf(grid, 2), 'ok');
});

test('编码口径：3 位编码在默认 6 位口径下提示确认，口径设为 3 位后不再提示', () => {
  const res = ListLayoutParser.parse(cards(), template, opt({ codeLength: 3 }));
  const grid = res.grid as TableGrid;
  assert.equal(reviewOf(grid, 1), 'mismatch');
  assert.ok(noteOf(grid, 1).indexOf('口径') < 0, '口径匹配时不提示');
  const res6 = ListLayoutParser.parse(cards(), template, opt({ codeLength: 6 }));
  const g6 = res6.grid as TableGrid;
  assert.ok(noteOf(g6, 1).indexOf('口径') >= 0);
});

test('规则2：缺年份按参考时间推断（晚于参考日期取上一年）并标注', () => {
  const items: TextItem[] = [];
  items.push(item('贵州茅台', 40, 100, 110, 130));
  items.push(item('600519', 180, 100, 250, 130));
  items.push(item('卖出', 300, 100, 370, 130));
  items.push(item('12-28 09:35', 40, 140, 270, 170));
  items.push(item('1700.5', 300, 140, 350, 170));
  items.push(item('10', 400, 140, 460, 170));
  items.push(item('17005', 520, 140, 700, 170));
  const res = ListLayoutParser.parse(items, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(res.matched, true, res.reason);
  assert.equal(rows(grid)[0][0], '2026-12-28 09:35:00');
  assert.equal(reviewOf(grid, 1), 'inferred');
  assert.ok(noteOf(grid, 1).indexOf('推断') >= 0);
  // 参考 2027-01-02，12-28 不晚于参考日期 → 2026 年
  assert.ok(rows(grid)[0][0].startsWith('2026'));
});

test('去重：同一截图内重复记录标记 duplicate，默认不导出', () => {
  const items = tabular([], false);
  // 复制第一行作为重复行
  const dup = dataRows[0].map((t, c) => item(t, colX[c], 330, colX[c] + 90, 360));
  const res = ListLayoutParser.parse(items.concat(dup), template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(grid.rowCount, 5, '表头 + 3 条 + 1 条重复');
  assert.equal(reviewOf(grid, 4), 'duplicate');
  assert.ok(grid.warnings.some(w => w.indexOf('去重跳过') >= 0));
});

test('规则6：OCR 无颜色信息时方向缺省 → 待处理；颜色角色红买蓝卖可恢复方向', () => {
  const base = tabular([], false).filter(it => it.text !== '买入' && it.text !== '卖出');
  const noColor = ListLayoutParser.parse(base, template, opt());
  const g1 = noColor.grid as TableGrid;
  assert.equal(reviewOf(g1, 1), 'pending');
  assert.ok(noteOf(g1, 1).indexOf('无法判定买卖方向') >= 0);
  const colored = base.map(it => (it.text === '中国平安' ? item(it.text, it.box.x0, it.box.y0, it.box.x1, it.box.y1, 1, 'blue') : it));
  const withColor = ListLayoutParser.parse(colored, template, opt());
  const g2 = withColor.grid as TableGrid;
  assert.equal(rows(g2)[0][4], '-100', '蓝色 → 卖出 → 数量带负号');
});

test('列冲突必须选定一列：日期/时间并列 → conflicts 非空，选定后消失', () => {
  const items = [
    item('日期', 40, 100, 110, 130), item('时间', 160, 100, 230, 130), item('证券代码', 280, 100, 370, 130),
    item('证券名称', 420, 100, 510, 130), item('成交价格', 560, 100, 650, 130), item('成交数量', 700, 100, 780, 130),
    item('成交金额', 820, 100, 910, 130),
    item('12-11', 40, 150, 110, 180), item('09:35', 160, 150, 230, 180), item('601318', 280, 150, 370, 180),
    item('中国平安', 420, 150, 510, 180), item('32.6', 560, 150, 650, 180), item('5', 700, 150, 780, 180),
    item('163', 820, 150, 910, 180)
  ];
  const res = ListLayoutParser.parse(items, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(res.matched, true);
  assert.equal(grid.conflicts !== undefined && grid.conflicts.length === 1, true, JSON.stringify(grid.conflicts));
  assert.deepEqual((grid.conflicts as { field: string; candidates: string[] }[])[0].candidates, ['日期', '时间']);
  const resolved = ListLayoutParser.parse(items, template, opt({ chosen: [{ field: 'datetime', header: '时间' }], directionColumn: true }));
  const g2 = resolved.grid as TableGrid;
  assert.equal(g2.conflicts !== undefined && g2.conflicts.length === 0, true);
  assert.equal(g2.colCount, 7, '方向列可选输出');
});

test('反例：普通「日期|名称|金额」表不被模板劫持', () => {
  const items = [
    item('日期', 40, 100, 110, 130), item('名称', 200, 100, 270, 130), item('金额', 420, 100, 490, 130),
    item('2026-12-11', 40, 150, 200, 180), item('打车费', 200, 150, 300, 180), item('32.6', 420, 150, 490, 180),
    item('2026-12-12', 40, 200, 200, 180 + 50), item('餐费', 200, 200, 300, 230), item('58', 420, 200, 490, 230)
  ];
  const res = ListLayoutParser.parse(items, template, opt());
  assert.equal(res.matched, false);
  assert.equal(res.grid, null);
});

test('长截图：分组日期行 + 仅时间行组合为完整日期时间', () => {
  const items: TextItem[] = [];
  items.push(item('2026-12-11', 40, 100, 200, 130));
  items.push(item('中国平安', 40, 150, 110, 180));
  items.push(item('601318', 180, 150, 250, 180));
  items.push(item('卖出', 300, 150, 370, 180));
  items.push(item('09:35:24', 40, 190, 200, 220));
  items.push(item('32.6', 300, 190, 350, 220));
  items.push(item('5', 400, 190, 460, 220));
  items.push(item('163', 520, 190, 700, 220));
  items.push(item('贵州茅台', 40, 260, 110, 290));
  items.push(item('600519', 180, 260, 250, 290));
  items.push(item('买入', 300, 260, 370, 290));
  items.push(item('09:36:10', 40, 300, 200, 330));
  items.push(item('1632.5', 300, 300, 350, 330));
  items.push(item('100', 400, 300, 460, 330));
  items.push(item('163250', 520, 300, 700, 330));
  const res = ListLayoutParser.parse(items, template, opt());
  assert.equal(res.matched, true, res.reason);
  const grid = res.grid as TableGrid;
  assert.equal(grid.rowCount, 3, '表头 + 2 条记录');
  const rs = rows(grid);
  assert.deepEqual(rs[0], ['2026-12-11 09:35:24', '中国平安', '601318', '32.6', '-5', '163']);
  assert.deepEqual(rs[1], ['2026-12-11 09:36:10', '贵州茅台', '600519', '1632.5', '100', '163250']);
});

test('长截图：表头版式中重复出现的表头行被跳过', () => {
  const items = tabular([], false);
  const repeated = headerItems.map(h => item(h.text, h.box.x0, 330, h.box.x1, 360));
  const more = dataRows[1].map((t, c) => item(t, colX[c], 380, colX[c] + 90, 410));
  const res = ListLayoutParser.parse(items.concat(repeated).concat(more), template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(grid.rowCount, 5, '表头 + 4 条记录，重复表头不成行');
  assert.deepEqual(rows(grid)[3], ['2026-12-11 09:36:10', '贵州茅台', '600519', '1632.5', '100', '163250.00']);
  assert.equal(reviewOf(grid, 4), 'duplicate', '与第 2 行重复');
});

test('方向词粘连数值（证券卖出163.2）剥离方向后成交额为合法数值', () => {
  const res = ListLayoutParser.parse(cards(), template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(rows(grid)[0][5], '163.2');
  const cell = grid.cells.find(c => c.row === 1 && c.col === 5) as TableGrid['cells'][number];
  assert.equal(cell.direction, 'SELL');
});

test('表头版式：委托列回退（无成交列时按委托价格/数量还原并提示）', () => {
  const items = [
    item('委托日期', 40, 100, 130, 130), item('证券代码', 200, 100, 290, 130), item('证券名称', 340, 100, 430, 130),
    item('委托价格', 500, 100, 580, 130), item('委托数量', 640, 100, 720, 130), item('状态', 780, 100, 860, 130),
    item('2026-12-11 09:35:24', 60, 150, 150, 180), item('601318', 220, 150, 310, 180), item('中国平安', 360, 150, 450, 180),
    item('32.6', 520, 150, 610, 180), item('5', 660, 150, 730, 180), item('已成', 800, 150, 860, 180)
  ];
  const res = ListLayoutParser.parse(items, template, opt());
  assert.equal(res.matched, true, res.reason);
  const grid = res.grid as TableGrid;
  assert.ok(grid.warnings.some(w => w.indexOf('委托') >= 0));
  assert.equal(rows(grid)[0][3], '32.6');
  // 无成交金额：价格/数量齐全即为记录；方向未知 → 待处理
  assert.equal(reviewOf(grid, 1), 'pending');
});

test('空列表（仅表头）→ 0 条记录的诚实结果', () => {
  const res = ListLayoutParser.parse(headerItems, template, opt());
  assert.equal(res.matched, true);
  assert.equal(res.recordCount, 0);
  const grid = res.grid as TableGrid;
  assert.equal(grid.rowCount, 1);
  assert.equal(grid.warnings.length, 1);
});

test('噪声条目（状态词、字段标签）不成为字段', () => {
  const items = tabular([], false);
  // 在第一行附近插入状态词与字段标签（OCR 把「成交金额:」识别为独立条目）
  const y = 150;
  items.push(item('已成', 1100, y, 1160, y + 30));
  items.push(item('成交金额:', 1050, y, 1150, y + 30));
  const res = ListLayoutParser.parse(items, template, opt());
  const grid = res.grid as TableGrid;
  assert.equal(rows(grid)[0][5], '3260.00');
});

test('模板 JSON 资产与 ArkTS 常量一致', () => {
  const asset = JSON.parse(fs.readFileSync(path.join(process.cwd(), 'entry/src/main/ets/core/template/assets/broker_trades_v1.json'), 'utf8'));
  assert.deepEqual(asset, template);
});

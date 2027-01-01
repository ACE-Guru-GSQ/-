import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ValueParser } from '../.core/text/ValueParser.ts';

test('纯数字识别', () => {
  assert.deepEqual(ValueParser.parse('123'), { kind: 'number', num: 123, percent: false });
  assert.deepEqual(ValueParser.parse('3.14'), { kind: 'number', num: 3.14, percent: false });
  assert.deepEqual(ValueParser.parse('1,234.5'), { kind: 'number', num: 1234.5, percent: false });
  assert.deepEqual(ValueParser.parse('0.5'), { kind: 'number', num: 0.5, percent: false });
});

test('货币符号与负数', () => {
  assert.deepEqual(ValueParser.parse('¥12,000'), { kind: 'number', num: 12000, percent: false });
  assert.deepEqual(ValueParser.parse('$99.9'), { kind: 'number', num: 99.9, percent: false });
  assert.deepEqual(ValueParser.parse('-42'), { kind: 'number', num: -42, percent: false });
  assert.deepEqual(ValueParser.parse('(500)'), { kind: 'number', num: -500, percent: false });
  assert.deepEqual(ValueParser.parse('（２００）'), { kind: 'number', num: -200, percent: false });
});

test('百分比', () => {
  assert.deepEqual(ValueParser.parse('45%'), { kind: 'number', num: 0.45, percent: true });
  assert.deepEqual(ValueParser.parse('12.5%'), { kind: 'number', num: 0.125, percent: true });
});

test('非数字按文本处理（不猜测）', () => {
  assert.equal(ValueParser.parse('ABC').kind, 'text');
  assert.equal(ValueParser.parse('').kind, 'text');
  assert.equal(ValueParser.parse('12,34').kind, 'text');
  assert.equal(ValueParser.parse('12a34').kind, 'text');
  assert.equal(ValueParser.parse('2024-13-40').kind, 'text');
  assert.equal(ValueParser.parse('13:30').kind, 'text');
});

test('ISO 日期', () => {
  const v = ValueParser.parse('2024-01-05');
  assert.equal(v.kind, 'date');
  assert.equal(v.num, 45296); // 2024-01-01 = 45292（Excel 基准）
  assert.equal(ValueParser.parse('2024-1-5').num, 45296);
});

test('中文日期', () => {
  const v = ValueParser.parse('2024年3月8日');
  assert.equal(v.kind, 'date');
  assert.equal(v.num, 45359);
  const v2 = ValueParser.parse('2024年12月');
  assert.equal(v2.kind, 'date');
  assert.equal(v2.num, ValueParser.serialOf(2024, 12, 1));
});

test('斜杠日期（含日月歧义处理）', () => {
  assert.equal(ValueParser.parse('2024/1/5').num, 45296);
  assert.equal(ValueParser.parse('1/2/2024').num, ValueParser.serialOf(2024, 1, 2));
  // 13/2/2024：首段 >12 → 判定"日"在前
  assert.equal(ValueParser.parse('13/2/2024').num, ValueParser.serialOf(2024, 2, 13));
});

test('日期时间组合', () => {
  const v = ValueParser.parseWithTime('2024-01-05 12:30');
  assert.equal(v.kind, 'date');
  assert.ok(Math.abs(v.num - (45296 + 0.5208333333333)) < 1e-9);
});

test('非法日期回退为文本', () => {
  assert.equal(ValueParser.parse('2024-02-30').kind, 'text');
  assert.equal(ValueParser.parse('1899-12-31').kind, 'text'); // 低于 1900 不接受
});

test('全角数字归一化', () => {
  assert.deepEqual(ValueParser.parse('１２３'), { kind: 'number', num: 123, percent: false });
});

test('1900 闰年缺陷处理', () => {
  // Excel 中 1900-03-01 = 61
  assert.equal(ValueParser.serialOf(1900, 3, 1), 61);
});

// ---- 最终审计补充：1900 日期系统与年月歧义 ----
test('Excel 1900 日期系统：1900 年 1~2 月序列值修正', () => {
  assert.equal(ValueParser.serialOf(1900, 1, 1), 1, 'Excel 序列 1 = 1900-01-01');
  assert.equal(ValueParser.serialOf(1900, 2, 28), 59, 'Excel 序列 59 = 1900-02-28');
  assert.equal(ValueParser.serialOf(1900, 3, 1), 61, 'Excel 跳过不存在的 1900-02-29');
  assert.equal(ValueParser.serialOf(1900, 1, 5), 5);
});

test('"2024-01" 这类歧义写法不再被当作年月日期；"2024.1" 是合法小数', () => {
  assert.deepEqual(ValueParser.parse('2024.1'), { kind: 'number', num: 2024.1, percent: false }, '小数优先于年月猜测');
  assert.equal(ValueParser.parse('2024-01').kind, 'text');
  assert.equal(ValueParser.parse('2024年1月').kind, 'date', '中文年月仍识别为日期');
});

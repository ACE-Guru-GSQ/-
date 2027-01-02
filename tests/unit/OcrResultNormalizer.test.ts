/**
 * OCR 结果归一化测试（测试替身 = 官方 API 参考记载的 TextRecognitionResult 结构）。
 * 说明：这里验证的是「适配层对系统返回值的解析与重建逻辑」，不是系统 OCR 本身的识别效果。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { OcrResultNormalizer } from '../.core/ocr/OcrResultNormalizer.ts';
import { TableStructureEngine } from '../.core/table/TableStructureEngine.ts';

function word(text: string, x0: number, y0: number, x1: number, y1: number) {
  return {
    value: text,
    cornerPoints: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }]
  };
}

/** 官方结构：value + blocks[].lines[].words[].cornerPoints；同一表格行的各单元格在同一条 line 内 */
function salesTableOcr() {
  return {
    value: '姓名 数量 金额\n张三 10 1200.50\n李四 5 300',
    blocks: [
      {
        value: '姓名 数量 金额',
        lines: [
          { value: '姓名 数量 金额', words: [word('姓名', 50, 100, 150, 130), word('数量', 400, 100, 500, 130), word('金额', 800, 100, 920, 130)] }
        ]
      },
      {
        value: '张三 10 1200.50',
        lines: [
          { value: '张三 10 1200.50', words: [word('张三', 50, 145, 140, 175), word('10', 400, 145, 460, 175), word('1200.50', 800, 145, 900, 175)] }
        ]
      },
      {
        value: '李四 5 300',
        lines: [
          { value: '李四 5 300', words: [word('李四', 50, 190, 140, 220), word('5', 400, 190, 460, 220), word('300', 800, 190, 880, 220)] }
        ]
      }
    ]
  };
}

test('官方结构：词级坐标被提取，不再误判为降级', () => {
  const r = OcrResultNormalizer.normalize(salesTableOcr(), 1000, 500);
  assert.equal(r.degraded, false, '词级 cornerPoints 可用时应视为有坐标');
  assert.equal(r.items.length, 9, '3 行 × 3 个单元格文本段');
  assert.equal(r.fullText, '姓名 数量 金额\n张三 10 1200.50\n李四 5 300');
});

test('官方结构：同一行的多个单元格拆分为独立文本段（列分析的前提）', () => {
  const r = OcrResultNormalizer.normalize(salesTableOcr(), 1000, 500);
  const firstRow = r.items.filter(i => i.box.y0 === 100);
  assert.deepEqual(firstRow.map(i => i.text), ['姓名', '数量', '金额']);
  assert.deepEqual(firstRow.map(i => [i.box.x0, i.box.x1]), [[50, 150], [400, 500], [800, 920]]);
});

test('同一单元格内的多个相邻词合并为一个文本段', () => {
  const data = {
    value: 'New York 100',
    blocks: [{ lines: [{ value: 'New York 100', words: [
      word('New', 50, 100, 90, 130), word('York', 96, 100, 140, 130), word('100', 400, 100, 460, 130)
    ] }] }]
  };
  const r = OcrResultNormalizer.normalize(data, 800, 300);
  assert.equal(r.items.length, 2);
  assert.equal(r.items[0].text, 'New York', '拉丁词之间以空格连接');
  assert.equal(r.items[0].box.x1, 140, '合并后外接框覆盖全部词');
  assert.equal(r.items[1].text, '100');
});

test('CJK 词合并不加空格', () => {
  const data = { blocks: [{ lines: [{ words: [word('无线', 50, 100, 90, 130), word('鼠标', 90, 100, 130, 130)] }] }] };
  const r = OcrResultNormalizer.normalize(data, 400, 300);
  assert.equal(r.items.length, 1);
  assert.equal(r.items[0].text, '无线鼠标');
});

test('文本段乱序时按 (y, x) 排序', () => {
  const data = { blocks: [{ lines: [{ words: [word('B', 400, 100, 450, 130), word('A', 50, 100, 100, 130)] }] }] };
  const r = OcrResultNormalizer.normalize(data, 500, 300);
  assert.deepEqual(r.items.map(i => i.text), ['A', 'B']);
});

test('无坐标（仅有行文本）→ 诚实降级 degraded=true', () => {
  const data = { value: '第一行\n第二行', blocks: [{ lines: [{ value: '第一行' }] }, { lines: [{ value: '第二行' }] }] };
  const r = OcrResultNormalizer.normalize(data, 500, 300);
  assert.equal(r.degraded, true);
  assert.equal(r.items.length, 2);
  assert.deepEqual(r.items.map(i => i.text), ['第一行', '第二行']);
});

test('空结果 → 空列表且不降级', () => {
  assert.deepEqual(OcrResultNormalizer.normalize({ value: '', blocks: [] }, 100, 100).items, []);
  const r = OcrResultNormalizer.normalize(null, 100, 100);
  assert.equal(r.items.length, 0);
  assert.equal(r.degraded, false);
});

test('仅整段文本无结构 → 按换行降级', () => {
  const r = OcrResultNormalizer.normalize({ value: '甲\n乙\n丙' }, 200, 200);
  assert.equal(r.degraded, true);
  assert.deepEqual(r.items.map(i => i.text), ['甲', '乙', '丙']);
});

test('兼容行级 boundingBox 形态', () => {
  const data = { lines: [{ value: 'A', boundingBox: { left: 10, top: 20, right: 60, bottom: 50 } }, { value: 'B', boundingBox: { x: 100, y: 20, width: 40, height: 30 } }] };
  const r = OcrResultNormalizer.normalize(data, 300, 200);
  assert.equal(r.degraded, false);
  assert.deepEqual(r.items.map(i => [i.text, i.box.x0, i.box.x1]), [['A', 10, 60], ['B', 100, 140]]);
});

test('非法输入不崩溃', () => {
  assert.equal(OcrResultNormalizer.normalize('not-json' as unknown as object, 10, 10).items.length, 0);
  assert.equal(OcrResultNormalizer.normalize([1, 2, 3] as unknown as object, 10, 10).items.length, 0);
  const bad = { blocks: [{ lines: [{ words: [{ value: 'X', cornerPoints: [{ x: 'a', y: 1 }] }] }] }] };
  const badRes = OcrResultNormalizer.normalize(bad, 10, 10);
  assert.equal(badRes.degraded, true, '词坐标非法时退回行文本降级（不得标记为有坐标）');
  assert.equal(badRes.items.length, 1, '已识别文字不得丢失');
  assert.equal(badRes.items[0].text, 'X');
});

test('归一化结果直接驱动表格结构还原（3×3）', () => {
  const r = OcrResultNormalizer.normalize(salesTableOcr(), 1000, 500);
  const grids = TableStructureEngine.buildFromFlow(r.items, r.pageWidth, r.pageHeight);
  assert.equal(grids.length, 1);
  assert.equal(grids[0].rowCount, 3);
  assert.equal(grids[0].colCount, 3);
  assert.equal(grids[0].hasHeader, true);
});

test('同一行中部分词无坐标：有坐标的词成段，缺坐标的词补录且不丢失', () => {
  const w = (value: string, x0: number, y0: number, x1: number, y1: number) => ({ value, cornerPoints: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }] });
  const data = { blocks: [{ lines: [{ words: [w('A', 10, 10, 50, 30), { value: 'B' }, w('C', 100, 10, 140, 30)] }] }] };
  const r = OcrResultNormalizer.normalize(data, 300, 200);
  assert.deepEqual(r.items.map(i => i.text), ['A', 'C', 'B'], '缺坐标词以合成整行补录在该行之后');
  assert.equal(r.degraded, false, '仍有真实坐标，不整体降级');
  assert.equal(r.items[2].box.x0, 0);
  assert.equal(r.items[2].box.x1, 300);
  assert.ok(r.items[2].box.y0 >= 30, '补录行位于已知坐标之下');
  assert.ok(r.warnings.some(x => x.indexOf('缺少坐标') >= 0));
});

test('文本段间距阈值以新段词高为基准：高词不会导致后续相邻单元格被合并', () => {
  const w = (value: string, x0: number, y0: number, x1: number, y1: number) => ({ value, cornerPoints: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }] });
  // Ag 高 40；B、C 高 20，间距 15 > 0.5×20=10 → 应各自成段
  const data = { blocks: [{ lines: [{ words: [w('Ag', 10, 0, 60, 40), w('B', 400, 10, 420, 30), w('C', 435, 10, 455, 30)] }] }] };
  const r = OcrResultNormalizer.normalize(data, 600, 100);
  assert.deepEqual(r.items.map(i => i.text), ['Ag', 'B', 'C']);
});

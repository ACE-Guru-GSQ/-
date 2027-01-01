/**
 * 端到端（OCR 测试替身）：按 CoreVisionKit textRecognition 官方文档结构构造识别结果
 * （blocks→lines→words，坐标仅在词级）→ 归一化 → 识别决策 → 表格结构 → 多图规划 → XLSX
 * → 独立 Python 解析读回数值逐格比对。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { OcrResultNormalizer } from '../.core/ocr/OcrResultNormalizer.ts';
import { RecognitionLogic } from '../.core/ocr/RecognitionLogic.ts';
import { ImageAlgorithms } from '../.core/image/ImageAlgorithms.ts';
import { MultiImagePlanner } from '../.core/table/MultiImagePlanner.ts';
import { XlsxWriter } from '../.core/xlsx/XlsxWriter.ts';
import type { GridLines } from '../.core/model/Types.ts';

interface WordJson { value: string; cornerPoints: { x: number; y: number }[] }
interface LineJson { words: WordJson[] }
interface BlockJson { lines: LineJson[] }

function word(value: string, x0: number, y0: number, x1: number, y1: number): WordJson {
  return { value, cornerPoints: [{ x: x0, y: y0 }, { x: x1, y: y0 }, { x: x1, y: y1 }, { x: x0, y: y1 }] };
}

/** 模拟一张 1200×800 的有框表格照片：4 列 × 4 行（表头 + 3 数据行），线宽 3px */
const W = 1200;
const H = 800;
const COLS = [200, 420, 640, 860, 1080];
const ROWS = [160, 240, 320, 400, 480];

function page(): BlockJson[] {
  const header = [word('产品', 230, 185, 300, 215), word('单价', 450, 185, 520, 215), word('折扣', 670, 185, 740, 215), word('销售额', 890, 185, 990, 215)];
  const r1 = [word('笔记本电脑', 215, 265, 400, 295), word('6999', 470, 265, 530, 295), word('15%', 700, 265, 740, 295), word('209970', 890, 265, 990, 295)];
  const r2 = [word('无线鼠标', 215, 345, 340, 375), word('129', 480, 345, 520, 375), word('20%', 700, 345, 740, 375), word('12642', 890, 345, 970, 375)];
  const r3 = [word('机械键盘', 215, 425, 340, 455), word('899', 480, 425, 520, 455), word('10%', 700, 425, 740, 455), word('8091', 890, 425, 970, 455)];
  return [{ lines: [{ words: header }, { words: r1 }, { words: r2 }, { words: r3 }] }];
}

/** 合成二值图：仅表格线（与 page() 几何一致），用于真实的线检测 */
function linesImage(): { data: Uint8Array; width: number; height: number } {
  const data = new Uint8Array(W * H); // 0 = 墨迹
  data.fill(255);
  for (const y of ROWS) {
    for (let dy = 0; dy < 3; dy++) {
      for (let x = COLS[0]; x <= COLS[COLS.length - 1]; x++) {
        data[(y + dy) * W + x] = 0;
      }
    }
  }
  for (const x of COLS) {
    for (let dx = 0; dx < 3; dx++) {
      for (let y = ROWS[0]; y <= ROWS[ROWS.length - 1] + 2; y++) {
        data[y * W + x + dx] = 0;
      }
    }
  }
  return { data, width: W, height: H };
}

function pyValues(file: string): Record<string, Record<string, string | number>> {
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--dump-values', file], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  assert.equal(py.status, 0, py.stderr);
  return JSON.parse(py.stdout) as Record<string, Record<string, string | number>>;
}

test('官方 OCR 结构 + 真实线检测 → 边框模式 4×4 → XLSX 数值逐格一致', () => {
  // 1. 图像算法：从合成二值图检测表格线（真实算法，非预填）
  const bw = ImageAlgorithms.binarize(linesImage(), 128);
  const lines: GridLines = ImageAlgorithms.detectLines(bw, 0.45);
  assert.equal(lines.xs.length, 5, '竖线 ' + JSON.stringify(lines.xs));
  assert.equal(lines.ys.length, 5, '横线 ' + JSON.stringify(lines.ys));
  for (let i = 0; i < COLS.length; i++) {
    assert.ok(Math.abs(lines.xs[i] - (COLS[i] + 1)) <= 1, `竖线 ${i}: ${lines.xs[i]}`);
    assert.ok(Math.abs(lines.ys[i] - (ROWS[i] + 1)) <= 1, `横线 ${i}: ${lines.ys[i]}`);
  }

  // 2. 归一化：词级坐标 → 文本段
  const ocr = OcrResultNormalizer.normalize({ value: '产品 单价 折扣 销售额 ...', blocks: page() }, W, H);
  assert.equal(ocr.degraded, false);
  assert.equal(ocr.items.length, 16);

  // 3. 识别决策：有坐标 + 有线 → 边框模式
  const res = RecognitionLogic.buildPageGrid(ocr, lines, W, H);
  assert.equal(res.mode, 'lines');
  assert.equal(res.grid.rowCount, 4);
  assert.equal(res.grid.colCount, 4);
  assert.equal(res.grid.hasHeader, true);

  // 4. 导出规划 + XLSX
  const [wb] = MultiImagePlanner.plan([res.grid], ['销售表'], { mode: 'perImageSheets', baseName: 'OCR端到端' });
  assert.equal(wb.sheets[0].name, '销售表');
  const bytes = XlsxWriter.buildWorkbook(wb);
  const outDir = path.join(process.cwd(), 'tests/out');
  fs.mkdirSync(outDir, { recursive: true });
  const file = path.join(outDir, 'ocr_e2e.xlsx');
  fs.writeFileSync(file, bytes);

  // 5. 独立验证 + 逐格比对（行 1 为自动识别的表头，数据从第 2 行起）
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--strict', file], { encoding: 'utf8' });
  assert.equal(py.status, 0, py.stdout + py.stderr);
  const v = pyValues(file)['销售表'];
  assert.equal(v['A1'], '产品');
  assert.equal(v['D1'], '销售额');
  assert.equal(v['A2'], '笔记本电脑');
  assert.equal(v['B2'], 6999, '数字按数值写出');
  assert.equal(v['C3'], 0.2, '百分比写为 0.2 + 百分比样式');
  assert.equal(v['D4'], 8091);
  assert.equal(Object.keys(v).length, 16, '恰好 16 个非空单元格');
});

test('降级路径（OCR 无坐标）→ 单列网格仍可导出合法 XLSX，且警告进入工作簿', () => {
  const data = { blocks: [{ lines: [{ value: '姓名 数量' }, { value: '苹果 3' }] }] }; // 仅有行文本
  const ocr = OcrResultNormalizer.normalize(data, 800, 600);
  assert.equal(ocr.degraded, true);
  const res = RecognitionLogic.buildPageGrid(ocr, { xs: [], ys: [] }, 800, 600);
  assert.equal(res.mode, 'degraded');
  assert.equal(res.grid.colCount, 1);
  assert.ok(res.warnings.some(w => w.indexOf('坐标') >= 0));
  const [wb] = MultiImagePlanner.plan([res.grid], ['降级'], { mode: 'perImageSheets', baseName: '降级导出' });
  wb.warnings = res.warnings.slice();
  const file = path.join(process.cwd(), 'tests/out', 'degraded.xlsx');
  fs.writeFileSync(file, XlsxWriter.buildWorkbook(wb));
  const py = spawnSync('python3', ['-I', 'scripts/verify_xlsx.py', '--strict', file], { encoding: 'utf8' });
  assert.equal(py.status, 0, py.stdout + py.stderr);
  assert.equal(pyValues(file)['降级']['A1'], '姓名 数量');
});

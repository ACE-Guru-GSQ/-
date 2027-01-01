/**
 * 图像算法测试（确定性合成图像，验证真实算法输出而非预填结果）。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { ImageAlgorithms } from '../.core/image/ImageAlgorithms.ts';
import type { GrayImage } from '../.core/image/ImageAlgorithms.ts';

function blank(w: number, h: number, value = 255): GrayImage {
  return { data: new Uint8Array(w * h).fill(value), width: w, height: h };
}

test('EXIF 方向映射覆盖全部 8 种（含 8=旋转270 的历史缺陷修正）', () => {
  const rot = (o: string) => ImageAlgorithms.orientationAction(o);
  assert.deepEqual(rot('Top-left'), { rotate: 0, flipH: false, flipV: false });
  assert.deepEqual(rot('Top-right'), { rotate: 0, flipH: true, flipV: false });
  assert.deepEqual(rot('Bottom-right'), { rotate: 180, flipH: false, flipV: false });
  assert.deepEqual(rot('Bottom-left'), { rotate: 0, flipH: false, flipV: true });
  assert.deepEqual(rot('Right-top'), { rotate: 90, flipH: false, flipV: false });
  assert.deepEqual(rot('Left-bottom'), { rotate: 270, flipH: false, flipV: false }, '此前被错误映射为 90');
  assert.deepEqual(rot('Left-top'), { rotate: 90, flipH: true, flipV: false });
  assert.deepEqual(rot('Right-bottom'), { rotate: 270, flipH: true, flipV: false });
  // 数字形态与空值
  assert.equal(rot('6').rotate, 90);
  assert.equal(rot('8').rotate, 270);
  assert.deepEqual(rot(''), { rotate: 0, flipH: false, flipV: false });
});

test('限幅缩放', () => {
  assert.equal(ImageAlgorithms.limitScale(100, 200, 1600), 1);
  assert.equal(ImageAlgorithms.limitScale(4000, 3000, 1600), 0.4);
  assert.equal(ImageAlgorithms.limitScale(0, 0, 1600), 1);
});

test('灰度化使用 BT.601 权重且忽略多余字节', () => {
  const rgba = new Uint8Array([255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255, 255, 255, 255, 255]);
  const g = ImageAlgorithms.toGrayFromRgba(rgba, 2, 2);
  assert.deepEqual(Array.from(g.data), [76, 150, 29, 255]);
});

test('Otsu 阈值落在双峰之间', () => {
  const img = blank(200, 100);
  for (let y = 20; y < 80; y++) {
    for (let x = 20; x < 180; x++) {
      img.data[y * 200 + x] = 30; // 暗色块
    }
  }
  const t = ImageAlgorithms.otsuThreshold(img);
  assert.ok(t >= 30 && t < 255, `阈值应落在两峰之间（含暗峰上沿），实际 ${t}`);
  const bw = ImageAlgorithms.binarize(img, t);
  // 逐像素与真值掩膜比对：Otsu 阈值 + binarize 必须完整复现暗色块
  let mismatch = 0;
  for (let i = 0; i < img.data.length; i++) {
    const truth = img.data[i] === 30 ? 1 : 0;
    if (bw.data[i] !== truth) {
      mismatch++;
    }
  }
  assert.equal(mismatch, 0, '二值化结果应与真值完全一致');
});

test('全白/全黑图像的 Otsu 不崩溃且可二值化', () => {
  const white = ImageAlgorithms.otsuThreshold(blank(10, 10));
  const black = ImageAlgorithms.otsuThreshold(blank(10, 10, 0));
  assert.ok(white >= 0 && white <= 255);
  assert.ok(black >= 0 && black <= 255);
  assert.equal(ImageAlgorithms.binarize(blank(10, 10), white).data.length, 100);
});

test('表格线检测：合成 3×3 网格线被精确定位', () => {
  const w = 600;
  const h = 400;
  const img = blank(w, h);
  const hs = [50, 150, 250, 350];
  const vs = [60, 220, 380, 540];
  for (const y of hs) {
    for (let x = vs[0]; x <= vs[vs.length - 1]; x++) {
      img.data[y * w + x] = 0;
    }
  }
  for (const x of vs) {
    for (let y = hs[0]; y <= hs[hs.length - 1]; y++) {
      img.data[y * w + x] = 0;
    }
  }
  const bw = ImageAlgorithms.binarize(img, 128);
  const lines = ImageAlgorithms.detectLines(bw, 0.4);
  assert.deepEqual(lines.ys, hs);
  assert.deepEqual(lines.xs, vs);
});

test('表格线检测：无线图像不产生伪线', () => {
  const img = blank(300, 200);
  // 零散文字点
  for (let i = 0; i < 500; i++) {
    img.data[(i * 37) % img.data.length] = 0;
  }
  const lines = ImageAlgorithms.detectLines(ImageAlgorithms.binarize(img, 128));
  assert.deepEqual(lines.xs, []);
  assert.deepEqual(lines.ys, []);
});

test('倾斜估计：合成倾斜文本行 → 角度在 ±1° 内', () => {
  const w = 800;
  const h = 600;
  const img = blank(w, h);
  const tilt = 3; // 向右下倾斜 3°
  const tan = Math.tan(tilt * Math.PI / 180);
  for (const base of [100, 200, 300, 400, 500]) {
    for (let x = 40; x < 760; x++) {
      const y = Math.round(base + x * tan);
      if (y >= 0 && y < h) {
        img.data[y * w + x] = 0; // 水平线（模拟文本行/表格线）
      }
    }
  }
  const angle = ImageAlgorithms.estimateSkew(img);
  assert.ok(Math.abs(angle + tilt) <= 1, `估计角度应约为 -3（用于顺时针旋转 -3° 纠正），实际 ${angle}`);
});

test('倾斜估计：图像过小/墨迹过少返回 0', () => {
  assert.equal(ImageAlgorithms.estimateSkew(blank(10, 10)), 0);
  assert.equal(ImageAlgorithms.estimateSkew({ data: new Uint8Array(0), width: 0, height: 0 }), 0);
});

test('位置聚类合并粗线', () => {
  assert.deepEqual(ImageAlgorithms.clusterPositions([10, 11, 12, 100, 102], 3), [11, 101]);
  assert.deepEqual(ImageAlgorithms.clusterPositions([], 3), []);
});

/**
 * 图像算法（纯 TypeScript，零平台依赖）：
 *   EXIF 方向映射 / 灰度化 / Otsu 阈值 / 二值化 / 倾斜估计 / 表格线检测。
 * 与 ImagePreprocessor（平台像素访问）分离，使算法可用合成图像在 Node 中确定性测试。
 */
import type { GridLines, TextItem } from '../model/Types';
import { Geom } from '../util/Geom';

export interface GrayImage {
  data: Uint8Array;
  width: number;
  height: number;
}

/** EXIF 方向 → 需要施加的变换（rotate 为顺时针角度） */
export interface OrientationAction {
  rotate: number;
  flipH: boolean;
  flipV: boolean;
}

export class ImageAlgorithms {
  static limitScale(w: number, h: number, maxSide: number): number {
    const m = Math.max(w, h);
    if (m <= maxSide || m <= 0) {
      return 1;
    }
    return maxSide / m;
  }

  /**
   * EXIF Orientation（名称或 1~8）→ 显示校正动作。
   * 1/Top-left 原样；2/Top-right 水平翻转；3/Bottom-right 旋转180；
   * 4/Bottom-left 垂直翻转；5/Left-top 旋转90+水平翻转；6/Right-top 旋转90；
   * 7/Right-bottom 旋转270+水平翻转；8/Left-bottom 旋转270。
   */
  static orientationAction(orientation: string): OrientationAction {
    const o = orientation.trim().toLowerCase();
    const none: OrientationAction = { rotate: 0, flipH: false, flipV: false };
    if (o.length === 0) {
      return none;
    }
    const num = /^[1-8]$/.test(o) ? Number(o) : 0;
    let kind = num;
    if (kind === 0) {
      if (o.indexOf('top-left') === 0) {
        kind = 1;
      } else if (o.indexOf('top-right') === 0) {
        kind = 2;
      } else if (o.indexOf('bottom-right') === 0) {
        kind = 3;
      } else if (o.indexOf('bottom-left') === 0) {
        kind = 4;
      } else if (o.indexOf('left-top') === 0) {
        kind = 5;
      } else if (o.indexOf('right-top') === 0) {
        kind = 6;
      } else if (o.indexOf('right-bottom') === 0) {
        kind = 7;
      } else if (o.indexOf('left-bottom') === 0) {
        kind = 8;
      }
    }
    if (kind === 2) {
      const a: OrientationAction = { rotate: 0, flipH: true, flipV: false };
      return a;
    }
    if (kind === 3) {
      const a: OrientationAction = { rotate: 180, flipH: false, flipV: false };
      return a;
    }
    if (kind === 4) {
      const a: OrientationAction = { rotate: 0, flipH: false, flipV: true };
      return a;
    }
    if (kind === 5) {
      const a: OrientationAction = { rotate: 90, flipH: true, flipV: false };
      return a;
    }
    if (kind === 6) {
      const a: OrientationAction = { rotate: 90, flipH: false, flipV: false };
      return a;
    }
    if (kind === 7) {
      const a: OrientationAction = { rotate: 270, flipH: true, flipV: false };
      return a;
    }
    if (kind === 8) {
      const a: OrientationAction = { rotate: 270, flipH: false, flipV: false };
      return a;
    }
    return none;
  }

  /** RGBA_8888 字节 → 灰度（ITU-R BT.601 权重） */
  static toGrayFromRgba(rgba: Uint8Array, w: number, h: number): GrayImage {
    const g = new Uint8Array(w * h);
    const n = Math.min(w * h, (rgba.length / 4) | 0);
    for (let i = 0; i < n; i++) {
      const j = i * 4;
      g[i] = (rgba[j] * 299 + rgba[j + 1] * 587 + rgba[j + 2] * 114 + 500) / 1000 | 0; // 四舍五入
    }
    const gi: GrayImage = { data: g, width: w, height: h };
    return gi;
  }

  /** Otsu 全局阈值（类间方差最大化） */
  static otsuThreshold(gray: GrayImage): number {
    const hist = new Int32Array(256);
    const n = gray.data.length;
    for (let i = 0; i < n; i++) {
      hist[gray.data[i]]++;
    }
    let sumAll = 0;
    for (let t = 0; t < 256; t++) {
      sumAll += t * hist[t];
    }
    let sumB = 0;
    let wB = 0;
    let best = 127;
    let bestVar = -1;
    for (let t = 0; t < 256; t++) {
      wB += hist[t];
      if (wB === 0) {
        continue;
      }
      const wF = n - wB;
      if (wF === 0) {
        break;
      }
      sumB += t * hist[t];
      const mB = sumB / wB;
      const mF = (sumAll - sumB) / wF;
      const diff = mB - mF;
      const v = wB * wF * diff * diff;
      if (v > bestVar) {
        bestVar = v;
        best = t;
      }
    }
    return best;
  }

  /**
   * 二值化：不高于阈值记为墨迹(1)，否则 0。
   * 与 otsuThreshold 的分类约定一致（阈值 t 表示 [0..t] 为暗类），避免恰好等于阈值的像素丢失。
   */
  static binarize(gray: GrayImage, threshold: number): GrayImage {
    const bw = new Uint8Array(gray.data.length);
    for (let i = 0; i < bw.length; i++) {
      bw[i] = gray.data[i] <= threshold ? 1 : 0;
    }
    const out: GrayImage = { data: bw, width: gray.width, height: gray.height };
    return out;
  }

  /**
   * 倾斜估计：对暗像素做旋转水平投影，投影方差最大（行最锐利）的角度即倾斜角。
   * 范围 [minDeg, maxDeg]，步长 1°；暗像素数量不足时返回 0。
   */
  static estimateSkew(gray: GrayImage, minDeg: number = -6, maxDeg: number = 6): number {
    const w = gray.width;
    const h = gray.height;
    if (w <= 0 || h <= 0 || gray.data.length < w * h) {
      return 0;
    }
    const step = Math.max(1, Math.floor(Math.max(w, h) / 400));
    let sum = 0;
    for (let i = 0; i < gray.data.length; i++) {
      sum += gray.data[i];
    }
    const mean = sum / gray.data.length;
    const darkLimit = mean * 0.7;
    const xs: number[] = [];
    const ys: number[] = [];
    for (let y = 0; y < h; y += step) {
      for (let x = 0; x < w; x += step) {
        if (gray.data[y * w + x] < darkLimit) {
          xs.push(x);
          ys.push(y);
        }
      }
    }
    const n = xs.length;
    if (n < 100) {
      return 0;
    }
    // 行索引区间（旋转后 y' 范围）→ 紧凑桶
    let bestAngle = 0;
    let bestScore = -1;
    const buckets = new Int32Array(h + w + 4);
    for (let a = minDeg; a <= maxDeg; a++) {
      buckets.fill(0);
      const rad = a * Math.PI / 180;
      const sn = Math.sin(rad);
      const cs = Math.cos(rad);
      let minY = Number.MAX_VALUE;
      const yArr = new Int32Array(n);
      for (let i = 0; i < n; i++) {
        const yy = Math.round(xs[i] * sn + ys[i] * cs);
        yArr[i] = yy;
        if (yy < minY) {
          minY = yy;
        }
      }
      let used = 0;
      for (let i = 0; i < n; i++) {
        const idx = yArr[i] - minY;
        if (buckets[idx] === 0) {
          used++;
        }
        buckets[idx]++;
      }
      let s = 0;
      let s2 = 0;
      for (let i = 0; i < buckets.length; i++) {
        const v = buckets[i];
        if (v > 0) {
          s += v;
          s2 += v * v;
        }
      }
      const count = used || 1;
      const variance = s2 / count - (s / count) * (s / count);
      if (variance > bestScore) {
        bestScore = variance;
        bestAngle = a;
      }
    }
    return bestAngle;
  }

  /**
   * 表格线检测：在二值图上寻找长直墨迹行程。
   * 水平线：某行存在 ≥ minRunRatio × 墨迹内容宽度的连续墨迹（允许 ≤2px 断点）；
   * 垂直线：某列存在 ≥ minRunRatio × 墨迹内容高度的连续墨迹。
   * 以内容包围盒（而非整图）为基准，表格只占画面一部分时也能检出。
   * 相近位置（线有粗细）聚合为单条线。
   */
  static detectLines(bw: GrayImage, minRunRatio: number = 0.45): GridLines {
    const data = bw.data;
    const w = bw.width;
    const h = bw.height;
    let minX = w;
    let maxX = -1;
    let minY = h;
    let maxY = -1;
    for (let i = 0; i < data.length; i++) {
      if (data[i] === 1) {
        const x = i % w;
        const y = (i - x) / w;
        if (x < minX) {
          minX = x;
        }
        if (x > maxX) {
          maxX = x;
        }
        if (y < minY) {
          minY = y;
        }
        if (y > maxY) {
          maxY = y;
        }
      }
    }
    const empty: GridLines = { xs: [], ys: [] };
    if (maxX < 0) {
      return empty;
    }
    const contentW = Math.max(1, maxX - minX + 1);
    const contentH = Math.max(1, maxY - minY + 1);
    const minRunW = Math.max(40, Math.floor(contentW * minRunRatio));
    const minRunH = Math.max(40, Math.floor(contentH * minRunRatio));
    const hCand: number[] = [];
    for (let y = 0; y < h; y++) {
      if (ImageAlgorithms.longestRun(data, y * w, 1, w) >= minRunW) {
        hCand.push(y);
      }
    }
    const vCand: number[] = [];
    for (let x = 0; x < w; x++) {
      if (ImageAlgorithms.longestRun(data, x, w, h) >= minRunH) {
        vCand.push(x);
      }
    }
    const lines: GridLines = {
      xs: ImageAlgorithms.clusterPositions(vCand, 3),
      ys: ImageAlgorithms.clusterPositions(hCand, 3)
    };
    return lines;
  }

  /** 从 start 起、步长 stride、长度 len 的扫描线上最长连续墨迹（允许 ≤2px 断点） */
  private static longestRun(data: Uint8Array, start: number, stride: number, len: number): number {
    let run = 0;
    let gap = 0;
    let best = 0;
    let idx = start;
    for (let i = 0; i < len; i++) {
      if (data[idx] === 1) {
        run += 1 + Math.min(gap, 2);
        gap = 0;
        if (run > best) {
          best = run;
        }
      } else {
        gap++;
        if (gap > 2) {
          run = 0;
          gap = 0;
        }
      }
      idx += stride;
    }
    return best;
  }

  /** 相近位置聚类取中心（四舍五入均值） */
  static clusterPositions(positions: number[], tolerance: number): number[] {
    const arr = positions.slice().sort((a: number, b: number): number => a - b);
    const out: number[] = [];
    let group: number[] = [];
    for (const v of arr) {
      if (group.length > 0 && v - group[group.length - 1] > tolerance) {
        out.push(ImageAlgorithms.meanOf(group));
        group = [];
      }
      group.push(v);
    }
    if (group.length > 0) {
      out.push(ImageAlgorithms.meanOf(group));
    }
    return out;
  }

  private static meanOf(values: number[]): number {
    let s = 0;
    for (const v of values) {
      s += v;
    }
    return Math.round(s / values.length);
  }

  // ------------------------------------------------------------------
  // v2.0 无框启发式增强（借鉴 img2table 的隐式行/列与旋转检测思路）
  // ------------------------------------------------------------------

  /**
   * 隐式网格：无框列表 / 卡片中不存在真实边框线，但记录之间、文本行之间存在贯穿内容的留白带。
   * 在二值图的内容包围盒内做投影：
   *   - 水平留白带（整行无墨迹，高度 ≥ minGap 像素）→ 隐式行分隔线（带中心）
   *   - 垂直留白带（整列无墨迹）→ 隐式列分隔线
   * 返回 GridLines 且 implicit=true；调用方只能把它当作「候选切分」，不得当作边框。
   */
  static inferImplicitGrid(bw: GrayImage, minGap: number = 3): GridLines {
    const data = bw.data;
    const w = bw.width;
    const h = bw.height;
    let minX = w;
    let maxX = -1;
    let minY = h;
    let maxY = -1;
    for (let i = 0; i < data.length; i++) {
      if (data[i] === 1) {
        const x = i % w;
        const y = (i - x) / w;
        if (x < minX) {
          minX = x;
        }
        if (x > maxX) {
          maxX = x;
        }
        if (y < minY) {
          minY = y;
        }
        if (y > maxY) {
          maxY = y;
        }
      }
    }
    const out: GridLines = { xs: [], ys: [], implicit: true };
    if (maxX < 0 || maxY < 0) {
      return out;
    }
    const inkW = maxX - minX + 1;
    const inkH = maxY - minY + 1;
    // 行投影：每个 y 在内容宽度内的墨迹像素数
    const rowInk = new Int32Array(h);
    const colInk = new Int32Array(w);
    for (let y = minY; y <= maxY; y++) {
      const base = y * w;
      for (let x = minX; x <= maxX; x++) {
        if (data[base + x] === 1) {
          rowInk[y]++;
          colInk[x]++;
        }
      }
    }
    out.ys = ImageAlgorithms.blankRuns(rowInk, minY, maxY, minGap);
    out.xs = ImageAlgorithms.blankRuns(colInk, minX, maxX, minGap);
    void inkW;
    void inkH;
    return out;
  }

  /** 投影数组在 [from,to] 内连续为 0 且长度 ≥ minGap 的区段 → 区段中心（去掉首尾贴边的留白） */
  private static blankRuns(proj: Int32Array, from: number, to: number, minGap: number): number[] {
    const out: number[] = [];
    let start = -1;
    for (let i = from; i <= to; i++) {
      if (proj[i] === 0) {
        if (start < 0) {
          start = i;
        }
      } else {
        if (start >= 0 && i - start >= minGap && start > from) {
          out.push(Math.round((start + i - 1) / 2));
        }
        start = -1;
      }
    }
    return out;
  }

  /**
   * 文本框倾斜估计（旋转检测对照项）：同一文本行内相距足够远的两个文本框中心连线的斜率，
   * 取全部斜率的中位数 → 角度（度，逆时针为负）。样本不足返回 0。
   * 与 estimateSkew（像素投影）互相印证：二者差异显著时说明版面存在透视畸变或列带误判。
   */
  static estimateTextSkew(items: TextItem[]): number {
    const slopes: number[] = [];
    const n = items.length;
    for (let i = 0; i < n; i++) {
      for (let j = i + 1; j < n; j++) {
        const a = items[i].box;
        const b = items[j].box;
        const ov = Math.min(a.y1, b.y1) - Math.max(a.y0, b.y0);
        const minH = Math.min(Math.max(1, a.y1 - a.y0), Math.max(1, b.y1 - b.y0));
        const dx = Geom.centerX(b) - Geom.centerX(a);
        if (ov / minH >= 0.5 && Math.abs(dx) >= 4 * minH) {
          slopes.push((Geom.centerY(b) - Geom.centerY(a)) / dx);
        }
      }
    }
    if (slopes.length < 2) {
      return 0;
    }
    const m = Geom.median(slopes);
    if (!Number.isFinite(m)) {
      return 0;
    }
    return Math.atan(m) * 180 / Math.PI;
  }
}

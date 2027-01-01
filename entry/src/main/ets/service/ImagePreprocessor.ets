/**
 * 图像预处理管线（全部本地执行）：
 *  解码 → EXIF 方向校正 → 尺寸归一(≤1600) → 倾斜估计与去斜
 *  → 灰度化 → Otsu 二值化 → 表格线检测（供边框模式表格还原）。
 *
 * 所有处理均基于 PixelMap 像素数组，不调用任何网络能力。
 */
import { image } from '@kit.ImageKit';
import { fileIo } from '@kit.CoreFileKit';
import type { GridLines } from '../core/model/Types';

export interface GrayImage {
  data: Uint8Array;
  width: number;
  height: number;
}

export interface PreprocessResult {
  pixelMap: image.PixelMap;
  width: number;
  height: number;
  gridLines: GridLines;
  deskewAngle: number;
}

const MAX_SIDE = 1600;

export class ImagePreprocessor {
  /** 从相册 URI 解码并完成整套预处理 */
  static async preprocessUri(uri: string): Promise<PreprocessResult> {
    const file = await fileIo.open(uri, fileIo.OpenMode.READ_ONLY);
    let pm: image.PixelMap | null = null;
    try {
      const src = image.createImageSource(file.fd);
      let orientation = '';
      try {
        orientation = await src.getImageProperty(image.PropertyKey.ORIENTATION);
      } catch (e) {
        orientation = '';
      }
      // 先限幅解码（减少内存），再做方向/倾斜处理
      const info = await src.getImageInfo();
      const scale0 = ImagePreprocessor.limitScale(info.size.width, info.size.height, 2400);
      const opts: image.DecodingOptions = {
        desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
        desiredSize: scale0 < 1 ? { width: Math.round(info.size.width * scale0), height: Math.round(info.size.height * scale0) } : undefined
      };
      pm = await src.createPixelMap(opts);
      await src.release();
      // EXIF 方向校正（部分相册照片带方向标记）
      const angle = ImagePreprocessor.orientationToAngle(orientation);
      if (angle !== 0) {
        try {
          await pm.rotate(angle);
        } catch (e) {
          // 旋转失败则按原方向继续
        }
      }
      try {
        if (orientation.indexOf('Top-right') >= 0) {
          await pm.flip(true, false);
        } else if (orientation.indexOf('Bottom-left') >= 0) {
          await pm.flip(false, true);
        }
      } catch (e) {
        // 翻转失败可接受
      }
    } finally {
      await fileIo.close(file.fd);
    }
    if (pm === null) {
      throw new Error('图片解码失败');
    }
    return ImagePreprocessor.finishPipeline(pm);
  }

  /** 从应用内文件路径解码（历史记录重新识别） */
  static async preprocessPath(path: string): Promise<PreprocessResult> {
    const src = image.createImageSource(path);
    const pm = await src.createPixelMap({ desiredPixelFormat: image.PixelMapFormat.RGBA_8888 } as image.DecodingOptions);
    await src.release();
    return ImagePreprocessor.finishPipeline(pm);
  }

  private static async finishPipeline(pm: image.PixelMap): Promise<PreprocessResult> {
    // 尺寸归一
    let info = await pm.getImageInfo();
    let s = ImagePreprocessor.limitScale(info.size.width, info.size.height, MAX_SIDE);
    if (s < 1) {
      await pm.scale(s, s);
      info = await pm.getImageInfo();
    }
    // EXIF 方向已在解码时保留；此处依据像素宽高比判断不出方向，
    // Orientation 属性校正交由 decodeProperty 阶段（见 applyOrientation 的调用方）。
    // 倾斜估计（粗粒度）→ 去斜
    let gray = await ImagePreprocessor.toGray(pm);
    const angle = ImagePreprocessor.estimateSkew(gray);
    if (Math.abs(angle) >= 1 && Math.abs(angle) <= 8) {
      await pm.rotate(angle);
      gray = await ImagePreprocessor.toGray(pm);
    } else {
      // 不旋转
    }
    const bw = ImagePreprocessor.otsuBinarize(gray);
    const lines = ImagePreprocessor.detectLines(bw.data, bw.width, bw.height);
    const result: PreprocessResult = {
      pixelMap: pm,
      width: gray.width,
      height: gray.height,
      gridLines: lines,
      deskewAngle: angle
    };
    return result;
  }

  private static limitScale(w: number, h: number, maxSide: number): number {
    const m = Math.max(w, h);
    if (m <= maxSide) {
      return 1;
    }
    return maxSide / m;
  }

  /** EXIF Orientation 值 → 角度（在解码后无法直接取到时由调用方跳过） */
  static orientationToAngle(orientation: string): number {
    const o = orientation.trim();
    if (o.indexOf('Bottom-right') >= 0) {
      return 180;
    }
    if (o.indexOf('Right-top') >= 0) {
      return 90;
    }
    if (o.indexOf('Left-bottom') >= 0) {
      return 90;
    }
    if (o.indexOf('Left-top') >= 0) {
      return 270;
    }
    if (o.indexOf('Right-bottom') >= 0) {
      return 270;
    }
    return 0;
  }

  /** RGBA/BGRA → 灰度 */
  static async toGray(pm: image.PixelMap): Promise<GrayImage> {
    const info = await pm.getImageInfo();
    const w = info.size.width;
    const h = info.size.height;
    const ab = new ArrayBuffer(pm.getPixelBytesNumber());
    await pm.readPixelsToBuffer(ab);
    const px = new Uint8Array(ab);
    const g = new Uint8Array(w * h);
    for (let i = 0, j = 0; i < g.length; i++, j += 4) {
      g[i] = (px[j] * 299 + px[j + 1] * 587 + px[j + 2] * 114) / 1000 | 0;
    }
    const gi: GrayImage = { data: g, width: w, height: h };
    return gi;
  }

  /** Otsu 全局阈值二值化：ink=1 */
  static otsuBinarize(gray: GrayImage): GrayImage {
    const hist = new Int32Array(256);
    for (let i = 0; i < gray.data.length; i++) {
      hist[gray.data[i]]++;
    }
    const total = gray.data.length;
    let sumAll = 0;
    for (let t = 0; t < 256; t++) {
      sumAll += t * hist[t];
    }
    let sumB = 0;
    let wB = 0;
    let best = 0;
    let bestVar = -1;
    for (let t = 0; t < 256; t++) {
      wB += hist[t];
      if (wB === 0) {
        continue;
      }
      const wF = total - wB;
      if (wF === 0) {
        break;
      }
      sumB += t * hist[t];
      const mB = sumB / wB;
      const mF = (sumAll - sumB) / wF;
      const v = wB * wF * (mB - mF) * (mB - mF);
      if (v > bestVar) {
        bestVar = v;
        best = t;
      }
    }
    const bw = new Uint8Array(total);
    for (let i = 0; i < total; i++) {
      bw[i] = gray.data[i] < best ? 1 : 0;
    }
    const out: GrayImage = { data: bw, width: gray.width, height: gray.height };
    return out;
  }

  /**
   * 倾斜估计：旋转投影方差最大化（-6°~6°，步长 1°）。
   * 表格线/文本行与水平对齐时投影峰最尖锐。
   */
  static estimateSkew(gray: GrayImage): number {
    const w = gray.width;
    const h = gray.height;
    // 降采样加速
    const step = Math.max(1, Math.floor(Math.max(w, h) / 400));
    const pts: number[] = [];
    // 收集暗像素（阈值粗判）
    let sum = 0;
    for (let i = 0; i < gray.data.length; i++) {
      sum += gray.data[i];
    }
    const mean = sum / gray.data.length;
    for (let y = 0; y < h; y += step) {
      for (let x = 0; x < w; x += step) {
        if (gray.data[y * w + x] < mean * 0.7) {
          pts.push(x, y);
        }
      }
    }
    if (pts.length < 100) {
      return 0;
    }
    const cos: number[] = [];
    const sin: number[] = [];
    for (let a = -6; a <= 6; a++) {
      const rad = a * Math.PI / 180;
      cos.push(Math.cos(rad));
      sin.push(Math.sin(rad));
    }
    let bestAngle = 0;
    let bestScore = -1;
    for (let k = 0; k < cos.length; k++) {
      const proj = new Map<number, number>();
      for (let i = 0; i < pts.length; i += 2) {
        const yy = Math.round(pts[i] * sin[k] + pts[i + 1] * cos[k]);
        proj.set(yy, (proj.get(yy) ?? 0) + 1);
      }
      // 投影方差
      let s = 0;
      let s2 = 0;
      for (const v of proj.values()) {
        s += v;
        s2 += v * v;
      }
      const n = proj.size || 1;
      const variance = s2 / n - (s / n) * (s / n);
      if (variance > bestScore) {
        bestScore = variance;
        bestAngle = k - 6;
      }
    }
    return bestAngle;
  }

  /**
   * 表格线检测：在二值图上寻找长直黑色行程。
   * 水平线：某行存在 ≥ 45% 宽度的连续黑行程（允许 2px 断点）；
   * 垂直线：某列存在 ≥ 45% 高度的连续黑行程。
   * 位置聚合（相邻 3px 合并）后返回分隔线位置。
   */
  static detectLines(data: Uint8Array, w: number, h: number): GridLines {
    const minRunW = Math.max(40, Math.floor(w * 0.45));
    const minRunH = Math.max(40, Math.floor(h * 0.45));
    const hCand: number[] = [];
    for (let y = 0; y < h; y++) {
      let run = 0;
      let gap = 0;
      let best = 0;
      for (let x = 0; x < w; x++) {
        if (data[y * w + x] === 1) {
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
      }
      if (best >= minRunW) {
        hCand.push(y);
      }
    }
    const vCand: number[] = [];
    for (let x = 0; x < w; x++) {
      let run = 0;
      let gap = 0;
      let best = 0;
      for (let y = 0; y < h; y++) {
        if (data[y * w + x] === 1) {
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
      }
      if (best >= minRunH) {
        vCand.push(x);
      }
    }
    const lines: GridLines = {
      xs: ImagePreprocessor.clusterPositions(vCand, 3),
      ys: ImagePreprocessor.clusterPositions(hCand, 3)
    };
    return lines;
  }

  /** 相邻候选位置聚类取中值（线有粗细） */
  private static clusterPositions(sorted: number[], tol: number): number[] {
    const out: number[] = [];
    const arr = sorted.slice().sort((a, b) => a - b);
    let group: number[] = [];
    for (const v of arr) {
      if (group.length > 0 && v - group[group.length - 1] > tol) {
        out.push(group[Math.floor(group.length / 2)]);
        group = [];
      }
      group.push(v);
    }
    if (group.length > 0) {
      out.push(group[Math.floor(group.length / 2)]);
    }
    return out;
  }

  /** 生成缩略图（用于历史记录列表展示） */
  static async makeThumbnail(pm: image.PixelMap, maxSide: number): Promise<image.PixelMap> {
    const ab = new ArrayBuffer(pm.getPixelBytesNumber());
    await pm.readPixelsToBuffer(ab);
    const info = await pm.getImageInfo();
    const w = info.size.width;
    const h = info.size.height;
    const s = Math.min(1, maxSide / Math.max(w, h));
    const tw = Math.max(1, Math.round(w * s));
    const th = Math.max(1, Math.round(h * s));
    const src = new Uint8Array(ab);
    const dst = new ArrayBuffer(tw * th * 4);
    const out = new Uint8Array(dst);
    for (let y = 0; y < th; y++) {
      const sy = Math.min(h - 1, Math.floor((y + 0.5) / s));
      for (let x = 0; x < tw; x++) {
        const sx = Math.min(w - 1, Math.floor((x + 0.5) / s));
        const si = (sy * w + sx) * 4;
        const di = (y * tw + x) * 4;
        out[di] = src[si];
        out[di + 1] = src[si + 1];
        out[di + 2] = src[si + 2];
        out[di + 3] = src[si + 3];
      }
    }
    const opts: image.InitializationOptions = {
      size: { width: tw, height: th },
      pixelFormat: image.PixelMapFormat.RGBA_8888
    };
    return image.createPixelMap(dst, opts);
  }

  /** PixelMap 编码为 JPEG 字节（本地历史存档用） */
  static async encodeJpeg(pm: image.PixelMap, quality: number): Promise<Uint8Array> {
    const packer = image.createImagePacker();
    const opts: image.PackingOption = { format: 'image/jpeg', quality: quality };
    const ab = await packer.packToData(pm, opts);
    return new Uint8Array(ab);
  }
}

/**
 * 图像预处理管线（全部本地执行）：
 *  解码（限幅、RGBA_8888、可编辑）→ EXIF 方向校正（先旋转后镜像，覆盖全部 8 种方向）
 *  → 尺寸归一(≤1600) → 倾斜估计与去斜 → 灰度化 → Otsu 二值化 → 表格线检测。
 *
 * 算法全部位于纯 TS 模块 core/image/ImageAlgorithms（可被 Node 单元测试覆盖），
 * 本文件只负责 PixelMap 解码/变换等设备能力调用。不调用任何网络能力。
 *
 * 说明：HarmonyOS createPixelMap 不会自动应用 EXIF 方向（显示组件会），因此必须读取
 * Orientation 属性并手动校正像素，否则 OCR 得到的是躺倒的图片。
 */
import { image } from '@kit.ImageKit';
import { fileIo } from '@kit.CoreFileKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { BusinessError } from '@kit.BasicServicesKit';
import type { GridLines } from '../core/model/Types';
import { ImageAlgorithms } from '../core/image/ImageAlgorithms';
import type { GrayImage } from '../core/image/ImageAlgorithms';
import { ColorRoles } from '../core/image/ColorRoles';
import type { TextItem } from '../core/model/Types';

export interface PreprocessResult {
  pixelMap: image.PixelMap;
  width: number;
  height: number;
  gridLines: GridLines;
  deskewAngle: number;
}

const MAX_SIDE = 1600;
const DECODE_SIDE = 2400;
const TAG: string = 'OITX.Preprocess';

export class ImagePreprocessor {
  /** 从相册 URI 解码并完成整套预处理 */
  static async preprocessUri(uri: string): Promise<PreprocessResult> {
    const file = await fileIo.open(uri, fileIo.OpenMode.READ_ONLY);
    let pm: image.PixelMap | null = null;
    try {
      const src = image.createImageSource(file.fd);
      pm = await ImagePreprocessor.decode(src);
    } finally {
      await fileIo.close(file.fd);
    }
    if (pm === null) {
      throw new Error('图片解码失败');
    }
    return ImagePreprocessor.finishPipeline(pm);
  }

  /** 从应用内文件路径解码（识别流水线 / 历史记录重新识别） */
  static async preprocessPath(path: string): Promise<PreprocessResult> {
    const src = image.createImageSource(path);
    const pm = await ImagePreprocessor.decode(src);
    return ImagePreprocessor.finishPipeline(pm);
  }

  /** 解码：读取 EXIF 方向 → 限幅解码 → 校正方向 */
  private static async decode(src: image.ImageSource): Promise<image.PixelMap> {
    let orientation = '';
    try {
      orientation = await src.getImageProperty(image.PropertyKey.ORIENTATION);
    } catch (e) {
      orientation = '';
    }
    const info = await src.getImageInfo();
    const scale0 = ImageAlgorithms.limitScale(info.size.width, info.size.height, DECODE_SIDE);
    const opts: image.DecodingOptions = {
      editable: true,
      desiredPixelFormat: image.PixelMapFormat.RGBA_8888,
      desiredSize: scale0 < 1 ? { width: Math.round(info.size.width * scale0), height: Math.round(info.size.height * scale0) } : undefined
    };
    let pm: image.PixelMap;
    try {
      pm = await src.createPixelMap(opts);
    } finally {
      await src.release(); // 解码成功与否都释放解码器
    }
    await ImagePreprocessor.applyOrientation(pm, orientation);
    return pm;
  }

  /** 按 EXIF 方向名（Top-left/Right-top/… 或 1~8）校正像素：先旋转，再镜像 */
  static async applyOrientation(pm: image.PixelMap, orientation: string): Promise<void> {
    const action = ImageAlgorithms.orientationAction(orientation);
    if (action.rotate === 0 && !action.flipH && !action.flipV) {
      return;
    }
    try {
      if (action.rotate !== 0) {
        await pm.rotate(action.rotate);
      }
      if (action.flipH || action.flipV) {
        await pm.flip(action.flipH, action.flipV);
      }
    } catch (e) {
      const err = e as BusinessError;
      hilog.warn(0x0100, TAG, `apply orientation "${orientation}" failed: ${err.code} ${err.message}`);
    }
  }

  private static async finishPipeline(pm: image.PixelMap): Promise<PreprocessResult> {
    // 尺寸归一
    let info = await pm.getImageInfo();
    const s = ImageAlgorithms.limitScale(info.size.width, info.size.height, MAX_SIDE);
    if (s < 1) {
      await pm.scale(s, s);
      info = await pm.getImageInfo();
    }
    // 倾斜估计 → 去斜（±6° 内，步长 1°）
    let gray = await ImagePreprocessor.toGray(pm);
    const angle = ImageAlgorithms.estimateSkew(gray);
    if (angle !== 0) {
      try {
        await pm.rotate(angle);
        gray = await ImagePreprocessor.toGray(pm);
      } catch (e) {
        const err = e as BusinessError;
        hilog.warn(0x0100, TAG, `deskew rotate failed: ${err.code} ${err.message}`);
      }
    }
    // 二值化（Otsu 阈值，与 binarize 分类约定一致）→ 表格线检测
    const threshold = ImageAlgorithms.otsuThreshold(gray);
    const bw = ImageAlgorithms.binarize(gray, threshold);
    const lines = ImageAlgorithms.detectLines(bw, 0.45);
    const result: PreprocessResult = {
      pixelMap: pm,
      width: gray.width,
      height: gray.height,
      gridLines: lines,
      deskewAngle: angle
    };
    hilog.info(0x0100, TAG, `preprocess done: ${gray.width}x${gray.height}, skew=${angle}, otsu=${threshold}, lines x=${lines.xs.length} y=${lines.ys.length}`);
    return result;
  }

  /** RGBA → 灰度（BT.601） */
  static async toGray(pm: image.PixelMap): Promise<GrayImage> {
    const info = await pm.getImageInfo();
    const w = info.size.width;
    const h = info.size.height;
    const ab = new ArrayBuffer(pm.getPixelBytesNumber());
    await pm.readPixelsToBuffer(ab);
    return ImageAlgorithms.toGrayFromRgba(new Uint8Array(ab), w, h);
  }

  /**
   * v2.0：为 OCR 文本条目采样颜色角色（红 / 蓝 / 绿），供券商模板按颜色判定买卖方向。
   * 只读取像素，不修改图像；OCR 未给出坐标（degraded）时跳过。
   */
  static async applyColorRoles(pm: image.PixelMap, items: TextItem[]): Promise<void> {
    if (items.length === 0) {
      return;
    }
    const info = await pm.getImageInfo();
    const ab = new ArrayBuffer(pm.getPixelBytesNumber());
    await pm.readPixelsToBuffer(ab);
    ColorRoles.apply(new Uint8Array(ab), info.size.width, info.size.height, items);
  }

  /** 生成缩略图（用于历史记录列表展示）：最近邻采样，体积小 */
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

  /** PixelMap 编码为 JPEG 字节 */
  static async encodeJpeg(pm: image.PixelMap, quality: number): Promise<Uint8Array> {
    const packer = image.createImagePacker();
    const opts: image.PackingOption = { format: 'image/jpeg', quality: quality };
    const ab = await packer.packToData(pm, opts);
    return new Uint8Array(ab);
  }
}

/**
 * 本地 OCR 服务。
 *
 * 使用 HarmonyOS 系统端侧文字识别能力（@kit.CoreVisionKit textRecognition），
 * 该能力由系统服务在设备本地执行 —— 应用不申请网络权限、不发起任何联网请求。
 *
 * 适配层采用"结果归一化"策略：不同系统版本返回的字段结构可能存在差异，
 * 这里先做 JSON 归一化再按多种已知形态解析（blocks→lines→bbox/文字），
 * 并对以下情形明确降级（不伪造数据）：
 *  - 引擎未提供文本坐标 → degraded=true，编辑界面提示按行重建；
 *  - 引擎调用失败 → 抛出带明确提示的错误。
 */
import { textRecognition } from '@kit.CoreVisionKit';
import { image } from '@kit.ImageKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import type { Box, OcrPageResult, TextItem } from '../core/model/Types';

const TAG: string = 'OITX.OCR';

/** 从归一化对象中安全取数值 */
function numOf(obj: Record<string, Object> | null, key: string): number | null {
  if (obj === null) {
    return null;
  }
  const v = obj[key];
  if (typeof v === 'number') {
    return v as number;
  }
  return null;
}

function strOf(obj: Record<string, Object> | null, key: string): string | null {
  if (obj === null) {
    return null;
  }
  const v = obj[key];
  if (typeof v === 'string') {
    return v as string;
  }
  return null;
}

/** 尝试把各种可能的 bbox 形态转为统一 Box */
function parseBox(raw: Record<string, Object> | null): Box | null {
  if (raw === null) {
    return null;
  }
  // 形态1: {left, top, right, bottom}
  const l = numOf(raw, 'left');
  const t = numOf(raw, 'top');
  const r = numOf(raw, 'right');
  const b = numOf(raw, 'bottom');
  if (l !== null && t !== null && r !== null && b !== null) {
    const box: Box = { x0: l, y0: t, x1: r, y1: b };
    return box;
  }
  // 形态2: {x, y, width, height}
  const x = numOf(raw, 'x');
  const y = numOf(raw, 'y');
  const w = numOf(raw, 'width');
  const h = numOf(raw, 'height');
  if (x !== null && y !== null && w !== null && h !== null) {
    const box: Box = { x0: x, y0: y, x1: x + w, y1: y + h };
    return box;
  }
  // 形态3: 4 点数组（作为 attribute 存在）
  return null;
}

function toRecord(v: Object | null | undefined): Record<string, Object> | null {
  if (v === null || v === undefined) {
    return null;
  }
  try {
    const parsed: Object = JSON.parse(JSON.stringify(v));
    if (parsed instanceof Array) {
      return null;
    }
    return parsed as Record<string, Object>;
  } catch (e) {
    return null;
  }
}

function toArray(v: Object | null | undefined): Object[] {
  if (v === null || v === undefined) {
    return [];
  }
  try {
    const parsed: Object = JSON.parse(JSON.stringify(v));
    if (parsed instanceof Array) {
      return parsed as Object[];
    }
    return [];
  } catch (e) {
    return [];
  }
}

export class OcrService {
  /**
   * 识别一张图。输入为预处理后的 PixelMap。
   * 输出统一为带坐标的 TextItem 列表（坐标缺失时 degraded=true）。
   */
  static async recognize(pm: image.PixelMap): Promise<OcrPageResult> {
    const info = await pm.getImageInfo();
    const pageWidth = info.size.width;
    const pageHeight = info.size.height;

    const visionInfo: textRecognition.VisionInfo = { pixelMap: pm };
    let dataObj: Record<string, Object> | null;
    try {
      const data: textRecognition.TextRecognitionResult = await textRecognition.recognizeText(visionInfo);
      dataObj = toRecord(data);
    } catch (e) {
      hilog.error(0x0100, TAG, '系统文字识别调用失败');
      throw new Error('系统文字识别服务不可用。请确认设备支持端侧文字识别，或稍后重试。（应用为完全离线模式，不会尝试联网识别）');
    }

    const items: TextItem[] = [];
    const fullParts: string[] = [];
    let sawBox = false;

    // 归一化解析：blocks[].lines[] 是主形态；兼容 data.lines 扁平形态
    const blocks = toArray(dataObj === null ? undefined : dataObj['blocks']);
    const flatLines = blocks.length === 0 ? toArray(dataObj === null ? undefined : dataObj['lines']) : [];

    const processLine = (line: Record<string, Object> | null, fallbackY: number): void => {
      if (line === null) {
        return;
      }
      const text = strOf(line, 'value') ?? strOf(line, 'text') ?? '';
      if (text.trim().length === 0) {
        return;
      }
      let box: Box | null = parseBox(toRecord(line['boundingBox'] ?? line['frame'] ?? line['rect']));
      if (box === null) {
        // 兼容四点数组形态
        const pts = toArray(line['points'] ?? line['vertexes'] ?? line['corners']);
        if (pts.length === 4) {
          let minX = Number.MAX_VALUE;
          let minY = Number.MAX_VALUE;
          let maxX = -Number.MAX_VALUE;
          let maxY = -Number.MAX_VALUE;
          for (const p of pts) {
            const pr = toRecord(p);
            const px = numOf(pr, 'x');
            const py = numOf(pr, 'y');
            if (px !== null && py !== null) {
              minX = Math.min(minX, px);
              minY = Math.min(minY, py);
              maxX = Math.max(maxX, px);
              maxY = Math.max(maxY, py);
            }
          }
          if (maxX >= minX && maxY >= minY) {
            const b: Box = { x0: minX, y0: minY, x1: maxX, y1: maxY };
            box = b;
          }
        }
      }
      const conf = numOf(line, 'confidence') ?? numOf(line, 'score') ?? 1.0;
      if (box === null) {
        // 无坐标：生成合成行框（占整行宽），标记降级
        const synthetic: Box = { x0: 0, y0: fallbackY, x1: pageWidth, y1: fallbackY + 30 };
        box = synthetic;
      } else {
        sawBox = true;
      }
      const item: TextItem = { text: text.trim(), box: box, conf: conf };
      items.push(item);
      fullParts.push(text.trim());
    };

    if (blocks.length > 0) {
      let fallbackY = 0;
      for (const blk of blocks) {
        const blockRec = toRecord(blk);
        if (blockRec === null) {
          continue;
        }
        // 有些版本 block 本身就是一行
        const lines = toArray(blockRec['lines']);
        if (lines.length === 0) {
          processLine(blockRec, fallbackY);
          fallbackY += 34;
          continue;
        }
        for (const ln of lines) {
          processLine(toRecord(ln), fallbackY);
          fallbackY += 34;
        }
      }
    } else if (flatLines.length > 0) {
      let fallbackY = 0;
      for (const ln of flatLines) {
        processLine(toRecord(ln), fallbackY);
        fallbackY += 34;
      }
    }

    let fullText = strOf(dataObj, 'value') ?? fullParts.join('\n');
    if (fullText.length === 0 && fullParts.length > 0) {
      fullText = fullParts.join('\n');
    }

    const result: OcrPageResult = {
      items: items,
      engine: 'CoreVisionKit(textRecognition)',
      fullText: fullText,
      pageWidth: pageWidth,
      pageHeight: pageHeight,
      degraded: items.length > 0 && !sawBox
    };
    return result;
  }
}

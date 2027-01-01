/**
 * OCR 结果归一化（纯 TypeScript，零平台依赖，可在 Node 中用官方文档记载的
 * 结果结构直接测试）。
 *
 * HarmonyOS textRecognition 的真实返回结构（官方 API 参考）：
 *   TextRecognitionResult { value: string; blocks: TextBlock[] }
 *   TextBlock { value: string; lines: TextLine[] }
 *   TextLine  { value: string; words: TextWord[] }
 *   TextWord  { value: string; cornerPoints: PixelPoint[] }   ← 坐标只存在于词级
 *
 * 由于表格同一行的多个单元格共享基线，系统会把整行识别为一条 line；
 * 因此必须以"词级坐标"为基础重建单元格文本段（run）：
 *   同一行内水平间距很小的相邻词合并为一个文本段（单元格内容），
 *   间距较大的词保持独立（不同单元格），再交给表格结构引擎做列分析。
 *
 * 对其它字段形态（行级 boundingBox / 扁平 lines）保留兼容解析；
 * 完全没有坐标时标记 degraded（诚实降级，不伪造结构）。
 */
import type { Box, OcrPageResult, TextItem } from '../model/Types';

type RawRecord = Record<string, Object>;

interface WordBox {
  text: string;
  box: Box;
  conf: number;
}

function isCjk(ch: string): boolean {
  const code = ch.charCodeAt(0);
  return code >= 0x2E80 && code <= 0x9FFF || code >= 0xF900 && code <= 0xFAFF || code >= 0xFF00 && code <= 0xFFEF;
}

export class OcrResultNormalizer {
  /** 同一行内相邻词合并的最大间距（相对词高） */
  static readonly MERGE_GAP_RATIO = 0.5;

  static toRecord(v: Object | null | undefined): RawRecord | null {
    if (v === null || v === undefined) {
      return null;
    }
    if (typeof v === 'string') {
      try {
        const text: string = v as string;
        return JSON.parse(text) as RawRecord;
      } catch (e) {
        return null;
      }
    }
    try {
      const parsed: Object = JSON.parse(JSON.stringify(v));
      if (parsed instanceof Array) {
        return null;
      }
      return parsed as RawRecord;
    } catch (e) {
      return null;
    }
  }

  static toArray(v: Object | null | undefined): Object[] {
    if (v === null || v === undefined) {
      return [];
    }
    try {
      const parsed: Object = JSON.parse(JSON.stringify(v));
      if (parsed instanceof Array) {
        return parsed as Object[];
      }
    } catch (e) {
      // 非法值 → 空数组
    }
    return [];
  }

  static numOf(rec: RawRecord | null, key: string): number | null {
    const v = rec === null ? undefined : rec[key];
    return typeof v === 'number' ? (v as number) : null;
  }

  static strOf(rec: RawRecord | null, key: string): string {
    const v = rec === null ? undefined : rec[key];
    if (typeof v === 'string') {
      return v as string;
    }
    return '';
  }

  /** 四点坐标 → 外接框 */
  static boxFromPoints(points: Object[]): Box | null {
    let minX = Number.MAX_VALUE;
    let minY = Number.MAX_VALUE;
    let maxX = -Number.MAX_VALUE;
    let maxY = -Number.MAX_VALUE;
    let count = 0;
    for (const p of points) {
      const pr = OcrResultNormalizer.toRecord(p);
      const px = OcrResultNormalizer.numOf(pr, 'x');
      const py = OcrResultNormalizer.numOf(pr, 'y');
      if (px !== null && py !== null && Number.isFinite(px) && Number.isFinite(py)) {
        minX = Math.min(minX, px);
        minY = Math.min(minY, py);
        maxX = Math.max(maxX, px);
        maxY = Math.max(maxY, py);
        count++;
      }
    }
    if (count === 0 || maxX < minX || maxY < minY) {
      return null;
    }
    const box: Box = { x0: minX, y0: minY, x1: maxX, y1: maxY };
    return box;
  }

  /** 兼容形态：{left,top,right,bottom} 或 {x,y,width,height} */
  static boxFromRect(rec: RawRecord | null): Box | null {
    if (rec === null) {
      return null;
    }
    const l = OcrResultNormalizer.numOf(rec, 'left');
    const t = OcrResultNormalizer.numOf(rec, 'top');
    const r = OcrResultNormalizer.numOf(rec, 'right');
    const b = OcrResultNormalizer.numOf(rec, 'bottom');
    if (l !== null && t !== null && r !== null && b !== null && r >= l && b >= t) {
      const box1: Box = { x0: l, y0: t, x1: r, y1: b };
      return box1;
    }
    const x = OcrResultNormalizer.numOf(rec, 'x');
    const y = OcrResultNormalizer.numOf(rec, 'y');
    const w = OcrResultNormalizer.numOf(rec, 'width');
    const h = OcrResultNormalizer.numOf(rec, 'height');
    if (x !== null && y !== null && w !== null && h !== null && w >= 0 && h >= 0) {
      const box2: Box = { x0: x, y0: y, x1: x + w, y1: y + h };
      return box2;
    }
    return null;
  }

  static confidenceOf(rec: RawRecord | null): number {
    const c = OcrResultNormalizer.numOf(rec, 'confidence');
    if (c !== null && c >= 0 && c <= 1) {
      return c;
    }
    const s = OcrResultNormalizer.numOf(rec, 'score');
    if (s !== null && s >= 0 && s <= 1) {
      return s;
    }
    return 1.0;
  }

  /** 合并相邻词文本：CJK 之间不加空格，其余以单空格连接 */
  static joinText(left: string, right: string): string {
    if (left.length === 0) {
      return right;
    }
    if (right.length === 0) {
      return left;
    }
    const lastCh = left.charAt(left.length - 1);
    const firstCh = right.charAt(0);
    if (isCjk(lastCh) || isCjk(firstCh)) {
      return left + right;
    }
    return left + ' ' + right;
  }

  /**
   * 主入口：把系统 OCR 的原始返回值归一化为带坐标的文本段列表。
   * @param data      textRecognition.recognizeText 的返回值
   * @param pageWidth 页面宽（像素）
   * @param pageHeight 页面高（像素）
   */
  static normalize(data: Object | null, pageWidth: number, pageHeight: number): OcrPageResult {
    const root = OcrResultNormalizer.toRecord(data);
    const items: TextItem[] = [];
    const warnings: string[] = [];
    let sawBox = false;
    let syntheticY = 0;

    /** 合成整行（无坐标文本）；atY 为空时按顺序向下排列，否则放在指定 y 处 */
    const pushSynthetic = (text: string, conf: number, atY: number): void => {
      const t = text.trim();
      if (t.length === 0) {
        return;
      }
      const h = 30;
      const y = atY >= 0 ? atY : syntheticY;
      const box: Box = { x0: 0, y0: y, x1: pageWidth, y1: y + h };
      if (atY < 0) {
        syntheticY = y + h + 4;
      }
      const item: TextItem = { text: t, box: box, conf: conf };
      items.push(item);
    };

    const processLine = (line: RawRecord | null): void => {
      if (line === null) {
        return;
      }
      const lineText = OcrResultNormalizer.strOf(line, 'value');
      const lineConf = OcrResultNormalizer.confidenceOf(line);
      const words: WordBox[] = [];
      const wordTexts: string[] = [];
      const unboxedTexts: string[] = []; // 有文字但无可用坐标的词（不得丢弃）
      const rawWords = OcrResultNormalizer.toArray(line['words']);
      for (const w of rawWords) {
        const wr = OcrResultNormalizer.toRecord(w);
        if (wr === null) {
          continue;
        }
        const text = OcrResultNormalizer.strOf(wr, 'value');
        if (text.trim().length === 0) {
          continue;
        }
        wordTexts.push(text.trim());
        let box = OcrResultNormalizer.boxFromPoints(OcrResultNormalizer.toArray(wr['cornerPoints']));
        if (box === null) {
          box = OcrResultNormalizer.boxFromPoints(OcrResultNormalizer.toArray(wr['points']));
        }
        if (box === null) {
          box = OcrResultNormalizer.boxFromRect(OcrResultNormalizer.toRecord(wr['boundingBox']));
        }
        if (box === null) {
          unboxedTexts.push(text.trim());
          continue;
        }
        const wb: WordBox = { text: text.trim(), box: box, conf: OcrResultNormalizer.confidenceOf(wr) };
        words.push(wb);
      }

      if (words.length > 0 && unboxedTexts.length > 0) {
        // 部分词缺坐标：有坐标的词正常成段；缺坐标的词以合成整行补录在后面（不伪造位置、不丢文字）
        warnings.push('有 ' + unboxedTexts.length + ' 个识别词缺少坐标，已按行补录到该行之后，请核对');
      }
      if (words.length > 0) {
        // 词级坐标可用：按 x 排序后合并相邻词 → 文本段
        words.sort((a: WordBox, b: WordBox): number => a.box.x0 - b.box.x0);
        let runText = words[0].text;
        let runBox: Box = { x0: words[0].box.x0, y0: words[0].box.y0, x1: words[0].box.x1, y1: words[0].box.y1 };
        let runConf = words[0].conf;
        let runH = Math.max(1, words[0].box.y1 - words[0].box.y0);
        const flush = (): void => {
          const item: TextItem = { text: runText, box: runBox, conf: runConf };
          items.push(item);
        };
        for (let i = 1; i < words.length; i++) {
          const w = words[i];
          const h = Math.max(1, w.box.y1 - w.box.y0);
          const gap = w.box.x0 - runBox.x1;
          const sameLine = OcrResultNormalizer.verticalOverlapRatio(runBox, w.box) >= 0.5;
          if (sameLine && gap <= OcrResultNormalizer.MERGE_GAP_RATIO * Math.max(runH, h)) {
            runText = OcrResultNormalizer.joinText(runText, w.text);
            runBox = {
              x0: runBox.x0, y0: Math.min(runBox.y0, w.box.y0),
              x1: Math.max(runBox.x1, w.box.x1), y1: Math.max(runBox.y1, w.box.y1)
            };
            runConf = Math.min(runConf, w.conf);
            runH = Math.max(runH, h);
          } else {
            // 新文本段：间距阈值以新段自身词高为基准（不沿用上一段的高词，避免把相邻单元格合并）
            flush();
            runText = w.text;
            runBox = { x0: w.box.x0, y0: w.box.y0, x1: w.box.x0 + (w.box.x1 - w.box.x0), y1: w.box.y1 };
            runConf = w.conf;
            runH = h;
          }
        }
        flush();
        sawBox = true;
        // 缺坐标的词：作为整行补录在该行已知坐标的正下方（保持阅读顺序，不伪造水平位置）
        let belowY = 0;
        for (const wb of words) {
          belowY = Math.max(belowY, wb.box.y1);
        }
        belowY += 4;
        for (const t of unboxedTexts) {
          pushSynthetic(t, lineConf, belowY);
          belowY += 34;
        }
        return;
      }

      // 没有词级坐标：尝试行级坐标（其它系统版本形态）
      // 行对象缺少 value 时，用词文本拼接作为行文本，确保已识别文字不丢失
      let effectiveLineText = lineText;
      if (effectiveLineText.trim().length === 0 && wordTexts.length > 0) {
        effectiveLineText = wordTexts[0];
        for (let i = 1; i < wordTexts.length; i++) {
          effectiveLineText = OcrResultNormalizer.joinText(effectiveLineText, wordTexts[i]);
        }
      }
      if (effectiveLineText.trim().length === 0) {
        return;
      }
      let lineBox = OcrResultNormalizer.boxFromPoints(OcrResultNormalizer.toArray(line['cornerPoints']));
      if (lineBox === null) {
        lineBox = OcrResultNormalizer.boxFromRect(OcrResultNormalizer.toRecord(line['boundingBox']));
      }
      if (lineBox === null) {
        lineBox = OcrResultNormalizer.boxFromRect(line);
      }
      if (lineBox !== null) {
        const item: TextItem = { text: effectiveLineText.trim(), box: lineBox, conf: lineConf };
        items.push(item);
        sawBox = true;
      } else {
        pushSynthetic(effectiveLineText, lineConf, -1);
      }
    };

    const blocks = OcrResultNormalizer.toArray(root === null ? undefined : root['blocks']);
    if (blocks.length > 0) {
      for (const blk of blocks) {
        const blockRec = OcrResultNormalizer.toRecord(blk);
        if (blockRec === null) {
          continue;
        }
        const lines = OcrResultNormalizer.toArray(blockRec['lines']);
        if (lines.length === 0) {
          // 有些版本 block 本身即一行
          processLine(blockRec);
          continue;
        }
        for (const ln of lines) {
          processLine(OcrResultNormalizer.toRecord(ln));
        }
      }
    } else {
      // 兼容扁平 lines 形态
      const flatLines = OcrResultNormalizer.toArray(root === null ? undefined : root['lines']);
      for (const ln of flatLines) {
        processLine(OcrResultNormalizer.toRecord(ln));
      }
    }

    // 完全没有结构但有整段文本 → 按换行降级为逐行文本
    if (items.length === 0 && root !== null) {
      const whole = OcrResultNormalizer.strOf(root, 'value');
      if (whole.trim().length > 0) {
        const parts = whole.split('\n');
        for (const p of parts) {
          pushSynthetic(p, 1.0, -1);
        }
      }
    }

    items.sort((a: TextItem, b: TextItem): number => {
      const dy = a.box.y0 - b.box.y0;
      return dy !== 0 ? dy : a.box.x0 - b.box.x0;
    });

    let fullText = root === null ? '' : OcrResultNormalizer.strOf(root, 'value');
    if (fullText.length === 0) {
      const parts: string[] = [];
      for (const it of items) {
        parts.push(it.text);
      }
      fullText = parts.join('\n');
    }

    items.sort((a: TextItem, b: TextItem): number => {
      const dy = a.box.y0 - b.box.y0;
      return dy !== 0 ? dy : a.box.x0 - b.box.x0;
    });

    const result: OcrPageResult = {
      items: items,
      engine: 'CoreVisionKit(textRecognition)',
      fullText: fullText,
      pageWidth: pageWidth,
      pageHeight: pageHeight,
      degraded: items.length > 0 && !sawBox,
      warnings: warnings
    };
    return result;
  }

  private static verticalOverlapRatio(a: Box, b: Box): number {
    const ov = Math.min(a.y1, b.y1) - Math.max(a.y0, b.y0);
    const minH = Math.min(Math.max(1, a.y1 - a.y0), Math.max(1, b.y1 - b.y0));
    return ov / minH;
  }
}

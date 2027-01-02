/**
 * 几何与通用工具（纯 TypeScript，无依赖）。
 */
import type { Box, TextItem } from '../model/Types';

export class Geom {
  static clamp(v: number, lo: number, hi: number): number {
    if (v < lo) {
      return lo;
    }
    if (v > hi) {
      return hi;
    }
    return v;
  }

  static boxArea(b: Box): number {
    return Math.max(0, b.x1 - b.x0) * Math.max(0, b.y1 - b.y0);
  }

  static centerX(b: Box): number {
    return (b.x0 + b.x1) / 2;
  }

  static centerY(b: Box): number {
    return (b.y0 + b.y1) / 2;
  }

  /** 一维区间交叠长度（>=0） */
  static overlap1d(a0: number, a1: number, b0: number, b1: number): number {
    return Math.min(a1, b1) - Math.max(a0, b0);
  }

  /** 两个盒子在 y 轴上的交叠 / 两者较小高度 */
  static vOverlapRatio(a: Box, b: Box): number {
    const ov = Geom.overlap1d(a.y0, a.y1, b.y0, b.y1);
    const minH = Math.min(Math.max(1, a.y1 - a.y0), Math.max(1, b.y1 - b.y0));
    return ov / minH;
  }

  static median(values: number[]): number {
    if (values.length === 0) {
      return 0;
    }
    const arr = values.slice().sort((a, b) => a - b);
    const mid = Math.floor(arr.length / 2);
    if (arr.length % 2 === 1) {
      return arr[mid];
    }
    return (arr[mid - 1] + arr[mid]) / 2;
  }

  /** 视觉宽度：CJK 与全角字符按 2 计 */
  static visualLen(text: string): number {
    let n = 0;
    for (const ch of text) {
      const code = ch.codePointAt(0);
      if (code === undefined) {
        continue;
      }
      if (code > 0x2E7F) {
        // CJK、全角符号、日文假名等
        n += 2;
      } else {
        n += 1;
      }
    }
    return n;
  }

  /**
   * 工作表名清洗（符合 Excel 约束）：去非法字符 \ / ? * [ ] :，限 31 字符，
   * 首尾不得为单引号或空白，不得为空，不得使用保留名 History。
   */
  static sanitizeSheetName(name: string): string {
    let cleaned = name.replace(/[\\\/\?\*\[\]:]/g, ' ');
    if (cleaned.length > 31) {
      cleaned = cleaned.substring(0, 31);
    }
    cleaned = cleaned.replace(/^['\s]+|['\s]+$/g, '');
    if (cleaned.length === 0) {
      cleaned = 'Sheet';
    }
    if (cleaned.toLowerCase() === 'history') {
      cleaned = 'History_';
    }
    return cleaned;
  }

  /** 全部条目的包围盒（items 为空时返回零盒） */
  static bounds(items: TextItem[]): Box {
    let x0 = Number.MAX_VALUE;
    let y0 = Number.MAX_VALUE;
    let x1 = -Number.MAX_VALUE;
    let y1 = -Number.MAX_VALUE;
    for (const it of items) {
      x0 = Math.min(x0, it.box.x0);
      y0 = Math.min(y0, it.box.y0);
      x1 = Math.max(x1, it.box.x1);
      y1 = Math.max(y1, it.box.y1);
    }
    if (x0 > x1 || y0 > y1) {
      return { x0: 0, y0: 0, x1: 0, y1: 0 };
    }
    return { x0: x0, y0: y0, x1: x1, y1: y1 };
  }

  /** 升序去重：相邻差值小于 tolerance 的取中值合并 */
  static dedupeSorted(values: number[], tolerance: number): number[] {
    const sorted = values.slice().sort((a, b) => a - b);
    const out: number[] = [];
    let group: number[] = [];
    for (const v of sorted) {
      if (group.length > 0 && v - group[group.length - 1] > tolerance) {
        out.push(Geom.median(group));
        group = [];
      }
      group.push(v);
    }
    if (group.length > 0) {
      out.push(Geom.median(group));
    }
    return out;
  }
}

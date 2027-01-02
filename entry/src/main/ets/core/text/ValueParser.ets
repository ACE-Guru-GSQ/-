/**
 * 数值 / 日期 / 金额解析器（纯 TypeScript）。
 *
 * 职责：判断单元格文本是否为数字、百分比、日期，并转换为
 * Excel OOXML 存储所需的原始值（数字或 1900 日期序列值）。
 * 解析失败时按普通文本处理 —— 不猜测、不伪装。
 */
import type { ParsedValue } from '../model/Types';

export class ValueParser {
  /** Excel 日期纪元：1899-12-30（与 Excel 1900 日期系统一致） */
  private static readonly EXCEL_EPOCH_MS = Date.UTC(1899, 11, 30);

  static text(raw: string): ParsedValue {
    void raw;
    return { kind: 'text', num: 0, percent: false };
  }

  /**
   * 解析入口。规则：
   *  - 整数/小数（含千分位、货币符号 ¥￥$€£、括号负数、全角数字）
   *  - 百分比（45% → 0.45，percent=true）
   *  - 日期（YYYY-MM-DD、YYYY/M/D、YYYY.M.D、YYYY年M月D日、YYYY年M月、M/D/YYYY）
   *  - 日期时间（日期 + HH:MM[:SS]）
   *  - 其余一律返回 text
   */
  static parse(raw: string): ParsedValue {
    const s = ValueParser.normalize(raw);
    if (s.length === 0) {
      return ValueParser.text('');
    }

    // 先尝试日期（日期可能包含数字，需要先于纯数字判断部分形态）
    const dateVal = ValueParser.tryDate(s);
    if (dateVal !== null) {
      return { kind: 'date', num: dateVal, percent: false };
    }

    const numVal = ValueParser.tryNumber(s);
    if (numVal !== null) {
      if (s.indexOf('%') >= 0) {
        return { kind: 'number', num: numVal / 100, percent: true };
      }
      return { kind: 'number', num: numVal, percent: false };
    }

    return ValueParser.text('');
  }

  /** 全角转半角、去空白、去零宽字符 */
  static normalize(raw: string): string {
    let out = '';
    for (const ch of raw) {
      const code = ch.codePointAt(0);
      if (code === undefined) {
        continue;
      }
      // 全角 ASCII 区 FF01~FF5E
      if (code >= 0xFF01 && code <= 0xFF5E) {
        out += String.fromCharCode(code - 0xFEE0);
      } else if (code === 0x3000) {
        out += ' ';
      } else if (code === 0x200B || code === 0x200C || code === 0xFEFF) {
        // 零宽字符丢弃
      } else {
        out += ch;
      }
    }
    return out.trim().replace(/\s+/g, ' ');
  }

  private static tryNumber(s: string): number | null {
    let t = s.replace(/[¥￥$€£]/g, '').replace(/\s/g, '');
    if (t.length === 0) {
      return null;
    }
    let negative = false;
    if (t.charAt(0) === '(' && t.charAt(t.length - 1) === ')') {
      negative = true;
      t = t.substring(1, t.length - 1);
    }
    if (t.charAt(0) === '-' || t.charAt(0) === '−' || t.charAt(0) === '－') {
      negative = true;
      t = t.substring(1);
    } else if (t.charAt(t.length - 1) === '-') {
      negative = true;
      t = t.substring(0, t.length - 1);
    }
    t = t.replace(/%/g, '');
    if (t.length === 0) {
      return null;
    }
    // 千分位校验：必须形如 d{1,3}(,d{3})+ 或不含逗号
    if (t.indexOf(',') >= 0 && !/^\d{1,3}(,\d{3})+(\.\d+)?$/.test(t)) {
      return null;
    }
    t = t.replace(/,/g, '');
    if (!/^\d+(\.\d+)?$/.test(t)) {
      return null;
    }
    const n = Number(t);
    if (!Number.isFinite(n)) {
      return null;
    }
    return negative ? -n : n;
  }

  private static tryDate(s: string): number | null {
    // 日期 + 可选时间
    const m = s.match(/^(\d{4})[-\/.年]\s*(\d{1,2})[-\/.月]\s*(\d{1,2})日?$/);
    if (m) {
      const serial = ValueParser.serialOf(Number(m[1]), Number(m[2]), Number(m[3]));
      if (serial === null) {
        return null;
      }
      return serial;
    }

    // 仅中文「YYYY年M月」视为年月；"2024.1"/"2024-01" 这类写法与版本号、区间写法歧义，按文本处理
    const mYm = s.match(/^(\d{4})年\s*(\d{1,2})月$/);
    if (mYm) {
      return ValueParser.serialOf(Number(mYm[1]), Number(mYm[2]), 1);
    }

    // M/D/YYYY 或 D/M/YYYY（第二段 >12 时判定为“日”在前）
    const mUs = s.match(/^(\d{1,2})\/(\d{1,2})\/(\d{4})$/);
    if (mUs) {
      let month = Number(mUs[1]);
      let day = Number(mUs[2]);
      if (month > 12 && day <= 12) {
        const tmp = month;
        month = day;
        day = tmp;
      }
      return ValueParser.serialOf(Number(mUs[3]), month, day);
    }
    return null;
  }

  /** 日期 + 时间组合（如 "2024-01-05 12:30"、"12/11/2026 9:35"）也由 parse 顶层处理 */
  static parseWithTime(raw: string): ParsedValue {
    const s = ValueParser.normalize(raw);
    const m = s.match(/^(.*\d.*)\s+(\d{1,2}):(\d{2})(:(\d{2}))?$/);
    if (m) {
      const datePart = ValueParser.tryDate(m[1]);
      if (datePart !== null) {
        const hh = Number(m[2]);
        const mm = Number(m[3]);
        const ss = m[5] ? Number(m[5]) : 0;
        if (hh <= 23 && mm <= 59 && ss <= 59) {
          const frac = (hh * 3600 + mm * 60 + ss) / 86400;
          // v2.0：带时间部分的日期时间标记 hasTime，导出使用 yyyy-mm-dd hh:mm:ss 样式
          const dt: ParsedValue = { kind: 'date', num: datePart + frac, percent: false, hasTime: true };
          return dt;
        }
      }
    }
    return ValueParser.parse(raw);
  }

  /** 公历日期 → Excel 序列值；非法日期返回 null */
  static serialOf(year: number, month: number, day: number): number | null {
    if (year < 1900 || year > 9999) {
      return null;
    }
    if (month < 1 || month > 12) {
      return null;
    }
    if (day < 1 || day > 31) {
      return null;
    }
    const ms = Date.UTC(year, month - 1, day);
    // 校验（如 2 月 30 日会被 Date 自动进位，需回验）
    const check = new Date(ms);
    if (check.getUTCMonth() !== month - 1 || check.getUTCDate() !== day) {
      return null;
    }
    const serial = Math.round((ms - ValueParser.EXCEL_EPOCH_MS) / 86400000);
    // Excel 1900 日期系统的闰年缺陷：1900-01-01 ~ 1900-02-28 的序列值比真实天数小 1
    // （Excel 把不存在的 1900-02-29 记为 60，1900-03-01 为 61）。
    if (serial >= 2 && serial <= 60) {
      return serial - 1;
    }
    return serial;
  }
}

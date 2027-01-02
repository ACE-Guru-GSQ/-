/**
 * 成交日期时间解析器（纯 TypeScript）。
 *
 * 券商 App 的成交时间写法繁多：
 *   2026-12-11 09:35:24 / 2026/12/11 9:35 / 2026年12月11日 09:35
 *   12/11/2026 9:35（美式月/日/年）/ 12-11 09:35（缺年份）/ 09:35:24（仅时间，日期在分组标题）
 *
 * 规则（规格 §4.3 第 2 条）：
 *   - 归一为真 Excel 序列 + 时间小数，禁止 M/D/YYYY 形态留在单元格里
 *   - 缺年份按参考时间（截图文件时间 / 当前时间）补全，并标注 yearInferred；
 *     若补全后的日期晚于参考日期，则取上一年（成交不可能发生在未来）
 *   - 非法日期（2 月 30 日等）一律返回 null，不猜测
 */
import { ValueParser } from './ValueParser';

export interface DateTimeParts {
  /** Excel 日期序列值（含时间小数） */
  serial: number;
  year: number;
  month: number;
  day: number;
  hasTime: boolean;
  hour: number;
  minute: number;
  second: number;
  /** 原文是否缺少年份（已推断补全） */
  yearInferred: boolean;
  /** 规范化文本：YYYY-MM-DD 或 YYYY-MM-DD HH:MM:SS */
  text: string;
}

/** 仅时间 */
export interface TimeParts {
  hour: number;
  minute: number;
  second: number;
}

export class DateTimeParser {
  private static readonly RE_YMD_TIME = /^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?(?:\s+|T|,(?:\d{3})?)(\d{1,2}):(\d{2})(?::(\d{2}))?$/;
  private static readonly RE_YMD = /^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?$/;
  private static readonly RE_MDY_TIME = /^(\d{1,2})[/-](\d{1,2})[/-](\d{4})(?:\s+|T)?(\d{1,2}):(\d{2})(?::(\d{2}))?$/;
  private static readonly RE_MDY = /^(\d{1,2})[/-](\d{1,2})[/-](\d{4})$/;
  private static readonly RE_COMPACT_TIME = /^(\d{4})(\d{2})(\d{2})(?:\s+)?(\d{2}):(\d{2})(?::(\d{2}))?$/;
  private static readonly RE_COMPACT = /^(\d{4})(\d{2})(\d{2})$/;
  private static readonly RE_MD_TIME = /^(\d{1,2})[-/月](\d{1,2})日?(?:\s+)?(\d{1,2}):(\d{2})(?::(\d{2}))?$/;
  private static readonly RE_MD = /^(\d{1,2})[-/月](\d{1,2})日?$/;
  private static readonly RE_TIME = /^(\d{1,2}):(\d{2})(?::(\d{2}))?$/;

  /** 规范化（全角转半角、空白折叠） */
  static normalize(raw: string): string {
    let s = ValueParser.normalize(raw);
    s = s.replace(/日\s+/g, '日 ');
    return s;
  }

  /** 仅解析时间部分（09:35 / 9:35:24）；非法返回 null */
  static parseTimeOnly(raw: string): TimeParts | null {
    const m = DateTimeParser.normalize(raw).match(DateTimeParser.RE_TIME);
    if (m) {
      return DateTimeParser.timeOf(Number(m[1]), Number(m[2]), m[3] ? Number(m[3]) : 0);
    }
    return null;
  }

  /**
   * 主入口：解析日期/日期时间；缺年份时用参考日期推断。
   * 支持 12 小时制后缀（9:35:24 AM / PM）。
   * @param refYear 参考年份（0 = 不推断，缺年份即失败）
   */
  static parse(raw: string, refYear: number, refMonth: number, refDay: number): DateTimeParts | null {
    let s = DateTimeParser.normalize(raw);
    if (s.length === 0) {
      return null;
    }
    let pm = false;
    let am = false;
    const ampm = s.match(/[\s]*(AM|PM)$/i);
    if (ampm) {
      pm = ampm[1].toUpperCase() === 'PM';
      am = !pm;
      s = s.substring(0, ampm.index).trim();
    }
    const parts = DateTimeParser.parseCore(s, refYear, refMonth, refDay);
    if (parts === null) {
      return null;
    }
    if (am || pm) {
      let h = parts.hour;
      if (pm && h < 12) {
        h += 12;
      }
      if (am && h === 12) {
        h = 0;
      }
      return DateTimeParser.build(parts.year, parts.month, parts.day, h, parts.minute, parts.second, parts.yearInferred);
    }
    return parts;
  }

  private static parseCore(s: string, refYear: number, refMonth: number, refDay: number): DateTimeParts | null {
    let m = s.match(DateTimeParser.RE_YMD_TIME);
    if (m) {
      return DateTimeParser.build(Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]), Number(m[5]), m[6] ? Number(m[6]) : 0, false);
    }
    m = s.match(DateTimeParser.RE_YMD);
    if (m) {
      return DateTimeParser.build(Number(m[1]), Number(m[2]), Number(m[3]), 0, 0, 0, false);
    }
    m = s.match(DateTimeParser.RE_MDY_TIME);
    if (m) {
      const md = DateTimeParser.monthDay(Number(m[1]), Number(m[2]));
      if (md === null) {
        return null;
      }
      return DateTimeParser.build(Number(m[3]), md[0], md[1], Number(m[4]), Number(m[5]), m[6] ? Number(m[6]) : 0, false);
    }
    m = s.match(DateTimeParser.RE_MDY);
    if (m) {
      const md = DateTimeParser.monthDay(Number(m[1]), Number(m[2]));
      if (md === null) {
        return null;
      }
      return DateTimeParser.build(Number(m[3]), md[0], md[1], 0, 0, 0, false);
    }
    m = s.match(DateTimeParser.RE_COMPACT_TIME);
    if (m) {
      return DateTimeParser.build(Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]), Number(m[5]), m[6] ? Number(m[6]) : 0, false);
    }
    m = s.match(DateTimeParser.RE_COMPACT);
    if (m) {
      return DateTimeParser.build(Number(m[1]), Number(m[2]), Number(m[3]), 0, 0, 0, false);
    }
    m = s.match(DateTimeParser.RE_MD_TIME);
    if (m) {
      if (refYear <= 0) {
        return null;
      }
      const year = DateTimeParser.inferYear(Number(m[1]), Number(m[2]), refYear, refMonth, refDay);
      return DateTimeParser.build(year, Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4]), m[5] ? Number(m[5]) : 0, true);
    }
    m = s.match(DateTimeParser.RE_MD);
    if (m) {
      if (refYear <= 0) {
        return null;
      }
      const year = DateTimeParser.inferYear(Number(m[1]), Number(m[2]), refYear, refMonth, refDay);
      return DateTimeParser.build(year, Number(m[1]), Number(m[2]), 0, 0, 0, true);
    }
    return null;
  }

  /** 文本是否"看起来像"日期/时间（用于列信号判断，不做完整校验；忽略 12 小时制后缀） */
  static looksLikeDateTime(raw: string): boolean {
    const s = DateTimeParser.normalize(raw).replace(/[\s]*(AM|PM)$/i, '');
    return DateTimeParser.RE_YMD_TIME.test(s) || DateTimeParser.RE_YMD.test(s) || DateTimeParser.RE_MDY_TIME.test(s)
      || DateTimeParser.RE_MDY.test(s) || DateTimeParser.RE_MD_TIME.test(s) || DateTimeParser.RE_MD.test(s)
      || DateTimeParser.RE_COMPACT_TIME.test(s);
  }

  /** 文本是否"看起来像"完整日期时间（含日期部分，非仅时间） */
  static looksLikeDate(raw: string): boolean {
    return DateTimeParser.looksLikeDateTime(raw) && !DateTimeParser.isTimeOnly(raw);
  }

  /** 文本是否仅为时间 */
  static isTimeOnly(raw: string): boolean {
    return DateTimeParser.RE_TIME.test(DateTimeParser.normalize(raw));
  }

  /** 是否为不含年份的月日写法（12-11 / 12/11 09:35） */
  static isMonthDayOnly(raw: string): boolean {
    return DateTimeParser.RE_MD.test(DateTimeParser.normalize(raw)) || DateTimeParser.RE_MD_TIME.test(DateTimeParser.normalize(raw));
  }

  /** 日期部分 + 时间部分组合（日期已校验合法，组合失败时原样返回日期） */
  static combine(date: DateTimeParts, time: TimeParts): DateTimeParts {
    const parts = DateTimeParser.build(date.year, date.month, date.day, time.hour, time.minute, time.second, date.yearInferred);
    return parts !== null ? parts : date;
  }

  /** 缺年份推断：晚于参考日期则取上一年 */
  static inferYear(month: number, day: number, refYear: number, refMonth: number, refDay: number): number {
    if (month > refMonth || (month === refMonth && day > refDay)) {
      return refYear - 1;
    }
    return refYear;
  }

  /** 月/日消歧：第一段 > 12 且第二段 ≤ 12 时视为"日/月" */
  private static monthDay(a: number, b: number): number[] | null {
    if (a > 12 && b <= 12) {
      return [b, a];
    }
    return [a, b];
  }

  private static timeOf(h: number, m: number, s: number): TimeParts | null {
    if (h > 23 || m > 59 || s > 59) {
      return null;
    }
    const t: TimeParts = { hour: h, minute: m, second: s };
    return t;
  }

  private static pad(n: number): string {
    return n < 10 ? '0' + n : String(n);
  }

  private static build(year: number, month: number, day: number, hour: number, minute: number, second: number, yearInferred: boolean): DateTimeParts | null {
    const time = DateTimeParser.timeOf(hour, minute, second);
    if (time === null) {
      return null;
    }
    const dateSerial = ValueParser.serialOf(year, month, day);
    if (dateSerial === null) {
      return null;
    }
    const hasTime = !(hour === 0 && minute === 0 && second === 0);
    const frac = (hour * 3600 + minute * 60 + second) / 86400;
    let text = year + '-' + DateTimeParser.pad(month) + '-' + DateTimeParser.pad(day);
    if (hasTime) {
      text += ' ' + DateTimeParser.pad(hour) + ':' + DateTimeParser.pad(minute) + ':' + DateTimeParser.pad(second);
    }
    const parts: DateTimeParts = {
      serial: dateSerial + frac, year: year, month: month, day: day,
      hasTime: hasTime, hour: hour, minute: minute, second: second, yearInferred: yearInferred, text: text
    };
    return parts;
  }
}

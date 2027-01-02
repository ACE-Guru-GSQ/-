/**
 * 模板注册表（纯 TypeScript）。
 *  - 维护可用的列表型识别模板（默认仅 broker_trades_v1）
 *  - 表头文本归一化与别名匹配
 *  - 券商预设识别（按表头命中率）
 *  - 默认解析选项
 */
import type { ListTemplate, TemplateColumn, TemplateOptions } from './TemplateTypes';
import { BrokerTradesV1 } from './BrokerTradesV1';

/** 表头文本命中的模板列（可能一列别名命中多个语义字段） */
export interface HeaderMatch {
  field: string;
  priority: number;
  kind: string;
  alias: string;
}

export class TemplateRegistry {
  private templates: ListTemplate[] = [];

  /** 默认注册表：内置券商成交模板 */
  static builtin(): TemplateRegistry {
    const reg = new TemplateRegistry();
    reg.register(BrokerTradesV1.template());
    return reg;
  }

  register(template: ListTemplate): void {
    for (let i = 0; i < this.templates.length; i++) {
      if (this.templates[i].id === template.id) {
        this.templates[i] = template;
        return;
      }
    }
    this.templates.push(template);
  }

  all(): ListTemplate[] {
    return this.templates.slice();
  }

  /** 按 id 取模板；未注册返回 null */
  get(id: string): ListTemplate | null {
    for (const t of this.templates) {
      if (t.id === id) {
        return t;
      }
    }
    return null;
  }

  /** 表头归一化：全角转半角、去空白、剥离计量单位后缀，如「成交数量(股)」→「成交数量」 */
  static normalizeHeader(text: string): string {
    let s = ValueParserLite.toHalfWidth(text);
    s = s.replace(/\s+/g, '');
    s = s.replace(/[\(（\[【][^\)）\]】]*[\)）\]】]\s*$/g, '');
    s = s.replace(/[：:]\s*$/, '');
    return s;
  }

  /** 表头文本命中的全部模板列（别名精确匹配） */
  static matchHeader(text: string, template: ListTemplate): HeaderMatch[] {
    const key = TemplateRegistry.normalizeHeader(text);
    const out: HeaderMatch[] = [];
    if (key.length === 0) {
      return out;
    }
    for (const col of template.columns) {
      for (const alias of col.aliases) {
        if (TemplateRegistry.normalizeHeader(alias) === key) {
          const m: HeaderMatch = { field: col.field, priority: col.priority, kind: col.kind, alias: alias };
          out.push(m);
          break;
        }
      }
    }
    return out;
  }

  /** 全部模板中命中该表头的列 */
  matchAny(text: string): HeaderMatch[] {
    const out: HeaderMatch[] = [];
    for (const t of this.templates) {
      for (const m of TemplateRegistry.matchHeader(text, t)) {
        out.push(m);
      }
    }
    return out;
  }

  /** 表头命中率最高的券商预设（命中数 < 3 返回 ''） */
  static presetFor(headerTexts: string[], template: ListTemplate): string {
    const keys: string[] = [];
    for (const h of headerTexts) {
      keys.push(TemplateRegistry.normalizeHeader(h));
    }
    let best = '';
    let bestHits = 0;
    for (const p of template.presets) {
      let hits = 0;
      for (const h of p.headers) {
        if (keys.indexOf(TemplateRegistry.normalizeHeader(h)) >= 0) {
          hits++;
        }
      }
      if (hits > bestHits) {
        bestHits = hits;
        best = p.name;
      }
    }
    return bestHits >= 3 ? best : '';
  }

  /** 默认解析选项（参考时间取 now，编码长度取模板默认值） */
  static defaultOptions(now: Date, template: ListTemplate): TemplateOptions {
    const opt: TemplateOptions = {
      codeLength: template.code.defaultLength,
      directionColumn: template.output.directionColumn,
      referenceYear: now.getFullYear(),
      referenceMonth: now.getMonth() + 1,
      referenceDay: now.getDate(),
      chosen: []
    };
    return opt;
  }

  /** 同字段多候选时按优先级选列；最高优先级并列时返回 null（列冲突） */
  static pickByPriority(matches: HeaderMatch[]): HeaderMatch | null {
    let best: HeaderMatch | null = null;
    for (const m of matches) {
      if (best === null || m.priority > best.priority) {
        best = m;
      }
    }
    if (best === null) {
      return null;
    }
    let tied = 0;
    for (const m of matches) {
      if (m.priority === best.priority) {
        tied++;
      }
    }
    return tied > 1 ? null : best;
  }
}

/** 轻量文本归一化（避免核心模板模块依赖数值解析器） */
export class ValueParserLite {
  /** 全角 ASCII 区 → 半角，全角空格 → 空格 */
  static toHalfWidth(text: string): string {
    let out = '';
    for (const ch of text) {
      const code = ch.codePointAt(0);
      if (code === undefined) {
        continue;
      }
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
    return out;
  }

  static isCjk(ch: string): boolean {
    const code = ch.charCodeAt(0);
    return code >= 0x2E80 && code <= 0x9FFF || code >= 0xF900 && code <= 0xFAFF || code >= 0xFF00 && code <= 0xFFEF;
  }
}

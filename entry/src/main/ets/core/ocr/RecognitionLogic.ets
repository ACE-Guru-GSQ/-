/**
 * 识别决策逻辑（纯 TypeScript）：
 *   OCR 结果 + 表格线 → 选择还原分支并还原编辑网格。
 *
 * 分支优先级（规格 §4.2）：
 *   空 → 降级(OCR 无坐标) → 券商模板(列表/卡片) → 模型(可选注入，仅端侧有结构模型时) → 边框模式 → 无框模式
 * 模板不匹配 / 空网格时自动回退，疑似成交列表但解析失败时把原因写入 warnings。
 *
 * 流水线控制器与编辑页的"重新识别"共用此模块，保证两条路径行为一致。
 */
import type { GridLines, OcrPageResult, TableGrid, TableCell, TextItem } from '../model/Types';
import { TableStructureEngine } from '../table/TableStructureEngine';
import { ListLayoutParser } from '../template/ListLayoutParser';
import type { TemplateParseResult } from '../template/ListLayoutParser';
import { TemplateRegistry } from '../template/TemplateRegistry';
import type { ListTemplate, TemplateOptions } from '../template/TemplateTypes';

export interface PageRecognition {
  grid: TableGrid;
  warnings: string[];
  /** 'lines' | 'flow' | 'template' | 'model' | 'degraded' | 'empty' */
  mode: string;
}

/** 识别选项（由设备层注入；缺省时仅使用内置模板与几何算法） */
export interface RecognizeOptions {
  /** false = 关闭券商模板分支 */
  template?: boolean;
  /** 模板（缺省 broker_trades_v1） */
  templateDef?: ListTemplate;
  /** 模板解析选项（编码口径 / 方向列 / 参考时间 / 列冲突选定的列） */
  templateOptions?: TemplateOptions;
  /** 端侧表格结构模型：返回 null 表示未命中（回退几何算法） */
  model?: (ocr: OcrPageResult) => TableGrid | null;
}

export class RecognitionLogic {
  private static readonly LOW_CONF = 0.75;

  /** 是否检测到足以构成网格的表格线 */
  static hasGridLines(lines: GridLines): boolean {
    return lines.xs.length >= 2 && lines.ys.length >= 2;
  }

  /**
   * 单页识别结果 → 编辑网格。
   * 分支优先级：降级(OCR 无坐标) → 券商模板 → 模型 → 边框模式 → 无框模式 → 空。
   */
  static buildPageGrid(ocr: OcrPageResult, lines: GridLines, pageWidth: number, pageHeight: number, options?: RecognizeOptions): PageRecognition {
    const opts: RecognizeOptions = options === undefined ? {} : options;
    const warnings: string[] = [];
    for (const w of ocr.warnings) {
      warnings.push(w);
    }
    let pageGrids: TableGrid[] = [];
    let mode = '';

    if (ocr.items.length === 0) {
      mode = 'empty';
      const empty = RecognitionLogic.emptyGrid();
      const hint = '未识别到任何文字，可手动添加行列或重新拍摄更清晰的图片';
      empty.warnings.push(hint);
      warnings.push(hint); // 页面级警告：进入流水线提示与历史记录
      const emptyRes: PageRecognition = { grid: empty, warnings: warnings, mode: mode };
      return emptyRes;
    }

    if (ocr.degraded) {
      mode = 'degraded';
      pageGrids = RecognitionLogic.degradedToGrids(ocr);
      warnings.push('系统 OCR 未提供文字坐标，已按识别行顺序降级重建（单列）；请人工核对或重新拍摄');
    } else {
      // 券商模板分支：卡片 / 成交列表始终优先于几何算法
      const tpl = RecognitionLogic.tryTemplate(ocr.items, opts);
      if (tpl !== null && tpl.grid !== null) {
        mode = 'template';
        pageGrids = [tpl.grid];
        if (tpl.preset.length > 0) {
          warnings.push('券商表头预设：' + tpl.preset + '（预设未经真实券商截图验证）');
        }
      } else if (tpl !== null && tpl.suspected) {
        warnings.push('券商成交模板未匹配：' + tpl.reason + '，已回退通用表格还原');
      }
      // 端侧结构模型（可选）
      if (mode.length === 0 && opts.model !== undefined) {
        const modelGrid = RecognitionLogic.runModel(opts.model, ocr);
        if (modelGrid !== null) {
          mode = 'model';
          pageGrids = [modelGrid];
        }
      }
      if (mode.length === 0 && RecognitionLogic.hasGridLines(lines)) {
        mode = 'lines';
        pageGrids = TableStructureEngine.buildFromLines(ocr.items, lines, pageWidth, pageHeight);
        if (pageGrids.length === 0) {
          mode = 'flow';
          pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight);
        }
      } else if (mode.length === 0) {
        mode = 'flow';
        pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pageWidth, pageHeight);
      }
    }

    if (pageGrids.length === 0) {
      mode = 'empty';
      const empty = RecognitionLogic.emptyGrid();
      const hint = '未能从该图片还原出表格结构';
      empty.warnings.push(hint);
      warnings.push(hint);
      const res: PageRecognition = { grid: empty, warnings: warnings, mode: mode };
      return res;
    }
    const merged = RecognitionLogic.mergePageGrids(pageGrids);
    if (mode === 'flow') {
      warnings.push('按无边框文本布局还原，列归属可能存在偏差，请核对');
    }
    if (merged.cells.length > 0) {
      let low = 0;
      for (const c of merged.cells) {
        if (c.lowConfidence) {
          low++;
        }
      }
      let hasLowConfWarning = false;
      for (const w of merged.warnings) {
        if (w.indexOf('置信度') >= 0) {
          hasLowConfWarning = true;
        }
      }
      if (low > 0 && !hasLowConfWarning) {
        warnings.push('有 ' + low + ' 个低置信度单元格，已在编辑界面高亮');
      }
    }
    // 网格级警告（如"识别出多个表格"）同步到页面级，供流水线提示与历史记录展示
    for (const w of merged.warnings) {
      if (warnings.indexOf(w) < 0) {
        warnings.push(w);
      }
    }
    const out: PageRecognition = { grid: merged, warnings: warnings, mode: mode };
    return out;
  }

  /**
   * 券商模板匹配（纯函数，供决策层与端侧流水线在模型之前调用）。
   * 返回 null 表示模板分支关闭；matched=false 时 grid 为 null。
   */
  static tryTemplate(items: TextItem[], opts: RecognizeOptions): TemplateParseResult | null {
    if (opts.template === false) {
      return null;
    }
    const def: ListTemplate = opts.templateDef === undefined ? RecognitionLogic.defaultTemplate() : opts.templateDef;
    const options = opts.templateOptions === undefined ? TemplateRegistry.defaultOptions(new Date(), def) : opts.templateOptions;
    return ListLayoutParser.parse(items, def, options);
  }

  /** 内置模板（broker_trades_v1）的惰性缓存 */
  private static cachedTemplate: ListTemplate | null = null;

  static defaultTemplate(): ListTemplate {
    if (RecognitionLogic.cachedTemplate === null) {
      RecognitionLogic.cachedTemplate = TemplateRegistry.builtin().get('broker_trades_v1') as ListTemplate;
    }
    return RecognitionLogic.cachedTemplate;
  }

  private static runModel(model: (ocr: OcrPageResult) => TableGrid | null, ocr: OcrPageResult): TableGrid | null {
    let grid: TableGrid | null = null;
    try {
      grid = model(ocr);
    } catch (e) {
      return null; // 模型异常 → 诚实回退几何算法
    }
    if (grid === null || grid === undefined) {
      return null;
    }
    if (grid.rowCount === 0 || grid.colCount === 0 || grid.cells.length === 0) {
      return null;
    }
    return grid;
  }

  static emptyGrid(): TableGrid {
    const g: TableGrid = { rowCount: 0, colCount: 0, cells: [], hasHeader: false, title: '', mode: 'flow', warnings: [] };
    return g;
  }

  /** 一张图内多个网格 → 垂直堆叠为一个编辑网格（块间留一个空行，不强行对齐列） */
  static mergePageGrids(pageGrids: TableGrid[]): TableGrid {
    if (pageGrids.length === 0) {
      return RecognitionLogic.emptyGrid();
    }
    if (pageGrids.length === 1) {
      return pageGrids[0];
    }
    let maxCol = 0;
    let totalRows = pageGrids.length - 1;
    for (const g of pageGrids) {
      maxCol = Math.max(maxCol, g.colCount);
      totalRows += g.rowCount;
    }
    const cells: TableCell[] = [];
    let rowOffset = 0;
    for (const g of pageGrids) {
      for (const c of g.cells) {
        const nc: TableCell = {
          row: c.row + rowOffset, col: c.col, rowSpan: c.rowSpan, colSpan: c.colSpan,
          text: c.text, conf: c.conf, lowConfidence: c.lowConfidence
        };
        cells.push(nc);
      }
      rowOffset += g.rowCount + 1;
    }
    const warnings: string[] = [];
    warnings.push('该图片中识别出 ' + pageGrids.length + ' 个表格，已按顺序上下排列（中间以空行分隔）');
    let allLines = true;
    for (const g of pageGrids) {
      if (g.mode !== 'lines') {
        allLines = false;
      }
      for (const w of g.warnings) {
        warnings.push(w);
      }
    }
    const merged: TableGrid = {
      rowCount: totalRows,
      colCount: maxCol,
      cells: cells,
      hasHeader: pageGrids[0].hasHeader,
      title: pageGrids[0].title,
      mode: allLines ? 'lines' : 'flow',
      warnings: warnings
    };
    return merged;
  }

  /** 降级：OCR 无坐标 → 每行一条文本的单列网格（诚实降级，不编造列结构） */
  static degradedToGrids(ocr: OcrPageResult): TableGrid[] {
    const sorted = ocr.items.slice().sort((a: TextItem, b: TextItem): number => {
      const dy = a.box.y0 - b.box.y0;
      return dy !== 0 ? dy : a.box.x0 - b.box.x0;
    });
    const cells: TableCell[] = [];
    for (let i = 0; i < sorted.length; i++) {
      const c: TableCell = {
        row: i, col: 0, rowSpan: 1, colSpan: 1,
        text: sorted[i].text, conf: sorted[i].conf,
        lowConfidence: sorted[i].conf < RecognitionLogic.LOW_CONF
      };
      cells.push(c);
    }
    const grid: TableGrid = {
      rowCount: sorted.length,
      colCount: 1,
      cells: cells,
      hasHeader: false,
      title: '',
      mode: 'flow',
      warnings: ['OCR 结果不含文本坐标，已按识别行顺序降级重建']
    };
    return [grid];
  }
}

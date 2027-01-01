/**
 * 识别流水线控制器：图片 → 预处理 → OCR → 表格结构还原 → 历史保存。
 * 全程本地执行；支持取消、逐图进度回调、单图失败不阻断批次。
 */
import { common } from '@kit.AbilityKit';
import type { TableGrid, TableCell, OcrPageResult, TextItem } from '../core/model/Types';
import { TableStructureEngine } from '../core/table/TableStructureEngine';
import { PhotoImportService } from './PhotoImportService';
import type { ImportedPhoto } from './PhotoImportService';
import { ImagePreprocessor } from './ImagePreprocessor';
import { OcrService } from './OcrService';
import { HistoryStore } from './HistoryStore';

export interface PipelineProgress {
  current: number;
  total: number;
  phase: string;
  name: string;
}

export interface PipelineOutput {
  taskId: string;
  grids: TableGrid[];
  names: string[];
  thumbnails: string[];
  degraded: boolean[];
  warnings: string[];
}

export class PipelineController {
  private cancelled: boolean = false;

  cancel(): void {
    this.cancelled = true;
  }

  isCancelled(): boolean {
    return this.cancelled;
  }

  /** 运行整批识别 */
  static async run(
    context: common.UIAbilityContext,
    photos: ImportedPhoto[],
    onProgress: (p: PipelineProgress) => boolean,
    controller: PipelineController
  ): Promise<PipelineOutput> {
    const grids: TableGrid[] = [];
    const names: string[] = [];
    const thumbnails: string[] = [];
    const degraded: boolean[] = [];
    const sourcePaths: string[] = [];
    const warnings: string[] = [];

    for (let i = 0; i < photos.length; i++) {
      if (controller.cancelled) {
        throw new Error('已取消');
      }
      const photo = photos[i];
      const cont = onProgress({ current: i + 1, total: photos.length, phase: '读取图片', name: photo.name });
      if (!cont) {
        throw new Error('已取消');
      }
      try {
        const bytes = await PhotoImportService.readBytes(photo.uri);
        if (controller.cancelled) {
          throw new Error('已取消');
        }
        onProgress({ current: i + 1, total: photos.length, phase: '图像预处理', name: photo.name });
        const pre = await ImagePreprocessor.preprocessUri(photo.uri);
        if (controller.cancelled) {
          throw new Error('已取消');
        }
        onProgress({ current: i + 1, total: photos.length, phase: '本地 OCR 识别', name: photo.name });
        const ocr = await OcrService.recognize(pre.pixelMap);
        if (controller.cancelled) {
          throw new Error('已取消');
        }
        onProgress({ current: i + 1, total: photos.length, phase: '表格结构还原', name: photo.name });
        const hasGrid = pre.gridLines.xs.length >= 2 && pre.gridLines.ys.length >= 2;
        let pageGrids: TableGrid[];
        if (ocr.degraded) {
          // OCR 未提供坐标：按行降级重建（不伪造表格结构）
          pageGrids = PipelineController.degradedToGrids(ocr, pre.width, pre.height);
          warnings.push(photo.name + '：当前系统 OCR 未提供文本坐标，已按行降级重建，建议人工核对');
        } else if (hasGrid) {
          pageGrids = TableStructureEngine.buildFromLines(ocr.items, pre.gridLines, pre.width, pre.height);
          if (pageGrids.length === 0) {
            pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pre.width, pre.height);
          }
        } else {
          pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pre.width, pre.height);
        }
        if (pageGrids.length === 0) {
          warnings.push(photo.name + '：未检测到表格内容');
          pageGrids = [];
        }
        // 合并一图多表为编辑视图：每张图取其全部网格（编辑页按图展示全部网格堆叠）
        const merged = PipelineController.mergePageGrids(pageGrids);
        grids.push(merged);

        // 缩略图与原图存档
        let thumbPath = '';
        let sourcePath = '';
        try {
          const thumb = await ImagePreprocessor.makeThumbnail(pre.pixelMap, 240);
          thumbPath = await HistoryStore.saveThumb(context, thumb);
        } catch (e) {
          // 缩略图失败不阻断
        }
        thumbnails.push(thumbPath);
        names.push(photo.name);
        degraded.push(ocr.degraded);

        // 保存原图副本（供"重新识别"）
        try {
          sourcePath = await HistoryStore.saveSource(context, bytes);
        } catch (e) {
          // 存档失败不阻断
        }
        sourcePaths.push(sourcePath);
      } catch (err) {
        if (controller.cancelled || (err instanceof Error && err.message === '已取消')) {
          throw new Error('已取消');
        }
        const msg = err instanceof Error ? err.message : String(err);
        warnings.push(photo.name + ' 处理失败：' + msg);
        // 单图失败 → 占位空表，保持批次顺序
        const emptyGrid: TableGrid = {
          rowCount: 0, colCount: 0, cells: [], hasHeader: false,
          title: '', mode: 'flow', warnings: ['该图片处理失败']
        };
        grids.push(emptyGrid);
        names.push(photo.name);
        thumbnails.push('');
        degraded.push(false);
        sourcePaths.push('');
      }
    }

    onProgress({ current: photos.length, total: photos.length, phase: '保存历史记录', name: '' });
    const taskId = await HistoryStore.createTask(context, names, grids, degraded, sourcePaths);
    const output: PipelineOutput = {
      taskId: taskId,
      grids: grids,
      names: names,
      thumbnails: thumbnails,
      degraded: degraded,
      warnings: warnings
    };
    return output;
  }

  /** 一张图内多个网格 → 垂直堆叠为一个编辑网格（保留原结构，不强行对齐列） */
  static mergePageGrids(pageGrids: TableGrid[]): TableGrid {    if (pageGrids.length === 0) {
      const g: TableGrid = {
        rowCount: 0, colCount: 0, cells: [], hasHeader: false, title: '', mode: 'flow', warnings: []
      };
      return g;
    }
    if (pageGrids.length === 1) {
      return pageGrids[0];
    }
    // 逐块堆叠：列取最大列数，块间留一个空行；结构不一致时各块保持自身起始列 0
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
    for (const g of pageGrids) {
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
      mode: 'flow',
      warnings: warnings
    };
    return merged;
  }

  /** 降级：OCR 无坐标 → 每行一条文本，单列网格（诚实降级，不编造列结构） */
  static degradedToGrids(ocr: OcrPageResult, pageWidth: number, pageHeight: number): TableGrid[] {
    void pageWidth;
    void pageHeight;
    const sorted = ocr.items.slice().sort((a: TextItem, b: TextItem): number => a.box.y0 - b.box.y0);
    const cells: TableCell[] = [];
    for (let i = 0; i < sorted.length; i++) {
      const c: TableCell = {
        row: i, col: 0, rowSpan: 1, colSpan: 1,
        text: sorted[i].text, conf: sorted[i].conf,
        lowConfidence: sorted[i].conf < 0.75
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

  /** 重新识别：基于任务内保存的原图副本重新执行 OCR + 表格还原 */
  static async reRecognizeSingle(sourcePath: string): Promise<TableGrid> {
    const pre = await ImagePreprocessor.preprocessPath(sourcePath);
    const ocr = await OcrService.recognize(pre.pixelMap);
    const hasGrid = pre.gridLines.xs.length >= 2 && pre.gridLines.ys.length >= 2;
    let pageGrids: TableGrid[];
    if (ocr.degraded) {
      pageGrids = PipelineController.degradedToGrids(ocr, pre.width, pre.height);
    } else if (hasGrid) {
      pageGrids = TableStructureEngine.buildFromLines(ocr.items, pre.gridLines, pre.width, pre.height);
      if (pageGrids.length === 0) {
        pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pre.width, pre.height);
      }
    } else {
      pageGrids = TableStructureEngine.buildFromFlow(ocr.items, pre.width, pre.height);
    }
    return PipelineController.mergePageGrids(pageGrids);
  }
}

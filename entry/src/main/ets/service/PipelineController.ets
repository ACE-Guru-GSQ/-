/**
 * 识别流水线控制器：图片 → 预处理 → OCR → 表格结构还原 → 历史保存。
 * 全程本地执行；支持取消、逐图进度回调、单图失败不阻断批次。
 *
 * 结构还原的唯一决策入口是 core/ocr/RecognitionLogic（纯 TS，可测试）；
 * 本文件只负责编排设备能力调用与文件存档。
 */
import { common } from '@kit.AbilityKit';
import { image } from '@kit.ImageKit';
import type { TableGrid, TextItem } from '../core/model/Types';
import { RecognitionLogic } from '../core/ocr/RecognitionLogic';
import type { PageRecognition } from '../core/ocr/RecognitionLogic';
import { PhotoImportService } from './PhotoImportService';
import type { ImportedPhoto } from './PhotoImportService';
import { ImagePreprocessor } from './ImagePreprocessor';
import type { PreprocessResult } from './ImagePreprocessor';
import { OcrService } from './OcrService';
import { HistoryStore } from './HistoryStore';
import { TemplateSettings } from './TemplateSettings';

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
  sourcePaths: string[];
  degraded: boolean[];
  /** 各图是否处理失败（失败图以空占位网格进入任务） */
  failed: boolean[];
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
    const sourcePaths: string[] = [];
    const degraded: boolean[] = [];
    const failed: boolean[] = [];
    const warnings: string[] = [];

    const taskId = await HistoryStore.beginTask(context);
    try {
      for (let i = 0; i < photos.length; i++) {
        if (controller.cancelled) {
          throw new Error('已取消');
        }
        const photo = photos[i];
        const cont = onProgress({ current: i + 1, total: photos.length, phase: '读取图片', name: photo.name });
        if (!cont) {
          throw new Error('已取消');
        }
        let pre: PreprocessResult | null = null;
        try {
          // 1. 读取原图字节并立即存档到任务目录（后续解码基于副本，原图 URI 只读一次）
          const bytes = await PhotoImportService.readBytes(photo.uri);
          let sourcePath = '';
          try {
            sourcePath = await HistoryStore.saveSource(taskId, bytes, i);
          } catch (e) {
            sourcePath = '';
          }
          // 2. 预处理
          onProgress({ current: i + 1, total: photos.length, phase: '图像预处理', name: photo.name });
          const preRes = sourcePath.length > 0
            ? await ImagePreprocessor.preprocessPath(sourcePath)
            : await ImagePreprocessor.preprocessUri(photo.uri);
          pre = preRes;
          if (controller.cancelled) {
            throw new Error('已取消');
          }
          // 3. 本地 OCR
          onProgress({ current: i + 1, total: photos.length, phase: '本地 OCR 识别', name: photo.name });
          const ocr = await OcrService.recognize(preRes.pixelMap);
          if (controller.cancelled) {
            throw new Error('已取消');
          }
          // 3b. 文本颜色角色采样（供券商模板按颜色判定买卖方向；失败不阻断）
          if (!ocr.degraded) {
            try {
              await ImagePreprocessor.applyColorRoles(preRes.pixelMap, ocr.items);
            } catch (e) {
              // 颜色采样失败 → 方向仅按文字 / 符号判定
            }
          }
          // 4. 表格结构还原（统一决策：降级 / 券商模板 / 边框 / 无框 / 空）
          onProgress({ current: i + 1, total: photos.length, phase: '表格结构还原', name: photo.name });
          const page = RecognitionLogic.buildPageGrid(ocr, preRes.gridLines, preRes.width, preRes.height, {
            templateOptions: await TemplateSettings.options(context)
          });
          grids.push(page.grid);
          for (const w of page.warnings) {
            warnings.push(photo.name + '：' + w);
          }
          degraded.push(page.mode === 'degraded');
          failed.push(false);

          // 5. 缩略图（失败不阻断）
          let thumbPath = '';
          let thumbPm: image.PixelMap | null = null;
          try {
            thumbPm = await ImagePreprocessor.makeThumbnail(preRes.pixelMap, 240);
            thumbPath = await HistoryStore.saveThumb(taskId, thumbPm, i);
          } catch (e) {
            thumbPath = '';
          } finally {
            if (thumbPm !== null) {
              thumbPm.release();
            }
          }
          thumbnails.push(thumbPath);
          sourcePaths.push(sourcePath);
          names.push(photo.name);
          preRes.pixelMap.release();
          pre = null;
        } catch (err) {
          if (pre !== null) {
            pre.pixelMap.release(); // 失败路径同样释放像素内存
            pre = null;
          }
          if (controller.cancelled || (err instanceof Error && err.message === '已取消')) {
            throw new Error('已取消');
          }
          const msg = err instanceof Error ? err.message : String(err);
          warnings.push(photo.name + ' 处理失败：' + msg);
          // 单图失败 → 占位空表，保持批次顺序
          grids.push(RecognitionLogic.emptyGrid());
          names.push(photo.name);
          thumbnails.push('');
          sourcePaths.push('');
          degraded.push(false);
          failed.push(true);
        }
      }

      onProgress({ current: photos.length, total: photos.length, phase: '保存历史记录', name: '' });
      await HistoryStore.completeTask(taskId, names, grids, degraded, sourcePaths, thumbnails, warnings);
    } catch (e) {
      // 取消或整体失败：整体删除任务目录（含已写入的缩略图/原图副本）
      await HistoryStore.discardTask(taskId);
      const msg = e instanceof Error ? e.message : String(e);
      throw new Error(msg);
    }

    const output: PipelineOutput = {
      taskId: taskId,
      grids: grids,
      names: names,
      thumbnails: thumbnails,
      sourcePaths: sourcePaths,
      degraded: degraded,
      failed: failed,
      warnings: warnings
    };
    return output;
  }

  /**
   * 重新识别：基于任务内保存的原图副本重新执行 OCR + 表格还原（与首次识别同一决策路径）。
   * 返回新的网格与警告；调用方负责替换并持久化。
   */
  static async reRecognizeSingle(sourcePath: string): Promise<PageRecognition> {
    const pre = await ImagePreprocessor.preprocessPath(sourcePath);
    let page: PageRecognition;
    try {
      const ocr = await OcrService.recognize(pre.pixelMap);
      if (!ocr.degraded) {
        try {
          await ImagePreprocessor.applyColorRoles(pre.pixelMap, ocr.items);
        } catch (e) {
          // 颜色采样失败 → 方向仅按文字 / 符号判定
        }
      }
      page = RecognitionLogic.buildPageGrid(ocr, pre.gridLines, pre.width, pre.height, {
        templateOptions: await TemplateSettings.options(HistoryStore.settingsContext())
      });
    } finally {
      pre.pixelMap.release();
    }
    return page;
  }

  /** 按 y 坐标排序（供需要稳定顺序的调用方使用） */
  static sortByPosition(items: TextItem[]): TextItem[] {
    const sorted = items.slice().sort((a: TextItem, b: TextItem): number => {
      const dy = a.box.y0 - b.box.y0;
      return dy !== 0 ? dy : a.box.x0 - b.box.x0;
    });
    return sorted;
  }
}

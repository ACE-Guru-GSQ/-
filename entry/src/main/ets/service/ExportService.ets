/**
 * 导出服务：生成 XLSX 字节 → 保存。
 *  1) 系统文档选择器（DocumentViewPicker.save）由用户选择保存位置；
 *  2) 同时在应用沙箱保留副本，供"本地文件"页管理。
 * 全程本地文件操作，不联网。
 */
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { fileIo } from '@kit.CoreFileKit';
import { promptAction } from '@kit.ArkUI';
import type { WorkbookSpec } from '../core/model/Types';
import { XlsxWriter } from '../core/xlsx/XlsxWriter';
import { HistoryStore } from './HistoryStore';

export interface ExportResult {
  savedUris: string[];
  copies: string[];
  warnings: string[];
}

export class ExportService {
  /** 导出工作簿：用户选择位置保存 + 应用内副本 */
  static async exportWorkbooks(taskId: string, workbooks: WorkbookSpec[]): Promise<ExportResult> {
    const result: ExportResult = { savedUris: [], copies: [], warnings: [] };
    for (const wb of workbooks) {
      // 生成真正 OOXML 字节
      const bytes = XlsxWriter.buildWorkbook(wb);
      for (const w of wb.warnings) {
        result.warnings.push(w);
      }
      // 应用内副本（always）
      try {
        const copyPath = await HistoryStore.saveExportCopy(taskId, wb.fileName, bytes);
        result.copies.push(copyPath);
      } catch (err) {
        result.warnings.push('应用内副本保存失败：' + wb.fileName);
      }
      // 用户选择位置（DocumentViewPicker，无存储权限要求）
      try {
        const picker = new photoAccessHelper.DocumentViewPicker();
        const opts: photoAccessHelper.DocumentSaveOptions = {
          newFileNames: [wb.fileName]
        };
        const uris: string[] = await picker.save(opts);
        if (uris && uris.length > 0) {
          await ExportService.writeToUri(uris[0], bytes);
          result.savedUris.push(uris[0]);
        } else {
          result.warnings.push('未选择保存位置：' + wb.fileName + '（应用内副本已保留）');
        }
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        if (msg.indexOf('cancel') < 0 && msg.indexOf('取消') < 0) {
          result.warnings.push('保存到所选位置失败：' + wb.fileName + '（' + msg + '）');
        } else {
          result.warnings.push('已取消选择保存位置：' + wb.fileName + '（应用内副本已保留）');
        }
      }
    }
    return result;
  }

  private static async writeToUri(uri: string, bytes: Uint8Array): Promise<void> {
    const file = await fileIo.open(uri, fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.TRUNC);
    try {
      const view = new Uint8Array(bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength));
      await fileIo.write(file.fd, view.buffer as ArrayBuffer);
    } finally {
      await fileIo.close(file.fd);
    }
  }

  static toast(message: string): void {
    promptAction.showToast({ message: message, duration: 2200 });
  }
}

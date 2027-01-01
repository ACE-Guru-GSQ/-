/**
 * 导出服务：生成 XLSX 字节 → 保存。
 *  1) 应用沙箱保留副本（"本地文件"页管理）；
 *  2) 系统文档选择器（DocumentViewPicker.save）由用户选择保存位置 —— 一次弹窗保存全部工作簿。
 * 全程本地文件操作，不联网，不申请存储权限。
 */
import { fileIo } from '@kit.CoreFileKit';
import { picker } from '@kit.CoreFileKit';
import { promptAction } from '@kit.ArkUI';
import { common } from '@kit.AbilityKit';
import type { WorkbookSpec } from '../core/model/Types';
import { XlsxWriter } from '../core/xlsx/XlsxWriter';
import { HistoryStore } from './HistoryStore';

export interface ExportResult {
  savedUris: string[];
  copies: string[];
  warnings: string[];
}

export class ExportService {
  /** 导出工作簿：应用内副本 + 用户选择位置（一次弹窗） */
  static async exportWorkbooks(context: common.Context, taskId: string, workbooks: WorkbookSpec[]): Promise<ExportResult> {
    const result: ExportResult = { savedUris: [], copies: [], warnings: [] };
    if (workbooks.length === 0) {
      result.warnings.push('没有可导出的工作簿');
      return result;
    }
    const fileNames: string[] = [];
    const allBytes: Uint8Array[] = [];
    for (const wb of workbooks) {
      // 生成真正 OOXML 字节
      const bytes = XlsxWriter.buildWorkbook(wb);
      allBytes.push(bytes);
      fileNames.push(wb.fileName);
      for (const w of wb.warnings) {
        result.warnings.push(w);
      }
      // 应用内副本（始终保存）
      try {
        const copyPath = await HistoryStore.saveExportCopy(taskId, wb.fileName, bytes);
        result.copies.push(copyPath);
      } catch (err) {
        result.warnings.push('应用内副本保存失败：' + wb.fileName);
      }
    }

    // 用户选择位置（DocumentViewPicker，无存储权限要求）：一次弹窗，多文件
    try {
      const docPicker = new picker.DocumentViewPicker(context);
      const opts: picker.DocumentSaveOptions = { newFileNames: fileNames };
      const uris: string[] = await docPicker.save(opts);
      if (uris.length === 0) {
        result.warnings.push('未选择保存位置（应用内副本已保留）');
      } else {
        for (let i = 0; i < uris.length && i < allBytes.length; i++) {
          try {
            await ExportService.writeToUri(uris[i], allBytes[i]);
            result.savedUris.push(uris[i]);
          } catch (err) {
            const msg = err instanceof Error ? err.message : String(err);
            result.warnings.push('保存到所选位置失败：' + fileNames[i] + '（' + msg + '，应用内副本已保留）');
          }
        }
        if (uris.length < allBytes.length) {
          result.warnings.push('部分文件未选择保存位置（应用内副本已保留）');
        }
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.indexOf('cancel') < 0 && msg.indexOf('取消') < 0) {
        result.warnings.push('打开保存位置选择器失败：' + msg + '（应用内副本已保留）');
      } else {
        result.warnings.push('已取消选择保存位置（应用内副本已保留）');
      }
    }
    return result;
  }

  private static async writeToUri(uri: string, bytes: Uint8Array): Promise<void> {
    const file = await fileIo.open(uri, fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC);
    try {
      const copy = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;
      await fileIo.write(file.fd, copy);
    } finally {
      await fileIo.close(file.fd);
    }
  }

  static toast(message: string): void {
    promptAction.showToast({ message: message, duration: 2200 });
  }
}

/**
 * 相册导入服务：调用系统相册选择器（PhotoViewPicker）。
 * 系统选择器属于最小权限方式 —— 应用自身不申请任何媒体读取权限，
 * 仅对用户显式选择的 URI 获得临时读取授权。全程不联网。
 */
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { fileIo } from '@kit.CoreFileKit';

export interface ImportedPhoto {
  uri: string;
  name: string;
}

export class PhotoImportService {
  /** 打开系统相册选择图片（支持多选） */
  static async pickImages(maxCount: number): Promise<ImportedPhoto[]> {
    const picker = new photoAccessHelper.PhotoViewPicker();
    const opts: photoAccessHelper.PhotoSelectOptions = {
      MIMEType: photoAccessHelper.PhotoViewMIMETypes.IMAGE_TYPE,
      maxSelectNumber: Math.max(1, Math.min(maxCount, 50))
    };
    const result: photoAccessHelper.PhotoSelectResult = await picker.select(opts);
    const out: ImportedPhoto[] = [];
    for (const uri of result.photoUris) {
      out.push({ uri: uri, name: PhotoImportService.extractName(uri) });
    }
    return out;
  }

  /** 从相册 URI 读取原始字节（本地读取，不联网） */
  static async readBytes(uri: string): Promise<Uint8Array> {
    const file = await fileIo.open(uri, fileIo.OpenMode.READ_ONLY);
    try {
      const stat = await fileIo.stat(file.fd);
      const ab = new ArrayBuffer(stat.size);
      let offset = 0;
      while (offset < stat.size) {
        const readLen = await fileIo.read(file.fd, ab, { offset: offset, length: stat.size - offset });
        if (readLen <= 0) {
          break;
        }
        offset += readLen;
      }
      return new Uint8Array(ab.subarray(0, offset));
    } finally {
      await fileIo.close(file.fd);
    }
  }

  static extractName(uri: string): string {
    const idx = uri.lastIndexOf('/');
    if (idx < 0) {
      return uri;
    }
    const raw = uri.substring(idx + 1);
    return raw.length > 0 ? raw : '图片';
  }

  /** 扩展名检查（配合真实解码能力） */
  static isSupportedExtension(name: string): boolean {
    const lower = name.toLowerCase();
    return lower.endsWith('.jpg') || lower.endsWith('.jpeg') || lower.endsWith('.png') || lower.endsWith('.webp')
      || lower.endsWith('.bmp') || name.indexOf('.') < 0; // 系统相册 URI 可能无扩展名
  }
}

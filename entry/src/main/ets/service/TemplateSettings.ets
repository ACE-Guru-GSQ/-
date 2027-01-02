/**
 * 券商成交模板设置（本机保存于应用沙箱 filesDir/template_settings.json）：
 *   - 证券编码口径（默认 6 位；港股等短码可改为 3~5 位）
 *   - 是否输出方向列（默认否，方向通过带符号数量表达）
 *   - 列冲突的用户选定（按「表头格式」记忆，重新识别时生效）
 */
import { fileIo } from '@kit.CoreFileKit';
import { common } from '@kit.AbilityKit';
import type { TemplateChoice, TemplateOptions, ListTemplate } from '../core/template/TemplateTypes';
import { TemplateRegistry } from '../core/template/TemplateRegistry';
import { RecognitionLogic } from '../core/ocr/RecognitionLogic';
import { Utf8 } from '../core/util/Utf8';

export interface PersistedTemplateSettings {
  codeLength: number;
  directionColumn: boolean;
  chosen: TemplateChoice[];
}

const READ_WRITE: number = fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC;

export class TemplateSettings {
  private static path(context: common.UIAbilityContext): string {
    return context.filesDir + '/template_settings.json';
  }

  private static defaults(): PersistedTemplateSettings {
    const def: ListTemplate = RecognitionLogic.defaultTemplate();
    const d: PersistedTemplateSettings = { codeLength: def.code.defaultLength, directionColumn: def.output.directionColumn, chosen: [] };
    return d;
  }

  /** 读取设置；文件不存在或损坏返回默认值 */
  static async load(context: common.UIAbilityContext): Promise<PersistedTemplateSettings> {
    const fallback = TemplateSettings.defaults();
    const path = TemplateSettings.path(context);
    try {
      if (!fileIo.accessSync(path)) {
        return fallback;
      }
      const file = await fileIo.open(path, fileIo.OpenMode.READ_ONLY);
      let text = '';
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
        text = Utf8.decode(new Uint8Array(ab.slice(0, offset)));
      } finally {
        await fileIo.close(file.fd);
      }
      const rec = JSON.parse(text) as PersistedTemplateSettings;
      const out: PersistedTemplateSettings = {
        codeLength: typeof rec.codeLength === 'number' ? rec.codeLength : fallback.codeLength,
        directionColumn: rec.directionColumn === true,
        chosen: rec.chosen instanceof Array ? rec.chosen : []
      };
      return out;
    } catch (e) {
      return fallback;
    }
  }

  /** 写入设置（循环直到全部字节落盘） */
  static async save(context: common.UIAbilityContext, settings: PersistedTemplateSettings): Promise<void> {
    const bytes = Utf8.encode(JSON.stringify(settings));
    const file = await fileIo.open(TemplateSettings.path(context), READ_WRITE);
    try {
      const ab = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;
      let offset = 0;
      while (offset < bytes.length) {
        const written = await fileIo.write(file.fd, ab, { offset: offset, length: bytes.length - offset });
        if (written <= 0) {
          break;
        }
        offset += written;
      }
      if (offset !== bytes.length) {
        throw new Error('写入不完整：模板设置');
      }
    } finally {
      await fileIo.close(file.fd);
    }
  }

  /** 组装识别选项（参考时间取当前时间） */
  static async options(context: common.UIAbilityContext): Promise<TemplateOptions> {
    const template: ListTemplate = RecognitionLogic.defaultTemplate();
    const saved = await TemplateSettings.load(context);
    const opt = TemplateRegistry.defaultOptions(new Date(), template);
    opt.codeLength = saved.codeLength;
    opt.directionColumn = saved.directionColumn;
    opt.chosen = saved.chosen;
    return opt;
  }
}

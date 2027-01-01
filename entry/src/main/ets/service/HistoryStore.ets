/**
 * 本地历史存储：全部数据保存在应用沙箱（filesDir），不联网、不外传。
 *
 * 目录布局：
 *   filesDir/history/<taskId>/meta.json      任务元信息
 *   filesDir/history/<taskId>/table.json     表格网格数据
 *   filesDir/history/<taskId>/thumb.png?     缩略图
 *   filesDir/history/index.json              索引（HistoryTaskMeta 列表）
 *   filesDir/export/*.xlsx                   导出的 Excel 副本
 */
import { preferences } from '@kit.ArkData';
import { util } from '@kit.ArkTS';
import { fileIo } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import { common } from '@kit.AbilityKit';
import type { HistoryPayload, HistoryTaskMeta, TableGrid } from '../core/model/Types';

export class HistoryStore {
  private static context: common.UIAbilityContext | null = null;

  static init(context: common.UIAbilityContext): void {
    HistoryStore.context = context;
  }

  private static ctx(): common.UIAbilityContext {
    if (HistoryStore.context === null) {
      throw new Error('HistoryStore 未初始化');
    }
    return HistoryStore.context;
  }

  private static historyDir(): string {
    return HistoryStore.ctx().filesDir + '/history';
  }

  static exportDir(): string {
    return HistoryStore.ctx().filesDir + '/export';
  }

  private static async ensureDir(path: string): Promise<void> {
    try {
      if (!fileIo.accessSync(path)) {
        fileIo.mkdirSync(path);
      }
    } catch (e) {
      fileIo.mkdirSync(path);
    }
  }

  private static async readText(path: string): Promise<string> {
    const file = await fileIo.open(path, fileIo.OpenMode.READ_ONLY);
    try {
      const stat = await fileIo.stat(file.fd);
      const ab = new ArrayBuffer(stat.size);
      await fileIo.read(file.fd, ab);
      return String.fromCharCode(...new Uint8Array(ab)); // 大文件场景不适用，仅元数据
    } finally {
      await fileIo.close(file.fd);
    }
  }

  private static async writeText(path: string, text: string): Promise<void> {
    const file = await fileIo.open(path, fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC);
    try {
      await fileIo.write(file.fd, text);
    } finally {
      await fileIo.close(file.fd);
    }
  }

  // UTF-8 安全读写（中文任务名）
  private static utf8Decode(bytes: Uint8Array): string {
    const decoder = util.TextDecoder.create('utf-8');
    return decoder.decodeToString(bytes);
  }

  private static utf8Encode(text: string): Uint8Array {
    const encoder = util.TextEncoder.create('utf-8');
    return encoder.encodeInto(text);
  }

  private static async readJson<T>(path: string): Promise<T | null> {
    try {
      const file = await fileIo.open(path, fileIo.OpenMode.READ_ONLY);
      let data: Uint8Array;
      try {
        const stat = await fileIo.stat(file.fd);
        const ab = new ArrayBuffer(stat.size);
        await fileIo.read(file.fd, ab);
        data = new Uint8Array(ab);
      } finally {
        await fileIo.close(file.fd);
      }
      return JSON.parse(HistoryStore.utf8Decode(data)) as T;
    } catch (e) {
      return null;
    }
  }

  private static async writeJson(path: string, value: Object): Promise<void> {
    await HistoryStore.writeTextBytes(path, HistoryStore.utf8Encode(JSON.stringify(value)));
  }

  private static async writeTextBytes(path: string, bytes: Uint8Array): Promise<void> {
    const file = await fileIo.open(path, fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC);
    try {
      const ab = bytes.buffer as ArrayBuffer;
      await fileIo.write(file.fd, ab, { offset: 0, length: bytes.length });
    } finally {
      await fileIo.close(file.fd);
    }
  }

  // ------------------------------------------------------------------
  // 索引
  // ------------------------------------------------------------------

  private static async loadIndex(): Promise<HistoryTaskMeta[]> {
    const meta = await HistoryStore.readJson<HistoryTaskMeta[]>(HistoryStore.historyDir() + '/index.json');
    return meta ?? [];
  }

  private static async saveIndex(list: HistoryTaskMeta[]): Promise<void> {
    await HistoryStore.ensureDir(HistoryStore.historyDir());
    await HistoryStore.writeJson(HistoryStore.historyDir() + '/index.json', list as Object);
  }

  // ------------------------------------------------------------------
  // 任务
  // ------------------------------------------------------------------

  /** 创建新任务（识别完成后调用） */
  static async createTask(context: common.UIAbilityContext, names: string[], grids: TableGrid[], degraded: boolean[], sourcePaths: string[]): Promise<string> {
    HistoryStore.init(context);
    const id = util.generateRandomUUID(true);
    await HistoryStore.ensureDir(HistoryStore.historyDir() + '/' + id);
    const meta: HistoryTaskMeta = {
      id: id,
      name: names.length > 0 ? names[0] : '未命名任务',
      createdAt: Date.now(),
      imageCount: names.length,
      sheetCount: grids.length,
      hasXlsx: false
    };
    const payload: HistoryPayload = {
      meta: meta,
      grids: grids,
      names: names,
      degraded: degraded,
      sourcePaths: sourcePaths,
      colWidths: []
    };
    await HistoryStore.writeJson(HistoryStore.historyDir() + '/' + id + '/meta.json', meta as Object);
    await HistoryStore.writeJson(HistoryStore.historyDir() + '/' + id + '/table.json', payload as Object);
    const index = await HistoryStore.loadIndex();
    index.unshift(meta);
    await HistoryStore.saveIndex(index);
    return id;
  }

  static async listTasks(): Promise<HistoryTaskMeta[]> {
    return HistoryStore.loadIndex();
  }

  static async loadTask(id: string): Promise<HistoryPayload | null> {
    return HistoryStore.readJson<HistoryPayload>(HistoryStore.historyDir() + '/' + id + '/table.json');
  }

  /** 保存编辑后的表格 */
  static async updateTask(payload: HistoryPayload): Promise<void> {
    const dir = HistoryStore.historyDir() + '/' + payload.meta.id;
    await HistoryStore.ensureDir(dir);
    payload.meta.sheetCount = payload.grids.length;
    await HistoryStore.writeJson(dir + '/table.json', payload as Object);
    await HistoryStore.writeJson(dir + '/meta.json', payload.meta as Object);
    const index = await HistoryStore.loadIndex();
    for (let i = 0; i < index.length; i++) {
      if (index[i].id === payload.meta.id) {
        index[i] = payload.meta;
      }
    }
    await HistoryStore.saveIndex(index);
  }

  static async deleteTask(id: string): Promise<void> {
    const dir = HistoryStore.historyDir() + '/' + id;
    try {
      fileIo.rmdirSync(dir);
    } catch (e) {
      // 目录不存在可忽略
    }
    const index = await HistoryStore.loadIndex();
    const next = index.filter(m => m.id !== id);
    await HistoryStore.saveIndex(next);
  }

  static async clearAll(): Promise<void> {
    try {
      fileIo.rmdirSync(HistoryStore.historyDir());
    } catch (e) {
      // 忽略
    }
    await HistoryStore.ensureDir(HistoryStore.historyDir());
    await HistoryStore.saveIndex([]);
  }

  // ------------------------------------------------------------------
  // 缩略图 / 原图 / 导出副本
  // ------------------------------------------------------------------

  static async saveThumb(context: common.UIAbilityContext, pm: image.PixelMap): Promise<string> {
    HistoryStore.init(context);
    const id = util.generateRandomUUID(true);
    const path = HistoryStore.historyDir() + '/thumbs/' + id + '.png';
    await HistoryStore.ensureDir(HistoryStore.historyDir() + '/thumbs');
    const packer = image.createImagePacker();
    const opts: image.PackingOption = { format: 'image/png', quality: 80 };
    const ab = await packer.packToData(pm, opts);
    await HistoryStore.writeTextBytes(path, new Uint8Array(ab));
    return path;
  }

  static async saveSource(context: common.UIAbilityContext, bytes: Uint8Array): Promise<string> {
    HistoryStore.init(context);
    const id = util.generateRandomUUID(true);
    const path = HistoryStore.historyDir() + '/sources/' + id + '.jpg';
    await HistoryStore.ensureDir(HistoryStore.historyDir() + '/sources');
    await HistoryStore.writeTextBytes(path, bytes);
    return path;
  }

  static taskDir(id: string): string {
    return HistoryStore.historyDir() + '/' + id;
  }

  /** 保存导出副本到应用沙箱（历史任务重新打开用） */
  static async saveExportCopy(taskId: string, fileName: string, bytes: Uint8Array): Promise<string> {
    await HistoryStore.ensureDir(HistoryStore.exportDir());
    const path = HistoryStore.exportDir() + '/' + fileName;
    await HistoryStore.writeTextBytes(path, bytes);
    const index = await HistoryStore.loadIndex();
    for (const m of index) {
      if (m.id === taskId) {
        m.hasXlsx = true;
      }
    }
    await HistoryStore.saveIndex(index);
    return path;
  }

  static async listExportFiles(): Promise<string[]> {
    try {
      if (!fileIo.accessSync(HistoryStore.exportDir())) {
        return [];
      }
    } catch (e) {
      return [];
    }
    const names = await fileIo.listFile(HistoryStore.exportDir());
    return names.filter(n => n.endsWith('.xlsx')).sort();
  }

  static async readExportFile(fileName: string): Promise<Uint8Array> {
    const path = HistoryStore.exportDir() + '/' + fileName;
    const file = await fileIo.open(path, fileIo.OpenMode.READ_ONLY);
    try {
      const stat = await fileIo.stat(file.fd);
      const ab = new ArrayBuffer(stat.size);
      await fileIo.read(file.fd, ab);
      return new Uint8Array(ab);
    } finally {
      await fileIo.close(file.fd);
    }
  }

  static async deleteExportFile(fileName: string): Promise<void> {
    try {
      await fileIo.unlink(HistoryStore.exportDir() + '/' + fileName);
    } catch (e) {
      // 忽略
    }
  }

  static async clearTemp(): Promise<void> {
    try {
      fileIo.rmdirSync(HistoryStore.historyDir() + '/sources');
    } catch (e) {
      // 忽略
    }
    await HistoryStore.ensureDir(HistoryStore.historyDir());
  }
}

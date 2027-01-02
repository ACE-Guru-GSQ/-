/**
 * 本地历史存储：全部数据保存在应用沙箱（filesDir），不联网、不外传。
 *
 * 目录布局（每个任务目录自包含，删除任务即整体清理）：
 *   filesDir/history/<taskId>/meta.json            任务元信息
 *   filesDir/history/<taskId>/table.json           表格网格数据
 *   filesDir/history/<taskId>/thumbs/<n>.png       各图缩略图
 *   filesDir/history/<taskId>/sources/<n>.jpg      各图原图副本（供"重新识别"）
 *   filesDir/history/index.json                    索引（HistoryTaskMeta 列表）
 *   filesDir/export/*.xlsx                         导出的 Excel 副本
 *
 * 兼容 v1.0.0：旧版缩略图/原图位于 history/thumbs、history/sources（绝对路径记录在数据中），
 * 删除任务时按记录一并清理。
 *
 * 安全：所有按 ID 访问的路径都先通过 HistoryCodec.isValidTaskId（UUID）校验，杜绝路径穿越；
 * 读取的 JSON 一律经 HistoryCodec 校验修复，损坏数据不会进入编辑界面。
 */
import { util } from '@kit.ArkTS';
import { fileIo } from '@kit.CoreFileKit';
import { image } from '@kit.ImageKit';
import { common } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { HistoryCodec } from '../core/history/HistoryCodec';
import type { HistoryPayload, HistoryTaskMeta, TableGrid } from '../core/model/Types';

const READ_WRITE: number = fileIo.OpenMode.READ_WRITE | fileIo.OpenMode.CREATE | fileIo.OpenMode.TRUNC;

export class HistoryStore {
  private static context: common.UIAbilityContext | null = null;

  static init(context: common.UIAbilityContext): void {
    HistoryStore.context = context;
  }

  /** 应用上下文（供模板设置等本机存储使用；未初始化时抛错） */
  static settingsContext(): common.UIAbilityContext {
    return HistoryStore.ctx();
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

  /** 任务目录；ID 非法返回 null（调用方必须处理） */
  static taskDir(id: string): string | null {
    if (!HistoryCodec.isValidTaskId(id)) {
      return null;
    }
    return HistoryStore.historyDir() + '/' + id;
  }

  private static mustTaskDir(id: string): string {
    const dir = HistoryStore.taskDir(id);
    if (dir === null) {
      throw new Error('非法的任务 ID');
    }
    return dir;
  }

  /** 路径是否存在（accessSync 在个别版本会抛异常，统一吞掉） */
  private static exists(path: string): boolean {
    try {
      return fileIo.accessSync(path);
    } catch (e) {
      return false;
    }
  }

  private static ensureDir(path: string): void {
    if (!HistoryStore.exists(path)) {
      try {
        fileIo.mkdirSync(path);
      } catch (e2) {
        const err = e2 as BusinessError;
        throw new Error('创建目录失败：' + path + '（' + err.message + '）');
      }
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

  /** 完整读取（循环直到文件末尾）；不存在或读取失败返回 null */
  private static async readBytes(path: string): Promise<Uint8Array | null> {
    try {
      const file = await fileIo.open(path, fileIo.OpenMode.READ_ONLY);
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
        return new Uint8Array(ab.slice(0, offset));
      } finally {
        await fileIo.close(file.fd);
      }
    } catch (e) {
      return null;
    }
  }

  /** 完整写入（循环直到全部字节落盘） */
  private static async writeBytes(path: string, bytes: Uint8Array): Promise<void> {
    const file = await fileIo.open(path, READ_WRITE);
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
        throw new Error('写入不完整：' + path);
      }
    } finally {
      await fileIo.close(file.fd);
    }
  }

  private static async writeJson(path: string, text: string): Promise<void> {
    await HistoryStore.writeBytes(path, HistoryStore.utf8Encode(text));
  }

  /** 删除文件或目录（目录递归）；失败不抛出，返回是否成功 */
  private static removeQuietly(path: string): boolean {
    try {
      if (HistoryStore.exists(path)) {
        fileIo.rmdirSync(path); // 递归删除目录；亦支持单个文件
      }
      return true;
    } catch (e) {
      return false;
    }
  }

  // ------------------------------------------------------------------
  // 索引
  // ------------------------------------------------------------------

  private static async loadIndex(): Promise<HistoryTaskMeta[]> {
    const bytes = await HistoryStore.readBytes(HistoryStore.historyDir() + '/index.json');
    if (bytes === null) {
      return [];
    }
    return HistoryCodec.parseIndex(HistoryStore.utf8Decode(bytes));
  }

  private static async saveIndex(list: HistoryTaskMeta[]): Promise<void> {
    HistoryStore.ensureDir(HistoryStore.historyDir());
    await HistoryStore.writeJson(HistoryStore.historyDir() + '/index.json', HistoryCodec.serializeIndex(list));
  }

  // ------------------------------------------------------------------
  // 任务（两阶段：beginTask → 逐图写入附属文件 → completeTask；中途失败 discardTask）
  // ------------------------------------------------------------------

  /** 开始一个新任务：分配 UUID 并创建任务目录 */
  static async beginTask(context: common.UIAbilityContext): Promise<string> {
    HistoryStore.init(context);
    const id = util.generateRandomUUID(true);
    HistoryStore.ensureDir(HistoryStore.historyDir());
    HistoryStore.ensureDir(HistoryStore.historyDir() + '/' + id);
    return id;
  }

  /** 识别完成后写入元信息、表格与索引 */
  static async completeTask(
    id: string,
    names: string[],
    grids: TableGrid[],
    degraded: boolean[],
    sourcePaths: string[],
    thumbPaths: string[],
    warnings: string[]
  ): Promise<void> {
    const dir = HistoryStore.mustTaskDir(id);
    HistoryStore.ensureDir(dir);
    const meta: HistoryTaskMeta = {
      id: id,
      name: names.length > 0 && names[0].length > 0 ? names[0] : '未命名任务',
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
      thumbPaths: thumbPaths,
      warnings: warnings,
      colWidths: []
    };
    await HistoryStore.writeJson(dir + '/meta.json', JSON.stringify(meta));
    await HistoryStore.writeJson(dir + '/table.json', HistoryCodec.serialize(payload));
    const index = await HistoryStore.loadIndex();
    index.unshift(meta);
    await HistoryStore.saveIndex(index);
  }

  /** 放弃未完成的任务（取消/失败）：整体删除任务目录 */
  static async discardTask(id: string): Promise<void> {
    const dir = HistoryStore.taskDir(id);
    if (dir !== null) {
      HistoryStore.removeQuietly(dir);
    }
  }

  /** 读取任务目录内的 meta.json 并校验 */
  private static async readMeta(id: string): Promise<HistoryTaskMeta | null> {
    const dir = HistoryStore.taskDir(id);
    if (dir === null || !HistoryStore.exists(dir + '/table.json')) {
      return null;
    }
    const bytes = await HistoryStore.readBytes(dir + '/meta.json');
    if (bytes === null) {
      return null;
    }
    const list = HistoryCodec.parseIndex('[' + HistoryStore.utf8Decode(bytes) + ']');
    return list.length > 0 ? list[0] : null;
  }

  /**
   * 启动时整理历史目录（绝不删除可恢复的任务）：
   *  - v1.0.0 旧版共享缩略图目录（未记录路径、无页面展示）→ 清理；
   *  - 索引可读：索引中登记的目录一律保留；
   *  - 索引损坏/缺失：以各目录的 meta.json 为准重建索引（而不是把所有目录当孤儿删除）；
   *  - 只有"既不在可读索引中、又没有有效 meta.json + table.json"的目录才视为中途退出的残留并删除。
   * 返回删除的残留目录数。
   */
  static async sweepOrphans(): Promise<number> {
    const root = HistoryStore.historyDir();
    if (!HistoryStore.exists(root)) {
      return 0;
    }
    let names: string[] = [];
    try {
      names = await fileIo.listFile(root);
    } catch (e) {
      return 0;
    }
    // 旧版共享缩略图目录
    if (names.indexOf('thumbs') >= 0) {
      HistoryStore.removeQuietly(root + '/thumbs');
    }
    const indexBytes = await HistoryStore.readBytes(root + '/index.json');
    const indexList = indexBytes === null ? [] : HistoryCodec.parseIndex(HistoryStore.utf8Decode(indexBytes));
    const known: string[] = [];
    for (const m of indexList) {
      known.push(m.id);
    }
    let removed = 0;
    let changed = indexBytes === null;
    const merged: HistoryTaskMeta[] = [];
    for (const m of indexList) {
      const fresh = await HistoryStore.readMeta(m.id);
      if (fresh !== null && JSON.stringify(fresh) !== JSON.stringify(m)) {
        merged.push(fresh);
        changed = true;
      } else {
        merged.push(m);
      }
    }
    for (const name of names) {
      if (!HistoryCodec.isValidTaskId(name) || known.indexOf(name) >= 0) {
        continue;
      }
      const meta = await HistoryStore.readMeta(name);
      if (meta !== null) {
        merged.push(meta); // 索引丢失但任务数据完整 → 重新登记
        changed = true;
      } else if (HistoryStore.removeQuietly(root + '/' + name)) {
        removed++;
      }
    }
    if (changed) {
      merged.sort((a: HistoryTaskMeta, b: HistoryTaskMeta): number => b.createdAt - a.createdAt);
      try {
        await HistoryStore.saveIndex(merged);
      } catch (e) {
        // 索引写入失败不阻塞启动；下次启动再试
      }
    }
    return removed;
  }

  static async listTasks(): Promise<HistoryTaskMeta[]> {
    return HistoryStore.loadIndex();
  }

  static async loadTask(id: string): Promise<HistoryPayload | null> {
    const dir = HistoryStore.taskDir(id);
    if (dir === null) {
      return null;
    }
    const bytes = await HistoryStore.readBytes(dir + '/table.json');
    if (bytes === null) {
      return null;
    }
    return HistoryCodec.deserialize(HistoryStore.utf8Decode(bytes));
  }

  /** 保存编辑后的表格 */
  static async updateTask(payload: HistoryPayload): Promise<void> {
    const dir = HistoryStore.mustTaskDir(payload.meta.id);
    HistoryStore.ensureDir(dir);
    payload.meta.sheetCount = payload.grids.length;
    await HistoryStore.writeJson(dir + '/table.json', HistoryCodec.serialize(payload));
    await HistoryStore.writeJson(dir + '/meta.json', JSON.stringify(payload.meta));
    const index = await HistoryStore.loadIndex();
    let found = false;
    for (let i = 0; i < index.length; i++) {
      if (index[i].id === payload.meta.id) {
        index[i] = payload.meta;
        found = true;
      }
    }
    if (!found) {
      index.unshift(payload.meta);
    }
    await HistoryStore.saveIndex(index);
  }

  static async deleteTask(id: string): Promise<void> {
    const dir = HistoryStore.taskDir(id);
    if (dir === null) {
      return;
    }
    // 先读取附属文件记录（含旧版共享目录中的文件），再整体删除任务目录
    const payload = await HistoryStore.loadTask(id);
    if (payload !== null) {
      const legacyRoot = HistoryStore.historyDir() + '/';
      for (const p of payload.thumbPaths) {
        if (p.length > 0 && p.startsWith(legacyRoot + 'thumbs/')) {
          HistoryStore.removeQuietly(p);
        }
      }
      for (const p of payload.sourcePaths) {
        if (p.length > 0 && p.startsWith(legacyRoot + 'sources/')) {
          HistoryStore.removeQuietly(p);
        }
      }
    }
    HistoryStore.removeQuietly(dir);
    const index = await HistoryStore.loadIndex();
    const next = index.filter(m => m.id !== id);
    await HistoryStore.saveIndex(next);
  }

  static async clearAll(): Promise<void> {
    HistoryStore.removeQuietly(HistoryStore.historyDir());
    HistoryStore.ensureDir(HistoryStore.historyDir());
    await HistoryStore.saveIndex([]);
  }

  // ------------------------------------------------------------------
  // 缩略图 / 原图 / 导出副本
  // ------------------------------------------------------------------

  /** 缩略图写入任务目录 thumbs/<index>.png */
  static async saveThumb(taskId: string, pm: image.PixelMap, index: number): Promise<string> {
    const dir = HistoryStore.mustTaskDir(taskId) + '/thumbs';
    HistoryStore.ensureDir(dir);
    const path = dir + '/' + index + '.png';
    const packer = image.createImagePacker();
    try {
      const opts: image.PackingOption = { format: 'image/png', quality: 80 };
      const ab = await packer.packToData(pm, opts);
      await HistoryStore.writeBytes(path, new Uint8Array(ab));
    } finally {
      packer.release();
    }
    return path;
  }

  /** 原图副本写入任务目录 sources/<index>.jpg（保留原始字节，不重编码） */
  static async saveSource(taskId: string, bytes: Uint8Array, index: number): Promise<string> {
    const dir = HistoryStore.mustTaskDir(taskId) + '/sources';
    HistoryStore.ensureDir(dir);
    const path = dir + '/' + index + '.img';
    await HistoryStore.writeBytes(path, bytes);
    return path;
  }

  /** 保存导出副本到应用沙箱（历史任务重新打开用） */
  static async saveExportCopy(taskId: string, fileName: string, bytes: Uint8Array): Promise<string> {
    HistoryStore.ensureDir(HistoryStore.exportDir());
    const path = HistoryStore.exportDir() + '/' + fileName;
    await HistoryStore.writeBytes(path, bytes);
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
    if (!HistoryStore.exists(HistoryStore.exportDir())) {
      return [];
    }
    const names = await fileIo.listFile(HistoryStore.exportDir());
    return names.filter(n => n.endsWith('.xlsx')).sort();
  }

  static async readExportFile(fileName: string): Promise<Uint8Array> {
    if (fileName.indexOf('/') >= 0 || fileName.indexOf('\\') >= 0 || !fileName.endsWith('.xlsx')) {
      throw new Error('非法的文件名');
    }
    const bytes = await HistoryStore.readBytes(HistoryStore.exportDir() + '/' + fileName);
    if (bytes === null) {
      throw new Error('文件不存在');
    }
    return bytes;
  }

  static async deleteExportFile(fileName: string): Promise<void> {
    if (fileName.indexOf('/') >= 0 || fileName.indexOf('\\') >= 0 || !fileName.endsWith('.xlsx')) {
      return;
    }
    try {
      await fileIo.unlink(HistoryStore.exportDir() + '/' + fileName);
    } catch (e) {
      // 文件不存在可忽略
    }
  }

  /** 清理全部原图副本以释放空间（保留表格与缩略图） */
  static async clearTemp(): Promise<void> {
    const root = HistoryStore.historyDir();
    // 旧版共享目录
    HistoryStore.removeQuietly(root + '/sources');
    const index = await HistoryStore.loadIndex();
    for (const m of index) {
      const dir = HistoryStore.taskDir(m.id);
      if (dir === null) {
        continue;
      }
      const payload = await HistoryStore.loadTask(m.id);
      if (payload !== null && payload.sourcePaths.some(p => p.length > 0)) {
        for (let i = 0; i < payload.sourcePaths.length; i++) {
          payload.sourcePaths[i] = '';
        }
        await HistoryStore.writeJson(dir + '/table.json', HistoryCodec.serialize(payload));
      }
      HistoryStore.removeQuietly(dir + '/sources');
    }
    HistoryStore.ensureDir(root);
  }
}

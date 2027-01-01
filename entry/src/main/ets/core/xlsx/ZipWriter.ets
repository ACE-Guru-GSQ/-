/**
 * 最小 ZIP 容器实现（纯 TypeScript，零依赖）。
 *
 * 采用 STORE（无压缩）方式写入，完全符合 PKWARE APPNOTE 规范：
 *  - 本地文件头 + 文件名 + 数据
 *  - 中央目录
 *  - EOCD
 * STORE 方式是 OOXML 规范允许的合法方式（Excel/WPS 均可打开），
 * 同时避免引入任何第三方压缩库 —— 与"完全离线、零依赖"原则一致。
 */
import type { ZipEntry } from './ZipTypes';
import { Utf8 } from '../util/Utf8';

const LOCAL_SIG = 0x04034B50;
const CENTRAL_SIG = 0x02014B50;
const EOCD_SIG = 0x06054B50;

let crcTable: Int32Array | null = null;

function buildCrcTable(): Int32Array {
  const table = new Int32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) {
      if (c & 1) {
        c = 0xEDB88320 ^ (c >>> 1);
      } else {
        c = c >>> 1;
      }
    }
    table[n] = c;
  }
  return table;
}

export function crc32(data: Uint8Array): number {
  if (crcTable === null) {
    crcTable = buildCrcTable();
  }
  let crc = 0xFFFFFFFF;
  for (let i = 0; i < data.length; i++) {
    crc = crcTable[(crc ^ data[i]) & 0xFF] ^ (crc >>> 8);
  }
  return (crc ^ 0xFFFFFFFF) >>> 0;
}

function dosDateTime(d: Date): number[] {
  const year = Math.max(1980, d.getFullYear());
  const month = Math.min(12, Math.max(1, d.getMonth() + 1));
  const day = Math.min(31, Math.max(1, d.getDate()));
  const hours = Math.min(23, d.getHours());
  const minutes = Math.min(59, d.getMinutes());
  const seconds = Math.min(59, d.getSeconds());
  const dosDate = ((year - 1980) << 9) | (month << 5) | day;
  const dosTime = (hours << 11) | (minutes << 5) | (seconds >> 1);
  return [dosTime, dosDate];
}

function concat(parts: Uint8Array[]): Uint8Array {
  let total = 0;
  for (const p of parts) {
    total += p.length;
  }
  const out = new Uint8Array(total);
  let off = 0;
  for (const p of parts) {
    out.set(p, off);
    off += p.length;
  }
  return out;
}

/** 生成 ZIP 文件字节（所有文件名必须为 ASCII） */
export function zipStore(entries: ZipEntry[]): Uint8Array {
  const now = new Date();
  const dt = dosDateTime(now);
  const body: Uint8Array[] = [];
  const central: Uint8Array[] = [];
  let offset = 0;

  for (const entry of entries) {
    const nameBytes = Utf8.encode(entry.name);
    const data = entry.data;
    const crc = crc32(data);

    const lfh = new Uint8Array(30);
    const lv = new DataView(lfh.buffer);
    lv.setUint32(0, LOCAL_SIG, true);
    lv.setUint16(4, 20, true);          // version needed: 2.0
    lv.setUint16(6, 0, true);           // flags
    lv.setUint16(8, 0, true);           // method: STORE
    lv.setUint16(10, dt[0], true);      // time
    lv.setUint16(12, dt[1], true);      // date
    lv.setUint32(14, crc, true);
    lv.setUint32(18, data.length, true);   // compressed size
    lv.setUint32(22, data.length, true);   // uncompressed size
    lv.setUint16(26, nameBytes.length, true);
    lv.setUint16(28, 0, true);          // extra len
    body.push(lfh);
    body.push(nameBytes);
    body.push(data);

    const cdh = new Uint8Array(46);
    const cv = new DataView(cdh.buffer);
    cv.setUint32(0, CENTRAL_SIG, true);
    cv.setUint16(4, 20, true);          // version made by
    cv.setUint16(6, 20, true);          // version needed
    cv.setUint16(8, 0, true);
    cv.setUint16(10, 0, true);          // method
    cv.setUint16(12, dt[0], true);
    cv.setUint16(14, dt[1], true);
    cv.setUint32(16, crc, true);
    cv.setUint32(20, data.length, true);
    cv.setUint32(24, data.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint16(30, 0, true);          // extra
    cv.setUint16(32, 0, true);          // comment
    cv.setUint16(34, 0, true);          // disk start
    cv.setUint16(36, 0, true);          // internal attrs
    cv.setUint32(38, 0, true);          // external attrs
    cv.setUint32(42, offset, true);     // local header offset
    central.push(cdh);
    central.push(nameBytes);

    offset += 30 + nameBytes.length + data.length;
  }

  const centralSize = central.reduce((sum: number, p: Uint8Array): number => sum + p.length, 0);
  const eocd = new Uint8Array(22);
  const ev = new DataView(eocd.buffer);
  ev.setUint32(0, EOCD_SIG, true);
  ev.setUint16(4, 0, true);   // disk
  ev.setUint16(6, 0, true);   // start disk
  ev.setUint16(8, entries.length, true);
  ev.setUint16(10, entries.length, true);
  ev.setUint32(12, centralSize, true);
  ev.setUint32(16, offset, true);
  ev.setUint16(20, 0, true);  // comment len

  return concat(body.concat(central, [eocd]));
}

/** 解析 ZIP 中央目录（用于测试自校验） */
export interface ZipEntryInfo {
  name: string;
  offset: number;
  size: number;
}

export function zipReadDirectory(bytes: Uint8Array): ZipEntryInfo[] {
  // 从尾部找 EOCD
  let eocdPos = -1;
  for (let i = bytes.length - 22; i >= 0 && i >= bytes.length - 65557; i--) {
    const v = (bytes[i] | (bytes[i + 1] << 8) | (bytes[i + 2] << 16) | (bytes[i + 3] << 24)) >>> 0;
    if (v === EOCD_SIG) {
      eocdPos = i;
      break;
    }
  }
  if (eocdPos < 0) {
    throw new Error('EOCD not found');
  }
  const ev = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const count = ev.getUint16(eocdPos + 10, true);
  const cdOffset = ev.getUint32(eocdPos + 16, true);
  const out: ZipEntryInfo[] = [];
  let pos = cdOffset;
  for (let i = 0; i < count; i++) {
    const cv = ev.getUint32(pos, true);
    if (cv !== CENTRAL_SIG) {
      throw new Error('bad central signature at ' + pos);
    }
    const nameLen = ev.getUint16(pos + 28, true);
    const extraLen = ev.getUint16(pos + 30, true);
    const commentLen = ev.getUint16(pos + 32, true);
    const size = ev.getUint32(pos + 24, true);
    const localOffset = ev.getUint32(pos + 42, true);
    const nameBytes = bytes.slice(pos + 46, pos + 46 + nameLen);
    const name = Utf8.decode(nameBytes);
    const info: ZipEntryInfo = { name: name, offset: localOffset, size: size };
    out.push(info);
    pos += 46 + nameLen + extraLen + commentLen;
  }
  return out;
}

/** 按目录信息读取某个条目内容（跳过本地头） */
export function zipReadEntry(bytes: Uint8Array, info: ZipEntryInfo): Uint8Array {
  const lv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const nameLen = lv.getUint16(info.offset + 26, true);
  const extraLen = lv.getUint16(info.offset + 28, true);
  const start = info.offset + 30 + nameLen + extraLen;
  return bytes.slice(start, start + info.size);
}

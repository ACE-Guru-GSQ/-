/**
 * 自研 UTF-8 编解码（纯 TypeScript，零平台依赖）。
 * 用途：核心层在 ArkTS 与 Node 环境下均可运行 —— 不依赖全局 TextEncoder/TextDecoder
 * （ArkTS 严格模式不保证二者可用），也不引入 @kit 依赖。
 * 编码遵循 Unicode 标准（含代理对），解码对非法序列执行 U+FFFD 替换。
 */
export class Utf8 {
  static encode(text: string): Uint8Array {
    const out: number[] = [];
    for (let i = 0; i < text.length; i++) {
      let code = text.charCodeAt(i);
      if (code >= 0xD800 && code <= 0xDBFF && i + 1 < text.length) {
        const lo = text.charCodeAt(i + 1);
        if (lo >= 0xDC00 && lo <= 0xDFFF) {
          code = 0x10000 + ((code - 0xD800) << 10) + (lo - 0xDC00);
          i++;
        } else {
          out.push(0xEF, 0xBF, 0xBD); // 孤立高位代理 → U+FFFD
          continue;
        }
      } else if (code >= 0xDC00 && code <= 0xDFFF) {
        out.push(0xEF, 0xBF, 0xBD); // 孤立低位代理 → U+FFFD
        continue;
      }
      if (code < 0x80) {
        out.push(code);
      } else if (code < 0x800) {
        out.push(0xC0 | (code >> 6), 0x80 | (code & 0x3F));
      } else if (code < 0x10000) {
        out.push(0xE0 | (code >> 12), 0x80 | ((code >> 6) & 0x3F), 0x80 | (code & 0x3F));
      } else {
        out.push(
          0xF0 | (code >> 18),
          0x80 | ((code >> 12) & 0x3F),
          0x80 | ((code >> 6) & 0x3F),
          0x80 | (code & 0x3F)
        );
      }
    }
    const bytes = new Uint8Array(out.length);
    for (let j = 0; j < out.length; j++) {
      bytes[j] = out[j] & 0xFF;
    }
    return bytes;
  }

  static decode(bytes: Uint8Array): string {
    let out = '';
    let i = 0;
    while (i < bytes.length) {
      const b0 = bytes[i];
      if (b0 < 0x80) {
        out += String.fromCharCode(b0);
        i++;
      } else if ((b0 & 0xE0) === 0xC0 && i + 1 < bytes.length && (bytes[i + 1] & 0xC0) === 0x80) {
        out += String.fromCharCode(((b0 & 0x1F) << 6) | (bytes[i + 1] & 0x3F));
        i += 2;
      } else if ((b0 & 0xF0) === 0xE0 && i + 2 < bytes.length
        && (bytes[i + 1] & 0xC0) === 0x80 && (bytes[i + 2] & 0xC0) === 0x80) {
        out += String.fromCharCode(((b0 & 0x0F) << 12) | ((bytes[i + 1] & 0x3F) << 6) | (bytes[i + 2] & 0x3F));
        i += 3;
      } else if ((b0 & 0xF8) === 0xF0 && i + 3 < bytes.length
        && (bytes[i + 1] & 0xC0) === 0x80 && (bytes[i + 2] & 0xC0) === 0x80 && (bytes[i + 3] & 0xC0) === 0x80) {
        const cp = ((b0 & 0x07) << 18) | ((bytes[i + 1] & 0x3F) << 12) | ((bytes[i + 2] & 0x3F) << 6) | (bytes[i + 3] & 0x3F);
        const hi = 0xD800 + ((cp - 0x10000) >> 10);
        const lo = 0xDC00 + ((cp - 0x10000) & 0x3FF);
        out += String.fromCharCode(hi, lo);
        i += 4;
      } else {
        out += String.fromCharCode(0xFFFD);
        i++;
      }
    }
    return out;
  }
}

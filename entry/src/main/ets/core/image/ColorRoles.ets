/**
 * 文本颜色角色采样（纯 TypeScript，零平台依赖）。
 *
 * OCR 引擎不输出颜色；券商 App 常用红 / 蓝（绿）区分买入与卖出。预处理阶段把整图像素读出后，
 * 对每个文本包围盒在内缩区域取若干采样点，按阈值分类为 red / blue / green，
 * 取出现次数最多的角色（至少 2 票）写入 TextItem.colorRole；采样不到彩色时缺省 ''。
 * 颜色到方向的映射由模板 colorRoles 决定（默认红买蓝卖），且方向判定以文字优先、颜色其次。
 */
import type { Box, TextItem } from '../model/Types';

/** 采样结果统计 */
interface RoleVotes {
  red: number;
  blue: number;
  green: number;
}

export class ColorRoles {
  /** 单个像素的颜色角色；非明显彩色返回 '' */
  static classify(r: number, g: number, b: number): string {
    if (r >= 120 && r - g >= 50 && r - b >= 50) {
      return 'red';
    }
    if (b >= 110 && b - r >= 50 && b - g >= 30) {
      return 'blue';
    }
    if (g >= 100 && g - r >= 40 && g - b >= 25) {
      return 'green';
    }
    return '';
  }

  /**
   * 文本包围盒内的主色角色。
   * @param rgba RGBA_8888 字节（行优先）
   * @param width 图像宽（像素）
   * @param height 图像高（像素）
   * @param box 文本包围盒（与像素同一坐标系）
   */
  static dominant(rgba: Uint8Array, width: number, height: number, box: Box): string {
    if (width <= 0 || height <= 0 || rgba.length < width * height * 4) {
      return '';
    }
    const w = box.x1 - box.x0;
    const h = box.y1 - box.y0;
    if (w <= 0 || h <= 0) {
      return '';
    }
    const votes: RoleVotes = { red: 0, blue: 0, green: 0 };
    const cols = 5;
    const rows = 3;
    for (let ry = 0; ry < rows; ry++) {
      for (let cx = 0; cx < cols; cx++) {
        const fx = 0.2 + 0.6 * cx / (cols - 1);
        const fy = 0.25 + 0.5 * ry / (rows - 1);
        const px = Math.min(width - 1, Math.max(0, Math.floor(box.x0 + w * fx)));
        const py = Math.min(height - 1, Math.max(0, Math.floor(box.y0 + h * fy)));
        const idx = (py * width + px) * 4;
        const role = ColorRoles.classify(rgba[idx], rgba[idx + 1], rgba[idx + 2]);
        if (role === 'red') {
          votes.red++;
        } else if (role === 'blue') {
          votes.blue++;
        } else if (role === 'green') {
          votes.green++;
        }
      }
    }
    let best = '';
    let bestN = 1; // 至少 2 票才认定，避免单点噪声
    if (votes.red > bestN) {
      best = 'red';
      bestN = votes.red;
    }
    if (votes.blue > bestN) {
      best = 'blue';
      bestN = votes.blue;
    }
    if (votes.green > bestN) {
      best = 'green';
    }
    return best;
  }

  /** 为一组文本条目写入 colorRole（原地修改） */
  static apply(rgba: Uint8Array, width: number, height: number, items: TextItem[]): void {
    for (const it of items) {
      const role = ColorRoles.dominant(rgba, width, height, it.box);
      if (role.length > 0) {
        it.colorRole = role;
      }
    }
  }
}

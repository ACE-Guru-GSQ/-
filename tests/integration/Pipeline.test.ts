/**
 * 集成测试：模拟 OCR 输出 → 表格结构还原 → 多图规划 → XLSX 生成
 * → 独立 Python 验证器交叉校验。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { TableStructureEngine } from '../.core/table/TableStructureEngine.ts';
import { MultiImagePlanner } from '../.core/table/MultiImagePlanner.ts';
import { XlsxWriter } from '../.core/xlsx/XlsxWriter.ts';
import type { ExportOptions, TextItem } from '../.core/model/Types.ts';

function item(text: string, x0: number, y0: number, x1: number, y1: number, conf = 1): TextItem {
  return { text: text, box: { x0: x0, y0: y0, x1: x1, y1: y1 }, conf: conf };
}

/** 模拟一张"月度销售报表"的 OCR 输出（无框表格 + 标题 + 空白格 + 货币/日期/百分比） */
function salesReport(): TextItem[] {
  const cols = [60, 300, 560, 820];
  const colW = 200;
  const rows = [100, 180, 260, 340, 420];
  const data: string[][] = [
    ['产品', '单价', '折扣率', '销售额'],
    ['笔记本电脑', '6,999', '15%', '¥209,970'],
    ['无线鼠标', '129', '20%', '¥12,642'],
    ['机械键盘', '', '10%', '¥5,310'],
    ['显示器', '1,599', '8%', '¥127,920']
  ];
  const items: TextItem[] = [item('2024年第一季度销售报表', 60, 30, 400, 58)];
  for (let r = 0; r < data.length; r++) {
    for (let c = 0; c < data[r].length; c++) {
      if (data[r][c].length === 0) {
        continue;
      }
      const y0 = rows[r];
      items.push(item(data[r][c], cols[c], y0, cols[c] + colW * (data[r][c].length > 8 ? 1.3 : 0.6), y0 + 30, r === 0 ? 1 : 0.95));
    }
  }
  return items;
}

test('端到端：OCR → 表格 → XLSX → 独立验证', () => {
  const grids = TableStructureEngine.buildFromFlow(salesReport(), 1100, 520);
  assert.equal(grids.length, 1);
  const g = grids[0];
  assert.equal(g.rowCount, 5);
  assert.equal(g.colCount, 4);
  assert.equal(g.title, '2024年第一季度销售报表');
  assert.equal(g.hasHeader, true);

  // 导出规划：两张图片 → 一个工作簿两个工作表
  const secondGrid = TableStructureEngine.buildFromFlow(salesReport(), 1100, 520);
  const opt: ExportOptions = { mode: 'perImageSheets', baseName: '销售报表' };
  const workbooks = MultiImagePlanner.plan([g, secondGrid[0]], ['一月', '二月'], opt);
  assert.equal(workbooks.length, 1);
  assert.equal(workbooks[0].sheets.length, 2);
  assert.equal(workbooks[0].sheets[0].name, '一月');
  assert.equal(workbooks[0].sheets[1].name, '二月');

  // 列数不同时拒绝强行合并（构造一个 2 列表格与 4 列表格对比）
  const narrowGrid = TableStructureEngine.buildFromFlow(
    [item('姓名', 50, 100, 150, 130), item('数值', 400, 100, 500, 130),
      item('甲', 50, 145, 140, 175), item('1', 400, 145, 460, 175)], 600, 250);
  assert.equal(narrowGrid.length, 1);
  assert.equal(narrowGrid[0].colCount, 2);
  const narrow = MultiImagePlanner.plan([g, narrowGrid[0]], ['a', 'b'], { mode: 'mergedSheet', baseName: '合并' });
  assert.equal(narrow.length, 1); // 回退后仍是单工作簿
  assert.equal(narrow[0].sheets.length, 2); // 回退为每图一表
  assert.ok(narrow[0].warnings.some(w => w.indexOf('回退') >= 0));

  // 相同结构合并成功
  const merged = MultiImagePlanner.plan([g, secondGrid[0]], ['a', 'b'], { mode: 'mergedSheet', baseName: '合并' });
  assert.equal(merged.length, 1);
  assert.equal(merged[0].sheets[0].rows.length, 11); // 5+5+1 分隔行

  // 分文件导出
  const sep = MultiImagePlanner.plan([g, secondGrid[0]], ['一月', '二月'], { mode: 'separateFiles', baseName: '销售报表' });
  assert.equal(sep.length, 2);
  assert.equal(sep[0].fileName, '销售报表_01.xlsx');
  assert.equal(sep[1].fileName, '销售报表_02.xlsx');

  // 生成 XLSX
  const bytes = XlsxWriter.buildWorkbook(workbooks[0]);
  const outDir = path.join(process.cwd(), 'tests/out');
  fs.mkdirSync(outDir, { recursive: true });
  const file = path.join(outDir, 'pipeline.xlsx');
  fs.writeFileSync(file, bytes);

  // 独立 Python 验证器（交叉实现）校验
  const py = spawnSync('python3', ['scripts/verify_xlsx.py', '--strict', file], { encoding: 'utf8' });
  if (py.status === null) {
    console.log('[WARN] python3 不可用，跳过独立验证');
  } else {
    console.log(py.stdout);
    assert.equal(py.status, 0, '独立验证失败:\n' + py.stdout + py.stderr);
  }

  // 每图一文件导出也全部可生成
  for (const wb of sep) {
    const b = XlsxWriter.buildWorkbook(wb);
    assert.ok(b.length > 0);
  }
});

/**
 * 测试总入口：
 *  1. 同步 core（.ets → tests/.core/*.ts）
 *  2. node --test 运行全部单元/集成测试
 *  3. 用独立 Python 验证器交叉校验生成的 XLSX
 */
import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import path from 'node:path';
import process from 'node:process';

const CWD = process.cwd();

// 1. 同步
const sync = spawnSync(process.execPath, [path.join(CWD, 'tests/sync-core.mjs')], { stdio: 'inherit' });
if (sync.status !== 0) {
  console.error('core 同步失败');
  process.exit(sync.status ?? 1);
}

// 2. 测试
const testFiles = [
  'tests/unit/ValueParser.test.ts',
  'tests/unit/TableStructureEngine.test.ts',
  'tests/unit/EditOps.test.ts',
  'tests/unit/XlsxWriter.test.ts',
  'tests/integration/Pipeline.test.ts'
];
const run = spawnSync(process.execPath, ['--test', ...testFiles], { stdio: 'inherit' });
if (run.status !== 0) {
  console.error('单元/集成测试失败');
  process.exit(run.status ?? 1);
}

// 3. 独立 Python 交叉验证
const python = ['python3', 'python'].find(p => {
  const r = spawnSync(p, ['--version'], { stdio: 'ignore' });
  return r.status === 0;
});
if (python) {
  const samples = ['tests/out/basic.xlsx', 'tests/out/pipeline.xlsx'].filter(f => existsSync(path.join(CWD, f)));
  if (samples.length > 0) {
    const pv = spawnSync(python, ['scripts/verify_xlsx.py', '--strict', ...samples], { stdio: 'inherit' });
    if (pv.status !== 0) {
      console.error('独立 XLSX 交叉验证失败');
      process.exit(pv.status ?? 1);
    }
  }
} else {
  console.log('[WARN] 未找到 python3，跳过独立交叉验证（Node 侧自校验已通过）');
}
console.log('全部测试通过 ✔');

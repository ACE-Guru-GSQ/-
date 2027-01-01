/**
 * 测试总入口：
 *  1. 同步 core（.ets → tests/.core/*.ts）
 *  2. node --test 运行全部单元/集成测试（自动发现 tests/unit、tests/integration 下 *.test.ts，
 *     避免新增测试被遗漏）
 *  3. 用独立 Python 验证器交叉校验生成的 XLSX
 *  4. 设备层（service/entryability/core）TypeScript 严格静态类型检查（@kit 最小声明；不替代 ArkTS 真实编译）
 *  5. 构建前一致性与离线安全审计
 */
import { spawnSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import path from 'node:path';
import process from 'node:process';

const CWD = process.cwd();

function fail(msg) {
  console.error(msg);
  process.exit(1);
}

// 1. 同步
const sync = spawnSync(process.execPath, [path.join(CWD, 'tests/sync-core.mjs')], { stdio: 'inherit' });
if (sync.status !== 0) {
  fail('core 同步失败');
}

// 2. 自动发现测试文件
function discover(dir) {
  const full = path.join(CWD, dir);
  if (!existsSync(full)) {
    return [];
  }
  return readdirSync(full)
    .filter(f => f.endsWith('.test.ts'))
    .sort()
    .map(f => path.join(dir, f));
}
const testFiles = [...discover('tests/unit'), ...discover('tests/integration')];
if (testFiles.length === 0) {
  fail('未发现任何测试文件');
}
console.log(`发现 ${testFiles.length} 个测试文件:`);
for (const f of testFiles) {
  console.log('  -', f);
}
const run = spawnSync(process.execPath, ['--test', ...testFiles], { stdio: 'inherit' });
if (run.status !== 0) {
  fail('单元/集成测试失败');
}

// 3. 独立 Python 交叉验证
const python = ['python3', 'python'].find(p => spawnSync(p, ['--version'], { stdio: 'ignore' }).status === 0);
if (python) {
  const samples = ['tests/out/basic.xlsx', 'tests/out/pipeline.xlsx', 'tests/out/ocr_e2e.xlsx', 'tests/out/robust.xlsx', 'tests/out/large.xlsx']
    .filter(f => existsSync(path.join(CWD, f)));
  if (samples.length > 0) {
    const pv = spawnSync(python, ['scripts/verify_xlsx.py', '--strict', ...samples], { stdio: 'inherit' });
    if (pv.status !== 0) {
      fail('独立 XLSX 交叉验证失败');
    }
  }
} else {
  console.log('[WARN] 未找到 python3，跳过独立交叉验证（Node 侧自校验已通过）');
}

// 4. 设备层静态类型检查
const tc = spawnSync(process.execPath, [path.join(CWD, 'scripts/typecheck_services.mjs')], { stdio: 'inherit' });
if (tc.status !== 0) {
  fail('设备层静态类型检查失败');
}

// 5. 一致性与离线安全审计
const cc = spawnSync(process.execPath, [path.join(CWD, 'scripts/consistency_check.mjs')], { stdio: 'inherit' });
if (cc.status !== 0) {
  fail('构建前一致性与离线审计失败');
}
console.log('全部测试通过 ✔');

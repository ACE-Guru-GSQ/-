/**
 * 设备层静态类型检查（无 ArkTS 编译器环境下的替代校验，不替代真实 ArkTS 编译）：
 *  1. 将 entry/src/main/ets/{core,service,entryability} 下的 .ets 同步为 tests/.arkts 下的 .ts
 *  2. 用 TypeScript 严格模式 + @kit 最小声明（tests/arkts-check/kits.d.ts）做类型检查
 * tsc 来源：环境变量 TSC_BIN → node_modules/.bin/tsc → npx -p typescript@5.9；均不可用时跳过（exit 0，打印 WARN）。
 */
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CWD = process.cwd();
const SRC_ROOT = path.join(CWD, 'entry/src/main/ets');
const OUT_ROOT = path.join(CWD, 'tests/.arkts');
const DIRS = ['core', 'service', 'entryability'];

function walk(dir) {
  const out = [];
  for (const name of fs.readdirSync(dir)) {
    const full = path.join(dir, name);
    if (fs.statSync(full).isDirectory()) {
      out.push(...walk(full));
    } else if (name.endsWith('.ets')) {
      out.push(full);
    }
  }
  return out;
}

function rewriteImports(code) {
  return code.replace(/(from\s+['"])(\.\.?\/[^'"]+?)(['"])/g, (m, p1, spec, p3) => {
    if (spec.endsWith('.ts') || spec.endsWith('.js')) {
      return m;
    }
    return p1 + spec + '.ts' + p3;
  });
}

fs.rmSync(OUT_ROOT, { recursive: true, force: true });
let count = 0;
for (const d of DIRS) {
  const root = path.join(SRC_ROOT, d);
  if (!fs.existsSync(root)) {
    continue;
  }
  for (const f of walk(root)) {
    const target = path.join(OUT_ROOT, path.relative(SRC_ROOT, f).replace(/\.ets$/, '.ts'));
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, rewriteImports(fs.readFileSync(f, 'utf8')), 'utf8');
    count++;
  }
}
// 主题模块依赖 ArkUI 全局 AppStorage（UI 层），静态检查用最小替身代替
fs.mkdirSync(path.join(OUT_ROOT, 'common'), { recursive: true });
fs.writeFileSync(path.join(OUT_ROOT, 'common/Theme.ts'),
  'export class AppTheme {\n  static init(_config: Object): void {}\n  static onConfigChange(_config: Object): void {}\n}\n', 'utf8');
console.log(`typecheck: synced ${count} modules -> tests/.arkts`);

const candidates = [
  process.env.TSC_BIN,
  path.join(CWD, 'node_modules/.bin/tsc'),
].filter(Boolean);
let ran = null;
for (const bin of candidates) {
  if (fs.existsSync(bin)) {
    ran = spawnSync('node', [bin, '-p', 'tests/arkts-check/tsconfig.json'], { stdio: 'inherit' });
    break;
  }
}
if (ran === null) {
  const npx = spawnSync('npx', ['-y', '-p', 'typescript@5.9', 'tsc', '-p', 'tests/arkts-check/tsconfig.json'], { stdio: 'inherit' });
  if (npx.error && npx.error.code === 'ENOENT') {
    console.log('[WARN] 未找到 tsc / npx，跳过设备层静态类型检查（CI 的 ArkTS 真实编译为准）');
    process.exit(0);
  }
  ran = npx;
}
if (ran.status !== 0) {
  console.error('设备层静态类型检查失败');
  process.exit(1);
}
console.log('设备层静态类型检查通过 ✔');

/**
 * 将 entry/src/main/ets/core 下的 .ets 纯逻辑模块同步为
 * tests/.core 下的 .ts（重写相对导入路径），供 Node 真实执行单元测试。
 *
 * 同一源文件同时服务 ArkTS 编译与 Node 测试，保证"测试的就是交付的"。
 */
import fs from 'node:fs';
import path from 'node:path';

const SRC_ROOT = path.resolve(process.cwd(), 'entry/src/main/ets/core');
const OUT_ROOT = path.resolve(process.cwd(), 'tests/.core');

function walk(dir) {
  const out = [];
  for (const name of fs.readdirSync(dir)) {
    const full = path.join(dir, name);
    const st = fs.statSync(full);
    if (st.isDirectory()) {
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

function main() {
  if (!fs.existsSync(SRC_ROOT)) {
    console.error('core source not found: ' + SRC_ROOT);
    process.exit(1);
  }
  fs.rmSync(OUT_ROOT, { recursive: true, force: true });
  const files = walk(SRC_ROOT);
  for (const f of files) {
    const rel = path.relative(SRC_ROOT, f);
    const target = path.join(OUT_ROOT, rel.replace(/\.ets$/, '.ts'));
    fs.mkdirSync(path.dirname(target), { recursive: true });
    const code = fs.readFileSync(f, 'utf8');
    fs.writeFileSync(target, rewriteImports(code), 'utf8');
  }
  console.log('synced ' + files.length + ' core modules -> tests/.core');
}

main();

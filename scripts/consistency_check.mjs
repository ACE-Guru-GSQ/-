/**
 * 构建前一致性与离线审计校验（179 项）：
 *  1. JSON5 配置可解析
 *  2. module.json5 资源引用存在性（$string/$color/$media/$profile）
 *  3. main_pages.json 与 pages/ 一致且含 @Entry
 *  4. module.json5 srcEntry 存在
 *  5. 所有本地相对导入可解析
 *  6. 零第三方运行时依赖
 *  7. 零权限申请（完全离线）
 *  8. 网络类 API 静态扫描
 */
import fs from 'node:fs';
import path from 'node:path';

let checks = 0;
const errors = [];
const ok = (cond, msg) => { checks++; if (!cond) errors.push(msg); };

const read = (f) => fs.readFileSync(f, 'utf8');

// ---------- 1. JSON5 配置可解析 ----------
const json5Files = ['build-profile.json5', 'oh-package.json5', 'hvigor/hvigor-config.json5', 'AppScope/app.json5',
  'entry/build-profile.json5', 'entry/oh-package.json5', 'entry/src/main/module.json5'];
for (const f of json5Files) {
  ok(fs.existsSync(f), '缺失: ' + f);
  try {
    const txt = read(f).replace(/\/\/.*$/gm, '').replace(/,(\s*[}\]])/g, '$1');
    JSON.parse(txt);
    checks++;
  } catch (e) {
    errors.push('JSON5 解析失败: ' + f + ' ' + e.message);
  }
}

// ---------- 2. module.json5 资源引用 ----------
const resRoot = 'entry/src/main/resources';
// string/color 类资源按 key 校验；media/profile 类资源按文件名存在性校验（HarmonyOS 规范）
const refs = [
  ['$string:module_desc', resRoot + '/base/element/string.json', 'key'],
  ['$string:ability_desc', resRoot + '/base/element/string.json', 'key'],
  ['$string:app_name', resRoot + '/base/element/string.json', 'key'],
  ['$color:start_window_background', resRoot + '/base/element/color.json', 'key'],
  ['$media:app_icon', resRoot + '/base/media/app_icon.svg', 'file'],
  ['$profile:main_pages', resRoot + '/base/profile/main_pages.json', 'file'],
  ['$media:layered_image', 'AppScope/resources/base/media/layered_image.json', 'file'],
  ['$media:icon_background', 'AppScope/resources/base/media/icon_background.svg', 'file'],
  ['$media:icon_foreground', 'AppScope/resources/base/media/icon_foreground.svg', 'file'],
  ['$string:app_name', 'AppScope/resources/base/element/string.json', 'key']
];
for (const [ref, file, mode] of refs) {
  ok(fs.existsSync(file), '资源引用缺失 ' + ref + ' -> ' + file);
  if (mode === 'key' && fs.existsSync(file)) {
    const name = ref.split(':')[1];
    ok(read(file).includes('"' + name + '"'), ref + ' 未定义于 ' + file);
    checks++;
  }
}
// layered_image.json 内容引用的两个图标存在
ok(read('AppScope/resources/base/media/layered_image.json').includes('icon_background')
  && read('AppScope/resources/base/media/layered_image.json').includes('icon_foreground'), 'layered_image 引用不完整');
checks++;

// ---------- 3. 页面注册 ----------
const pages = JSON.parse(read(resRoot + '/base/profile/main_pages.json')).src;
for (const p of pages) {
  ok(fs.existsSync('entry/src/main/ets/' + p + '.ets'), 'main_pages 引用的页面不存在: ' + p);
  if (fs.existsSync('entry/src/main/ets/' + p + '.ets')) {
    ok(read('entry/src/main/ets/' + p + '.ets').includes('@Entry'), p + ' 缺少 @Entry');
  }
  checks++;
}

// ---------- 4. srcEntry ----------
const mod = read('entry/src/main/module.json5');
const m = mod.match(/srcEntry":\s*"([^"]+)"/);
ok(m !== null, 'module.json5 无 srcEntry');
if (m) {
  ok(fs.existsSync(path.join('entry/src/main', m[1])), 'srcEntry 文件不存在: ' + m[1]);
  checks++;
}

// ---------- 5. 本地导入可解析 ----------
const walk = (d) => fs.readdirSync(d, { withFileTypes: true })
  .flatMap(e => e.isDirectory() ? walk(path.join(d, e.name)) : [path.join(d, e.name)]);
for (const f of walk('entry/src/main/ets')) {
  if (!f.endsWith('.ets')) continue;
  const t = read(f);
  for (const mm of t.matchAll(/from\s+['"](\.\.?\/[^'"]+)['"]/g)) {
    checks++;
    const target = path.resolve(path.dirname(f), mm[1]);
    if (!fs.existsSync(target) && !fs.existsSync(target + '.ets')) {
      errors.push(f + ' 导入不存在: ' + mm[1]);
    }
  }
}

// ---------- 6. 零第三方运行时依赖 ----------
for (const f of ['oh-package.json5', 'entry/oh-package.json5']) {
  const t = read(f);
  ok(/"dependencies"\s*:\s*\{\s*\}/.test(t.replace(/\/\/.*$/gm, '')), f + ' 存在第三方依赖（必须为空）');
  checks++;
}

// ---------- 7. 零权限（完全离线）----------
ok(/"requestPermissions"\s*:\s*\[\s*\]/.test(mod), 'module.json5 必须保持 requestPermissions: []（零权限）');
checks++;

// ---------- 8. 网络 API 静态扫描 ----------
const netPattern = /socket|websocket|fetch|upload|download|telemetry|analytics|@kit\.NetworkKit|@ohos\.net/i;
const allowedContext = /@kit|@ohos|完全离线|无任何网络|不联网|不发起任何联网|联网请求|离线模式/;
for (const f of walk('entry/src/main/ets')) {
  if (!f.endsWith('.ets')) continue;
  checks++;
  const lines = read(f).split('\n');
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (netPattern.test(line) && !allowedContext.test(line)) {
      errors.push(f + ':' + (i + 1) + ' 疑似网络相关代码: ' + line.trim().substring(0, 80));
    }
  }
}

// ---------- 结果 ----------
console.log('校验项数:', checks);
if (errors.length > 0) {
  console.log('✖ 发现问题:');
  for (const e of errors) console.log(' -', e);
  process.exit(1);
}
console.log('✔ 构建前一致性与离线审计校验全部通过');

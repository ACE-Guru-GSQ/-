/**
 * 构建前一致性与离线审计校验：
 *  1. JSON5 配置可解析
 *  2. module.json5 资源引用存在性（$string/$color/$media/$profile）
 *  3. main_pages.json 与 pages/ 一致且含 @Entry
 *  4. module.json5 srcEntry 存在
 *  5. 所有本地相对导入可解析
 *  6. 零第三方运行时依赖
 *  7. 零权限申请（完全离线）
 *  8. 网络类 API 静态扫描
 *  9. 第三方复用资产完整性（RapidOCR AAR / SLANet 模型 SHA256、许可与来源文件）
 */
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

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

// ---------- 9. 最终审计修复的结构性回归守卫 ----------
const ets = (f) => read('entry/src/main/ets/' + f);
const mustContain = (file, needle, why) => ok(ets(file).includes(needle), file + ' 缺少 "' + needle + '"（' + why + '）');
const mustNotContain = (file, needle, why) => ok(!ets(file).includes(needle), file + ' 不得包含 "' + needle + '"（' + why + '）');
// OCR 引擎生命周期：init 先于 recognizeText；release 在应用退出时调用
mustContain('service/OcrService.ets', 'textRecognition.init(', 'P0：官方要求识别前初始化引擎');
mustContain('service/OcrService.ets', 'textRecognition.release(', '引擎释放');
mustContain('service/OcrService.ets', 'await OcrService.ensureInitialized()', 'recognizeText 前必须确保已初始化');
mustContain('entryability/EntryAbility.ets', 'OcrService.releaseEngine()', '应用退出释放引擎');
// 词级坐标解析必须经统一归一化器，不得在服务层手工解析行级坐标
mustContain('service/OcrService.ets', 'OcrResultNormalizer.normalize(', 'P0：坐标仅在词级，需经归一化器');
mustNotContain('service/OcrService.ets', "line['boundingBox']", '不得回退到旧的行级坐标解析');
// 结构还原单一决策入口
mustContain('service/PipelineController.ets', 'RecognitionLogic.buildPageGrid(', '识别流水线必须走统一决策路径');
mustNotContain('service/PipelineController.ets', 'TableStructureEngine.buildFromLines(', '流水线不得绕过 RecognitionLogic');
// 图像算法集中在纯模块
mustContain('service/ImagePreprocessor.ets', 'ImageAlgorithms.orientationAction(', 'EXIF 方向映射（含 8=270 修正）');
mustContain('service/ImagePreprocessor.ets', 'ImageAlgorithms.detectLines(', '表格线检测委托纯模块');
mustContain('service/ImagePreprocessor.ets', 'editable: true', '解码后需 rotate/scale，必须可编辑');
mustNotContain('service/ImagePreprocessor.ets', "'Left-bottom') >= 0", '不得保留旧的角度映射');
// 历史存储：ID 校验 + 编解码器
mustContain('service/HistoryStore.ets', 'HistoryCodec.isValidTaskId(', '路径穿越防护');
mustContain('service/HistoryStore.ets', 'HistoryCodec.deserialize(', '读取数据必须校验修复');
mustContain('service/HistoryStore.ets', 'HistoryCodec.serialize(', '写入统一序列化');
mustNotContain('service/HistoryStore.ets', "from '@kit.ArkData'", '不得引入未使用的 preferences 依赖');
// 返回按钮必须真正返回
mustContain('common/UiKit.ets', 'router.back()', '顶栏返回按钮此前为空函数');
// 导出：单次弹窗 + CREATE 标志
mustContain('service/ExportService.ets', 'fileIo.OpenMode.CREATE', '保存到用户选择的位置需允许创建文件');
mustContain('service/ExportService.ets', 'newFileNames: fileNames', '一次弹窗保存全部工作簿');
// 版本号
const appJson = read('AppScope/app.json5');
ok(/"versionName"\s*:\s*"[0-9]+\.[0-9]+\.[0-9]+"/.test(appJson), 'AppScope/app.json5 versionName 必须为语义化版本');

// ---------- 10. CI 工作流不变量（不得削弱） ----------
const coreWf = read('.github/workflows/core-tests.yml');
const hapWf = read('.github/workflows/harmonyos-build.yml');
const relWf = read('.github/workflows/release.yml');
ok(/^\s*node-tests:/m.test(coreWf), 'core-tests.yml 必须保留 job id node-tests（分支保护必需检查）');
ok(/name:\s*HarmonyOS hvigor assembleHap/.test(hapWf), 'harmonyos-build.yml 必须保留 job 名 "HarmonyOS hvigor assembleHap"（分支保护必需检查）');
ok(/pull_request/.test(coreWf) && /pull_request/.test(hapWf), '两个工作流都必须在 pull_request 上运行');
ok(/hvigorw assembleHap/.test(hapWf), '必须执行真实 ArkTS 编译 hvigorw assembleHap');
ok(/node tests\/run\.mjs/.test(coreWf), 'node-tests 必须运行 tests/run.mjs（自动发现全部测试）');
ok(/contents:\s*write/.test(relWf) && !/write-all|permissions:\s*"write-all"/.test(relWf), '发布工作流权限仅限 contents: write');
ok(!/v1\.0\.0/.test(relWf), '发布工作流不得硬编码旧版本号 v1.0.0（版本来自 AppScope/app.json5）');

// ---------- 11. Android 工程与双平台 CI 不变量 ----------
const androidWf = read('.github/workflows/android-build.yml');
ok(/name:\s*Android gradle assembleDebug/.test(androidWf), 'android-build.yml 必须保留 job 名 "Android gradle assembleDebug"（分支保护必需检查）');
ok(/pull_request/.test(androidWf), 'android-build.yml 必须在 pull_request 上运行');
ok(/assembleDebug/.test(androidWf) && /lint/.test(androidWf) && /:core:test/.test(androidWf), 'Android CI 必须执行测试、assembleDebug 与 lint');
ok(/ci_verify_apk\.sh/.test(androidWf), 'Android CI 必须执行 APK 验证脚本');
ok(/ci_verify_apk\.sh/.test(relWf) && /checksums\.sha256/.test(relWf) && /android-debug\.apk/.test(relWf), '发布工作流必须构建并附带 APK 与 checksums.sha256');
const manifest = read('android/app/src/main/AndroidManifest.xml').replace(/<!--[\s\S]*?-->/g, '');
const usesPermLines = manifest.split('\n').filter(l => /<uses-permission/.test(l));
ok(usesPermLines.length === 0, 'AndroidManifest 必须零 <uses-permission> 声明（完全离线；合并清单由 ci_verify_apk.sh 在产物层复核）');
ok(!/INTERNET/.test(manifest), 'AndroidManifest 不得出现 INTERNET 权限声明');
const appGradle = read('android/app/build.gradle.kts');
ok(!/okhttp|retrofit|volley|play-services/.test(appGradle), 'Android 不得引入网络或 Play 服务依赖');
ok(/libs\/OcrLibrary-0\.1\.0-release\.aar/.test(appGradle), 'Android OCR 必须复用 RapidOcrAndroidOnnxCompose 的 OcrLibrary AAR（RapidOCR 原生实现，不得自行移植）');
ok(/onnxruntime-android/.test(appGradle) && /org\.opencv:opencv/.test(appGradle), 'Android 必须引入 OcrLibrary 声明的运行时依赖 onnxruntime-android 与 OpenCV');
ok(/noCompress \+= "onnx"/.test(appGradle), 'onnx 模型必须以不压缩形式打包（assets 流式直读）');
ok(!/mlkit|text-recognition|com\.google\.ml\.kit/.test(appGradle), 'Android 不得再依赖 ML Kit（OCR 已由 RapidOCR 替代）');
ok(/versionName = "([0-9]+\.[0-9]+\.[0-9]+)"/.test(appGradle), 'Android versionName 必须为语义化版本');
const androidVersion = (appGradle.match(/versionName = "([0-9]+\.[0-9]+\.[0-9]+)"/) || [])[1];
ok(androidVersion === (appJson.match(/"versionName"\s*:\s*"([0-9]+\.[0-9]+\.[0-9]+)"/) || [])[1], 'Android 与 HarmonyOS 版本号必须一致');

// ---------- 11b. 第三方复用资产与许可（RapidOCR / RapidTable 复用策略守卫） ----------
const sha256 = (f) => crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
const slanetModel = 'models/table/ch_ppstructure_mobile_v2_SLANet.onnx';
ok(fs.existsSync(slanetModel), '缺失表格结构模型: ' + slanetModel);
if (fs.existsSync(slanetModel)) {
  ok(sha256(slanetModel) === 'ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3',
    'SLANet 模型 SHA256 必须与 RapidTable 官方登记值一致（来源 ModelScope RapidAI/RapidTable v2.0.0）');
  checks++;
}
const ocrAar = 'android/app/libs/OcrLibrary-0.1.0-release.aar';
ok(fs.existsSync(ocrAar), '缺失 RapidOCR AAR: ' + ocrAar);
if (fs.existsSync(ocrAar)) {
  ok(sha256(ocrAar) === '4c8e966f398c31d729d72b11c6b11c58d4aa70c245ad1edfc3bf9ea26658b633',
    'OcrLibrary AAR SHA256 必须与登记值一致（来源 RapidAI/RapidOcrAndroidOnnxCompose release 0.1.0）');
  checks++;
}
for (const f of ['licenses/Apache-2.0.txt', 'licenses/MIT.txt', 'licenses/THIRD_PARTY.md',
  'models/table/README.md', 'docs/ONNX_HARMONYOS_RESEARCH.md']) {
  ok(fs.existsSync(f), '缺失第三方许可/来源/研究文件: ' + f);
}
ok(read('licenses/Apache-2.0.txt').includes('Apache License') && read('licenses/Apache-2.0.txt').includes('Version 2.0, January 2004'), 'Apache-2.0 许可文本不完整');
ok(read('licenses/MIT.txt').includes('MIT License') || read('licenses/MIT.txt').includes('Permission is hereby granted'), 'MIT 许可文本不完整');

// ---------- 12. 密钥 / 私钥扫描（全仓库，排除构建产物） ----------
const secretPattern = /ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----|AKIA[0-9A-Z]{16}/;
const skipDirs = new Set(['.git', 'node_modules', 'build', '.gradle', '.hvigor', '.core', '.arkts', 'out', 'dist']);
function walkAll(dir) {
  const out = [];
  for (const name of fs.readdirSync(dir)) {
    if (skipDirs.has(name)) continue;
    const full = path.join(dir, name);
    const st = fs.statSync(full);
    if (st.isDirectory()) out.push(...walkAll(full));
    else if (!/\.(png|jpg|jpeg|hap|apk|jar|zip|webp|abc|onnx|aar)$/i.test(name)) out.push(full);
  }
  return out;
}
let scanned = 0;
for (const f of walkAll('.')) {
  scanned++;
  if (secretPattern.test(read(f))) errors.push('发现疑似密钥/Token: ' + f);
}
ok(scanned > 20, '密钥扫描应覆盖仓库文件（实际 ' + scanned + '）');

// ---------- 结果 ----------
console.log('校验项数:', checks);
if (errors.length > 0) {
  console.log('✖ 发现问题:');
  for (const e of errors) console.log(' -', e);
  process.exit(1);
}
console.log('✔ 构建前一致性与离线审计校验全部通过');

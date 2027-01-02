/**
 * 由 ArkTS 侧模板常量（core/template/BrokerTradesV1.ets）生成 JSON 资产：
 *   entry/src/main/ets/core/template/assets/broker_trades_v1.json        （HarmonyOS 资产，供参考/校验）
 *   shared/src/main/resources/templates/broker_trades_v1.json            （Kotlin 侧 classpath 资源：Android + Windows）
 * 两侧内容必须逐字节一致；一致性审计（consistency_check.mjs）会复核。
 * 用法：node tests/sync-core.mjs && node scripts/export_template_json.mjs
 */
import fs from 'node:fs';
import path from 'node:path';

const CWD = process.cwd();
const mod = await import(path.join(CWD, 'tests/.core/template/BrokerTradesV1.ts')).catch(async () => {
  // Node 24 直接剥离类型运行 .ts；若环境不支持则回退到 .js 副本
  return await import(path.join(CWD, 'tests/.core/template/BrokerTradesV1.js'));
});
const template = mod.BrokerTradesV1.template();
const text = JSON.stringify(template, null, 2) + '\n';
const targets = [
  'entry/src/main/ets/core/template/assets/broker_trades_v1.json',
  'shared/src/main/resources/templates/broker_trades_v1.json'
];
for (const t of targets) {
  const full = path.join(CWD, t);
  if (t.startsWith('shared/') && !fs.existsSync(path.join(CWD, 'shared'))) {
    continue; // shared 模块尚未创建时跳过
  }
  fs.mkdirSync(path.dirname(full), { recursive: true });
  fs.writeFileSync(full, text, 'utf8');
  console.log('written ' + t);
}

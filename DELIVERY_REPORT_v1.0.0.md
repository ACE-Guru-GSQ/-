# 离线表格转换器 v1.0.0 —— 正式交付报告

**发布日期**：2027-01-02 · **仓库**：https://github.com/ACE-Guru-GSQ/- · **状态**：已发布

## 1. 交付总览

| 项 | 值 |
| --- | --- |
| 版本 | v1.0.0（Tag 指向 main 合并构建） |
| PR | [#1](https://github.com/ACE-Guru-GSQ/-/pull/1) — **已合并（MERGED）**，merge commit `4b0f6725b8a973e13fe4bb0547e64807f9f0eab9` |
| GitHub Release | https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.0.0 （**Published，非 Draft**） |
| 安装包 | `offline-table-converter-v1.0.0-debug-unsigned.hap`（695,971 字节，未签名 debug 构建） |
| HAP SHA256 | `de88a075578a2016f9b0bc2fa60b2dd2d164f42ecff14becf335d21f54238173`（发布后重新下载实测与随附 .sha256 文件一致） |
| 技术栈 | HarmonyOS Stage 模型 + ArkTS/ArkUI（API 12），零第三方运行时依赖，零权限 |

## 2. 真实构建链路（全部可审计）

| 环节 | 命令/结果 |
| --- | --- |
| PR CI 运行 | https://github.com/ACE-Guru-GSQ/-/actions/runs/53166300099 |
| 编译工具链 | commandline-tools-linux-x64 **5.0.5.200**（官方包；SHA256 `c9a9bcba…9620` 逐字节校验通过；内嵌 hms + openharmony SDK） |
| Hvigor / ohpm | hvigor **5.10.3** / ohpm **5.0.10** / JDK 17（Temurin）/ GLIBC 2.35（ubuntu-22.04 runner） |
| 编译命令 | `hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon` |
| 编译结果 | **BUILD SUCCESSFUL in 12s 657ms**（`CompileArkTS 9.2s → PackageHap 715ms → SignHap`） |
| HAP 验证 | ZIP 魔数 PK + 11 条目（module.json / resources.index / **ets/modules.abc 468KB 字节码** / pack.info）+ CRC 全量校验 |
| 正式构建运行 | https://github.com/ACE-Guru-GSQ/-/actions/runs/53166971830 （基于合并后的 main 重新构建，非复用旧产物） |
| 发布自动核验 | 工作流内断言 Release 非 Draft 且含 HAP+SHA256 资产 |

## 3. 质量验证汇总

| 检查 | 结果 |
| --- | --- |
| 核心算法测试（Node，同一份 core 源码） | **33/33 通过** |
| XLSX 独立交叉验证（zipfile/xml.etree/openpyxl） | 通过 |
| 构建前一致性与离线审计（`scripts/consistency_check.mjs`，150 项断言） | 通过 |
| ArkTS 严格编译（hvigor/ArkTS 编译器） | **通过（0 错误）** |
| 静态离线审计（零权限/零依赖/无网络 API） | 通过 |
| CI 门槛 | main 已启用分支保护：必需检查 `node-tests` + `HarmonyOS hvigor assembleHap`，禁止强推/删除 |

## 4. 模拟器与真机测试状态（如实标注）

- **模拟器运行测试：未验证**（本阶段无设备环境）
- **真机运行测试：未验证**
- 未签名 HAP 不能直接安装到普通真机；可用官方 x86_64 模拟器或 DevEco 配置调试签名后安装
- 系统端侧 OCR 首初始化行为在个别 ROM 上需真机确认（docs/OCR_ENGINE.md §五）

## 5. CI 修复历程（真实迭代记录，共 6 轮）

1. `modelVersion` 缺失于工程级 oh-package.json5 → 一体化工程要求两处声明（官方错误码 00303024）
2. 67 项 ArkTS 严格错误 → 基于 SDK .d.ts 实测逐一修正（TextRecognitionResult / cameraPicker.PickerMediaType / picker.DocumentViewPicker / image.PackingOption / @kit.ArkTS 的 util 等）
3. ImagePacker 仅暴露工厂 `createImagePacker()` → 修正
4. `pack` → `packToData`（SDK 实名）
5. es2abc 语法错误 → @BuilderParam 内容改官方尾随闭包语法
6. 全部通过 → 33 测试 + 编译 + HAP 验证三线全绿

## 6. 工具链来源透明披露

华为下载中心需登录获取直链（脚本无法绕过）。CI 采用：**官方包的公开镜像**（与知名开源项目 k2-fsa/sherpa-onnx 官方 CI 同源）+ **SHA256 逐字节固定校验**（指纹来自 HF LFS 内容哈希，本地下载实测一致）+ **仓库变量覆盖机制**（`vars.DEVECO_COMMAND_LINE_TOOLS_URL` 可随时切换为华为官方直链）。拒绝无校验的不可信预编译 SDK。

## 7. 后续事项

- 真机验证用例清单：docs/TEST_PLAN.md §五（断网 11 项 A~K + 十类样本）
- 生产签名与上架：需华为开发者账号的发布证书/Profile（不得伪造，未内置）
- 若系统 OCR 首初始化实测需联网 → 按 ROADMAP v1.2 替换内置 PaddleOCR 引擎（适配器接口已预留）

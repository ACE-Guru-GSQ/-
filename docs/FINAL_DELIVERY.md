# 最终交付报告（FINAL_DELIVERY）— 离线表格转换器 v2.0.0（券商成交模板 + Windows 桌面端）

## 1. 执行摘要

| 要求 | 结果 |
| --- | --- |
| 实现《离线表格转换器 v2.0 最终规格方案》 | 已实现主体：券商成交模板分支、六条语义规则、导入预览复核与列冲突门禁、`ModelRouter`、无框启发式增强、`shared/` 单一核心、Windows 桌面端、许可治理与桌面离线审计；规格偏差与未验证项见 §6 |
| 提交 PR | PR #7 https://github.com/ACE-Guru-GSQ/-/pull/7（分支 `feature/v2.0-broker-template-windows`，10 个提交，全部保留） |
| CI 通过后合并 | 四项必需检查全部通过后合并，合并提交 `9a6a3f4`（main） |
| 编译验证用 GitHub Actions | ArkTS（hvigor assembleHap）、Android（Gradle assembleDebug + lint）、Windows（Gradle：核心测试 + 桌面测试 + jpackage 便携版 + MSI）均为 CI 真实编译；本地仅做 Node 测试、kotlinc 单测与静态审计 |
| 不跳过测试、不关闭 CI | 未跳过任何测试；分支保护新增必需检查 `Windows desktop build (portable exe)`（原三项保留，strict 模式） |
| 仅操作 `ACE-Guru-GSQ/-` 仓库 | 是；未创建其它仓库 / Fork / 镜像 |

## 2. 测试结果（本地实际执行）

| 项 | 结果 |
| --- | --- |
| `node tests/run.mjs`（ArkTS 核心） | 131 项通过 + 设备层类型检查通过 |
| `node scripts/consistency_check.mjs` | 361 项通过（含新增第 13 节：桌面离线扫描、依赖白名单、模板资产双份一致、golden ≥ 10、Windows 工作流、三端版本、发布链路） |
| Kotlin `shared`（kotlinc 2.4.20 本地；CI 以 Kotlin 1.9.24 / 2.4.20 复跑） | 111 项通过，golden 11 夹具与 TS 输出一致 |
| 桌面层 `desktop/app` | 9 项通过（本地 Linux 沙箱与 CI Windows 均执行），含 RapidOCR4j 真实推理冒烟 |
| CI 首轮失败与修复 | 7 轮迭代全部为真实修复（ArkTS 对象字面量类型与 `showActionMenu` 元组、缺失导入、Gradle 未传 golden 目录、字体 API、jpackage 不接受非 ASCII 描述、打包脚本路径），未使用跳过 / 重试掩盖 |

## 3. 正式发布产物（Release v2.0.0，由 main `9a6a3f4` 的 GitHub Actions 构建）

https://github.com/ACE-Guru-GSQ/-/releases/tag/v2.0.0

| 产物 | SHA256 |
| --- | --- |
| `offline-table-converter-v2.0.0-harmonyos-debug-unsigned.hap` | `b4fe6ea7ada53ce6f86b6855d09329abbd9e7efd1faf8d0c239c6c0383711935` |
| `offline-table-converter-v2.0.0-android-debug.apk` | `482e5f7da4f8e787531eac62d86317fe0a7acc552ed4813f3f4f29452bf4558a` |
| `offline-table-converter-v2.0.0-windows-portable.zip` | `21e1d7e7fd482ce08992df19436f919e847ddd179077981746946ccdd3ccd59d` |
| `offline-table-converter-v2.0.0-windows-setup.msi` | `b993977a447b38a323a0a8764654a637709aa8da266eff1114d3dc951f4954f2` |

Windows 产物由 `windows-release.yml` 构建。由于 `release.yml` 使用 `GITHUB_TOKEN` 创建 Release，GitHub 不会为其再触发 `release` 事件，本次 Windows 产物是在 Release 发布后手动 `workflow_dispatch`（Tag `v2.0.0`）生成的；
后续版本由 `release.yml` 在发布确认后显式触发（见 PR #8）。

## 4. CI 与发布流程（实际执行记录）

1. PR #7 依次经历 7 次 CI 失败 → 修复 → 重跑，最终 `bff56f6` 四项检查全部 success（node-tests、HarmonyOS hvigor assembleHap、Android gradle assembleDebug、Windows desktop build）。
2. 分支保护 `main`：strict + 必需检查 4 项；确认 PR head SHA = `bff56f6` 且全部必需检查 success 后合并（merge commit `9a6a3f4`）。
3. `release.yml`（run #7）在 main 上构建 HAP / APK 并创建 Tag `v2.0.0` 与 Release（Published）。
4. `windows-release.yml`（run #1，workflow_dispatch）构建便携 zip / MSI 并追加到同一 Release。

## 5. 许可与署名

- 桌面端依赖全部为 MIT / Apache-2.0：RapidOCR4j 1.0.3、onnxruntime 1.18.0、org.openpnp OpenCV 4.6.0、android-json（替代 JSON License 的 `org.json:json`）、slf4j-nop、Compose Multiplatform / Kotlin。
- jpackage 内置 Temurin JRE（GPLv2 + Classpath Exception）为 Java 桌面应用常规运行时形态，已在 `licenses/THIRD_PARTY.md` 如实登记。
- 完整清单、模型 SHA256 与来源见 `licenses/THIRD_PARTY.md`；许可文本随 APK assets 与桌面应用资源分发。

## 6. 规格偏差与未验证项（如实标注）

**偏差**
- 成交额对账容差取 `max(0.01, 0.0005×成交额)`（规格 0.005 会放过 §4.1 样例 163 vs 163.2 的差异）；发生金额仍为 0.005。
- RapidOCR4j 1.0.3 随包模型为 PP-OCRv4（规格写作 PP-OCRv3）。
- `shared/` 为纯 JVM 模块而非 KMP。
- `Windows.Media.Ocr` 兜底引擎未实现（需 WinRT 桥接）；RapidOCR-json 开发期对照未执行。
- exe 版本信息描述使用 ASCII（jpackage 写入资源时对非 ASCII 描述失败）。

**未验证**
- 真实券商截图（golden 为合成夹具；三套预设未经验证）。
- Windows 真机：安装 / 解压启动、拖拽与剪贴板交互、断网首次 OCR、防火墙无出站、MSI 安装流程、SmartScreen 提示；RapidOCR4j 耗时与内存。
- slanet-plus / unitable 候选模型未实测。
- Android / HarmonyOS 本轮改动未做真机 / 模拟器运行验证；M3 Expressive 全面重设计未在本轮实施。

## 7. 安全卫生

- 用户在对话中以明文粘贴了 GitHub Token：该 Token 未写入仓库任何文件、未出现在提交 / PR / 日志中，仅通过本机临时文件用于 git 推送与 API 调用。**建议立即在 GitHub 上撤销并轮换该 Token**（仓库 Settings → Developer settings → Personal access tokens）。

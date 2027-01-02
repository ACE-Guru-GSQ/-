# PR：v2.0 — 券商成交模板、导入预览复核、shared/ 单一核心与 Windows 桌面端

> 本文件是 PR #7 的描述正文。所有"已验证"项均附执行方式；"未验证项"如实列出，不预支结论。

## 概要
- **券商「历史成交」截图 → 六列 Excel**（成交日期 / 证券名称 / 证券编码 / 价格 / 数量 / 成交额）：新增模板解析分支 `template`（`ListLayoutParser` + `TemplateRegistry` + `broker_trades_v1.json`，含同花顺 / 东方财富 / 通达信预设），TS 与 Kotlin 双写并对同一 golden 集对拍。
- **六条语义规则**：日期时间合并、名称编码拆分、方向判定（文字 > 颜色红买蓝卖 > 数量符号）、成交额对账、缺年份推断、跨截图去重。
- **导入预览复核**：行状态 `ok / pending / mismatch / duplicate / inferred`，列冲突必须由用户选定后才允许导出（`ReviewOps.exportBlockers`），三端 UI 接入。
- **XLSX**：`columnKinds` 强制文本 / 数值，日期时间样式 `s=7`（`yyyy-mm-dd hh:mm:ss`）；新增 CSV(Excel) 导出。
- **`shared/` 单一核心**：Kotlin 核心由 `android/core/` 迁入仓库根，Android 与 Windows 共用；`ModelRouter`（wired → SLANet，lineless / list 不走结构模型）；无框启发式增强（隐式网格、右对齐数值列）。
- **Windows 桌面端 `desktop/`**：Compose Multiplatform 1.13.0 + RapidOCR4j 1.0.3（Apache-2.0，PP-OCRv4 随包），拖拽 / 文件 / 剪贴板导入、忽略区域、复核与导出、本机历史（`%LOCALAPPDATA%\OfflineTableConverter\`）、清除数据。
- **CI / 发布**：`windows-build.yml`（Windows 运行器真实构建：核心测试 + 桌面测试 + 便携 zip + MSI + checksums）、`windows-release.yml`（Release 发布后追加 Windows 产物，不覆盖）。
- **许可治理**：桌面依赖白名单（MIT / Apache-2.0），禁用 GPL 家族 / NOASSERTION / 商业 SDK / 云 OCR；`licenses/THIRD_PARTY.md` 登记 RapidOCR4j、onnxruntime 桌面版、android-json、Compose、模型 SHA256 与 jpackage 运行时许可。
- 版本号 2.0.0（HarmonyOS / Android / 桌面一致，versionCode 20000）。

## 验证（已执行）
| 项 | 方式 | 结果 |
| --- | --- | --- |
| ArkTS 核心测试 | `node tests/run.mjs` | 131 项通过，类型检查通过 |
| 一致性与离线审计 | `node scripts/consistency_check.mjs` | 359 项通过（新增第 13 节：桌面离线扫描、许可白名单、模板双份一致、golden ≥10、Windows 工作流、三端版本） |
| Kotlin 核心测试 | kotlinc 2.4.20 本地执行；CI 由 Android 工程以 Kotlin 1.9.24 复跑 | 111 项通过，golden 11 夹具与 TS 一致 |
| 桌面层测试 | kotlinc 2.4.20 本地编译 + JUnit（Linux 沙箱，onnxruntime 1.13.1）；CI 在 windows-2022 以 onnxruntime 1.18.0 复跑 | 9 项通过（含 RapidOCR4j 真实推理冒烟：渲染的「证券名称 600519 / 成交价格 163.2」被正确识别）；界面层前端类型检查无诊断 |
| 独立交叉验证 | `scripts/verify_xlsx.py --strict`（CI） | 通过 |
| CI | `node-tests` / `HarmonyOS hvigor assembleHap` / `Android gradle assembleDebug` / `Windows desktop build (portable exe)` | 见本 PR 检查页 |

## 与规格的偏差（如实说明）
- 成交额对账容差取 `max(0.01, 0.0005×成交额)`（规格 0.005 会让 §4.1 样例 32.6×5=163 与 163.2 判为相符），发生金额仍用 0.005；可在模板 JSON 中调整。
- RapidOCR4j 1.0.3 随包模型为 **PP-OCRv4**（规格写作 PP-OCRv3），与 Android 端（PP-OCRv3）不同。
- `shared/` 为纯 JVM 模块而非 KMP（Android 与桌面都是 JVM，KMP 在此没有额外收益，且可避开 KMP 对 HarmonyOS 工程的侵入）。
- `Windows.Media.Ocr` 兜底引擎需要 WinRT 桥接（额外原生依赖），**未实现**；RapidOCR-json 开发期对照**未执行**。

## 未验证项
- 真实券商截图：golden 集为 11 个合成夹具，三套预设的表头别名未经真实 App 截图验证；规格目标 ≥50 张真实截图未达成。
- Windows 真机：便携 exe 的安装 / 解压启动、拖拽与剪贴板交互、断网首次 OCR、防火墙无出站连接、MSI 安装流程、SmartScreen 提示均未在真实桌面执行；可执行文件未签名。
- RapidOCR4j 的实际推理耗时与内存占用未测量；slanet-plus / unitable 候选模型未实测。
- Android / HarmonyOS 本轮改动（复核横幅、设置项、颜色采样）只经过核心单测与 CI 编译，未做真机 / 模拟器运行验证。
- Compose 桌面界面的 `MaterialExpressiveTheme` 仅使用默认配色与形状，M3 Expressive 全面重设计（Android 迁 Compose、鸿蒙主题重构）未在本轮实施。

## 合并与发布
CI 全部通过后合并；`release.yml` 将创建 Tag `v2.0.0` 与 Release（HAP + APK），随后 `windows-release.yml` 追加便携 zip、MSI 与 `checksums-windows.sha256`。

## 合并结果记录（合并后补记）
- PR #7 共 10 个提交：首轮 CI 暴露 6 类真实问题（ArkTS 对象字面量类型 / `showActionMenu` 元组签名、`BitmapFactory` 导入缺失、Gradle 测试未传 golden 目录、字体 API、jpackage 不接受非 ASCII 描述与打包脚本路径），逐一修复后 `bff56f6` 四项检查全部通过，合并提交 `9a6a3f4`。
- Release v2.0.0：HAP / APK / Windows 便携 zip / MSI 与两份 checksums 均已发布；SHA256 与完整记录见 `docs/FINAL_DELIVERY.md`。

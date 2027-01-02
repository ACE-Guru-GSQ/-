# 最终交付报告（FINAL_DELIVERY）— 离线表格转换器 v1.1.0 双平台

- 仓库：`ACE-Guru-GSQ/-`（唯一仓库）· PR [#3](https://github.com/ACE-Guru-GSQ/-/pull/3) 已合并（merge commit `16efda6`，main 最新提交）· Release [v1.1.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.1.0)
- 版本：`1.1.0`（HarmonyOS `versionCode 10100`，Android `versionCode 10100`）
- 日期：2027-01-02 · 本轮为项目**最后一轮研发**，不再新增功能
- 验证等级标识：**[源码检查]** · **[静态分析]** · **[Node 单元测试]** · **[Mock 接口测试]** · **[Kotlin 单元测试]** ·
  **[Python 交叉验证]** · **[ArkTS 真实编译]** · **[Gradle 真实编译]** · **[APK 结构验证]** · **[模拟器/真机运行]**

## 1. 执行摘要

| 目标 | 结果 |
| --- | --- |
| 历史任务深度复核 | 21 项任务逐项建立"任务-实现-测试-验收"矩阵（`docs/HISTORY_ACCEPTANCE_MATRIX.md` / `.csv`）；v1.0.0 的 2 个 P0、10 余个 P1 全部修复 |
| 双平台交付 | HarmonyOS（ArkTS）原有实现修复完成；**新增 Android（Kotlin + Gradle）**，核心算法移植为纯 Kotlin 模块并与 TypeScript 实现做过差分比对（0 不一致），APK 真实编译通过 |
| OCR | HarmonyOS：CoreVisionKit 端侧（init/release 生命周期修复）；Android：ML Kit 中文模型**随 APK 打包**，完全离线，显式移除依赖隐式合并的网络权限 |
| 自动化测试 | Node 85 项 + Python 交叉验证 13 个 XLSX + Kotlin 99 项（core 88 + app 11，含 OCR 测试替身）全部通过 |
| CI | 新增 Android 工作流（真实 `assembleDebug` + 测试 + lint + APK 校验）；发布工作流改为双平台产物 + `checksums.sha256`；一致性/安全扫描 213 项 |
| GitHub 交付 | PR [#3](https://github.com/ACE-Guru-GSQ/-/pull/3) 三项必需检查在最新 HEAD 通过后合并（merge commit `16efda6`）；main 触发双平台正式构建；Tag `v1.1.0` → Release 已发布（APK + HAP + checksums.sha256），下载复验 SHA256 一致 |

## 2. 测试结果（本轮实际执行）

| 项目 | 数量 | 结果 | 等级 |
| --- | --- | --- | --- |
| Node 单元/集成测试（`node tests/run.mjs`） | 85 项（v1.0.0 为 33 项） | 85/85 通过 | Node 单元测试 / Mock 接口测试 |
| 独立 Python XLSX 交叉验证（Node 样本） | 5 个文件 | 5/5 通过 | Python 交叉验证 |
| 独立 Python XLSX 交叉验证（Kotlin 样本） | 8 个文件 | 8/8 通过；openpyxl 复核 A1:D1 / A4:B4 合并、日期 `yyyy-mm-dd`、百分比 `0.00%` | Python 交叉验证 |
| Kotlin 核心单元测试（`android/core`） | 88 项（镜像 Node 测试） | 88/88 通过 | Kotlin 单元测试 |
| Android 应用层单元测试（`android/app`，OCR 测试替身：成功/空/低置信/无坐标/延迟/异常/取消） | 11 项 | 11/11 通过 | Mock 接口测试 |
| TS ↔ Kotlin 差分比对（随机输入） | ValueParser/EditOps 3×3,850 例；数值格式 3,057 例；OCR 页 400 例；图像 60 例 | 0 处不一致 | Kotlin 单元测试 |
| 设备层 TypeScript 严格类型检查（HarmonyOS service/entryability/core） | 23 个模块 | 通过 | 静态分析 |
| 一致性 / 离线 / 安全扫描（`scripts/consistency_check.mjs`） | 213 项（v1.0.0 为 173 项） | 通过 | 静态分析 |
| Android 真实编译 `./gradlew assembleDebug` | 本地 + GitHub Actions run 53248656210 / 53249129910 / 53249129966 | BUILD SUCCESSFUL；正式 APK 49,883,791 字节 | Gradle 真实编译 |
| Android Lint | 0 错误 / 28 警告（硬编码文案、i18n） | 通过 | 静态分析 |
| APK 验证（`scripts/ci_verify_apk.sh`） | 非空 / debug 签名 / 包名 `com.oitx.tableconverter` / **无 INTERNET 权限** / SHA256 | 通过 | APK 结构验证 |
| ArkTS 真实编译（HarmonyOS） | GitHub Actions run 53248656167 / 53249129874 | CompileArkTS、PackageHap 成功；HAP 结构校验通过 | ArkTS 真实编译 + HAP 结构验证 |

### 正式发布产物（Release v1.1.0，由 main `16efda6` 的 GitHub Actions 构建）

| 产物 | 大小 | SHA256 | 签名状态 | 下载后复验 |
| --- | --- | --- | --- | --- |
| `offline-table-converter-v1.1.0-android-debug.apk` | 49,883,791 字节 | `222a5c34d0e20b435138e3d87b20c86ef37866e74af2691dd24b38a0a93ca2ea` | **Debug 签名**（Android Debug 证书，非生产签名） | `sha256sum -c checksums.sha256` OK；ZIP 完整，999 个条目，含 ML Kit 端侧模型（`assets/mlkit-google-ocr-models/.../Hani_ctc`）；无 INTERNET 权限 |
| `offline-table-converter-v1.1.0-harmonyos-debug-unsigned.hap` | 795,604 字节 | `437f0bbebf94bf8f930c6fe6141b700c65ab69cd84fe62d918c9cbf59beab51e` | **未签名**（debug 构建） | `sha256sum -c checksums.sha256` OK；ZIP CRC 完整，含 module.json / pack.info / ets/modules.abc；`requestPermissions: []` |

Release：[v1.1.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.1.0)（Published，2027-01-02T04:42:51Z）；附 `checksums.sha256`、`DELIVERY_REPORT.md`、`RELEASE_REPORT.md`。Tag `v1.1.0` 为 annotated tag → `16efda6`；`v1.0.0` 未改动。

## 3. 关键流程

```mermaid
flowchart LR
  A[相册/拍照导入] --> B[预处理: 限幅/EXIF/去斜/灰度/Otsu/线检测]
  B --> C[端侧 OCR: HarmonyOS CoreVisionKit / Android ML Kit]
  C --> D[归一化: 词级坐标 → 文本段]
  D --> E{决策}
  E -->|有坐标+有线| F[边框模式]
  E -->|有坐标+无线| G[无框模式 + 核对提示]
  E -->|无坐标| H[单列降级 + 警告]
  E -->|无文本| I[空表 + 引导]
  F --> J[编辑网格: 增删/合并拆分/撤销/重新识别]
  G --> J
  H --> J
  I --> J
  J --> K[XLSX: 自研 OOXML]
  K --> L[SAF/文件选择器保存 + 应用内副本]
  J --> M[(历史: 应用私有目录)]
```

```mermaid
gantt
    dateFormat  YYYY-MM-DD
    title 离线表格转换器 最终交付流程（2027-01-02）
    section 历史复核
    历史任务矩阵与缺陷修复      :a1, 2027-01-02, 1d
    二次独立审查与修复          :a2, after a1, 1d
    section Android 开发
    核心算法移植 + Kotlin 测试  :a3, after a1, 1d
    应用层（UI/OCR/历史/导出）  :a4, after a3, 1d
    section 验证
    Gradle 真实编译 / Lint / APK 验证 :a5, after a4, 1d
    Python 交叉验证 Kotlin XLSX :a6, after a5, 1d
    section CI 与发布
    工作流配置（已就绪）        :a7, after a5, 1d
    推送 / PR / CI / 合并 / Release :a8, after a7, 0d
```

## 4. CI 与 GitHub Actions 运行记录

| 工作流 | Job（必需检查名） | 内容 |
| --- | --- | --- |
| `core-tests.yml` | `node-tests` | Node 24：85 项测试 + Python 交叉验证 + 类型检查 + 213 项一致性/安全扫描 |
| `harmonyos-build.yml` | `HarmonyOS hvigor assembleHap` | commandline-tools 5.0.5.200（SHA256 固定）→ `hvigorw assembleHap` → HAP 结构校验 → Artifact |
| `android-build.yml`（新） | `Android gradle assembleDebug` | JDK 17 + Android SDK → `:core:test :app:testDebugUnitTest assembleDebug lint` → APK 校验 → Kotlin XLSX 交 Python 验证 → Artifact |
| `release.yml` | `Release Build & Publish`（仅 main） | 双平台真实构建 → HAP（`-harmonyos-debug-unsigned`）+ APK（`-android-debug`）+ `checksums.sha256` → 唯一 Tag `v1.1.0` → Published Release（附本报告与 `RELEASE_REPORT.md`） |

分支保护必需检查已更新为 `node-tests`、`HarmonyOS hvigor assembleHap`、`Android gradle assembleDebug`（strict，强制管理员）。

| 工作流 | PR 头 `2eb3c3a` | main `16efda6` |
| --- | --- | --- |
| `core-tests`（node-tests） | [53248656151](https://github.com/ACE-Guru-GSQ/-/actions/runs/53248656151) ✔ | [53249129937](https://github.com/ACE-Guru-GSQ/-/actions/runs/53249129937) ✔ |
| `harmonyos-build`（HarmonyOS hvigor assembleHap） | [53248656167](https://github.com/ACE-Guru-GSQ/-/actions/runs/53248656167) ✔ CompileArkTS / PackageHap | [53249129874](https://github.com/ACE-Guru-GSQ/-/actions/runs/53249129874) ✔ |
| `android-build`（Android gradle assembleDebug） | [53248656210](https://github.com/ACE-Guru-GSQ/-/actions/runs/53248656210) ✔ BUILD SUCCESSFUL / APK 验证 | [53249129910](https://github.com/ACE-Guru-GSQ/-/actions/runs/53249129910) ✔ |
| `release`（双平台正式构建 + 发布） | — | [53249129966](https://github.com/ACE-Guru-GSQ/-/actions/runs/53249129966) ✔ |

## 5. Android 实现说明

- 工程：`android/`（Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / compileSdk 34 / minSdk 24 / JDK 17）。
- `core`：纯 Kotlin，无 Android 依赖（`org.json` 由平台提供）；`app`：AndroidX + Material3 + `androidx.exifinterface` + `com.google.mlkit:text-recognition-chinese`（bundled 模型，约 20 MB）。
- 权限：Manifest **不申请任何权限**；ML Kit 传递依赖会隐式合并 `INTERNET`/`ACCESS_NETWORK_STATE`，已用 `tools:node="remove"` 显式移除，CI 校验最终 APK 不含 INTERNET 权限。
- 导入：相册使用系统 Photo Picker（`PickMultipleVisualMedia`），拍照使用 `ACTION_IMAGE_CAPTURE` + FileProvider，均无需权限。
- 存储：全部在应用私有目录 `filesDir/history`、`filesDir/export`；导出到用户位置经 SAF `ACTION_CREATE_DOCUMENT`。
- 与 HarmonyOS 一致性：表格结构、编辑、XLSX 生成、历史数据格式（同一 JSON 结构）为同一算法；XLSX 的 XML 部件与 HarmonyOS 输出逐字节一致。

## 6. 阻塞项与风险（客观证据）

| 项目 | 状态 | 证据 / 说明 |
| --- | --- | --- |
| GitHub 凭据 | 已解决 | 用户在最终授权中提供了具备 repo/workflow 权限的凭据；仅用于本仓库远端读写，经临时凭据助手使用，未写入仓库、日志或报告。**该凭据曾在对话中明文出现，建议交付后吊销或轮换** |
| 曾暴露的旧 Token | 未验证（用户需自行确认） | 按规则未使用、未测试；请在 GitHub 设置中确认已吊销 |
| HarmonyOS 命令行工具下载 | 已解决 | 镜像包 SHA256 逐字节校验（v1.1.0 CI 两次构建均成功） |
| Android OCR 模型许可 | 无阻塞 | ML Kit 端侧文字识别免费，模型随 APK 打包（APK 内可见 `Hani_ctc` 中文模型） |
| 模拟器 / 真机运行 | 未验证 | 沙箱与 CI 均无设备；Vision Kit 不支持 HarmonyOS 模拟器。OCR 流水线逻辑由测试替身覆盖；识别质量未在设备上验证 |

## 7. 交付执行记录

1. 推送 `feature/final-dual-platform-release`（5 个提交，基于 main `7a17c26`）。
2. 创建 PR [#3]({PR}) → `main`；分支保护必需检查加入 `Android gradle assembleDebug`。
3. 三项必需检查在 PR 最新 HEAD `2eb3c3a` 上全部通过（见 §4）后以 merge commit 合并 → main `{MERGE[:7]}`。
4. main 触发 `release.yml`：双平台真实构建 → HAP / APK 校验 → `checksums.sha256` → annotated Tag `v1.1.0` → Published Release。
5. 重新下载 HAP 与 APK，`sha256sum -c checksums.sha256` 全部 OK；结构校验见 §2。

## 8. 未验证项清单

- 模拟器 / 真机运行（两平台）：OCR 实际识别质量、EXIF 校正效果、SAF 保存、ML Kit 首次初始化行为。
- Android 仪器测试（`connectedAndroidTest`）未执行（无设备）；HarmonyOS 本轮代码已在 CI 真实编译通过，但未在设备上运行。
- 生产签名：HAP 未签名；APK 为 debug 签名。

## 9. 残留问题说明

- P3：HarmonyOS 重新识别后撤销仅恢复网格，不回滚警告文案（不影响数据）。
- Android Lint 28 条警告（硬编码中文文案、i18n、按钮样式），无错误；不影响功能。
- 无遗留 P0/P1。Release 产物为 debug 签名 / 未签名，不是生产签名版本。

# 最终交付报告（FINAL_DELIVERY）— 离线表格转换器 v1.1.0 双平台

- 仓库：`ACE-Guru-GSQ/-`（唯一仓库）· 分支：`feature/final-dual-platform-release`（基于 main `7a17c26`，包含审计轮提交）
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
| GitHub 交付（推送 / PR / 合并 / Release） | **未执行**：沙箱内没有任何 GitHub 凭据（见 §6 阻塞项），所有远端访问均为匿名只读 |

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
| Android 真实编译 `./gradlew assembleDebug` | — | BUILD SUCCESSFUL；APK 49,883,851 字节 | Gradle 真实编译（本地，与 CI 同配置） |
| Android Lint | 0 错误 / 28 警告（硬编码文案、i18n） | 通过 | 静态分析 |
| APK 验证（`scripts/ci_verify_apk.sh`） | 非空 / debug 签名 / 包名 `com.oitx.tableconverter` / **无 INTERNET 权限** / SHA256 | 通过 | APK 结构验证 |
| ArkTS 真实编译（HarmonyOS） | — | **本轮未执行**（需 GitHub Actions） | — |

本地 APK：`offline-table-converter-v1.1.0-android-debug.apk`，SHA256 `0041a0a6…97d37`（调试密钥为本机生成，CI 产物哈希会不同，以 Release 的 `checksums.sha256` 为准）。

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

## 4. CI 配置（已提交，待凭据触发）

| 工作流 | Job（必需检查名） | 内容 |
| --- | --- | --- |
| `core-tests.yml` | `node-tests` | Node 24：85 项测试 + Python 交叉验证 + 类型检查 + 213 项一致性/安全扫描 |
| `harmonyos-build.yml` | `HarmonyOS hvigor assembleHap` | commandline-tools 5.0.5.200（SHA256 固定）→ `hvigorw assembleHap` → HAP 结构校验 → Artifact |
| `android-build.yml`（新） | `Android gradle assembleDebug` | JDK 17 + Android SDK → `:core:test :app:testDebugUnitTest assembleDebug lint` → APK 校验 → Kotlin XLSX 交 Python 验证 → Artifact |
| `release.yml` | `Release Build & Publish`（仅 main） | 双平台真实构建 → HAP（`-harmonyos-debug-unsigned`）+ APK（`-android-debug`）+ `checksums.sha256` → 唯一 Tag `v1.1.0` → Published Release（附本报告与 `RELEASE_REPORT.md`） |

建议将 `Android gradle assembleDebug` 加入分支保护必需检查（需管理员凭据，见 §6）。

## 5. Android 实现说明

- 工程：`android/`（Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / compileSdk 34 / minSdk 24 / JDK 17）。
- `core`：纯 Kotlin，无 Android 依赖（`org.json` 由平台提供）；`app`：AndroidX + Material3 + `androidx.exifinterface` + `com.google.mlkit:text-recognition-chinese`（bundled 模型，约 20 MB）。
- 权限：Manifest **不申请任何权限**；ML Kit 传递依赖会隐式合并 `INTERNET`/`ACCESS_NETWORK_STATE`，已用 `tools:node="remove"` 显式移除，CI 校验最终 APK 不含 INTERNET 权限。
- 导入：相册使用系统 Photo Picker（`PickMultipleVisualMedia`），拍照使用 `ACTION_IMAGE_CAPTURE` + FileProvider，均无需权限。
- 存储：全部在应用私有目录 `filesDir/history`、`filesDir/export`；导出到用户位置经 SAF `ACTION_CREATE_DOCUMENT`。
- 与 HarmonyOS 一致性：表格结构、编辑、XLSX 生成、历史数据格式（同一 JSON 结构）为同一算法；XLSX 的 XML 部件与 HarmonyOS 输出逐字节一致。

## 6. 阻塞项与风险（客观证据）

| 阻塞项 | 原因 | 证据 / 影响 |
| --- | --- | --- |
| **GitHub 凭据缺失（严重）** | 沙箱内无 `gh`、无 `GH_TOKEN`/`GITHUB_TOKEN`、无凭据助手；用户规则：Token 只能通过 Actions `GITHUB_TOKEN` 使用 | 推送、PR、CI、合并、Release **全部未执行**；解除后按 §7 步骤执行 |
| **旧 Token 吊销未确认（严重安全阻塞）** | 曾明文暴露的旧 Token 在本会话早些时候探测仍有效；现已无法重新探测（文件已不存在，且禁止使用） | 必须由用户在 GitHub → Settings → Developer settings 吊销/轮换；在此之前记为严重安全阻塞 |
| HarmonyOS 命令行工具下载 | 官方下载需华为账号 | 已有镜像方案：`huggingface.co/csukuangfj/harmonyos-commandline-tools`（SHA256 `c9a9bcba…9620` 逐字节校验，v1.0.0 CI 已验证可用） |
| Android OCR 模型许可 | ML Kit 端侧文字识别免费、模型随包分发，无需网络 | 依赖 `com.google.mlkit:text-recognition-chinese:16.0.1`；APK 体积约 50 MB |
| 模拟器集成测试 | 沙箱无 Android 模拟器；Vision Kit 亦不支持 HarmonyOS 模拟器 | 未执行；已用 OCR 测试替身覆盖流水线逻辑 |
| Android 模拟器/真机、HarmonyOS 真机运行 | 无设备 | 未验证（见 §8） |

## 7. 解除阻塞后的执行步骤（代码与工作流已就绪，无需改动）

1. 吊销旧 Token；提供安全凭据（或由用户在本机执行）。
2. `git push origin feature/final-dual-platform-release`；创建 PR → `main`（描述见 `docs/PR_DESCRIPTION_v1.1.0.md`）。
3. 将 `Android gradle assembleDebug` 加入必需检查；等待 `node-tests`、`HarmonyOS hvigor assembleHap`、`Android gradle assembleDebug` 在最新 HEAD 上全部通过。
4. 合并 PR（不强推、不跳过检查）；main 触发 `release.yml` → Tag `v1.1.0`（已存在则跳过，不覆盖）→ Published Release。
5. 重新下载 HAP 与 APK，计算 SHA256 与 `checksums.sha256` 比对，记录到本报告。

## 8. 未验证项清单

- 本轮 HarmonyOS 代码的 ArkTS 真实编译与 HAP 校验（以 CI 结果为准）。
- 模拟器 / 真机运行（两平台）：OCR 实际识别质量、EXIF 校正效果、SAF 保存、ML Kit 首次初始化行为。
- Android 仪器测试（`connectedAndroidTest`）未执行（无设备）。
- 生产签名：HAP 未签名；APK 为 debug 签名。

## 9. 残留问题说明

- P3：HarmonyOS 重新识别后撤销仅恢复网格，不回滚警告文案（不影响数据）。
- Android Lint 28 条警告（硬编码中文文案、i18n、按钮样式），无错误；不影响功能。
- 本地 APK 哈希与 CI 产物不同（调试密钥与时间戳），以 Release 校验文件为准。

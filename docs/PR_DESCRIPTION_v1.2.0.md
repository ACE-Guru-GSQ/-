# v1.2.0：成熟开源项目复用改造（RapidOCR + RapidTable，双平台）

## 改造目标

按"复用优先"策略改造 Android 端识别能力并研究 HarmonyOS ONNX 复用路径——**不重复实现已有成熟算法**，优先复用 RapidAI 生态（RapidOCR / RapidTable / RapidOcrAndroidOnnxCompose）的代码、模型与处理流程；保留现有 UI、历史、表格编辑、XLSX 导出与完全离线设计。

## 变更清单

### Android：OCR 换用 RapidOCR 成熟原生实现
- 集成 RapidAI/RapidOcrAndroidOnnxCompose 的 **OcrLibrary 0.1.0 AAR**（onnxruntime 端侧推理，PP-OCRv3 det/rec/cls 模型 + 识别字典随 APK 打包，原样引入，SHA256 构建时校验）。
- 新增最小适配层 `ocr/RapidOcrEngine.kt`：AAR 结果 → 既有 `OcrRawPage` 模型，归一化/决策/导出链路零改动。
- **删除** ML Kit 依赖与 `MlKitOcrEngine.kt`；Manifest 现为零 `<uses-permission>`（不再需要移除 ML Kit 隐式网络权限的 hack）；一致性检查禁止 ML Kit 回归。

### Android：表格结构接入 RapidTable SLANet 模型
- 模型 `models/table/ch_ppstructure_mobile_v2_SLANet.onnx`（源自 PaddleOCR PP-Structure，经 ModelScope RapidAI/RapidTable 官方分发；SHA256 与官方登记值一致，构建时校验），打入 APK assets（`noCompress "onnx"`）。
- `core/rapidtable/`：RapidTable 前处理/解码/OCR 匹配算法的忠实 Kotlin 移植（文件头保留 RapidAI/PaddlePaddle 署名；有意偏差逐条注释）。
- `PipelineController` **模型优先**：`RapidTableEngine.accept()` 门限（置信度 ≥0.9、≥34% 单元格有文本、行列 ≥1）不满足或推理异常时**诚实回退**几何算法；模型结果接入既有表格编辑与 XLSX 导出（产物即 `TableGrid`，下游零改动）。
- **差分验证**：同一合成表格图上，Kotlin 移植与 RapidTable 官方 Python 参考实现输出完全一致（3×4、首行 colspan=4、score 0.977），期望冻结为 `RapidTableModelTest`（真实模型推理测试）。

### HarmonyOS：ONNX 复用研究（不假设 Android AAR 可直接使用）
- `docs/ONNX_HARMONYOS_RESEARCH.md`：onnxruntime 无 OHOS 官方目标 → 系统内置 **MindSpore Lite** 路径；用官方 converter_lite（工具 SHA256 与华为文档一致）**实测转换全部 4 个 ONNX 模型为 `.ms`，4/4 成功**（哈希已登记，产物不入库）。
- 运行时维持 CoreVisionKit 系统端侧 OCR 与几何表格还原；MindSpore 推理留待真机验证后启用（如实标注，不预支结论）。

### 许可与署名（不得删除原作者署名）
- `licenses/THIRD_PARTY.md`：完整第三方清单（随 APK assets 分发）（OcrLibrary AAR、Clipper 6.4.2、SLANet 模型、onnxruntime、OpenCV、logger、AndroidX 等）。
- `licenses/`：Apache-2.0（许可文本与署名清单同时打入 APK assets）（RapidAI/PaddleOCR/OpenCV 等）、MIT（onnxruntime）、BSL-1.0（Clipper）全文。
- 上游 LICENSE/NOTICE 状态经 GitHub API 核实（2027-01-02）；SLANet 与 AAR 的 SHA256 由 `scripts/consistency_check.mjs` 在每次构建前校验。

### 版本与发布
- **v1.1.0 Tag/Release 已存在且不得覆盖**；本轮为实质行为变更（OCR 引擎更换 + 表格模型接入），按语义化版本发布 **v1.2.0**（两平台 versionCode 10200），`release.yml` 读 `AppScope/app.json5` 自动发布（已存在的 Tag 自动跳过）。

## 验证（本轮实际执行，不预支 CI）

| 验证项 | 结果 |
| --- | --- |
| Node 单元/集成测试（HarmonyOS 核心算法） | 85/85 通过 |
| Python XLSX 交叉验证（Node 5 + Kotlin 8 个样本） | 13/13 通过 |
| Kotlin 核心测试（含 SLANet **真模型推理**差分测试） | 96/96 通过 |
| Android 应用层测试（模型优先/异常/低分回退路径） | 14/14 通过 |
| `scripts/consistency_check.mjs`（一致性/离线/安全/第三方资产，v1.1.0 为 213 项） | 228 项全部通过 |
| Gradle 真实构建（test + assembleDebug + lint） | BUILD SUCCESSFUL，lint 0 错误，APK 约 83 MB |
| APK 验证（`ci_verify_apk.sh`） | debug 签名、包名正确、**合并清单零权限**、包内 5 个模型文件 |
| SLANet Kotlin ↔ Python 参考实现差分 | 输出一致（同图同构同分） |
| HarmonyOS ArkTS 编译 | 本 PR CI 执行（`hvigorw assembleHap`） |
| 模拟器/真机运行（两平台） | **未验证**（无设备环境，如实标注） |

合并后 `release.yml` 将自动发布 v1.2.0（HAP + APK + checksums.sha256 + 报告）。

## 文档

`licenses/THIRD_PARTY.md`（第三方署名与许可）、`docs/ONNX_HARMONYOS_RESEARCH.md`（HarmonyOS 研究）、
`docs/OCR_ENGINE.md`（双平台 OCR 选型）、`docs/RELEASE_REPORT.md` / `docs/FINAL_DELIVERY.md`（v1.2.0）、
`docs/HISTORY_ACCEPTANCE_MATRIX.md` / `.csv`（验收矩阵新增行 22–26）、`models/table/README.md`（模型来源与校验）。

🤖 Generated with [Z CLI](https://app.z.ai)

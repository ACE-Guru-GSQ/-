# 最终交付报告（FINAL_DELIVERY）— 离线表格转换器 v1.2.0 开源复用改造（双平台）

- 仓库：`ACE-Guru-GSQ/-`（唯一仓库）· PR [#5](https://github.com/ACE-Guru-GSQ/-/pull/5) 已合并（merge commit `dc903ec`，main 最新提交）· Release [v1.2.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.2.0)（Published，2027-01-02T06:56:21Z）
- 版本：`1.2.0`（HarmonyOS `versionCode 10200`，Android `versionCode 10200`）
  —— **v1.1.0 Tag/Release 已存在且未改动**（v1.0.0 / v1.1.0 均原样保留），本轮改动按语义化版本发布为 v1.2.0，由 `release.yml` 读取 `AppScope/app.json5` 的 versionName 自动发布
- 日期：2027-01-02 · 本轮为**最后一次交付**，只做开源复用改造，不扩展新功能
- 验证等级标识：**[源码检查]** · **[静态分析]** · **[Node 单元测试]** · **[Mock 接口测试]** · **[Kotlin 单元测试]** ·
  **[Python 交叉验证]** · **[Kotlin 真模型推理差分验证]** · **[ArkTS 真实编译]** · **[Gradle 真实编译]** · **[APK 结构验证]** · **[模拟器/真机运行]**

## 1. 执行摘要（10 项执行要求 → 结果）

| # | 执行要求 | 结果 |
| --- | --- | --- |
| 1 | 检查现有代码，定位 OCR / 表格结构 / 预处理实现 | 完成：HarmonyOS OCR=`entry/src/main/ets/service/OcrService.ets`（CoreVisionKit）、表格=`core/table/TableStructureEngine.ets`、预处理=`service/ImagePreprocessor.ets`；Android OCR=`ocr/`（原 ML Kit 适配）、表格=`core/table/TableStructureEngine.kt`、预处理=`image/BitmapPreprocessor.kt` |
| 2 | 不重复实现成熟算法，优先复用 RapidOCR/RapidTable/RapidOcrAndroidOnnxCompose | 完成：Android OCR 直接集成 OcrLibrary AAR（零算法移植）；表格结构复用 SLANet 模型 + RapidTable 前后处理算法（唯一移植部分，其余全部复用或沿用既有实现） |
| 3 | Android 优先集成 RapidOCR 成熟原生实现 | 完成：`RapidOcrEngine.kt` 包装 `com.benjaminwan.ocrlibrary.OcrEngine.detect()`；ML Kit 依赖与 `MlKitOcrEngine.kt` 已删除，一致性检查禁止回归 |
| 4 | HarmonyOS 研究 ONNX 模型复用与原生推理接口，不假设 Android AAR 可直接用于 HarmonyOS | 完成：`docs/ONNX_HARMONYOS_RESEARCH.md`——onnxruntime 官方无 OHOS 目标；MindSpore Lite 为系统内置路径；**4 个 ONNX→.ms 模型转换实测全部成功**（工具 SHA256 与官方一致，产物哈希登记）；未把 Android AAR 用于 HarmonyOS |
| 5 | RapidTable 复用表格结构模型与核心算法，接入现有表格编辑与 XLSX 导出 | 完成：模型入 `models/table/`（SHA256=RapidTable 官方登记值）；`core/rapidtable/` 移植前后处理；`PipelineController` 模型优先 + `accept()` 门限 + 几何回退；产物为既有 `TableGrid`，编辑/XLSX 导出零改动 |
| 6 | 保留现有 UI、历史、表格编辑、XLSX 导出与离线设计 | 完成：UI/历史/编辑/导出代码未改动；HarmonyOS 端运行时零改动；两平台仍零权限、零网络 |
| 7 | 检查第三方许可，保留版权声明/许可证/NOTICE，不删原作者署名 | 完成：`licenses/THIRD_PARTY.md`（完整署名清单）+ `licenses/*.txt`（Apache-2.0 / MIT / BSL-1.0 全文），均**打入 APK assets** 随二进制分发；上游 NOTICE 状态经 GitHub API 核实；模型/AAR SHA256 构建时校验；Kotlin 移植文件头保留 RapidAI/PaddlePaddle 来源声明 |
| 8 | 分别验证 Android 与 HarmonyOS 的构建、离线 OCR、表格结构、XLSX 导出 | 完成（沙箱内可验证的全部，见 §2）：Android Gradle 真实构建 + 97/97、14/14 测试 + APK 验证（零权限、5 个模型文件在包内）；HarmonyOS Node 85/85 + 类型检查 + 228 项一致性 + ArkTS 编译交 CI；XLSX 两平台均经独立 Python 验证器。**真机运行两平台均未验证**（无设备，如实标注） |
| 9 | 无法直接复用部分用最小适配层，不重写整个应用 | 完成：适配层仅 3 个文件（`RapidOcrEngine.kt` 适配 OcrLibrary、`App.kt` 装配、`PipelineController.kt` 增加 1 个可选回调）；既有 `OcrRawPage`/`TableGrid` 模型不变 |
| 10 | 完成双平台 CI、PR、合并与 Release | 完成：PR [#5](https://github.com/ACE-Guru-GSQ/-/pull/5) 三项必需检查在头提交 `e6b23cd` 全部通过后合并（merge commit `dc903ec`）；`release.yml` 自动发布 [Release v1.2.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.2.0)（HAP + APK + checksums.sha256 + 报告，Published 非 Draft）；产物下载复验 SHA256 全部 OK（见 §2/§7） |

## 2. 测试结果（本轮本地实际执行）

| 项目 | 数量 | 结果 | 等级 |
| --- | --- | --- | --- |
| Node 单元/集成测试（`node tests/run.mjs`） | 85 项 | 85/85 通过 | Node 单元测试 / Mock 接口测试 |
| 独立 Python XLSX 交叉验证（Node 样本） | 5 个文件 | 5/5 通过 | Python 交叉验证 |
| 独立 Python XLSX 交叉验证（Kotlin 样本） | 8 个文件 | 8/8 通过 | Python 交叉验证 |
| Kotlin 核心单元测试（`android/core`，含 `RapidTableCoreTest` 算法测试与 `RapidTableModelTest` **SLANet 真模型推理**） | 96 项 | 96/96 通过 | Kotlin 单元测试 + 真模型推理 |
| Android 应用层单元测试（`android/app`，模型优先/异常回退/低分回退） | 14 项 | 14/14 通过 | Mock 接口测试 |
| SLANet Kotlin ↔ Python 参考实现差分验证 | 同一合成表格图（800×680） | 输出一致（3 行 × 4 列、首行 colspan=4、score 0.977），期望已冻结进 `RapidTableModelTest` | Kotlin 真模型推理差分验证 |
| 设备层 TypeScript 严格类型检查 | 23 个模块 | 通过 | 静态分析 |
| 一致性 / 离线 / 安全 / 第三方资产扫描（`scripts/consistency_check.mjs`） | 228 项（v1.1.0 为 213 项） | 通过 | 静态分析 |
| Android 真实编译 `./gradlew :core:test :app:testDebugUnitTest assembleDebug lint` | 本地 + CI | BUILD SUCCESSFUL；正式 APK 86,547,567 字节（约 82.5 MiB）；lint 0 错误 | Gradle 真实编译 |
| APK 验证（`scripts/ci_verify_apk.sh`） | 非空 / debug 签名 / 包名 / **合并清单零权限（无 INTERNET）** / SHA256 / 包内 5 个模型文件与 4 个许可署名文件 | 通过 | APK 结构验证 |
| HarmonyOS ArkTS 编译 | CI（`hvigorw assembleHap`，run 53261849684 / 53262410775） | CompileArkTS + PackageHap 成功；HAP 结构校验通过 | ArkTS 真实编译 |

APK 内模型资产（`ci_verify_apk.sh` + zip 清单核验）：`ch_ppstructure_mobile_v2_SLANet.onnx`（表格结构）+
`ch_PP-OCRv3_det_infer.onnx`、`ch_PP-OCRv3_rec_infer.onnx`、`ch_ppocr_mobile_v2.0_cls_infer.onnx`（RapidOCR，AAR assets）+
`ppocr_keys_v1.txt`（识别字典）+ `Apache-2.0.txt` / `MIT.txt` / `BSL-1.0.txt` / `THIRD_PARTY.md`（许可与署名，随包分发）——
全部离线端侧，无任何网络代码路径。

### 正式发布产物（Release v1.2.0，由 main `dc903ec` 的 GitHub Actions 构建）

| 产物 | 大小 | SHA256 | 签名状态 | 下载后复验 |
| --- | --- | --- | --- | --- |
| `offline-table-converter-v1.2.0-android-debug.apk` | 86,547,567 字节 | `7df1f0ae4d3add64a00c184128c91c074a3cce6af273d7e942507bc3fc84355b` | **Debug 签名**（Android Debug 证书，非生产签名） | `sha256sum -c checksums.sha256` OK；zip 清单含 8 个原生库（arm64-v8a/armeabi-v7a）、5 个模型/字典资产与许可署名文件；合并清单零权限 |
| `offline-table-converter-v1.2.0-harmonyos-debug-unsigned.hap` | 795,604 字节 | `652f39c9be059f28f63471812426864b56ced4ea89030e17f69115195c77353e` | **未签名**（debug 构建） | `sha256sum -c checksums.sha256` OK；ZIP CRC 全量校验通过；`requestPermissions: []` |

Release：[v1.2.0](https://github.com/ACE-Guru-GSQ/-/releases/tag/v1.2.0)（Published，非 Draft）；附 `checksums.sha256`、
`DELIVERY_REPORT.md`、`RELEASE_REPORT.md`。Tag `v1.2.0` 为 annotated tag → `dc903ec`；`v1.1.0`、`v1.0.0` 未改动。

## 3. 开源复用明细

| 来源项目（许可证） | 复用内容 | 本项目位置 | 复用方式 |
| --- | --- | --- | --- |
| **RapidAI/RapidOcrAndroidOnnxCompose**（Apache-2.0，原作者 Benjamin Wan） | `OcrLibrary-0.1.0-release.aar`：onnxruntime OCR 引擎 + PP-OCRv3 det/rec/cls 模型 + 识别字典 | `android/app/libs/`（SHA256 `4c8e966f…8633`，构建时校验） | 原样二进制复用，`RapidOcrEngine.kt` 适配（~60 行） |
| **RapidAI/RapidOCR**（Apache-2.0） | 检测/识别流程与默认参数 | 经 OcrLibrary 间接复用 | 参数与流程对齐（boxScoreThresh 0.5 / boxThresh 0.3 / unClipRatio 1.6） |
| **RapidAI/RapidTable**（Apache-2.0） | `ch_ppstructure_mobile_v2_SLANet.onnx` 模型 + 前处理 / 解码 / 匹配算法 | 模型 `models/table/`（SHA256=官方登记值 `ddfc6c97…85e3`）；算法 `shared/（v2.0 前位于 android/core/）.../rapidtable/`（TablePreprocess / TableStructureDecode / RapidTableEngine） | 模型原样复用；算法为忠实 Kotlin 移植（Python→Kotlin，批=1），文件头保留来源与作者，两处有意偏差在注释中说明 |
| **PaddlePaddle/PaddleOCR PP-Structure**（Apache-2.0） | 上述模型的原始训练来源 | 署名记录于 `licenses/THIRD_PARTY.md` | 模型溯源声明 |
| **MindSpore Lite**（Apache-2.0） | converter_lite 工具（ONNX→.ms） | 仅研究验证，产物不入库 | 转换实证（4/4 成功） |

**最小适配层**（需求 9）：`RapidOcrEngine.kt`（AAR 结果 → 既有 `OcrRawPage`）、`App.kt`（assets 加载 OrtSession）、`PipelineController.kt`（新增 1 个可选 `tableEngine` 回调，模型优先 + 回退）。归一化、决策、编辑、历史、导出全部沿用既有实现。

## 4. 许可与署名（需求 7）

- 完整清单：`licenses/THIRD_PARTY.md`（随 APK assets 分发）；许可文本：`licenses/Apache-2.0.txt`、`licenses/MIT.txt`、`licenses/BSL-1.0.txt`。
- 2027-01-02 经 GitHub API 核实：RapidOCR / RapidTable / RapidOcrAndroidOnnxCompose / PaddleOCR 均为 Apache-2.0，仓库仅含 LICENSE、无 NOTICE 文件；`de.lighti:Clipper:6.4.2`（AAR 内 jar）为 Boost Software License 1.0（lightbringer/clipper-java，Angus Johnson Clipper 的 Java 移植）。
- 构建时强制校验（`scripts/consistency_check.mjs` §11b）：SLANet 与 AAR 的 SHA256、三个许可文件存在性与关键内容、`THIRD_PARTY.md` 与研究文档存在。
- 所有原作者署名显式保留；未修改任何上游二进制。

## 5. HarmonyOS ONNX 复用研究结论（需求 4）

见 `docs/ONNX_HARMONYOS_RESEARCH.md`。要点：onnxruntime 官方构建目标无 HarmonyOS/OHOS；Android AAR 不可用于
HarmonyOS（本轮未做此假设）；系统内置 **MindSpore Lite** 提供 ONNX→`.ms` 转换与 `@kit.MindSporeLiteKit` ArkTS 推理接口；
本轮用官方 converter_lite（工具包 SHA256 与华为官方文档登记值一致）实测转换本项目全部 4 个 ONNX 模型，**4/4 成功**
（SLANet `.ms` 7,640,976 B、det 2,338,416 B、rec 10,578,488 B、cls 540,888 B，SHA256 均已登记）。
**端侧推理未接入 v1.2.0**：推理代码与模型精度必须真机验证，而沙箱与 CI 均无 HarmonyOS 设备，按"未验证不得声称已验证"规则如实留待后续。

## 6. 版本号说明

用户要求"完成 v1.1.0 Release"，但 **v1.1.0 Tag 与 Release 已于上一轮发布**（规则：不得覆盖旧 Tag）。
本轮为 Android OCR 引擎更换 + 表格结构模型接入（行为与包体均有实质变化），按语义化版本以 **v1.2.0** 发布：
`release.yml` 的版本唯一来源是 `AppScope/app.json5`（现为 1.2.0），对已存在的 Tag 自动跳过、对 v1.2.0 新建 Tag 与 Release。

## 7. CI 与发布流程（实际执行记录）

| 步骤 | 结果 |
| --- | --- |
| `feature/rapid-integration` 推送（2 个提交：`9c75ed6` 代码与合规、`e6b23cd` 文档）+ PR [#5](https://github.com/ACE-Guru-GSQ/-/pull/5) → main | 完成 |
| 必需检查 3 项（PR 头 `e6b23cd`，全部通过后合并） | node-tests [53261849711](https://github.com/ACE-Guru-GSQ/-/actions/runs/53261849711) ✔；HarmonyOS hvigor assembleHap [53261849684](https://github.com/ACE-Guru-GSQ/-/actions/runs/53261849684) ✔；Android gradle assembleDebug [53261849718](https://github.com/ACE-Guru-GSQ/-/actions/runs/53261849718) ✔ |
| 合并 → main `dc903ec`（merge commit）触发 CI 与 `release.yml` | node-tests [53262410727](https://github.com/ACE-Guru-GSQ/-/actions/runs/53262410727) ✔；HarmonyOS [53262410775](https://github.com/ACE-Guru-GSQ/-/actions/runs/53262410775) ✔；Android [53262410726](https://github.com/ACE-Guru-GSQ/-/actions/runs/53262410726) ✔ |
| release.yml：双平台真实构建 + HAP/APK 验证 + Python XLSX 验证 + checksums → annotated Tag `v1.2.0` → Published Release | run [53262410758](https://github.com/ACE-Guru-GSQ/-/actions/runs/53262410758) ✔（18/18 步骤成功，含"发布结果确认"断言非 Draft、HAP/APK/checksums 资产齐全） |
| 产物下载复验（`sha256sum -c checksums.sha256`） | HAP、APK 均 OK；HAP ZIP CRC 全量通过、`requestPermissions: []`；APK 含模型与许可署名资产、合并清单零权限 |

## 8. 未验证项清单（如实标注）

- 模拟器 / 真机运行（两平台）：RapidOCR 实际识别质量、SLANet 表格结构还原效果、模型推理耗时与内存、EXIF 校正、SAF 保存。
- HarmonyOS MindSpore `.ms` 端侧推理：仅完成模型转换实证，未在设备上运行。
- Android 仪器测试（`connectedAndroidTest`）未执行（无设备）。
- 生产签名：HAP 未签名；APK 为 debug 签名。

## 9. 残留问题说明

- RapidTable 模型对无框/复杂表格的结构还原质量取决于模型能力：`accept()` 门限（结构置信度 ≥0.9 且 ≥34% 单元格有文本）不满足时自动回退几何算法并在编辑页提示，不会静默输出坏结构。
- Android Lint 仅警告级遗留（硬编码中文文案、i18n），0 错误。
- 无遗留 P0/P1。

🤖 Generated with [Z CLI](https://app.z.ai)

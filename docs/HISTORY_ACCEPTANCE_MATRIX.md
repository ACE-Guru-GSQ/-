# 历史任务验收矩阵（HISTORY_ACCEPTANCE_MATRIX）

> 覆盖从项目创建（v1.0.0 需求）到 v1.1.0 双平台交付的全部承诺功能。
> 验证等级：**[源码检查]** · **[静态分析]** · **[Node 单元测试]** · **[Mock 接口测试]**（OCR 测试替身）· **[Kotlin 单元测试]** ·
> **[Python 交叉验证]** · **[ArkTS 真实编译]** · **[Gradle 真实编译]** · **[HAP/APK 结构验证]** · **[模拟器/真机运行]**
> 本文件同时提供 CSV 版本：`docs/HISTORY_ACCEPTANCE_MATRIX.csv`。

## 一、任务-实现-测试-验收矩阵

| 序号 | 功能/任务 | 实现位置（HarmonyOS） | 实现位置（Android） | 测试路径 | 验证状态 | 最终结论 |
|---:|---|---|---|---|---|---|
| 1 | 相册多选导入（系统选择器，无权限） | `service/PhotoImportService.ets` | `ui/MainActivity.kt`（`PickMultipleVisualMedia`） | 源码检查；CI 编译 | 源码检查 / 编译 | 通过（运行未验证） |
| 2 | 拍照导入（系统相机，无权限） | `service/CameraImportService.ets` | `ui/MainActivity.kt`（`ACTION_IMAGE_CAPTURE` + FileProvider） | 源码检查；CI 编译 | 源码检查 / 编译 | 通过（运行未验证） |
| 3 | 图像预处理（限幅、EXIF 8 向、去斜、灰度、Otsu、线检测） | `service/ImagePreprocessor.ets` + `core/image/ImageAlgorithms.ets` | `image/BitmapPreprocessor.kt` + `core/image/ImageAlgorithms.kt` | `tests/unit/ImageAlgorithms.test.ts`（10）；`ImageAlgorithmsTest.kt` | Node / Kotlin 单元测试 | 通过 |
| 4 | 本地 OCR（端侧，无网络） | `service/OcrService.ets`（CoreVisionKit，init/release） | `ocr/MlKitOcrEngine.kt`（ML Kit 中文模型，随 APK 打包） | `OcrResultNormalizer.test.ts`（13）；`OcrResultNormalizerTest.kt` | Mock 接口测试 | 通过（真机识别质量未验证） |
| 5 | 有框表格还原 | `core/table/TableStructureEngine.ets` | `core/table/TableStructureEngine.kt` | `TableStructureEngine.test.ts`（8）；`OcrE2E.test.ts`；`TableStructureEngineTest.kt`、`OcrE2eTest.kt` | Node / Kotlin 单元测试 | 通过 |
| 6 | 无框表格还原（列归属） | 同上 `buildFromFlow` | 同上 | 同上；`Pipeline.test.ts` | Node / Kotlin 单元测试 | 通过 |
| 7 | 无坐标诚实降级（不伪造结构） | `core/ocr/RecognitionLogic.ets` | `core/ocr/RecognitionLogic.kt`、`pipeline/PipelineController.kt` | `RecognitionLogic.test.ts`（10）；`RecognitionLogicTest.kt`、`PipelineTest.kt`（无坐标降级） | Mock 接口测试 | 通过 |
| 8 | 一图多表堆叠 | `core/ocr/RecognitionLogic.ets` | `core/ocr/RecognitionLogic.kt` | `RecognitionLogic.test.ts` | Node / Kotlin 单元测试 | 通过 |
| 9 | 可编辑网格（编辑/增删/合并拆分/表头/撤销恢复） | `core/table/EditOps.ets`、`pages/TableEdit.ets` | `core/table/EditOps.kt`、`ui/EditActivity.kt`、`ui/TableGridView.kt` | `EditOps.test.ts`（9）；`EditOpsTest.kt` | Node / Kotlin 单元测试（UI 运行未验证） | 通过 |
| 10 | 真实 XLSX（OOXML）生成 | `core/xlsx/XlsxWriter.ets` | `core/xlsx/XlsxWriter.kt` | `XlsxWriter.test.ts`（6）、`XlsxRobustness.test.ts`（6）；`XlsxWriterTest.kt`、`XlsxRobustnessTest.kt` + `scripts/verify_xlsx.py` | Node / Kotlin 单元测试 + Python 交叉验证 | 通过 |
| 11 | 三种导出方式 + 保存到用户位置 + 应用内副本 | `core/table/MultiImagePlanner.ets`、`service/ExportService.ets` | `core/table/MultiImagePlanner.kt`、`export/ExportService.kt`、`ui/EditActivity.kt`（SAF） | `Pipeline.test.ts`；`MultiImagePlannerTest.kt` | Node / Kotlin 单元测试 | 通过 |
| 12 | 历史记录（保存/列表/读取/删除/清空/重新识别/残留清理） | `service/HistoryStore.ets`、`core/history/HistoryCodec.ets` | `history/HistoryStore.kt`、`core/history/HistoryCodec.kt` | `HistoryCodec.test.ts`（7）；`HistoryCodecTest.kt`、`HistoryStoreTest.kt`、`PipelineTest.kt` | Node / Kotlin 单元测试 | 通过 |
| 13 | 本地文件管理（导出副本） | `pages/Files.ets` | `ui/FilesActivity.kt` | 源码检查 | 源码检查 | 通过（运行未验证） |
| 14 | 设置（清空历史 / 释放原图） | `pages/Settings.ets` | `ui/SettingsActivity.kt` | 源码检查；`HistoryStoreTest.kt`（clearSources/delete） | 源码检查 / Kotlin 单元测试 | 通过 |
| 15 | Material Design 3 主题（深浅色） | `common/Theme.ets`、`common/UiKit.ets` | `res/values/themes.xml`（Material3 DayNight） | 源码检查 | 源码检查 | 通过（运行未验证） |
| 16 | 完全离线与隐私（零权限、零网络、无遥测、数据本地） | `module.json5`（requestPermissions=[]） | `AndroidManifest.xml`（无 uses-permission） | `scripts/consistency_check.mjs`（213 项）；`scripts/ci_verify_apk.sh`（无 INTERNET）；密钥扫描 | 静态分析 | 通过 |
| 17 | 自动化测试（算法 33 项 + 新增） | `tests/**`（85 项 Node） | `android/core/src/test`、`android/app/src/test`（JUnit4） | CI：`node tests/run.mjs`、`gradlew test` | Node / Kotlin 单元测试 | 通过 |
| 18 | CI：HarmonyOS 真实编译 + HAP 验证 | `.github/workflows/harmonyos-build.yml` | — | v1.1.0 CI 通过（run 53248656167 / 53249129874） | ArkTS 真实编译 + HAP 结构验证 | 通过 |
| 19 | CI：Android 真实编译 + APK 验证 | — | `.github/workflows/android-build.yml`、`scripts/ci_verify_apk.sh` | v1.1.0 CI 通过（run 53248656210 / 53249129910） | Gradle 真实编译 + APK 结构验证 | 通过 |
| 20 | PR 合并 → 双平台 Release v1.1.0 + SHA256 复验 | `.github/workflows/release.yml` | 同左 | PR #3 已合并（16efda6）；Release v1.1.0 已发布并复验 SHA256 | — | 通过 |
| 21 | 分支保护（必需检查含 Android） | GitHub 设置 | 同左 | 必需检查 3 项（含 Android） | — | 通过 |

## 二、v1.0.0 遗留缺陷复核（本轮修复）

| 级别 | 缺陷 | 修复提交 | 验证 |
|---|---|---|---|
| P0 | OCR 引擎未 init；坐标仅在词级导致有框/无框还原从未启用 | `c5737e8` | `OcrResultNormalizer.test.ts`、`RecognitionLogic.test.ts`、consistency §9 |
| P1 | 导出多一空行；EXIF 8 向映射；工作表名约束；1900 日期；返回按钮空函数；合并格错位；历史存储路径穿越 | `c5737e8`、`1090e6a` | 对应单元测试 |
| P1 | 索引损坏时启动清理清空历史（审计轮引入，二次审查发现） | `1090e6a` | `HistoryStoreTest.kt`（corruptIndexIsRebuiltFromMetaNotDeleted） |

## 三、安全与数据检查清单

| 检查项 | HarmonyOS | Android | 证据 |
|---|---|---|---|
| 无 INTERNET 权限 | ✔ requestPermissions=[] | ✔ Manifest 无 uses-permission | `consistency_check.mjs`；`aapt2 dump badging`（CI） |
| 无网络访问代码 | ✔ | ✔ 无 HttpURLConnection/OkHttp | 网络 API 扫描；Manifest |
| 无遥测 / 崩溃上报 | ✔ | ✔ | 依赖清单：androidx + material + exifinterface + mlkit |
| 用户数据本地存储 | ✔ filesDir | ✔ filesDir（私有） | `HistoryStore` |
| OCR 端侧执行 | ✔ CoreVisionKit | ✔ ML Kit 模型随 APK 打包 | 依赖 `text-recognition-chinese`（bundled） |
| 无第三方运行时依赖（HarmonyOS） | ✔ dependencies={} | —（Android 使用 AndroidX/ML Kit，均为本地库） | `oh-package.json5` |
| 无 Token / 私钥入库 | ✔ | ✔ | 密钥扫描无发现 |

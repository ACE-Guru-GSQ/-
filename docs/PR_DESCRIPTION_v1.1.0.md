# PR 描述：最终质量审计与双平台交付（v1.0.0 → v1.1.0）

> 已用于 PR [#3](https://github.com/ACE-Guru-GSQ/-/pull/3)，于 2027-01-02 合并（merge commit `16efda6`）；三项必需检查在 HEAD `2eb3c3a` 上通过。

## 概要

本 PR 为项目的**最后一轮交付**：HarmonyOS 质量审计修复 + **新增 Android 平台（Kotlin + Gradle，ML Kit 端侧 OCR，零权限）** + 双平台 CI 与发布流程。质量审计部分：对 v1.0.0 全部历史任务重新验收、全项目代码审查、安全/隐私/离线审计、
补强自动化测试并自主修复发现的全部 P0/P1 与合理的 P2/P3。不新增功能、不规划下一阶段。
版本 `1.0.0 → 1.1.0`（versionCode `10000 → 10100`）。完整报告见 `FINAL_AUDIT_REPORT.md`。

## 历史任务验收矩阵（摘要，详见报告 A 节）

20 项历史任务逐项给出源码位置与本轮证据；本轮实际达到的验证等级：
源码检查 / 静态分析 / Node 单元测试 / Mock 接口测试（OCR 测试替身）/ Python 交叉验证。
**ArkTS 真实编译、HAP 结构验证（本轮产物）、模拟器与真机运行：本 PR 合并前以 CI 结果为准，运行类未验证。**

## 修复清单（详见报告 C 节）

- **P0** OCR 引擎从未 `init()`（官方要求，否则 1001400001）；坐标仅在词级导致有框/无框还原从未启用 → 新增 `OcrResultNormalizer`、`ensureInitialized/releaseEngine`
- **P1** 识别决策统一到 `RecognitionLogic`；导出每表多一空行；EXIF `Left-bottom/8` 映射错误；Otsu/binarize 约定不一致；线检测以整图为基准漏检；工作表名约束（大小写去重、31 字符、引号、保留名）；1900 日期序列值；返回按钮空函数；失败图显示为完成；合并单元格错位；历史存储 ID 校验与数据修复
- **P2/P3** 取消清理、缩略图/原图随任务删除、单次保存弹窗、CREATE 标志、进度显示、最近记录刷新、NaN/Infinity、超长文本、死代码、styles.xml 顺序/theme/pane

## 新增（Android）
- `android/core`：HarmonyOS core 算法的 Kotlin 移植（88 项 JUnit，TS↔Kotlin 差分 0 不一致，XLSX XML 与 HarmonyOS 逐字节一致）
- `android/app`：相册/拍照导入、ML Kit 中文模型随包端侧 OCR、编辑网格、历史、SAF 导出（11 项 JUnit，含 OCR 测试替身）
- Manifest 不申请任何权限，显式移除依赖隐式合并的 INTERNET；APK 经 apksigner / 包名 / 无网络权限校验
- CI：新增 `Android gradle assembleDebug` 必需检查；发布附带 HAP + APK + `checksums.sha256`

## 二次独立审查

独立只读审查报告 16 项发现（1 项 P1：索引损坏时启动清理可能清空历史；6 项 P2），已全部核实并修复（提交 `1090e6a`），1 项不影响数据的 P3 文案问题记入未处理项。

## 优化

- 图像算法与识别决策纯模块化（可在 Node 中真实测试，"测试的就是交付的"）
- 任务目录自包含 + 两阶段任务 + 启动清理孤立目录
- 导出：一次弹窗保存全部工作簿

## 新增测试（33 → 85 项）

`OcrResultNormalizer`(13) · `RecognitionLogic`(10) · `ImageAlgorithms`(10，合成栅格) · `HistoryCodec`(7) ·
`XlsxRobustness`(6) · `OcrE2E`(2) · `XlsxWriter`/`ValueParser` 回归补充；独立 Python 验证器新增 OOXML 规则与数值/合并读回比对；
新增设备层 TypeScript 严格静态检查；`consistency_check` 173 → 200 项（含 CI 不变量）。

## 未验证事项

1. 本 PR 的 ArkTS 真实编译与 HAP 结构验证：以本 PR 的 `HarmonyOS hvigor assembleHap` 结果为准
2. 模拟器/真机运行、Vision Kit 实际行为、EXIF 校正效果、保存选择器多文件行为
3. 曾暴露的旧 GitHub Token 仍未吊销（安全提醒，与本 PR 无关但需处理）

## 合并后

`main` 触发 `release.yml`：读取 `AppScope/app.json5` 的 `1.1.0` → 真实编译 → HAP 校验 → SHA256 → 唯一 Tag `v1.1.0` → Published Release（不覆盖 `v1.0.0`）。

## 构建要求

与 v1.0.0 相同：commandline-tools-linux-x64 5.0.5.200（SHA256 逐字节校验）、hvigor 5.10.3、JDK 17、
`hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon`；无需任何凭据或签名。

🤖 Generated with [Z CLI](https://app.z.ai)

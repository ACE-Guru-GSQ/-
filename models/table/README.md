# 端侧模型与二进制依赖说明

## models/table/ch_ppstructure_mobile_v2_SLANet.onnx

- 用途：表格结构识别（HTML token 序列 + 单元格坐标回归），输入 1×3×488×488（BGR，ImageNet 归一化）。
- 来源：ModelScope `RapidAI/RapidTable` v2.0.0（https://www.modelscope.cn/models/RapidAI/RapidTable/resolve/v2.0.0/ch_ppstructure_mobile_v2_SLANet.onnx）。
- 官方登记 SHA256：`ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3`（本仓库文件与之一致，下载后已校验）。
- 许可：Apache-2.0。模型源自 PaddleOCR / PP-Structure（PaddlePaddle，Apache-2.0）。
- 前后处理（预处理、解码、逻辑坐标、OCR 匹配）移植自 RapidAI/RapidTable（Apache-2.0）的 Python 实现，
  Kotlin 移植位于 `android/core/src/main/kotlin/com/oitx/tableconverter/core/rapidtable/`，保留原作者署名。

## android/app/libs/OcrLibrary-0.1.0-release.aar

- 用途：Android 端侧 OCR（检测 + 方向分类 + 识别，onnxruntime 推理）。
- 来源：GitHub Release `RapidAI/RapidOcrAndroidOnnxCompose` 0.1.0（Apache-2.0），内含 PP-OCRv3 det/cls/rec onnx 模型与词表。
- SHA256：`4c8e966f398c31d729d72b11c6b11c58d4aa70c245ad1edfc3bf9ea26658b633`（`scripts/consistency_check.mjs` 构建时校验）。
- 运行时依赖（由 Gradle 从 Maven Central 解析）：`com.microsoft.onnxruntime:onnxruntime-android`（MIT）、
  `org.opencv:opencv`（Apache-2.0）、`com.orhanobut:logger`（Apache-2.0）。
- 内嵌第三方：`libs/Clipper-6.4.2.jar`（`de.lighti:Clipper`，Boost Software License 1.0，见 `licenses/BSL-1.0.txt`）。

完整第三方清单见 `licenses/THIRD_PARTY.md`（随 APK assets 分发），许可文本见 `licenses/*.txt`。

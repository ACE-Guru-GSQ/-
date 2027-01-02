# 离线表格转换器 v1.2.0 — 发布说明（HarmonyOS + Android）

把相册或拍照得到的表格图片**完全离线**转换为可编辑的 Excel（.xlsx）。不联网、不申请任何权限，文字识别在本机完成，所有数据仅保存在应用私有目录。

## 本版改造：成熟开源项目复用策略

v1.2.0 是"复用优先"改造版——不重复造轮子，优先复用 RapidAI 生态的成熟开源实现：

- **Android OCR 换用 RapidOCR**（替代 v1.1.0 的 ML Kit）：直接集成 RapidAI/RapidOcrAndroidOnnxCompose 的
  OcrLibrary AAR（onnxruntime 端侧推理，PP-OCRv3 检测/方向/识别模型随 APK 打包），不再自行维护移植的 OCR 算法。
- **表格结构识别接入 RapidTable SLANet 模型**：`ch_ppstructure_mobile_v2_SLANet.onnx`（PaddleOCR PP-Structure 系，
  Apache-2.0）随 APK 打包，前后处理算法移植自 RapidTable 并与官方 Python 参考实现做过**差分验证**；
  模型结果经置信度门限检验后接入既有表格编辑与 XLSX 导出链路，低置信度时**诚实回退**几何算法，不静默输出低质量结构。
- **HarmonyOS 端 ONNX 复用研究完成**：实证 ONNX→MindSpore Lite `.ms` 全部 4 个模型转换成功
  （`docs/ONNX_HARMONYOS_RESEARCH.md`）；运行时继续使用系统 CoreVisionKit 端侧 OCR（零权限、零包体增量），
  MindSpore 推理路径待真机验证后再上线（如实标注，不预支结论）。
- **UI、历史记录、表格编辑、XLSX 导出与完全离线设计全部保留**；Android 包仍**零权限**（合并清单无任何 `<uses-permission>`）。
- **第三方许可与署名**：完整清单见 `licenses/THIRD_PARTY.md`（Apache-2.0 / MIT / BSL-1.0），许可文本与署名清单随仓库 `licenses/` 分发并**打入 APK assets**，保留全部原作者署名。

## 版本与环境

| 项 | HarmonyOS | Android |
| --- | --- | --- |
| 版本 | 1.2.0（versionCode 10200） | 1.2.0（versionCode 10200） |
| 产物 | `offline-table-converter-v1.2.0-harmonyos-debug-unsigned.hap` | `offline-table-converter-v1.2.0-android-debug.apk` |
| 构建 | commandline-tools 5.0.5.200 / hvigor 5.10.3 / JDK 17，`hvigorw assembleHap` | Gradle 8.7 / AGP 8.5.2 / Kotlin 1.9.24 / JDK 17，`gradlew assembleDebug` |
| 最低系统 | HarmonyOS NEXT（API 12） | Android 7.0（API 24；arm64-v8a / armeabi-v7a） |
| 签名状态 | **未签名（debug 构建）**：安装真机需在 DevEco Studio 配置调试签名 | **Debug 签名**（CI 自动生成的调试密钥）：可直接安装，非生产签名 |
| OCR | CoreVisionKit 端侧文字识别（系统服务） | **RapidOCR**（OcrLibrary + onnxruntime，PP-OCRv3 模型随 APK 打包） |
| 表格结构 | 几何算法（线检测 + 文本流） | **RapidTable SLANet 模型优先**，置信度门限 + 几何回退 |
| 权限 | 无（`requestPermissions: []`） | 无（Manifest 零 `<uses-permission>`，合并清单无任何权限） |

## 安装与使用

### Android
1. 下载 `offline-table-converter-v1.2.0-android-debug.apk` 与 `checksums.sha256`，校验：`sha256sum -c checksums.sha256`。
2. 将 APK 传到手机，点击安装，按系统提示允许"安装未知来源应用"（安装来源，不是应用权限）。
3. 打开应用 → "选择图片"或"拍照" → 自动识别 → 在编辑页核对/修改 → "导出 Excel" → 选择保存位置。
4. 历史记录、本地文件（导出副本）、设置（清空历史/释放原图）均可离线使用。

### HarmonyOS
1. 下载 HAP 与 `checksums.sha256` 并校验。
2. DevEco Studio 打开源码（main 分支），配置调试签名后构建签名包安装；或用 hdc 安装未签名包到官方模拟器验证。

## 已知问题与限制

- 真机/模拟器运行尚未验证（无设备环境），识别质量因图片清晰度而异；无框表格的列归属可能需要手动核对，编辑页会给出提示。
- 系统不提供文字坐标时会降级为单列并提示。
- Android 安装包约 83 MB（含 RapidOCR PP-OCRv3 模型 + SLANet 表格结构模型 + OpenCV/onnxruntime 运行时）。
- RapidTable 模型输出的结构在编辑页标注整体置信度；低于门限时自动使用几何算法并提示。
- HAP 未签名，不能直接安装到普通真机。

🤖 Generated with [Z CLI](https://app.z.ai)

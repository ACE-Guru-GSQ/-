# OCR 引擎（OCR_ENGINE）

## 一、选型

| 平台 | 引擎 | 结论 |
| --- | --- | --- |
| **HarmonyOS** | **CoreVisionKit textRecognition（系统端侧）** | **v1.2.0 沿用**。系统服务本地推理；应用零权限、零内置模型、包体最小 |
| **Android** | **RapidOCR（onnxruntime 端侧）** | **v1.2.0 采用**（替代 v1.1.0 的 ML Kit）。复用 RapidAI 生态成熟原生实现：RapidOcrAndroidOnnxCompose 的 OcrLibrary AAR + PP-OCRv3 det/rec/cls 模型随 APK 打包，不自行移植 OCR 算法 |
| HarmonyOS（后续） | PP-OCR / SLANet 经 MindSpore Lite | 研究完成（ONNX→.ms 转换已实证），未上线——见 [ONNX_HARMONYOS_RESEARCH.md](ONNX_HARMONYOS_RESEARCH.md) |
| Tesseract | — | 备选：中文效果与速度不如 PP-OCR，许可证兼容，暂不采用 |

选择理由：HarmonyOS 系统端侧能力零权限（连 INTERNET 都没有）且识别由系统服务
在本机执行；Android 端 RapidOCR 与 PP-OCR 同属开源生态、许可证清晰（Apache-2.0，
署名见 [THIRD_PARTY.md](../licenses/THIRD_PARTY.md)）；两平台均以适配器隔离（`OcrService` /
`OcrEngine` 接口）——任何时刻可替换引擎而不动结构算法。

## 二、适配层设计（OcrService.ets + core/ocr/OcrResultNormalizer.ets）

- 输入：预处理后的 RGBA_8888 PixelMap（识别完成前保持存活）。
- **引擎生命周期（官方文档，API 12+）**：`recognizeText` 之前必须 `await textRecognition.init()`，
  否则返回错误 1001400001；用完后 `await textRecognition.release()` 释放引擎。实现：
  - `OcrService.ensureInitialized()`：幂等，并发调用共享同一次 init；
  - `OcrService.recognize()`：先确保初始化，再识别；遇 1001400001 自动重置就绪标记以便下次重试；
  - `EntryAbility.onDestroy()` 调用 `releaseEngine()`。
- **结果解析（纯 TS，可被 Node 单元测试覆盖）**：官方结构为
  `TextRecognitionResult{ value, blocks[ { value, lines[ { value, words[ { value, cornerPoints[{x,y}] } ] } ] } ] }`，
  **坐标只存在于词级（words[].cornerPoints）**，行级没有坐标字段。`OcrResultNormalizer.normalize()`：
  - 逐词取 `cornerPoints`（兼容 `points`、`boundingBox`）→ 外接框；
  - 同一行内垂直重叠 ≥50% 且间距 ≤0.5×词高的相邻词合并为一个文本段（中英文之间不加空格，英文词之间加空格）；
  - 词坐标全部不可用时退回行级坐标，再退回合成整行框（标记降级）；行对象缺少 `value` 时用词文本拼接，**不丢失已识别文字**；
  - 结果按 (y, x) 排序；`degraded = 有文本 && 没有任何真实坐标`。
- **诚实降级**：`degraded=true` 时表格还原退化为"按识别行顺序的单列重建"（不编造列结构），
  编辑界面顶部明确提示，建议人工核对；导出仍可用（用户编辑后）。
- 决策入口统一在 `core/ocr/RecognitionLogic.buildPageGrid()`：降级 → 边框模式 → 无框模式 → 空结果，
  流水线与"重新识别"共用同一路径。

## 二B、Android 端适配（v1.2.0：RapidOCR，复用成熟原生实现）

- 实现：`android/app/src/main/java/com/oitx/tableconverter/ocr/RapidOcrEngine.kt`，包装
  OcrLibrary 的 `OcrEngine.detect()`（PP-OCRv3 检测 + 识别，端侧 onnxruntime 推理，模型随 APK assets 打包）。
  检测参数沿用 RapidOCR 默认值（boxScoreThresh 0.5 / boxThresh 0.3 / unClipRatio 1.6）。
- 结果映射：detResult i 的四点框 + recResult i 的文本/字符置信度 → 本项目既有
  `OcrRawPage`（行/词）模型，后续归一化与决策链路零改动；引擎异常时抛 `OcrException`，由上层走"识别失败"路径。
- 表格结构：OCR 结果先送 RapidTable SLANet 模型（`core/rapidtable/`，算法移植自 RapidTable，
  与 Python 参考实现做过差分验证），`RapidTableEngine.accept()` 门限不满足时回退几何算法（诚实回退，不静默采用低质量结构）。
- 许可与署名：AAR、模型、Clipper、onnxruntime、OpenCV 见 [THIRD_PARTY.md](../licenses/THIRD_PARTY.md)。

## 三、识别前处理对 OCR 的影响

| 步骤 | 作用 |
| --- | --- |
| EXIF 方向校正 | 竖拍照片文字方向归正 |
| 尺寸归一（≤1600） | 控制内存与识别耗时，保留可辨认精度 |
| 去斜（±6°，投影方差） | 拍摄倾斜导致行列聚类失败的主因，先校正 |
| Otsu 二值 | 供表格线检测；不改变送入 OCR 的图像 |

## 四、置信度策略

- 系统 OCR 提供置信度时：`< 0.75` 的单元格在编辑界面黄色高亮并计数提示；
- 系统未提供置信度时：按 1.0 处理（不虚构"低置信"吓用户），依赖人工核对提示与
  编辑能力兜底。

## 五、待真机验证清单（不预支结论）

1. `textRecognition.init()` 在目标设备/系统版本上的返回值与耗时，`release()` 时机是否符合预期；
2. 返回结构的实际字段形态（归一化器已按官方文档结构实现并兼容多形态，需实测确认）；
3. 词级 `cornerPoints` 的实际精度（决定有框/无框还原质量；v1.0.0 曾误在行级取坐标导致始终降级，v1.1.0 已修正）；
4. 断网 + 全新安装 + 首次调用 OCR 的行为（见 TEST_PLAN.md 用例 D/E）。

## 二C、Windows 桌面端适配（v2.0：RapidOCR4j）

- 引擎：`io.github.hzkitty:rapidocr4j:1.0.3`（Apache-2.0；纯 Java ONNX Runtime 1.18 + OpenCV 4.6），jar 内置 **PP-OCRv4** det/rec 与 cls v2.0 模型（规格文档写作 PP-OCRv3，这是 RapidOCR4j 1.0.3 的既定事实，与 Android 端 PP-OCRv3 不同，如实标注）。
- 适配：`desktop/.../ocr/RapidOcrDesktopEngine.kt` 把 `OcrResult.recRes[]`（`dtBoxes` 四点 + `text` + `confidence`）映射为 `OcrRawLine / OcrRawWord`，每条识别结果即一行，归一化与表格还原与 Android / HarmonyOS 完全共用 `shared` 核心。
- 冒烟测试：`DesktopOcrSmokeTest` 用 Java2D 渲染中文 + 数字文本后做真实推理，验证原生库可加载、模型可推理、结果可归一化（无中文字体的环境跳过）。
- 未实现 / 未验证：规格中的 `Windows.Media.Ocr` 兜底引擎需要 WinRT 桥接（额外原生依赖），**本轮未实现**；RapidOCR-json 对照组仅限开发期，**未执行**；真实截图上的识别率与耗时未测量。

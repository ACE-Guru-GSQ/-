# OCR 引擎（OCR_ENGINE）

## 一、选型

| 候选 | 结论 |
| --- | --- |
| **CoreVisionKit textRecognition（系统端侧）** | **v1 采用**。系统服务本地推理；应用零权限、零内置模型、包体最小 |
| PaddleOCR / PP-OCR 轻量模型 | 备选（ROADMAP v2）：需 NDK 交叉编译推理库 + 内置模型（约 10MB+），用于系统 OCR 不可用/不符合离线口径时替换 |
| Tesseract | 备选：中文效果与速度不如 PP-OCR，许可证兼容，暂不采用 |

选择系统端侧能力的决定性理由：应用零权限（连 INTERNET 都没有）且识别由系统服务
在本机执行；同时以 `OcrService` 适配器隔离——任何时刻可替换为内置引擎而不动结构算法。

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

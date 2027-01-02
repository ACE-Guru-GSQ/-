# HarmonyOS ONNX 模型复用与原生推理接口研究（v1.2.0）

> 任务背景：Android 端已集成 RapidOCR（onnxruntime 端侧）与 RapidTable SLANet 模型；本报告研究把同一组
> ONNX 模型复用到 HarmonyOS 的可行路径。**Android 的 AAR/so 不能直接用于 HarmonyOS**（ABI、运行时与
> Kit 体系均不同），本报告不复用 Android 二进制，只复用模型与算法知识。
> 研究含**本环境实测**：四份 ONNX 模型已用官方工具成功转换为 HarmonyOS 内置引擎格式（证据见 §3）。

## 1. 结论（先说结果）

| 项 | 结论 |
| --- | --- |
| ONNX Runtime 官方支持 | 官方构建目标为 Windows/Linux/macOS/Android/iOS/WebAssembly，**无 HarmonyOS/OHOS 目标**（见 [onnxruntime 构建文档](https://onnxruntime.ai/docs/build/inferencing.html)）；社区项目 [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 用 OHOS NDK 交叉编译 onnxruntime（`build-ohos-arm64-v8a.sh`），证明源码级可行，但属自维护工具链 |
| HarmonyOS 官方推理路径 | **MindSpore Lite** 是 HarmonyOS 系统内置端侧推理引擎，提供 ONNX→`.ms` 转换工具（Linux x86_64）与 ArkTS 侧 `@kit.MindSporeLiteKit` 加载/推理接口（见 [MindSpore Lite 文档](https://www.mindspore.cn/lite/docs/en/master/index.html)与[模型转换指南](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/mindspore-lite-converter-guidelines)） |
| 模型可转换性（实测） | 本项目的 **4 份模型全部转换成功**（SLANet 表格结构 + PP-OCRv3 det/rec/cls），`CONVERT RESULT SUCCESS:0`，详见 §3 |
| v1.2.0 采纳范围 | HarmonyOS 端**维持 CoreVisionKit 系统端侧 OCR**（零权限、系统维护的成熟原生实现）；MindSpore 路径完成到"模型转换实证 + 集成方案"为止，**不在本轮上线**——端侧推理代码与模型精度必须在真机验证，本环境与 CI 均无 HarmonyOS 设备，按"未验证不得声称已验证"原则留待后续 |

## 2. 候选路径对比

| 路径 | 优点 | 缺点/风险 | 评估 |
| --- | --- | --- | --- |
| A. MindSpore Lite（系统内置） | 零额外运行时；ArkTS 直接调用；华为长期维护 | 模型需转 `.ms`；算子覆盖需验证；Kirin NPU 优化与 CPU 路径行为可能不同 | **推荐路径**，转换已实测通过 |
| B. onnxruntime 源码交叉编译（OHOS NDK） | 与 Android 端推理行为一致 | 需自行维护 OHOS 交叉编译工具链与 NAPI 桥接；无官方支持 | 备选，仅当 MindSpore 算子不满足时 |
| C. CoreVisionKit（现状） | 系统级 OCR，零权限、零包体、无需打包模型 | 坐标只有词级（已适配）；识别质量取决于系统 | **当前保留**，与"复用成熟原生实现"原则一致 |

## 3. 模型转换实测（本环境，2027-01-02）

- 工具：MindSpore Lite 2.3.0 转换器（`converter_lite`，Linux x86_64）
  下载：`https://ms-release.obs.cn-north-4.myhuaweicloud.com/2.3.0/MindSpore/lite/release/linux/x86_64/mindspore-lite-2.3.0-linux-x64.tar.gz`
  SHA256 `060d698a171b52c38b64c6d…` 校验：`060d698a171b52c38b64c6d65927816daf4b81d8e2b5069718aeb91a9f8a154c`（与[官方文档](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/mindspore-lite-converter-guidelines)登记值一致）
- 命令（对每份模型）：
  ```bash
  export LD_LIBRARY_PATH=<包路径>/tools/converter/lib:$LD_LIBRARY_PATH
  converter_lite --fmk=ONNX --modelFile=<model>.onnx --outputFile=<model>
  ```
- 结果（全部 `CONVERT RESULT SUCCESS:0`；警告仅为卷积通道延迟解析提示，不影响结果）：

| 模型 | 用途 | onnx 大小 | .ms 大小 | .ms SHA256 |
| --- | --- | --- | --- | --- |
| ch_ppstructure_mobile_v2_SLANet | 表格结构（本项目 `models/table/`） | 7,790,807 B | 7,640,976 B | `ae90602d3cfa7ef988fe09d55c63c894710f7b4ce1c184bad5f472ca347b3c37` |
| ch_PP-OCRv3_det_infer | 文本检测（OcrLibrary 内置） | 2,432,880 B | 2,338,416 B | `c256453e1c8d4f5f483d7770aef9a4c96b9cd3f601602a417be6e655646347e1` |
| ch_PP-OCRv3_rec_infer | 文本识别（OcrLibrary 内置） | 10,690,752 B | 10,578,488 B | `73ad968fb42b5325c41d36ed7873d6ef0fffe4e417ca3846f78811a653d9d46d` |
| ch_ppocr_mobile_v2.0_cls_infer | 方向分类（OcrLibrary 内置） | 585,532 B | 540,888 B | `513d4fd910423be71575185552056dd68848ba175cea8902e846d14d22e94b02` |

> `.ms` 产物为衍生文件，不入库（源模型为 `models/table/*.onnx` 与 AAR assets，转换命令可复现）。

## 4. MindSpore 路径完整集成方案（后续迭代的施工图）

1. 转换：`converter_lite --fmk=ONNX`（§3 已验证）；若启用 NPU 需注意[文档](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/mindspore-lite-converter-guidelines)所述的算子融合与源码编译要求。
2. 打包：`.ms` 放入 HAP `resources/rawfile`，`context.resourceManager.getRawFileContent()` 读取。
3. 推理（ArkTS，API 11+）：
   ```typescript
   import { mindSporeLite } from '@kit.MindSporeLiteKit';
   const model = await mindSporeLite.loadModelFromBuffer(buffer);
   inputs[0].setData(preprocessed); const outputs = await model.predict(inputs);
   ```
4. 前后处理：本项目已具备可移植资产——`core/image/ImageAlgorithms.ets`（灰度/缩放/线检测）、
   `core/ocr/OcrResultNormalizer.ets`（词级坐标归一化）；需新增 DBNet 检测后处理与 SLANet 解码的
   ArkTS 移植（Kotlin 版位于 `android/core/.../rapidtable/`，算法与 Python 参考实现做过差分验证）。
5. 验证：真机断网运行 + 与 Android 端同一图片的输出比对（模型与前后处理相同，应一致）。

## 5. 本轮未做与原因（如实记录）

- 未把 MindSpore 推理接入 v1.2.0：推理代码与模型精度必须在真机验证，而本环境与 CI 均无 HarmonyOS
  设备/模拟器（Vision Kit 亦不支持模拟器）；按项目规则"未验证不得写成已验证"，避免把不可验证的
  推理栈放进最终发布。
- 未交叉编译 onnxruntime for OHOS：属自维护工具链，超出"最后一次交付"的稳定边界。

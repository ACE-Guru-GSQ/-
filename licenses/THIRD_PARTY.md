# 第三方组件与模型清单（THIRD_PARTY / NOTICE）

> 本文件是本仓库第三方代码、模型与依赖的完整署名与许可清单（本项目的第三方 NOTICE）。
> 原则：复用成熟开源实现，不删除、不弱化任何原作者署名；所有随包分发的第三方内容
> 均可在此追溯到来源、许可证与校验值。本文件与 `licenses/*.txt` 许可文本随 APK assets
> 与 Windows 桌面应用资源一并分发（二进制自包含署名），同时在仓库源码中提供。
> v2.0 许可红线（`scripts/consistency_check.mjs` 第 13 节强制校验）：仅引入 **MIT / Apache-2.0**（及 BSL-1.0 算法移植）
> 组件；GPL 家族、NOASSERTION、商业 SDK、云 OCR 依赖一律不得进入任何 Gradle 工程文件。

## 1. 直接随包分发的第三方内容（APK 内）

### 1.1 OcrLibrary AAR（Android OCR 推理库）
| 项 | 值 |
| --- | --- |
| 来源仓库 | https://github.com/RapidAI/RapidOcrAndroidOnnxCompose （RapidAI 组织，原作者 **Benjamin Wan / benjaminwan**，包名 `com.benjaminwan.ocrlibrary`） |
| 版本 / 文件 | 0.1.0 release → 本仓库 `android/app/libs/OcrLibrary-0.1.0-release.aar`（原样引入，未修改） |
| SHA256 | `4c8e966f398c31d729d72b11c6b11c58d4aa70c245ad1edfc3bf9ea26658b633`（`scripts/consistency_check.mjs` 逐次构建时校验） |
| 许可证 | **Apache-2.0**（上游仓库 LICENSE 文件，已核实；上游无 NOTICE 文件） |
| 本项目用法 | `ocr/RapidOcrEngine.kt` 通过其 `OcrEngine.detect()` 完成端侧文字检测/方向分类/识别（RapidOCR 的成熟原生实现，不重复移植算法） |
| AAR 内置资产 | `ch_PP-OCRv3_det_infer.onnx`、`ch_PP-OCRv3_rec_infer.onnx`、`ch_ppocr_mobile_v2.0_cls_infer.onnx`、`ppocr_keys_v1.txt` |

### 1.2 Clipper 6.4.2（多边形扩张算法，DB 后处理使用，内嵌于上述 AAR）
| 项 | 值 |
| --- | --- |
| 来源 | `de.lighti:Clipper:6.4.2` = https://github.com/lightbringer/clipper-java （Angus Johnson **Clipper** 库的 Java 移植） |
| 位置 | AAR 内 `libs/Clipper-6.4.2.jar`（35 个 class，未修改） |
| 许可证 | **Boost Software License 1.0**（上游 license.txt，全文见 `licenses/BSL-1.0.txt`） |

### 1.3 表格结构模型 ch_ppstructure_mobile_v2_SLANet.onnx
| 项 | 值 |
| --- | --- |
| 来源 | ModelScope **RapidAI/RapidTable v2.0.0** 模型库（https://github.com/RapidAI/RapidTable 登记的官方分发渠道）；模型源自 **PaddleOCR PP-Structure**（https://github.com/PaddlePaddle/PaddleOCR） |
| 文件 / SHA256 | 本仓库 `models/table/ch_ppstructure_mobile_v2_SLANet.onnx`，7,790,807 字节，`ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3`（与 RapidTable 官方登记值一致，构建时校验） |
| 许可证 | **Apache-2.0**（RapidTable 与 PaddleOCR 均为 Apache-2.0，已核实；无 NOTICE 文件） |
| 本项目用法 | 打入 APK assets（`noCompress "onnx"`），由 `core/rapidtable/RapidTableEngine.kt` 经 onnxruntime 端侧推理 |

### 1.4 Maven 解析的运行时依赖（Android）
| 组件 | 坐标 | 许可证 | 说明 |
| --- | --- | --- | --- |
| ONNX Runtime | `com.microsoft.onnxruntime:onnxruntime-android:1.13.1`（Microsoft） | **MIT**（`licenses/MIT.txt`） | 端侧推理引擎；OcrLibrary 与 RapidTableEngine 共用 |
| OpenCV | `org.opencv:opencv:4.10.0`（官方 Android AAR） | **Apache-2.0** | OcrLibrary 声明的运行时依赖（Mat/Imgproc 图像处理） |
| logger | `com.orhanobut:logger:2.2.0`（Orhan Butt） | **Apache-2.0** | OcrLibrary 声明的运行时依赖 |
| AndroidX（core/appcompat/activity/constraintlayout/exifinterface）、Material Components | `androidx.*`、`com.google.android.material:*`（Google） | **Apache-2.0** | UI 框架与 EXIF 方向读取，v1.1.0 起沿用 |
| Kotlin 标准库与 kotlinx.parcelize | `org.jetbrains.kotlin:*`（JetBrains） | **Apache-2.0** | 语言运行时与 Parcelize 编译插件 |

### 1.5 Windows 桌面端随包分发的第三方内容（desktop/）
| 组件 | 坐标 / 来源 | 许可证 | 说明 |
| --- | --- | --- | --- |
| **RapidOCR4j**（hzkitty） | `io.github.hzkitty:rapidocr4j:1.0.3`（https://github.com/hzkitty/RapidOCR4j，Maven Central，2027-01-02 经 POM 核实） | **Apache-2.0** | 纯 Java ONNX Runtime + OpenCV 的 RapidOCR 移植；本项目仅做结果映射（`desktop/.../ocr/RapidOcrDesktopEngine.kt`），不修改其代码。jar 内置模型：`ch_PP-OCRv4_det_infer.onnx`、`ch_PP-OCRv4_rec_infer.onnx`、`ch_ppocr_mobile_v2.0_cls_infer.onnx`（模型源自 PaddleOCR PP-OCRv4 / PP-OCR cls v2.0，Apache-2.0）。**注意**：规格文档写作 PP-OCRv3，RapidOCR4j 1.0.3 实际随包的是 PP-OCRv4 det/rec，与 Android 端（PP-OCRv3）版本不同，此处如实标注 |
| OpenCV（openpnp 构建） | `org.openpnp:opencv:4.6.0-0`（https://github.com/openpnp/opencv，OpenCV 官方 4.6.0 的 Java 打包，含 Windows x86_64 原生库） | **Apache-2.0**（OpenCV 4.x）/ 原生第三方依赖见其 LICENSE | RapidOCR4j 的传递依赖（图像解码 / 几何变换） |
| ONNX Runtime（桌面） | `com.microsoft.onnxruntime:onnxruntime:1.18.0`（Microsoft） | **MIT**（`licenses/MIT.txt`） | RapidOCR4j 要求的版本；同时用于 SLANet 表格结构模型推理。与 Android 端 `onnxruntime-android:1.13.1` 按工程隔离，不混用 |
| org.json（Android 同源实现） | `com.vaadin.external.google:android-json:0.0.20131108.vaadin1`（Vaadin 发布的 Android SDK `org.json`） | **Apache-2.0** | 与 Android 平台内置的 `org.json` 同一实现；**未**使用 `org.json:json`（其 "JSON License" 含 Good-not-Evil 条款，不满足本项目的 MIT/Apache-2.0 白名单） |
| slf4j-api / slf4j-nop | `org.slf4j:slf4j-api:2.0.7`（传递）、`org.slf4j:slf4j-nop:2.0.7` | **MIT** | RapidOCR4j 的日志门面；本项目绑定 nop 实现，不写任何日志文件 |
| Compose Multiplatform / Material3 / Skiko | `org.jetbrains.compose:*:1.13.0`、`org.jetbrains.skiko:*`（JetBrains；androidx.compose.* 运行时经 Google Maven 解析） | **Apache-2.0** | 桌面 UI 框架 |
| Kotlin 标准库 | `org.jetbrains.kotlin:kotlin-stdlib:2.4.20`（JetBrains） | **Apache-2.0** | 语言运行时 |
| 表格结构模型 | 同 1.3（`models/table/ch_ppstructure_mobile_v2_SLANet.onnx`，SHA256 一致） | **Apache-2.0** | 作为桌面应用资源随包分发；加载前校验 SHA256（`desktop/.../pipeline/TableModelLoader.kt`） |
| Temurin JRE 17（jpackage 运行时） | Eclipse Temurin 17（GitHub Actions `windows-2022` 预装 JDK，jpackage 内置） | **GPLv2 + Classpath Exception** | 随便携版 `runtime/` 目录分发，这是 Java 桌面应用的常规形态；Classpath Exception 允许本项目（MIT）与之链接而不受 GPL 传染。运行时自身的许可与第三方声明随包保留在 `runtime/legal/`，本项目不对其做任何修改 |

### 1.6 模型登记表（SHA256）
| 模型 | 位置 | SHA256 / 来源 |
| --- | --- | --- |
| ch_ppstructure_mobile_v2_SLANet.onnx | `models/table/`（Android assets、桌面应用资源，单一来源） | `ddfc6c97ee4db2a5e9de4de8b6a14508a39d42d228503219fdfebfac364885e3`（RapidAI/RapidTable v2.0.0，ModelScope） |
| ch_PP-OCRv4_det_infer.onnx / ch_PP-OCRv4_rec_infer.onnx / ch_ppocr_mobile_v2.0_cls_infer.onnx | `rapidocr4j-1.0.3.jar` 内 `models/`（未解包、未修改） | PaddleOCR 官方 PP-OCRv4 / cls v2.0 权重，由 hzkitty/RapidOCR4j 打包；本项目未另行登记逐文件 SHA256（随 jar 原样分发，jar 由 Maven Central 校验和保证） |
| slanet-plus / unitable（候选） | 不随包分发 | `ModelRouter.CANDIDATES` 登记为 M0 评估对象，SHA256 为空；未评估前不得设为默认模型 |

## 2. 源码级移植/复用（保留署名的适配层）

| 复用来源 | 许可证 | 本项目位置 | 复用方式与署名 |
| --- | --- | --- | --- |
| **RapidTable**（RapidAI）`rapid_table/table_structure/pp_structure/pre_process.py`、`post_process.py`（TableLabelDecode）、`table_matcher/main.py`（TableMatch / decode_one_logic_points）、`table_matcher/utils.py`（distance / compute_iou） | Apache-2.0 | `shared/src/main/kotlin/com/oitx/tableconverter/core/rapidtable/`（v2.0 起由 `android/core/` 迁入仓库根，Android 与桌面共用）：`TablePreprocess.kt`、`TableStructureDecode.kt`、`RapidTableEngine.kt` | Kotlin 逐算法移植（Python→Kotlin，批=1 单图路径）；文件头注明"移植自 RapidTable（Apache-2.0，RapidAI；table_matcher 源自 PaddlePaddle PP-Structure）"并声明保留原作者署名；与原实现对同一模型输入做过差分验证；有意偏差（保留全零占位框以维持对齐、不做 HTML 包装）已在代码注释中逐条说明 |
| **RapidOCR**（RapidAI）检测后处理参数与流程约定（boxScoreThresh 0.5 / boxThresh 0.3 / unClipRatio 1.6 等 RapidOCR 默认值） | Apache-2.0 | `android/app/src/main/java/com/oitx/tableconverter/ocr/RapidOcrEngine.kt`；桌面端 `desktop/app/src/main/kotlin/com/oitx/tableconverter/desktop/ocr/RapidOcrDesktopEngine.kt` | 适配层：把 OcrLibrary（Android）/ RapidOCR4j（桌面）的结果映射进本项目既有 `OcrRawPage` 模型，归一化/决策/导出链路零改动 |
| **仅作设计借鉴、未复制代码**：img2table（MIT，无框表格隐式网格思路）、Umi-OCR（MIT，便携发行形态与忽略区域交互）、material-3-expressive-catalog / ComposePreference（Apache-2.0，设置页与组件布局参考）、TableStructureRec（Apache-2.0，模型候选与 TEDS 基准口径） | 各自许可证 | `shared/.../core/image/ImageAlgorithms.kt`、`desktop/`、文档 | 不引入其代码、不随包分发；仅借鉴算法思路与交互形态，自研实现 |

> 以上移植均为算法移植，未复制上游源码文本（语义对齐由差分测试保证）；上游与本项目均以 Apache-2.0 发布，署名通过本文件与代码注释共同保留。

## 3. 仅作为知识来源（未复制代码、未随包分发）

| 来源 | 用途 | 许可证 |
| --- | --- | --- |
| **RapidAI/RapidOcrAndroidOnnxCompose** 应用层（Compose demo） | Android 集成方式参考（只复用其 OcrLibrary，不复用 UI 代码） | Apache-2.0 |
| **MindSpore Lite**（华为，mindspore.cn；`@kit.MindSporeLiteKit`） | HarmonyOS ONNX→.ms 模型转换实证（详见 `docs/ONNX_HARMONYOS_RESEARCH.md`）；转换产物 `.ms` 为衍生文件，不入库、不随 HAP 分发 | Apache-2.0（MindSpore） |

## 4. 未引入第三方内容的范围（如实声明）

- **HarmonyOS 端运行时零第三方依赖**：`oh-package.json5` / `entry/oh-package.json5` 的 `dependencies` 为空（`scripts/consistency_check.mjs` 强制校验）；OCR 用系统 CoreVisionKit（系统 Kit，非第三方库），表格还原为自研几何算法。
- **不随包分发**的依赖：Gradle/Hvigor 构建工具链、JDK、Node（仅构建期使用，不进产物）。

## 5. 许可证文本索引（licenses/）

| 文件 | 覆盖组件 |
| --- | --- |
| `licenses/Apache-2.0.txt` | OcrLibrary AAR、RapidTable（含 SLANet 模型）、PaddleOCR（PP-OCRv3 / PP-OCRv4 模型）、RapidOCR、RapidOCR4j、OpenCV、orhanobut/logger、AndroidX/Material、Compose Multiplatform / Skiko、android-json、Kotlin |
| `licenses/MIT.txt` | ONNX Runtime（Android 与桌面）、slf4j |
| `licenses/BSL-1.0.txt` | Clipper 6.4.2 Java（AAR 内 jar） |

**合规说明**：
1. 上游仓库（RapidOCR / RapidTable / RapidOcrAndroidOnnxCompose / PaddleOCR，2027-01-02 经 GitHub API 核实）均以 LICENSE 文件发布，**未附带需要随分发复制的 NOTICE 文件**；本文件即为本项目的第三方署名清单。
2. Apache-2.0 §4(c)：按许可要求在修改的文件中标注修改——本项目对 AAR、模型、jar 均**原样分发未修改**；Kotlin 移植文件为本项目新文件且已注明来源。
3. 所有原作者署名（RapidAI、Benjamin Wan、Angus Johnson、Microsoft、OpenCV、PaddlePaddle、JetBrains 等）在本文件中显式保留，代码注释中的来源声明不删除。

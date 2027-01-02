# 测试计划与结果（TEST_PLAN）

> 原则：只记录真实执行过的测试；无法执行的项如实标注"未验证"。

## 一、已执行：核心算法单元/集成测试（Node，85 项，全部通过，v1.1.0 审计轮）

执行方式：`node tests/run.mjs`（自动发现 `tests/unit/*.test.ts` 与 `tests/integration/*.test.ts`；
同一份 core 源码既参与鸿蒙编译又跑测试）。v1.0.0 为 33 项。

### 1.1 ValueParser（13 项）
纯数字/千分位/货币/负数/括号负数/全角数字、百分比、非数字不猜测、ISO/中文/斜杠日期、日期时间组合、
非法日期回退、Excel 1900 日期系统（1900-01-01=1、02-28=59、03-01=61）、"2024-01"不再当作年月 ✔

### 1.2 TableStructureEngine（8 项）
无框行列还原+空白格重建、标题识别、一图两表拆分、lines 网格归属+合并块、标题+表头、线不足退化、低置信标记、
官方 OCR 结构经归一化后驱动 3×3 还原 ✔

### 1.3 EditOps（9 项）
编辑/低置信清除、插删行、删行压缩跨行合并、插删列、删列压缩跨列合并、合并与拆分、清空、不可变性、表头/标题切换 ✔

### 1.4 XlsxWriter（6 项）
CRC32 已知向量、包结构+内容（中文 inlineStr/数值/日期序列/百分比样式/mergeCells）、多工作表、写盘供独立验证、
styles.xml 元素顺序符合 ECMA-376 且不引用缺失 theme、无标题时表头在第 1 行且合并区域与独立解析一致 ✔

### 1.5 OcrResultNormalizer（13 项，OCR 测试替身）
按官方 `blocks→lines→words→cornerPoints` 结构构造：词级坐标提取、同一行多单元格拆分、相邻词合并（中英文）、
乱序排序、无坐标诚实降级、空结果、整段文本降级、行级 boundingBox 兼容、非法输入不崩溃且不丢文字、驱动 3×3 还原、
同行部分词缺坐标时补录不丢失、新文本段间距阈值按自身词高 ✔

### 1.6 RecognitionLogic（10 项，识别决策）
有坐标+有线→边框；有坐标+无线→无框并提示核对；无坐标→单列降级+警告；空结果→空网格+引导；
一图多表堆叠（含空白分隔行）；低置信计数进入警告且不重复；hasGridLines 判定；与归一化器串联；归一化提示并入页面警告；多表堆叠 mode 保持 lines ✔

### 1.7 ImageAlgorithms（10 项，确定性合成栅格）
EXIF 8 种方向映射（含 8=270° 修正）、限幅缩放、BT.601 灰度权重、Otsu 阈值+二值化与真值掩膜逐像素一致、
全白/全黑不崩溃、合成 3×3 网格线精确定位、无线图不产生伪线、倾斜估计 ±1°、过小图像返回 0、位置聚类 ✔

### 1.8 HistoryCodec（7 项）
往返一致性（合并格/低置信/中文）、v1.0.0 旧数据自动补齐、损坏 JSON→null、非法 ID（路径穿越）拒绝、
异常单元格修复/丢弃（含小数 row/col 向下取整）、解码后可直接编辑、索引解析（非法/重复 ID 剔除）✔

### 1.9 端到端集成（Pipeline，1 项）
合成销售报表 OCR → 结构还原 → 三种导出规划（含列数不一致回退、相同结构合并、分文件命名）→ XLSX → 独立 Python 验证 ✔

### 1.10 XLSX 健壮性集成（6 项）
特殊字符 `& < > " '` 与换行原样读回、10k 字符、超 32767 截断、NaN/Infinity 退回文本、工作表名约束（超长/非法字符/
重复/大小写/单引号/保留名 History）、写出层最后一道防线、空网格、2000×30=60,000 单元格（≈140 ms，读回逐格一致）✔

### 1.11 OCR→XLSX 端到端（2 项）
合成二值图经**真实线检测** + 官方 OCR 结构经**归一化器** → 边框模式 4×4 → XLSX → Python 逐格比对 16 格；
降级路径（仅行文本）→ 单列 → 合法 XLSX ✔

## 二、已执行：独立 XLSX 交叉验证（Python）

`scripts/verify_xlsx.py`（与生成器零共享实现）：
- zipfile CRC 全量校验 + 中央目录 ✔
- xml.etree 全部件解析 + inlineStr 结构 ✔
- OOXML 规则：工作表名（≤31、非法字符、首尾引号、保留名、大小写唯一）、styles.xml 子元素顺序、
  theme 引用自洽、无意义冻结窗格 ✔
- openpyxl 独立重开 ✔；`--dump-values/--dump-merges` 读回数值与合并区域供测试逐格比对 ✔

## 三、已执行：静态审计与设备层类型检查

- `requestPermissions: []`（无任何权限，含 INTERNET）、零第三方依赖、网络 API/密钥扫描 ✔（`scripts/consistency_check.mjs`，228 项，
  含本轮修复项的结构性回归守卫、CI 工作流不变量与第三方复用资产守卫——SLANet 模型 / OcrLibrary AAR 的 SHA256、许可文件完整性、ML Kit 回归禁止）
- 设备层（core/service/entryability，23 个模块）TypeScript 严格类型检查通过（`scripts/typecheck_services.mjs` + `tests/arkts-check/kits.d.ts`）。
  说明：这是**静态分析**，不替代 ArkTS 真实编译；@kit 声明为按官方文档整理的最小声明。

## 三点五、已执行：Android（Kotlin）测试

- `android/core`（纯 Kotlin，HarmonyOS core 算法移植 + RapidTable 复用）：96 项 JUnit4 测试（ValueParser 13、TableStructureEngine 8、
  EditOps 9、MultiImagePlanner 4、RecognitionLogic 10、XlsxWriter 6、XlsxRobustness 6、HistoryCodec 7、OcrResultNormalizer 13、
  ImageAlgorithms 10、OcrE2E 2、**RapidTableCoreTest 6**（词表合并/解码/逻辑坐标/IoU 匹配/accept 门限）、
  **RapidTableModelTest 2**（SLANet 真模型推理：合成表格差分冻结期望 + 空白图不崩溃））；
  TS ↔ Kotlin 随机差分比对 0 处不一致；生成的 8 个 XLSX 样本经 `scripts/verify_xlsx.py` 全部通过。
- **SLANet 差分验证**：同一合成表格图（800×680）上 Kotlin 移植与 RapidTable 官方 Python 参考实现（rapid-table 3.0.2 + onnxruntime）
  输出完全一致（3 行 × 4 列、首行 colspan=4、score≈0.977），期望已冻结进 `RapidTableModelTest`（防止移植回归）。
- `android/app`：14 项 JUnit4 测试 —— 识别流水线（OCR 测试替身：成功有框/空文本/无坐标降级/引擎异常保持批次顺序/取消清理任务目录/延迟阶段回调
  /表格模型采纳/模型异常回退/模型低分回退）与历史存储（往返、路径穿越拒绝、索引损坏重建、残留目录清理、删除与释放原图）。
- 本地真实构建：`gradlew :core:test :app:testDebugUnitTest assembleDebug lint` BUILD SUCCESSFUL，APK 经 `scripts/ci_verify_apk.sh` 验证通过
  （debug 签名、包名正确、合并清单零权限、包内 5 个模型文件：SLANet + PP-OCRv3 det/rec/cls + 词表）。

## 四、CI

GitHub Actions `core-tests.yml`（job `node-tests`）：Node 24 运行 `node tests/run.mjs`（全部单元/集成测试 + 独立验证 + 类型检查 + 228 项一致性审计）；
`harmonyos-build.yml`（job `HarmonyOS hvigor assembleHap`）执行 ArkTS 真实编译；`android-build.yml`（job `Android gradle assembleDebug`）
执行 Kotlin 测试 + assembleDebug + lint + APK 验证 + Kotlin XLSX 样本交 Python 独立验证；`release.yml` 在 main 合并后构建双平台产物并发布
（Tag/版本号唯一来源 `AppScope/app.json5`，已存在的 Tag 自动跳过）。各轮 CI 结果见 FINAL_DELIVERY.md / FINAL_AUDIT_REPORT.md。

## 五、待真机/模拟器执行（不伪造结果，如实标注）

| 编号 | 用例 | 状态 |
| --- | --- | --- |
| T1 | 工程编译（assembleHap） | ✅ **已验证**（GitHub Actions 云端真实编译，BUILD SUCCESSFUL，HAP 695,971 字节；run 53166300099 / 53166971830） |
| T2 | 模拟器/真机安装启动 | 未验证 |
| T3 | 系统相册调用/单选/多选/取消 | 未验证（代码按官方 API 实现） |
| T4 | 真实照片 OCR 准确率（16.2 的 10 类样本） | 未验证 |
| T5 | 断网全流程（16.3 A~K 11 项） | 未验证（需真机） |
| T6 | Excel/WPS 真机打开导出文件 | 未验证（结构已按规范生成+独立验证） |

### 16.3 断网测试执行指引（真机）
1. 设置 → 移动网络/WLAN 全部关闭（含 SIM）→ 安装应用 → 首次启动；
2. 依次执行：打开相册 → 选图 → 预处理 → OCR → 表格还原 → 编辑 → 导出 → 保存；
3. 重启应用 → 历史记录重新打开 → 本地文件打开；
4. 全程记录截图与时间戳，任何"需要网络"提示即为失败项。

## 十、v2.0 新增测试（全部已本地执行）
- Node（`node tests/run.mjs`）：131 项通过（含 `ListLayoutParser.test.ts` 19 项、`V2Core.test.ts` 10 项、`V2Modules.test.ts` 6 项、`GoldenBrokerTrades.test.ts` 12 项）+ 类型检查 + 一致性审计 359 项。
- Kotlin `shared`（kotlinc 2.4.20 本地执行；CI 由 Android 工程以 Kotlin 1.9.24 复跑）：111 项通过，含 golden 集对拍（11 个夹具，TS 与 Kotlin 输出一致）。
- 桌面层 `desktop/app`（本地 Linux 沙箱与 CI Windows 运行器均执行）：`DesktopCoreTest` 8 项（EXIF 方向、旋转变换、OCR 结果映射、忽略区域、设置、导出、SHA256）+ `DesktopOcrSmokeTest` 真实推理冒烟（RapidOCR4j + ONNX Runtime + OpenCV 原生库加载并识别 Java2D 渲染的中文 / 数字文本）。
- 未覆盖（如实标注）：真实券商截图（golden 集为合成夹具，规格目标 ≥50 张真实截图未达成）、Windows 真机交互、RapidOCR4j 耗时 / 内存、MSI 安装流程、SmartScreen 提示。

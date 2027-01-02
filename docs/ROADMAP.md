# 路线图（ROADMAP）

## v1.0（当前）
- 相册/拍照导入、本地预处理、系统端侧 OCR、双模式表格结构还原、
  可编辑表格、真 XLSX 导出、本地历史 ✓（真机验证项见 TEST_PLAN）

## v1.1
- [ ] 手动框选表格区域（对一图多表/复杂版面更强的控制）
- [ ] 行列边界拖拽微调（lines 模式可视化调整）
- [ ] 导出样式选项（边框开关、列宽策略、冻结行数）
- [ ] CSV 附加导出

## v1.2
- [ ] 内置 OCR 引擎备选（PaddleOCR PP-OCRv4 mobile 轻量模型 + NDK 推理），
      用于系统 OCR 不可用或字段形态受限的设备；模型随安装包内置，仍完全离线
- [ ] 表格线检测增强（透视校正四点框选 + 单应变换矫正）
- [ ] 低置信度单元格内的候选词切换

## v2.0
- [ ] 多页连续表格拼接（跨页合并）—— 未做；现有能力为多图合并导出 + 跨截图去重
- [x] 识别模板（券商成交模板 `broker_trades_v1`：列别名 / 优先级 / 列冲突记忆与自动映射）
- [ ] 深色模式动态取色（HarmonyOS 系统取色能力）
- [x] Windows 桌面端（`desktop/`，CMP + RapidOCR4j，便携 zip + MSI，CI 真实构建）
- [x] 模型可插拔路由（`ModelRouter`：wired → SLANet；lineless / list 不走结构模型）
- [x] 导入预览复核（待确认 / 不符 / 重复 / 推断）与列冲突导出门禁

## 工程事项
- [ ] 真机验证全部完成后更新 DEVICE_COMPATIBILITY.md 记录区
- [ ] Release 签名与 AGC 上架材料（如需发布）

## v2.0 交付记录（2027）
- 已完成：券商成交模板（TS / Kotlin 双写 + golden 对拍）、六条语义规则、导入预览复核与列冲突门禁、`ModelRouter`、无框启发式增强、`shared/` 单一核心、Windows 桌面端（CMP + RapidOCR4j，便携 zip + MSI）、`windows-build.yml` / `windows-release.yml`、许可治理与桌面离线扫描、三端 UI 接入复核状态（Android / HarmonyOS 设置与横幅，桌面新界面）。
- 未完成 / 未验证：≥50 张真实券商截图 golden 集；`Windows.Media.Ocr` 兜底；RapidOCR-json 对照；slanet-plus / unitable 模型实测；Android 迁 Compose 与 M3 Expressive 全面重设计（本轮仅接入复核状态与设置项）；Windows 真机验收与代码签名。

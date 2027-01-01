# 离线与安全审计（OFFLINE_SECURITY）

## 一、设计层面的离线保证

1. **零权限**：`entry/src/main/module.json5` 中 `"requestPermissions": []`。
   应用没有 INTERNET 权限，操作系统层面禁止其发起任何网络连接。
2. **零第三方运行时依赖**：根与 entry 的 `oh-package.json5` `dependencies: {}`。
   无第三方代码即无第三方联网行为（供应链审计面为零）。
3. **无遥测面**：代码中无 @kit.NetworkKit / @kit.NetworkBoostKit / http / socket /
   WebSocket / push / analytics / crash 上报的任何引用。
4. **系统选择器模式**：相册（PhotoViewPicker）、拍照（cameraPicker）、保存位置
   （DocumentViewPicker）均由系统 UI 完成，应用仅在用户显式选择后获得临时 URI 授权。
5. **数据本地化**：所有持久化数据位于应用沙箱 `filesDir/`（见 ARCHITECTURE.md），
   系统卸载即随之删除。

## 二、静态代码检查清单（自动化）

```bash
# 在仓库根目录执行；除 @ohos 标识符外不得出现任何网络类 API
grep -rniE "http|https|socket|websocket|fetch|upload|download|remote|telemetry|analytics" \
  entry/src/main/ets/ | grep -v "@kit" | grep -v "@ohos" | grep -v "^Binary"
grep -rniE "@kit\.(NetworkKit|NetworkBoostKit|PushKit|NotificationKit)" entry/src/main/ets/
# 期望：无输出
```

- 引用到的 @kit 一览（全部本地能力）：
  `@kit.MediaLibraryKit`（系统选择器）、`@kit.CameraKit`（系统相机）、
  `@kit.ImageKit`（图像编解码）、`@kit.CoreVisionKit`（端侧文字识别）、
  `@kit.CoreFileKit`（文件读写）、`@kit.ArkData`（本地偏好/UUID）、
  `@kit.AbilityKit`、`@kit.ArkUI`、`@kit.PerformanceAnalysisKit`（hilog 本地日志）。

## 三、OCR 引擎离线说明（重要，含验证边界）

- CoreVisionKit `textRecognition` 为**系统端侧能力**：推理在设备本地完成，
  应用侧无需也无法为其配置网络。
- **待真机验证项（如实标注，未验证不宣称）**：部分设备上系统 AI 服务首次初始化
  可能触发系统组件自身的更新行为——这属于系统服务行为而非应用行为，但为满足
  "断网首次使用"的最严格口径，需按 TEST_PLAN.md §断网用例在目标真机上实测确认。
  若实测发现初始化需要联网，替换方案见 ROADMAP.md（内置 PaddleOCR 轻量模型）。

## 四、Token 与凭据卫生（开发过程）

- GitHub Token 仅经命令行 credential helper 临时注入，未写入 `.git/config`、
  远端 URL、源码、文档、日志。
- 仓库无任何 CI Secret；工作流（core-tests.yml）不使用任何密钥。
- 提醒：对话中传递过的 Token 属于敏感信息，交付后应立即吊销/轮换。

## 五、威胁模型摘要

| 威胁 | 缓解 |
| --- | --- |
| 图片/表格数据外传 | 无 INTERNET 权限（OS 级阻断）+ 无网络代码 |
| 第三方依赖投毒 | dependencies 为空，零依赖 |
| 临时 URI 滥用 | 仅用户选择时获得授权，不做全相册扫描 |
| 数据残留 | 数据仅在应用沙箱；设置页提供清除历史/临时文件 |
| 伪装 xlsx | 自研 OOXML 生成器经独立实现（Python zipfile/ET/openpyxl）交叉验证 |

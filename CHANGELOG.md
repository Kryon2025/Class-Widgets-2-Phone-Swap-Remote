# CW2 课表（CW2Phone）更新日志

## v0.4.0-beta.1 · 2026-12-27（测试版）

- 关于-更新支持「正式版 / 测试版」双通道检测：正式版只看非预发布 Release，测试版只看预发布 Release；只取带 CW2Phone APK 附件的版本，按语义化版本号取最高，支持 prerelease 后缀比较（beta.1 < beta.2，预发布 < 同主版本正式版）。
- 新增「正式版 / 测试版」分段切换并记住选择（update_channel）；测试版安装包默认选中测试版通道，正式版默认正式通道；进入关于页自动检查一次；切换通道立即重新检查并丢弃旧通道结果。
- 新增 GitHub Actions 发布工作流 .github/workflows/release.yml：推送 v* 标签自动构建 Release APK 并创建 GitHub Release（标签带 - 为 prerelease 测试版，否则正式版）。首个测试版：v0.4.0-beta.1。

## v0.3.0 · 2026-12-27

- **配对框修复**：电脑 GATT 一连上手机且尚未配对，自动切到「连接」页并提示输入 6 位配对码；配对框在 STATE_CONNECTED / STATE_SUBSCRIBED 且未配对时都显示。通知通道尚未就绪可以先填码，就绪或收到 pair_required 后自动发送（8 秒超时）；首页状态条显示「已连接 · 点此输入配对码 →」；连接卡片显示电脑蓝牙名。
- **电脑端配套插件**（不在本仓库）：新增「优先连接手机」开关（默认开启）。手机端广播加入 manufacturer id 0x4B57 + "CW2P" 标记，插件据此识别手机；同时发现手机与手表时优先连手机，切换后自动重连偏好设备。
- **界面**：背景改为纯色 #070B12（去掉极光/点阵/光环）；应用图标与关于页图标换成 CW2 官方 logo；所有页面右下角（底栏上方）新增带手机图案的液态玻璃圆钮，点击进入「连接」页。
- **关于-更新**：检查更新的 GitHub 仓库地址改为本仓库（Kryon2025/Class-Widgets-2-Phone-Swap-Remote）。

## v0.2.0 · 2026-12-26

- 液态玻璃重制：底栏改用开源 [QWEA0/Liquid-Glass-Android](https://github.com/QWEA0/Liquid-Glass-Android) v2.0.11（MIT）的 LiquidGlassTabBar（SDF 折射 + 色散，选中指示是可按住拖动的玻璃滴，带液态拉伸并吸附到最近标签）；刷新按钮换成 LiquidGlassFab，主操作按钮换成 LiquidGlassButton（按压液态回弹 / 拖动弹性拉伸）。
- 新增「关于」标签页：版本信息、检查更新（GitHub Releases）、更新日志、开源致谢与 MIT 许可证对话框、项目主页。
- 删除 v0.1.0 自绘的 LiquidGlassBar。

## v0.1.0 · 2026-12-25

- 首个手机端版本：课表 / 换课（两节互换、换成其他科目）/ 调休 / 连接配对四个页面；与手表端共用 com.kryon.cw2watch 插件的 BLE 协议；支持多电脑 hostId 令牌、双向解绑。

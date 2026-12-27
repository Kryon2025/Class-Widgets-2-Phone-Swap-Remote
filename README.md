# CW2 课表 · 手机端（CW2Phone）

> 本仓库**只包含手机端 APP（CW2Phone）**的源码、测试与安装包。电脑端 Class Widgets 2 插件（`com.kryon.cw2watch`）与手表端应用是配套的另一个项目，不在本仓库内。

与手表端配套的 Android 手机应用，用蓝牙和电脑上的 Class Widgets 2 沟通。电脑端**不需要另装插件**：手机与手表共用同一个 `com.kryon.cw2watch`（「手表课表 · CW2 Watch」）插件和同一套 BLE 协议。

- 包名：`com.kryon.cw2phone`　应用名：CW2 课表　当前版本：**v0.4.0-beta.2（5）**
- 安装包：[`CW2Phone.apk`](CW2Phone.apk)（约 5.5 MB，Android 12 / API 31 及以上）
- 源码：`src/com/kryon/cw2phone/`（Java，平台 View；液态玻璃由开源库渲染，见下）

## v0.4.0-beta.2（最新测试版）更新

- **修复连接假死 / 扫不到手机**：如果上一次电脑端异常退出（或重启 CW2 时没有正常断开），手机可能仍停在 STATE_CONNECTED、一直在等电脑订阅通知，既不广播又收不到电脑消息（界面显示「已连接电脑，正在握手…」+「电脑没有响应」）。现在 GATT 连上后 12 秒内电脑仍未订阅通知时，手机自动判定为残留连接并重置蓝牙、重新广播；同时清除旧的配对错误提示，电脑重新扫描后即可再连上。

## v0.4.0-beta.1 更新

- **关于-更新支持双通道**：新增「正式版 / 测试版」分段切换，选择会记住（`update_channel`）。当前安装包 versionName 带 `-`（如本测试版 `0.4.0-beta.1`）时默认选中测试版通道，正式版默认正式通道；进入关于页会自动检查一次。
- **检测规则**：请求 GitHub Releases（`?per_page=30`）；跳过 draft；正式版通道只取 `prerelease=false` 且版本号不带 `-` 的 Release；测试版通道只取 `prerelease=true` 或版本号带 `-` 的 Release。每个 Release 必须包含 `.apk` 附件（优先 `CW2Phone*.apk`，否则第一个 `.apk`），按语义化版本号取最高者（预发布 < 同主版本正式版，`beta.1 < beta.2` 等）。
- **显示**：有更新显示「发现新测试版/正式版 vX」+「下载测试版/正式版 vX」；无更新显示「当前已是最新测试版/正式版」；该通道还没有带 APK 的 Release 时显示「暂无已发布的测试版/正式版 APK」；网络/限流/仓库错误分别提示。切换通道会立即重新检查并丢弃旧通道的过期结果。
- **发布流程**：新增 GitHub Actions 工作流 `.github/workflows/release.yml`。推送 `v*` 标签后自动在 Ubuntu runner 上安装 JDK 17 / Gradle 8.13 / Android SDK 36 构建 Release APK，并用 `gh release create` 发布：标签含 `-`（例如 `v0.4.0-beta.1`）自动标记 `--prerelease`（测试版），否则发布为正式版 `--latest`；附件为 `CW2Phone.apk`。已发布的首个测试版：`v0.4.0-beta.1`。

## v0.3.0 更新

- **配对框修复**：电脑 GATT 一连上手机、尚未配对时，App 会自动切到「连接」页并提示「电脑已连上，请输入 6 位配对码」；配对码输入框不再只等通知订阅成功才出现——只要处于已连接(STATE_CONNECTED)或已订阅(STATE_SUBSCRIBED)状态且未配对就显示。若电脑已连上但通知通道尚未就绪，可以先填 6 位配对码，通道就绪 / 收到 pair_required 后自动补发（超时 8 秒退回可重试）。首页状态条同步显示「已连接 · 点此输入配对码 →」。
- **连不上的根因**：电脑端日志显示插件会按蓝牙地址在同时广播的手机、手表里挑一台；之前很可能连到了仍在广播的手表（OPPO Watch X2），手机自然收不到连接。现在手机端广播里加了厂商标记（manufacturer id 0x4B57 + "CW2P"），电脑端插件据此识别手机，新增「优先连接手机」开关（默认开启）。在电脑端 Class Widgets 2 → 设置 → 插件 → 手表课表里可切换；切换后插件会自动重新搜索连接偏好设备。
- **纯色背景**：按需求去掉极光、点阵、光环，页面与窗口背景统一为纯色 #070B12；删除 BackgroundView.java。玻璃组件仍保留（折射页面滚动到其下的标签行/卡片）。
- **CW2 官方图标**：手机端 ic_launcher（桌面图标、关于页图标）换成 Class Widgets 2 的官方 logo（白玻璃叠片 + 黑色 CW）。
- **右下角手机图案**：所有页面右下角（底栏上方）新增一个液态玻璃圆钮，内有手机图案；点击进入「连接」页。

## v0.2.0：接入开源液态玻璃

v0.1.0 的底栏是自己用 Canvas 画的：模糊效果、磨砂圆泡和图标放大都是近似画法，看着像一层灰色气泡，且只有整条 bar 响应手势，选中高亮不跟手、小图标也不能拖。v0.2.0 换成了成熟的开源实现：

### [QWEA0/Liquid-Glass-Android](https://github.com/QWEA0/Liquid-Glass-Android) v2.0.11（MIT License）

- 面向 **Android View 体系**的液态玻璃库（`LiquidGlassView` 是 `FrameLayout` 子类，无需迁移 Compose）；作者 pandadog，Copyright (c) 2025-2026。
- **真实的 SDF 折射**：按圆角矩形 SDF 计算法线与斜面，背景在玻璃边缘被压缩成折射环；**物理色散**：R/G/B 三通道沿法线取不同折射量，边缘出现青/紫光谱边。
- API 33+ 走 AGSL 单 pass 透镜管线；API 31–32 自动回退到经典模糊/色差管线。我们按 JitPack 依赖原样引入，没有改库源码。
- 依赖声明见 `build.gradle.kts`：
  `implementation("com.github.QWEA0:liquidglass:v2.0.11")`（仓库 `https://jitpack.io`）。

### 底栏：`LiquidGlassTabBar`（可拖动玻璃滴）

`src/.../MainActivity.java` 的 `buildRoot()` 里直接使用库的 `LiquidGlassTabBar`，五个标签：**课表 / 换课 / 调休 / 连接 / 关于**（矢量图标见 `res/drawable/ic_tab_*.xml`）。

- 选中项是一颗**真实的玻璃滴**（内部再嵌一层 `LiquidGlassView`，指向标签行）——滑过图标时图标会被透镜弯折、放大，是 iOS 26 风格的招牌效果。
- **按住拖动**：在底栏任意位置按下并横向拖动，玻璃滴跟着手指走并微微鼓起（`scale 1.06`）；松手按最近距离吸附到对应标签，点击切换带过冲弹力与液态拉伸。这就解决了「小按钮无法拖动」——以前四枚图标只是画上去的静态图形；现在整条是库的 TabBar，玻璃滴指示器/标签可拖动、跟手、松手吸附。
- 选中着色 `setSelectedTintColor(0xFF3DD9C8)`，玻璃本体叠加 `setGlassTint(0x26081220)` 的深海暗色。
- `enableDynamicBackground = true`（库要求：背景或玻璃移动时必须打开，否则只采一帧）。

> 之前 v1 录屏里的灰色「大圆泡」实际是旧实现 `LiquidGlassBar.java`（0.2.0 已删除）。不要再尝试用「Canvas 裁剪 + 自截屏磨砂 + 自画椭圆 Path UNION」复刻液态玻璃——纯渐变上看不出折射，圆泡也缺乏玻璃的光学边纹与透镜畸变。

### 小按钮：`LiquidGlassFab` / `LiquidGlassButton`

- 首页右上角刷新按钮 → `LiquidGlassFab`（圆形玻璃，24dp 刷新图标，`setPressScale(0.88f)`）。
  `LiquidGlassFab` / `LiquidGlassButton` 都是 `LiquidGlassView` 子类，自带 `enablePressEffect`：按压缩放、按住拖动的弹性拉伸、透镜在按压处鼓起。
- 主要操作按钮（「去连接电脑」「应用调休」「下载更新」等）→ `LiquidGlassButton`（胶囊玻璃按钮，`setGlassTint(0x663DD9C8)` 淡青染色 + 明确文字色 `0xFFEFFFFB` 保持可读）。
- 次要按钮（描边、危险操作、分段选择器、确认对话框）仍是原来的实色/描边控件——它们文字多、需要禁用态与主题色，保留平台 View 更稳。库的 `LiquidGlassButton` 与 `LiquidGlassFab` 默认开 `enableDynamicBackground`，否则滚动时玻璃里仍是旧背景。

### 背景（v0.3.0 起为纯色）

v0.2.0 曾用极光 + 点阵给折射提供高频细节；v0.3.0 按需求改回**纯色背景**（#070B12），不再有渐变、点阵或光环。液态玻璃底栏与按钮仍然使用同一开源库；当列表/卡片滚动进玻璃下方时依然可以看到模糊与折射，纯色区域则只显示磨砂与玻璃色调。

## 功能（五个标签）

- **课表**：今日课表（含调休/临时换课后的结果）；大卡片展示「正在上课 / 下一节课」、倒计时与进度；课程列表；调休/换课横幅；「撤销今天的临时调整」；离线显示上次同步缓存；右上角液态玻璃刷新按钮。
- **换课**：「两节互换」选两节；「换成其他科目」先选一节课再从全部科目彩色网格中挑新科目；确认对话框；出错提示。
- **调休**：横向选择今天起 14 天内的日期、选择按星期几的课表上课、预览并应用；可「取消这天的调休」。
- **连接**：蓝牙/GATT 状态、本机 ID、MTU、已保存电脑；6 位配对码输入框；「立即同步」「重新启动蓝牙」「解除与这台电脑的绑定」「清除本机全部配对（N 台）」。
- **关于**（v0.2.0 新增）：
  - 应用图标、名称、版本号（取自 `PackageManager`，不写死）。
  - **检查更新**：后台线程请求 GitHub Releases API
    `GET https://api.github.com/repos/Kryon2025/Class-Widgets-2-Phone-Swap-Remote/releases?per_page=10`
    解析 `tag_name` 与 `assets[]`：按「正式版 / 测试版」通道过滤（`prerelease` / 版本号是否带 `-`），只取带 `.apk` 附件的 Release，语义化版本比较取最高；有新版显示「发现新…」+ 下载按钮；无更新显示当前已是最新；该通道暂无 APK / 403 限流 / 404 仓库 / 网络异常分别提示。
    - 已发布测试版 Release（附件 `CW2Phone.apk`）。以后推 `v*` 标签即可由 Actions 自动发版；正式版通道在还没有正式 Release 时会显示「暂无已发布的正式版 APK」。
  - **更新日志**：v0.4.0-beta.1、v0.3.0、v0.2.0、v0.1.0 的中文更新条目（见 `CHANGELOG.md`）。
  - **开源致谢**：Liquid Glass for Android / QWEA0 / MIT License 版权声明；「查看许可证」弹窗读取 `res/raw/liquid_glass_license.txt` 全文；「打开项目」跳转作者仓库。
  - **关于项目**：包名、版本、作者、协议说明、项目主页按钮（指向本手机仓库 GitHub 主页）。
  - 注：应用要联网检查更新，已在清单声明 `INTERNET` 权限；检查只走 HTTPS GET，不上传任何数据。

## 与电脑端的协议（未改动）

与电脑端配套插件「蓝牙换课」（Class Widgets 2 BLE Timetable Swap）通信，协议版本 `PROTOCOL_VERSION = 1`，与手表端使用同一套协议（本仓库 `src/.../ProtocolCodec.java` 为手机端实现；`tests/protocol_ref.py` 是 Python 对照实现，仅用于测试）：

- GATT 服务 UUID `c7a20001-3d8e-4b5a-9f61-2a4e8c1d5b70`，RX 写 / TX notify；手机是 BLE peripheral（GATT server），电脑是 central。
- 帧 = 4 字节大端长度 + UTF-8 JSON，两端按 MTU-3 分片/重组。
- 握手：`welcome(hostId)` → 按 hostId 选 token 发 `hello` → `hello_ok` / `pair_required` → `pair(code)` → `pair_ok`；多电脑 token 表同手表；`unpair` 双向解绑。
- 命令：`state / swap / replace / apply_day / discard_swaps / reschedule / clear_reschedule / refresh`；事件 `event:state`、15 秒心跳、30 秒状态轮询。
- 手机设备 ID 前缀 `p-`（手表是 `w-`）。

> 电脑端插件**同一时刻只保持一台设备的 BLE 连接**。电脑端插件设置里新增了「优先连接手机」开关（默认开启）：同时搜到手机和手表时优先连手机，关闭后优先手表；切换后插件会自动重连偏好设备。若手机一直停在「正在等待电脑连接」，请检查电脑端插件状态并确认该开关已打开。

## 安装与使用

```bash
adb install -r CW2Phone.apk
```

1. 电脑：打开蓝牙 + Class Widgets 2，确保「蓝牙换课」插件已启用并在扫描；插件设置里保持「优先连接手机」开启。
2. 手机：打开蓝牙，启动「CW2 课表」，允许「附近的设备」与通知权限。
3. 手机自动广播并等待电脑连接；电脑一连上手机且尚未配对，App 会自动切到「连接」页显示 6 位配对码输入框（首页状态条也会显示「已连接 · 点此输入配对码 →」）。输入电脑插件设置里显示的配对码即可；若通知通道尚未就绪，可以先填码，就绪后会自动发送。
4. 之后自动同步今日课表；换课、调休、撤销都在手机端操作，电脑端立即生效。

## 构建与测试

构建环境：Gradle 8.13、Android Gradle Plugin 8.13.2、JDK 17、Android SDK Platform 36（compileSdk 36、targetSdk 34、minSdk 31），首次构建需联网拉取 JitPack / Maven 依赖。

```powershell
python tools/build_phone_apk.py --task assembleRelease --gradle "C:/path/to/gradle-8.13/bin/gradle.bat" --gradle-home "C:/path/to/gradle-home" --sdk "C:/path/to/android-sdk" --java-home "C:/Program Files/Java/jdk-17" --stage "C:/Users/Public/cw2phone_apk_build"
```

- Windows 的 aapt2 仍不能处理中文路径：`build_phone_apk.py` 会把 `build.gradle.kts / settings.gradle.kts / gradle.properties / AndroidManifest.xml / src / res / tools/debug.keystore` 复制到**纯 ASCII** 的 `--stage` 再调用 Gradle，最后把 `build/outputs/apk/release/CW2Phone-release.apk` 复制回 `CW2Phone.apk`。
- 预览包（x86_64 模拟器）：`--task assembleDebug --emu`。库的原生 `.so` 只有 `arm64-v8a / armeabi-v7a`；`--emu` 只在 debug 构建里去掉 `lib/**`，让 x86_64 模拟器可以安装（AGSL 管线不需要 `.so`）。Release 始终带两个 arm 原生库。
- 覆盖升级：沿用同一份 `tools/debug.keystore`（CN=CW2Phone, O=Kryon；SHA-256 `86:96:1D:59:0C:CB:54:C7:A5:E7:73:4C:1A:9A:9B:FE:9D:66:46:E6:E1:5F:46:A7:24:D7:BD:69:6A:6A:A3:69`），可覆盖安装旧版。
- 协议互通测试（不依赖 Gradle）：`python tests/protocol_interop_phone.py`。

### 发布新版本（GitHub Actions）

1. 修改 `build.gradle.kts` 的 `versionCode` / `versionName`（测试版用 `0.5.0-beta.1` 这类带 `-` 的写法）。
2. 提交并推送 `main`（或当前分支），再推送标签：

```bash
git tag v0.4.0-beta.2
git push origin v0.4.0-beta.2
```

3. `Release APK` 工作流（`.github/workflows/release.yml`）自动构建并创建 GitHub Release：标签含 `-` → `--prerelease` 测试版；否则 `--latest` 正式版。附件名固定为 `CW2Phone.apk`，手机端「关于 → 检查更新」会按当前通道检测到。

## 目录

```text
.
├─ AndroidManifest.xml
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
├─ CHANGELOG.md
├─ .github/workflows/release.yml   tag 触发构建并发布 Release
├─ res/
│  ├─ drawable/ic_tab_*.xml（5 个底栏矢量图标）、ic_refresh.xml、ic_phone.xml、ic_launcher.png（CW2 官方 logo）
│  └─ raw/liquid_glass_license.txt（开源库 MIT 许可证全文）
├─ src/com/kryon/cw2phone/
│  ├─ MainActivity.java         五个页面 + 关于-更新 + 玻璃组件接入
│  ├─ Ui.java                   色板 / dp / 圆角 Drawable / 文本工具
│  ├─ ProtocolCodec.java        BLE 帧编解码
│  ├─ GattServerManager.java    BLE GATT server + 广播（含手机标记）+ MTU 分片收发
│  ├─ PhoneSession.java         多电脑 welcome/hostId/token、配对（含预填自动发送）、心跳、命令请求
│  ├─ ScheduleState.java        state 快照模型
│  ├─ PhonePrefs.java           本地存储
│  └─ PhoneService.java         前景服务
├─ tools/build_phone_apk.py     Gradle 构建封装（ASCII staging）
├─ tools/debug.keystore         固定签名
├─ tests/protocol_interop_phone.py   手机 Java ↔ 电脑 Python 协议互通测试
├─ tests/protocol_ref.py             测试用 Python 协议参照实现
├─ tests/ProtocolProbe.java          测试用 Java 驱动
└─ CW2Phone.apk                 本地构建的最新 Release 产物（v0.4.0-beta.2；GitHub Releases 由 tag 自动构建发布）
```

## 第三方组件

- **Liquid Glass for Android** — https://github.com/QWEA0/Liquid-Glass-Android — MIT License, Copyright (c) 2025-2026 pandadog；经 JitPack `com.github.QWEA0:liquidglass:v2.0.11` 引入。许可证全文见 `res/raw/liquid_glass_license.txt`，应用内「关于 → 查看许可证」也可阅读。
- 该库传递依赖 Kotlin 标准库、AndroidX Core KTX / Lifecycle / Coroutines 等（由 Gradle 解析并打包）。

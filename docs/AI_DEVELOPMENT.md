# 用 AI 开发 Unimo 眼镜应用

用 Android Studio 或终端打开含 `gradlew` 的仓库根目录。应用运行在 Android 手机上，默认安装 ID 为 `com.unimo.app`，Kotlin 源码 `namespace` 为 `io.github.yingdu`。先按 [README](../README.md) 跑通离线构建与手选经典蓝牙连接，再按插件架构扩展功能。没有真机眼镜时，先用假会话（`GlassesSession` 测试替身）在 JVM 上验证完整业务逻辑。

[项目约定](../AGENTS.md) · [3 步新增 AppModule](development.md) · [会话接口与通信流程](api.md) · [复制中文提示词](#6-可直接复制的中文提示词)

## 1. 选对入口与改动边界

下表路径相对 [app/src/main/java/io/github/yingdu/](../app/src/main/java/io/github/yingdu/)。

| 想做的事 | 先看哪里 | 改动边界 |
| --- | --- | --- |
| 新增眼镜应用与独立配置页 | `appcore/AppModule.kt`、`appcore/AppRegistry.kt`、`features/ChecklistFeature.kt`、`MainActivity.kt` | 在 `features/` 实现 `GlassesApp` + `AppModule`，注册到 `MainActivity` 的 `AppRegistry`，主屏卡带与「系统设置 › 应用设置」双入口自动生效 |
| 调整主屏或设置子页 UI | `ui/screens/`、`ui/widgets/`、`ui/router/ScreenRouter.kt`、`ui/theme/IndustrialTheme.kt` | 全量采用 Android Platform Views + Canvas（零第三方 UI 库）；主屏无底栏；所有系统设置与子页均严格无 HUD 预览且在单 Activity 内切换 |
| 修改状态映射、收敛或日志 | `ui/state/UiModels.kt`、`UiStateMapper.kt`、`EventLogStore.kt` | 保持纯函数与不可变模型：未知值保留 `null -> "—"` / `"--"`；四键极性不变；16 条脱敏日志禁止含地址/设备名/正文/音频 |
| 管理活跃应用、镜像或停麦 | `appcore/AppCoordinator.kt`、`appcore/Hud2bppDecoder.kt` | 协调器包装 `api/AppHost`，不要在业务层另建 `AppHost` 或重复订阅 `GlassesSession` |
| 查设备会话能力与协议边界 | [api/GlassesSession.kt](../app/src/main/java/io/github/yingdu/api/GlassesSession.kt)、[docs/api.md](api.md) | `GlassesService.kt`、`NimoClient.kt`、`NimoProtocol.kt`、`TempleClicks.kt`、`api/*` 默认只读不改 |
| 点阵绘图或原始音频 | `display/Frame.kt`、`display/Fonts.kt`、`display/PixelFont.kt`、`audio/NimoMic.kt` | 这些类仍在 `io.github.yingdu` 包。字体由服务初始化，音频只提供原始 Opus 帧 |

## 2. 3 步新增一个 `AppModule`（含独立配置子页）

仓库内已自带 3 个参考模块：
- **`01 问候`**（`features/HelloGlasses.kt`）：纯文字 `PROMPTER` + 右镜腿单击更新 + 手机 HUD 文本镜像；
- **`02 测试图`**（`features/HelloGlasses.kt`）：`Frame(...).done()` 输出 19,210B 2bpp 图像 + 协调器自动截取并镜像到手机 HUD；
- **`03 清单`**（`features/ChecklistFeature.kt`）：镜腿左/右单击翻项、首尾限幅 + `hasConfigScreen = true` 独立配置子页 + `SharedPreferences` 本地持久化。

新增第 4 个模块（例如提词卡片、离线倒计时或自定义清单）遵循固定 3 步：

1. **在 `features/` 编写 `GlassesApp` + `AppModule`**：
   - 纯文字模块在 `onOpen()` / `onInput()` 中调用 `session.showText(...)`，成功后回调 `mirror(HudPreview.Text(...))` 并通过 `onResult(result)` 上报结果；
   - 图像模块覆写 `render(): ByteArray?` 返回 `Frame(...).done()`，由 `AppCoordinator` 自动调用 `session.showImage` 并更新 `HudPreview.Image2bpp`；内容变化时调用 `coordinator.redrawCurrent()`；
   - 如需独立设置页，设置 `override val hasConfigScreen = true`，并在 `createConfigScreen(context, session, onBack)` 中返回复用 `buildSubPageHeader` 的暖沙全屏 View（**严禁嵌套 HUD 预览**）。
2. **在 `MainActivity.kt` 的 `AppRegistry` 注册模块**：
   - 注册顺序即主屏双列 Braun 符号卡带的展示顺序；
   - 声明 `hasConfigScreen = true` 的模块会自动出现在「系统设置 › 应用设置」列表，点按自动压入 `ScreenRoute.AppConfig(module.id)`，返回时销毁视图、下次重进重建以读取最新配置。
3. **编写 JVM 假会话测试并跑通构建**：
   - 覆盖注册表校验、未就绪拒绝、输入响应与边界限幅、退出/`EXITED`/`onPageLost`/`BUSY`/`onClose` 后停响应、发送失败不写镜像，以及配置读写测试。

完整可运行的 `CounterModule` 示例代码见 [开发指南 · 3 步新增一个 AppModule](development.md#3-步新增一个-appmodule含独立配置子页)。

## 3. 会话、路由与核心不变量

1. **绑定、可见性与单 Activity 路由**：沿用 `MainActivity.onStart` 的 `BIND_AUTO_CREATE`。在 `onServiceConnected` 拿到 `GlassesService.LocalBinder.session` 后，按顺序执行 `setVisible(true)`、`addListener(this)` 并创建唯一的 `AppCoordinator(session)`。所有系统设置、视场位置、关于眼镜、日志和应用配置子页均经 `ScreenRouter` 在同 Activity 内切换（API 33+ 动态接管 `OnBackInvokedCallback`，低版本兼容 `onBackPressed`），**绝不启动新 Activity 触发 `onStop()`/`detach()`**，从而保证开着 `02 测试图` 进入「视场位置」时眼镜显示不中断。
2. **冷启动与经典蓝牙手选**：冷启动绝不自动连接上次设备。Android 12+ 先申请 `BLUETOOTH_CONNECT`，Android 13+ 独立按需申请 `POST_NOTIFICATIONS`。底部抽屉（`DevicePickerSheet` + `DevicePickerModel`）置顶推荐经典蓝牙眼镜、剥离 MAC 地址并明确警示/拦截 `_BLE` 条目。握手成功后服务才记住地址，`forgetDevice()` 仅清本地记忆。
3. **未知值与四键极性**：未知电量、固件、亮度、视场档位与开关状态必须保留 `null -> "—"`（2 位数显 `"--"`），绝不伪装为 `0%` 或关闭。HUD 底部四枚硬件键严格纯图标、无额外 LED 状态点，统一「启用/亮屏=点亮，关闭/息屏/未知/未连接=暗灰凹陷」：
   - 自动亮度 `☀A`（`AUTO_BRIGHTNESS`）
   - 麦克风 `🎙`（默认关带斜杠暗灰，显式开亮红，退页/断线/`close()` 自动停麦）
   - 抬头显示 `↑`（`HEAD_UP`，芥末黄）
   - 屏幕开关 `⏻`（`DISPLAY_OFF == false` 亮屏信号橙点亮；`DISPLAY_OFF == true` / 未知 / 未连接暗灰凹陷）
4. **写操作节流与回报收敛**：16 格亮度条与 2D 光路调节仪（326×264 逻辑视口，`OpticalFrustumMath` 经全部 121 组坐标零越界单测）在拖动期间保持 60fps 本地跟手，以 120ms 节流 + 松手去重补发向眼镜写值，并经 `PendingControlState` 在 1.8s 窗口内等待固件回报收敛（断线立即清空）。
5. **退出范围**：再次点按已激活卡带或点 HUD `× 退出` 仅退出当前显示并自动停麦，保留蓝牙连接；重连排队时可点 `× 取消重发` 直达 `session.quitCurrent()`；切后台触发 `onStop()` 执行 `detach()` 释放界面与显示，前台服务维持手动连接；仅「系统设置 › 停止服务并退出」调用 `detach(shutdown = true)` 彻底结束服务。

### 其他可用会话命令

| 能力 | 调用与限制 |
| --- | --- |
| 文字 | `showText("正文", status = "1/3")` 默认用 `PROMPTER`。备用页 `DisplayPage.NOTE` 要求 `status = null`。长度按 UTF-8 字节校验 |
| 图像 | 固件 NAV 页接收 452 × 170 的 2bpp 图像，严格 19,210 字节，高位像素在前，0 最亮。无需地图服务 |
| 设备设置 | `setBrightnessLevel` 取 0..16，`setDisplayLevel` 的 `HEIGHT` 或 `DISTANCE` 取 0..10。`setGlassesSetting` 支持 `HEAD_UP`、`AUTO_BRIGHTNESS`、`DISPLAY_OFF`。只在用户操作时写入 |
| 弹窗 | `popup(title, text)` 标题/正文分别按 51 / 256 UTF-8 字节截断；日志只记 `POPUP · OK/ERR`，绝不写正文 |
| 眼镜麦克风 | 默认关闭。显式开启前检查 `micAvailable`，用完与断线自动 `micStop()`；不保存或打印原始音频 |

## 4. 排查连接与保护只读驱动

先打开「系统设置 › 关于应用 › 日志」查看最近 16 条脱敏内存事件流（`EventLogStore`），再核对主屏错误提示条。需要更细信息时，在 Android Studio 给 `GlassesService.Session.onFailure`、`NimoClient.startHandshake` 与 `finishHandshake` 设断点。

| 卡在哪里 | 先检查 |
| --- | --- |
| 无设备、`PERMISSION`、`FOREGROUND` | 蓝牙开关、系统配对、附近设备授权、发起连接时 Activity 是否可见 |
| `CONNECT`、`DISCOVERY`、`SUBSCRIPTION` | 是否误选 `_BLE`、是否有其他客户端占用连接、服务发现与 RX 通知/CCCD 写入 |
| `TWS_TIMEOUT`、`CLOCK_SYNC` | 两侧镜腿是否开机、有电且互联，是否收到校时 ACK。绝不强行置 READY |
| `BUSY`、已受理却无画面 | 退出占用页面，查看日志中 `PAGE_LOST`/`ERR · BUSY`，先试 `01 问候` 再试 `02 测试图` |
| `DISCONNECTED` 且 `retry > 0` | 服务仍在等待重试，主屏 HUD 右上角浮现 `× 取消重发`；彻底停止重试请点顶部胶囊选「断开连接」 |

除非明确排障驱动缺陷，否则保持 `NimoProtocol.kt`、`NimoClient.kt`、`GlassesService.kt`、`TempleClicks.kt` 与 `api/*` 只读不改。若确需修改底层，先补复现单测并完整核对 BR/EDR（0x7033 / TX 0x2021 / RX 0x2022）、TWS 10s / 校时 ACK 5s×3、帧头 `0xBF` / CRC16 与主页拉取应答。

## 5. 构建、测试与交付

准备 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0（或复用 `/Volumes/SubDisk/unimo/.toolchain` 离线工具链）。在仓库根目录执行：

```sh
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest
git diff --check
git status --short
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，测试报告位于 `app/build/reports/tests/testDebugUnitTest/index.html`。

| 验证层次 | 做什么，如何记录 |
| --- | --- |
| JVM 单元测试 | 位于 `app/src/test/java/io/github/yingdu/`：核心协议与回归（`GlassesCoreTest`、`TempleClicksTest`、`regression/WireRegressionTest`、`regression/SessionListenersTest`、`regression/AppHostAndStateRegressionTest`）、核心底座（`Hud2bppDecoderTest`、`AppCoordinatorTest`、`UiStateMapperTest`、`ScreenRouterTest`）、控件与光路（`OpticalFrustumMathTest` 121 组零越界、`OpticsDragControllerTest`、`BrightnessDragControllerTest`、`DevicePickerModelTest`）及功能模块（`HelloGlassesModuleTest`、`ChecklistFeatureTest`）。如实报告命令与用例总数 |
| 手机本地运行 | 记录机型与 Android 版本，核对冷启动不自动连、拒权提示、单 Activity 路由返键、离线编辑清单、切后台保活与彻底退出 |
| 手机配真机眼镜 | 记录固件版本与实际目视观察：避开 `_BLE` 握手就绪、`01`/`02`/`03` 投屏与 HUD 镜像、16 格亮度、四键极性、亮着 `02 测试图` 进「视场位置」实调光路、`POP ↗` 弹窗、断线恢复与取消重发。未实测项明确标明「待真机验证」，绝不把「请求已受理」写成「眼镜已显示」 |

## 6. 可直接复制的中文提示词

### 新增一个带独立配置页的 `AppModule`

```text
先读 AGENTS.md 和 docs/development.md。参照 features/ChecklistFeature.kt 的 AppModule 写法，在 features/ 新增一个「04 离线提词」模块：支持镜腿左/右单击翻页、首尾边界限幅、同步镜像到手机 HUD，并实现 hasConfigScreen = true 的无 HUD 独立配置子页（使用 SharedPreferences 离线编辑分段文本）。注册到 MainActivity 的 AppRegistry，不新增依赖或权限，不改底层驱动。补齐假会话单测与持久化测试，执行离线构建与全套单测并分开报告 JVM 结果与待真机验证项。
```

### 新增一张 2bpp 图像功能卡带

```text
先读 AGENTS.md 和 docs/AI_DEVELOPMENT.md。参考 features/HelloGlasses.kt 的 TestPatternModule，在 features/ 实现一个「04 电量状态卡」AppModule：在 render() 中用 Frame(fontPx = 24) 绘制当前快照的电量、充电状态和固件版本（未知值显示 "—"，区分 0% 与未知），由 AppCoordinator 自动发送并镜像到主屏 452×170 HUD。注册到 AppRegistry，补齐格式化与未就绪单测，列出双眼目视检查清单。
```

### 扩展系统设置或诊断视图

```text
先读 AGENTS.md 和 ui/router/ScreenRouter.kt。在系统设置「关于应用」分组下新增一个无 HUD 诊断子页，复用 buildSubPageHeader 和 UiStateMapper 展示脱敏后的连接快照摘要（禁止显示蓝牙地址、原始设备名与音频数据），接入 ScreenRouter 路由栈与返回键，不触发 MainActivity.onStop()。补 ScreenRouter 与映射单测，执行构建与单测。
```

### 排查连接或显示问题

```text
手选已配对眼镜后未就绪或画面未显示。先根据「系统设置 › 关于应用 › 日志」的最近 16 条脱敏事件、主屏错误提示和 snapshot.retry 定位最后成功阶段，再沿蓝牙权限、BR/EDR 通道、RX 订阅、TWS 互联、校时 ACK 与 BUSY/PAGE_LOST 排查。区分事实与推测，不绕过握手或盲改超时；定位后先补复现单测再做最小修复。
```

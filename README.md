<p align="left">
  <img src="docs/images/icon.png" alt="Unimo 图标" width="76" />
</p>

# Unimo

用 Android 手机连接已配对的 Nimo 智能眼镜，在手机上运行可扩展的离线 Kotlin 功能。眼镜负责显示与镜腿输入，无需向眼镜侧安装 APK。工程只有一个 `:app` 模块，运行时完全离线、零第三方运行时依赖，无需账号、API Key、厂商 SDK 或云端语音模型。冷启动仅绑定服务，需用户手动选择已配对的经典蓝牙眼镜后才建立连接。

| 想做的事 | 从这里开始 |
| --- | --- |
| 第一次构建与运行 | 按本页构建安装，连接后体验 `01 问候` / `02 测试图` / `03 清单` |
| 3 步新增一个 `AppModule`（含独立配置子页） | [开发指南](docs/development.md) 含代码地图、双入口注册指南与最小连接页 |
| 查连接状态、会话命令、事件和错误码 | [会话接口与通信流程](docs/api.md) |
| 排查构建、权限、掉线、视场与显示问题 | [真机调试与常见问题](docs/debugging.md) |
| 让 AI 按 Unimo 架构协作扩展功能 | [项目约定](AGENTS.md) 和 [AI 开发指南](docs/AI_DEVELOPMENT.md) |

## 1. 产品界面与架构概览

Unimo 采用 **Industrial Tactile（Teenage Engineering × Braun）** 交互体系与 **单 Activity 内置路由栈（`ScreenRouter`）**（以下界面预览按当前 V12 实现渲染）：

| 主屏 · HUD 控台与符号卡带 | 系统设置 · 三级分组菜单 | 视场位置 · 2D 透视光路调节仪 |
| :---: | :---: | :---: |
| <img src="docs/images/ui-home.png" alt="Unimo 主屏界面预览" width="260" /> | <img src="docs/images/ui-settings.png" alt="Unimo 系统设置界面预览" width="260" /> | <img src="docs/images/ui-optics.png" alt="Unimo 视场位置界面预览" width="260" /> |
| 452×170 2bpp 波导镜像、16 格亮度条、4 枚硬件键与 3 枚符号卡带 | 动态应用设置（清单）、眼镜设置、关于应用与停止服务退出 | 单 Activity 路由切换不中断眼镜画面，0–10 档视距/高度实时校准 |

- **无底部导航栏主屏（`HomeScreen`）**：
  - **顶部品牌与设备栏**：左侧扬声器点阵格栅 + `UNIMO` 字标与信号橙圆点；右侧暗色在线与 5 格电量胶囊（未知电量严格展示 `—` 与暗格，点击管理经典蓝牙连接/断开）+ 右上角 `⚙` 系统设置圆键。
  - **炭黑沉浸 HUD 控台**：严格锁定 `452:170` 物理比例的绿光波导实时镜像视窗（支持 2bpp 像素镜像与文字波导双模，仅投屏中/重连排队时右上角浮现 `× 退出` / `× 取消重发`）；下方为 16 格可点拖分段 LED 亮度条（1–12 橙 / 13–16 绿，120ms 节流与固件回报收敛）及 4 枚无额外状态点的纯图标圆柱硬件键：
    1. 自动亮度 `☀A`（`AUTO_BRIGHTNESS`）
    2. 眼镜麦克风 `🎙`（默认关闭带斜杠暗灰，显式开启亮红，`micStart`/`micStop`，断线/退页/退出自动停麦）
    3. 抬头显示 `↑`（`HEAD_UP`，芥末黄点亮）
    4. 屏幕开关 `⏻`（`DISPLAY_OFF`：亮屏 `DISPLAY_OFF == false` 信号橙点亮；息屏 `DISPLAY_OFF == true` 或未知/未连接呈暗灰凹陷）
  - **双列 Braun 符号卡带**：由 `AppModule` + `AppRegistry` 插件注册表驱动，首批仅展示已实现可运行的 3 个模块：**`01 问候` / `02 测试图` / `03 清单`**（无灰色占位）；点击开启投屏，再次点击已激活卡带即退出显示。
  - **快捷弹窗条**：底部单行输入 + `POP ↗` 发送眼镜原生弹窗（不自动弹键盘，日志仅记录发送结果，不落盘正文）。
- **单 Activity 系统设置体系（全屏严格无 HUD 预览）**：
  - 所有设置与子页均由 `ScreenRouter` 在单一 `MainActivity` 内切换，绝不触发 `onStop()` / `detach()`——开着 `02 测试图` 进入「视场位置」时眼镜画面持续在线，可直接边看边调。
  - **应用设置**：动态列出实现 `createConfigScreen` 的 `AppModule`（首批为 `清单` 离线增删排序配置子页）。
  - **眼镜设置**：`视场位置`（独立 2D 真透视视锥光路调节仪，支持拖底部视距轨、右侧高度轨及直接拖虚像屏，0–10 档防抖下发）、`关于眼镜`（脱敏设备名、固件、电量充电、链路/TWS、权限状态卡与忘记本地记忆设备）。
  - **关于应用**：`开源许可`（调用 `Legal.show` 查阅本地许可文本）、`版本号`、`检查更新`（离线版本提示，零联网）、`日志`（最近 16 条脱敏内存事件流）。
  - **底部操作**：`停止服务并退出`（调用 `shutdown()` 彻底结束前台服务与连接）。

## 2. 取得工程源码

若收到的是源码包，解压后进入包含 `gradlew`、`settings.gradle.kts` 和 `app/` 的目录，直接从第 3 节开始。若解压工具未保留执行权限，在这个目录运行 `chmod +x gradlew`。使用完整仓库文件（包含 `GlassesService.kt`、`api/GlassesSession.kt`、`appcore/` 与 `ui/`）。上游 NimoGo 是只读原版对照，无法通过克隆上游获得本应用。

仅在原开发工作区内使用下面的路径：

```sh
cd /Volumes/SubDisk/unimo/unimo
test -f app/src/main/java/io/github/yingdu/api/GlassesSession.kt
```

## 3. 准备 Android 环境

| 项目 | 当前配置 |
| --- | --- |
| 应用标识 | 应用名 `Unimo`，默认安装 ID `com.unimo.app`（禁止使用原版 `io.github.nimogo`），Kotlin 源码 `namespace` 保持 `io.github.yingdu` |
| Java 与 Gradle | JDK 17，Java 与 Kotlin 目标均为 17。仓库自带 Gradle Wrapper 8.13 |
| 插件 | Android Gradle Plugin 8.13.2，Kotlin Android 2.3.0 |
| SDK | compileSdk 36，targetSdk 34，minSdk 26。已验证的 Build Tools 为 35.0.0 |
| 依赖与权限 | 运行时仅使用 Android 平台与 Kotlin 标准库，零第三方依赖、零网络权限。单元测试用 JUnit 4.13.2 |
| 手机 | Android 8.0 或更高版本，支持经典蓝牙。安装调试需 Platform Tools 中的 adb 或 Android Studio |

以下命令面向 macOS / Linux 的 zsh 或 bash。先安装 JDK 17 和 Android SDK Command-line Tools，或在 Android Studio 的 SDK Manager 中安装 Platform 36、Build Tools 35.0.0 和 Platform Tools，按本机位置替换路径：

```sh
export JAVA_HOME="/path/to/jdk-17"
export ANDROID_HOME="/path/to/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
java -version
sdkmanager --licenses
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

也可在工程根目录的 `local.properties` 中指定 `sdk.dir=/absolute/path/to/Android/sdk`（已被 Git 忽略，勿提交本机路径、密钥或签名文件）。

## 4. 构建、测试和启动

首次在线构建需要下载 Gradle 和依赖。Windows 使用 `gradlew.bat`。也可用 Android Studio 打开工程根目录，选 JDK 17 运行 `app`：

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

如果使用本工作区已有的 macOS 离线工具链（`/Volumes/SubDisk/unimo/.toolchain`），可在仓库根目录直接执行离线构建与单测：

```sh
export JAVA_HOME="/Volumes/SubDisk/unimo/.toolchain/jdk-17/Contents/Home"
export ANDROID_HOME="/Volumes/SubDisk/unimo/.toolchain/android-sdk"
export GRADLE_USER_HOME="/Volumes/SubDisk/unimo/.toolchain/gradle-home"
export ANDROID_USER_HOME="/Volumes/SubDisk/unimo/.toolchain/android-user"
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest
git diff --check
```

调试包输出至 `app/build/outputs/apk/debug/app-debug.apk`。手机开启 USB 调试并授权电脑后安装启动：

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.unimo.app/io.github.yingdu.MainActivity
```

默认安装 ID 为 `com.unimo.app`。需要并存多套安装时，可在构建命令附加 `-PunimoApplicationId=com.example.myglasses` 并同步替换启动命令斜杠前的 ID。源码命名空间保持 `io.github.yingdu`，构建脚本禁止使用原版 ID `io.github.nimogo`。应用名称定义在 [strings.xml](app/src/main/res/values/strings.xml)。

## 5. 在眼镜上看到第一条消息

1. 打开手机蓝牙，在系统设置中配对眼镜的经典蓝牙设备。让两侧镜腿开机并靠近手机，关闭其他可能占用眼镜的客户端。
2. 打开 **Unimo**。冷启动不会自动连接；点击右上角设备胶囊，Android 12 起按提示授予「附近设备（`BLUETOOTH_CONNECT`）」权限。保活通知权限（Android 13+ `POST_NOTIFICATIONS`）可在「系统设置 › 眼镜设置 › 关于眼镜」中按需开启，拒绝仍可连接。
3. 在底部经典蓝牙抽屉中选择眼镜条目，**务必避开名称以 `_BLE` 结尾的低功耗旁路条目**（界面会主动警示并拦截）。等到胶囊显示「在线」，电量、充电、固件与设置档位可能晚于就绪陆续回报，未知值显示为 `—` / `--`。
4. 点按主屏双列卡带：
   - **`01 问候`**：手机 HUD 同步镜像文字，目视眼镜确认「你好，Nimo！」；单击右镜腿验证更新为「收到右侧单击」。
   - **`02 测试图`**：手机 HUD 像素级镜像 452×170 2bpp 波导图，目视双眼核对文字、边框与灰阶；此时点右上角 `⚙` 进入「眼镜设置 › 视场位置」，拖动视距/高度轨或直接拖拽虚像屏实时校准，画面持续在线不中断。
   - **`03 清单`**：用左右镜腿单击上下翻阅离线清单；可在「系统设置 › 应用设置 › 清单」中增删、排序或恢复默认，若清单正在投屏会自动刷新。
5. 再次点击已激活卡带或点 HUD 右上角 `× 退出` 退出显示（保留连接）；重连排队期间可点 `× 取消重发`。点右上角胶囊可管理断开或忘记设备；切到后台保留前台连接，需要彻底结束时进 `⚙` 系统设置点底部「停止服务并退出」。

> 请求返回成功仅代表手机本地受理，实际显示、手势、光学调节与麦克风行为均需在目标手机配真机眼镜目视与实测确认。

## 相对上游 NimoGo 的取舍

| 范围 | 变化 |
| --- | --- |
| 保留底层驱动（只读） | 已配对 BR/EDR GATT、双镜腿 TWS 互联与校时确认、状态查询、有限重连、输入去重、固件主页拉取应答、`GlassesService`、`api/GlassesSession`、`api/GlassesApp` |
| 保留设备能力 | PROMPTER / NOTE 文字、借用固件 NAV 页显示 452×170 2bpp 图片、原生弹窗、亮度/视场/开关设置、默认关闭的眼镜原始 Opus 帧 |
| 重构与新增 | 落地 Unimo Industrial Tactile V12 界面、`ScreenRouter` 单 Activity 路由栈、`AppModule` + `AppRegistry` 双入口插件体系、`AppCoordinator` + 2bpp HUD 实时镜像、2D 真透视光路调节仪、`03 清单` 及独立配置子页与全量 JVM 单测 |
| 保持移除 | 上游书库/阅读、天气行情、导航地图、语音识别/翻译、网络云端轮询、通知转发、商业授权、在线更新与签名发布 |

## 来源与许可

本项目基于 [NimoGo v1.7.24](https://github.com/sherlock202/nimogo/tree/9b0ce1b1e0f3e4fece8aec4d8079b8f1e817d9a7) 精简演进，沿用萤读 Yingdu 及从 MentraOS 移植的 Nimo 驱动。代码采用 [Apache License 2.0](LICENSE)，修改与归属见 [NOTICE](NOTICE)。12 像素 Fusion Pixel Font 和 16 像素 GNU Unifont 点阵字体随附 [SIL OFL 1.1 许可](app/src/main/assets/fonts/)。二次分发时请保留适用的许可、归属及修改说明。应用内「系统设置 › 关于应用 › 开源许可」直接读取本地许可文件。

# Nimo Scaffold

用 Android 手机连接已配对的 Nimo 智能眼镜，在手机上运行自己的 Kotlin 功能。眼镜负责显示和输入，无需把 APK 装到眼镜上。工程只有一个 `:app` 模块，运行时不联网，无需账号、API Key、厂商 SDK 或语音模型。打开应用只绑定服务，手动选设备后才连接。

| 想做的事 | 从这里开始 |
| --- | --- |
| 第一次运行 | 按本页构建，连接后发一条问候 |
| 添加功能或换掉调试页 | [开发指南](docs/development.md) 含可替换的最小 Activity、计数器和绘图示例 |
| 查连接状态、方法、事件和错误 | [会话接口与通信流程](docs/api.md) |
| 排查构建、授权、掉线和显示问题 | [真机调试与常见问题](docs/debugging.md) |
| 让 AI 协助开发自己的功能 | [项目约定](AGENTS.md) 和 [AI 开发指南](docs/AI_DEVELOPMENT.md) |

## 1. 取得脚手架源码

若收到的是源码包，解压后进入包含 `gradlew`、`settings.gradle.kts` 和 `app/` 的目录，直接从第 2 节开始。若解压工具未保留执行权限，在这个目录运行 `chmod +x gradlew`。使用脚手架的完整文件，包含 `GlassesService.kt` 和 `api/GlassesSession.kt`。上游 NimoGo 是原版对照，无法通过克隆上游获得此精简版。

仅在原开发工作区内使用下面的路径。

```sh
cd /Volumes/SubDisk/unimo/nimo-scaffold
test -f app/src/main/java/io/github/yingdu/api/GlassesSession.kt
```

已有独立的脚手架 Git 仓库时，也可用以下命令获取。先将环境变量 `SCAFFOLD_REPO` 设为已包含完整脚手架的仓库地址或本地仓库路径，勿把凭据写入地址。Git 克隆仅含已提交的文件。

```sh
git clone "${SCAFFOLD_REPO:?请指定脚手架仓库}" nimo-scaffold
cd nimo-scaffold
test -f app/src/main/java/io/github/yingdu/GlassesService.kt
```

## 2. 准备 Android 环境

| 项目 | 当前配置 |
| --- | --- |
| Java 与 Gradle | JDK 17，Java 与 Kotlin 目标均为 17。仓库自带 Gradle Wrapper 8.13 |
| 插件 | Android Gradle Plugin 8.13.2，Kotlin Android 2.3.0 |
| SDK | compileSdk 36，targetSdk 34，minSdk 26。已验证的 Build Tools 为 35.0.0 |
| 依赖 | 运行时为 Android 平台、Kotlin 标准库及其注解依赖。单元测试用 JUnit 4.13.2 |
| 手机 | Android 8.0 或更高版本，支持经典蓝牙。安装调试需 Platform Tools 中的 adb 或 Android Studio |

以下命令面向 macOS / Linux 的 zsh 或 bash。先安装 JDK 17 和 Android SDK Command-line Tools，或在 Android Studio 的 SDK Manager 中安装 Platform 36、Build Tools 35.0.0 和 Platform Tools。按本机位置替换两个示例路径。已用 SDK Manager 装齐时，跳过两条 sdkmanager 命令。

```sh
export JAVA_HOME="/path/to/jdk-17"
export ANDROID_HOME="/path/to/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
java -version
sdkmanager --licenses
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

也可在工程根目录的 `local.properties` 中指定 SDK，Gradle 会读取它。终端仍需能找到 adb。该文件已被 Git 忽略，勿提交本机路径、密钥或签名文件。

```properties
sdk.dir=/absolute/path/to/Android/sdk
```

## 3. 构建、测试和启动

首次构建需要下载 Gradle 和依赖，确保可访问 Gradle 分发站、Google Maven、Maven Central 和 Gradle Plugin Portal。Windows 使用 `gradlew.bat`。也可用 Android Studio 打开工程根目录，选 JDK 17，在手机上运行 `app`。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

如果使用本工作区已有的 macOS 工具链，且上级目录仍含完整的 `.toolchain` 和构建缓存，也可以在脚手架根目录直接执行下列离线构建。该工具链不随源码分发，安装到手机仍需单独准备 adb。

```sh
export JAVA_HOME="$PWD/../.toolchain/jdk-17/Contents/Home"
export ANDROID_HOME="$PWD/../.toolchain/android-sdk"
export GRADLE_USER_HOME="$PWD/../.toolchain/gradle-home"
export ANDROID_USER_HOME="$PWD/../.toolchain/android-user"
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest
```

调试包在 `app/build/outputs/apk/debug/app-debug.apk`。手机开启 USB 调试并确认电脑授权。下面假设只接了一台已授权设备，`adb devices` 应列出状态为 `device` 的手机。安装命令会更新相同安装 ID、相同签名的应用。

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.nimogo.scaffold/io.github.yingdu.MainActivity
```

默认安装 ID 为 `io.github.nimogo.scaffold`。创建自己的应用可在构建命令加 `-PscaffoldApplicationId=com.example.myglasses`，同时替换启动命令斜杠前的 ID。源码命名空间保持 `io.github.yingdu`。构建脚本禁止使用原版 ID `io.github.nimogo`。应用名称见 [strings.xml](app/src/main/res/values/strings.xml)，调试页标题和前台通知标题还有独立文字。

## 4. 在眼镜上看到第一条消息

1. 打开手机蓝牙，在系统设置中配对眼镜的经典蓝牙设备。让两侧镜腿开机并靠近手机，断开其他可能占用眼镜的客户端。
2. 打开 Nimo Scaffold。Android 12 起点「允许蓝牙连接」并允许附近设备。Android 13 起可单独允许通知，拒绝通知仍可连接。
3. 点「选择已配对设备并连接」，避开名称以 `_BLE` 结尾的条目。列表仅来自系统配对记录。等到「已就绪」，电量、充电和固件信息可稍后出现。
4. 点「发文字」，目视确认「你好，Nimo！」。单击右镜腿，若收到对应输入，文字会变为「收到右侧单击」。点「发测试图」核对双眼的中文、边框和灰阶。「请求已受理」只表示本地调用成功。
5. 「退出显示」保留蓝牙连接。等待重连时「取消重发」可撤销当前示例画面。「断开连接」会停止重试。「忘记设备」仅清除本机记忆。「停止并退出」结束会话并关闭页面。

切到后台或重建页面会关闭示例显示，手动启动的前台服务可继续连接。冷启动不会根据上次设备自动连接。当前验证范围为构建与本地测试，授权、蓝牙握手、显示、手势和麦克风需在目标手机与眼镜上确认。

## 相对原版的取舍

| 范围 | 变化 |
| --- | --- |
| 保留 | 已配对 BR/EDR GATT、镜腿互联与校时确认、状态查询、有限重连、输入去重、固件主页拉取应答 |
| 保留 | PROMPTER / NOTE 文字、借用固件 NAV 页显示图片、原生弹窗、显式设置、默认关闭的眼镜原始 Opus 帧 |
| 拆分或替换 | ReaderService 与多页面入口换成 GlassesService、会话接口、可选 AppHost 和单页示例。独立出 Frame、点阵字库、音频解析及测试，CI 仅检查调试构建和单元测试 |
| 移除 | 书库、阅读和跟读、菜单、卡片、看板、天气行情、日历步数、地图导航与景点、表盘计时、健康、聚会及游戏 |
| 移除 | 语音菜单、录音存储、解码识别、记忆、字幕翻译、助手聊天与代理、网络和云端轮询、通知监听转发、官方联动、商业授权、更新和签名发布 |

保留 NAV 固件页无需地图服务。眼镜弹窗由应用主动发出，无需读取手机通知。

## 来源与许可

本项目基于 [NimoGo v1.7.24](https://github.com/sherlock202/nimogo/tree/9b0ce1b1e0f3e4fece8aec4d8079b8f1e817d9a7)，沿用萤读 Yingdu 及从 MentraOS 移植的 Nimo 驱动。代码采用 [Apache License 2.0](LICENSE)，修改和归属见 [NOTICE](NOTICE)。12 像素 Fusion Pixel Font 和 16 像素 GNU Unifont 点阵字体随附 [SIL OFL 1.1 许可](app/src/main/assets/fonts/)。二次分发时保留适用的许可、归属及修改说明。应用内「开源与隐私」读取本地许可文件。

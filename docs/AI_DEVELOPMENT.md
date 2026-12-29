# 用 AI 开发 Nimo 眼镜应用

用 Android Studio 打开含 `gradlew` 的仓库根目录。应用运行在手机上。先按 [README](../README.md) 跑通手选连接和“发文字”，再替换示例。没有眼镜时，可先用假会话验证业务逻辑。

[项目约定](../AGENTS.md) · [计数器与最小连接页](development.md) · [会话接口与通信流程](api.md) · [复制中文提示词](#6-可直接复制的中文提示词)

## 1. 选对入口

下表路径相对 [app/src/main/java/io/github/yingdu/](../app/src/main/java/io/github/yingdu/)。安装 ID 默认是 `io.github.nimogo.scaffold`，源码命名空间是 `io.github.yingdu`。

| 想做的事 | 先看哪里 | 改动边界 |
| --- | --- | --- |
| 加手机页或按钮 | `sample/DebugPage.kt`、`sample/DebugState.kt`、`MainActivity.kt` | 现有界面用原生 View。页面渲染快照，Activity 负责权限、绑定和操作分发 |
| 做眼镜功能 | `features/HelloGlasses.kt`、`api/GlassesApp.kt` | 模仿 `HelloGlasses` 或 `TestPattern`，用已有宿主切换功能，业务状态留在功能内 |
| 查可调用接口 | [api/GlassesSession.kt](../app/src/main/java/io/github/yingdu/api/GlassesSession.kt)、`GlassesService.kt` | 接口定义命令、快照、事件和错误，服务负责前台连接、记忆、重发和清理 |
| 画图或取音频 | `display/Frame.kt`、`display/Fonts.kt`、`display/PixelFont.kt`、`audio/NimoMic.kt` | 这些类仍在 `io.github.yingdu` 包。字体由服务初始化，音频只提供原始 Opus 帧 |
| 定位底层问题 | `NimoClient.kt`、`NimoProtocol.kt`、`TempleClicks.kt` | 分别负责 GATT 与握手、帧编解码、镜腿点击去重。应用直接使用 `GlassesInput` |

## 2. 用镜腿单击翻阅离线清单

以下是可选练习。新建 `features/Checklist.kt`，右击向后翻，左击向前翻。到达首尾后不重复发送，重开时回到第一项。

```kotlin
package io.github.yingdu.features

import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession

class Checklist(
    private val session: GlassesSession,
    private val report: (Result<Unit>) -> Unit,
) : GlassesApp {
    private val items = listOf("带上钥匙", "关好窗户", "检查背包")
    private var index = 0

    override fun onOpen() {
        index = 0
        show(0)
    }

    override fun onInput(input: GlassesInput) {
        if (!session.snapshot.ready) return
        when (input) {
            GlassesInput.CLICK_RIGHT -> show(index + 1)
            GlassesInput.CLICK_LEFT -> show(index - 1)
            else -> Unit
        }
    }

    private fun show(next: Int) {
        if (next !in items.indices) return
        val result = session.showText(items[next], status = "${next + 1}/${items.size}")
        if (result.isSuccess) index = next
        report(result)
    }
}
```

在 `MainActivity.kt` 将 `HelloGlasses` 的导入换为 `import io.github.yingdu.features.Checklist`，用下面代码替换 `onCreate` 内原有的 `page.text` 点击处理。保留现有的绑定和退出逻辑。

```kotlin
page.text.setOnClickListener {
    val current = session ?: return@setOnClickListener
    val checklist = Checklist(current) { result ->
        result.onSuccess { accepted("清单") }.onFailure(::failed)
    }
    host?.open(checklist)?.onFailure(::failed)
}
```

`open()` 检查宿主与会话，关闭旧功能后调用 `onOpen()` 和 `render()`。纯文字的 `render()` 默认返回 `null`，因此要单独处理 `showText()` 的结果。成功只表示本地受理。异步失败看 `onError` 和 `snapshot.lastError`。

**改做图像时**，仿照 `TestPattern` 让 `render()` 返回 `Frame().apply { text("就绪", 16, 32) }.done()`。宿主调用 `showImage`，避免重复发送。内容变化后对同一实例调用 `host.redraw(app)` 并处理失败。每帧只调用一次 `done()`，它会释放位图，勿与 `bitmap()` 混用。

## 3. 会话、输入和退出

1. **绑定与订阅**。沿用 `MainActivity.onStart` 的 `BIND_AUTO_CREATE`。在 `onServiceConnected` 从 `GlassesService.LocalBinder.session` 取得会话，调用 `setVisible(true)`、`addListener(this)`，再建一个 `AppHost(session)`。首次订阅立即回调 `onSnapshot`，此时宿主可能尚未赋值。移除后再注册同一实例只从当前快照开始，旧订阅排队中的事件会取消。会话调用和回调都在主线程，耗时工作移出回调。
2. **手选连接**。Android 12 起先申请 `BLUETOOTH_CONNECT`，Android 13 起独立处理可选通知权限。用 `pairedDevices()` 的返回项调用 `connect(device)`，避开 `_BLE`。握手成功才记忆设备，冷启动不会自动连接。`forgetDevice()` 只清本地记忆。
3. **展示状态**。用 `snapshot.ready` 控制发送按钮。电量、充电、固件及设置等设备回报可晚于就绪，未知保留空值。可见时服务轮询电量。每个失败的 `Result` 可从 `GlassesException.error` 取错误码，提示文案参考 `DebugState.kt`。
4. **处理输入**。Activity 的 `GlassesListener.onInput` 可记事件。业务只在当前 `GlassesApp.onInput` 处理单击、双击、长按或抬头低头，具体上报取决于页面和固件。宿主截获 `EXITED`，在 `onPageLost`、`BUSY` 或结束连接时也会退页。把计时器和异步任务的取消放在 `onClose()`。
5. **决定退出范围**。`host.quit()` 关闭当前功能并调用 `quitCurrent()`，取消重发、停麦并保留连接。切后台或重建页面时按 `detach()` 移除页面监听、`setVisible(false)`、`host.close()` 并清引用，在 `onStop` 解绑。手动建立的前台连接可继续。`disconnect()` 取消重试并异步断开，换设备须等空闲。完全退出用 `shutdown()` 并解绑，下次重新绑定。

### 其他可用命令

| 能力 | 调用与限制 |
| --- | --- |
| 文字 | `showText("正文", status = "第 1 页")` 默认用 PROMPTER。备用页用 `showText("正文", page = DisplayPage.NOTE)`，不传状态行。长度按 UTF-8 字节校验 |
| 图像 | 固件 NAV 页接收 452 × 170 的 2bpp 图像，共 19,210 字节，高位像素在前，0 最亮。无需地图服务 |
| 设备设置 | `setBrightnessLevel` 取 0..16，`setDisplayLevel` 的 HEIGHT 或 DISTANCE 取 0..10。`setGlassesSetting` 支持 HEAD_UP、AUTO_BRIGHTNESS、DISPLAY_OFF。只在用户操作时写入，等设备回报更新状态 |
| 弹窗 | `popup(title, text)` 的标题和正文分别按 51 和 256 个 UTF-8 字节截断 |
| 眼镜麦克风 | 默认关闭。用户明确开启后检查 `micAvailable`，调用 `micStart()`，在 `onMicFrames` 接收原始帧，勿改写或阻塞。用完 `micStop()`，断线后需重新开启。未提供解码或识别 |

## 4. 排查连接与保护协议

先看调试页最近 16 条内存事件和错误提示。需要更细信息时，在 Android Studio 给 `GlassesService.Session.onFailure`、`NimoClient.startHandshake` 和 `finishHandshake` 设断点。服务的 `onLog` 默认丢弃驱动日志。记录阶段、错误码、重试序号和时间即可。

| 卡在哪里 | 先检查 |
| --- | --- |
| 无设备、PERMISSION、FOREGROUND | 蓝牙开关、系统配对、附近设备授权、发起连接的页面是否可见 |
| CONNECT、DISCOVERY、SUBSCRIPTION | 选中经典蓝牙设备、关闭占用连接的客户端，核对服务发现、RX 通知和描述符写入 |
| TWS_TIMEOUT、CLOCK_SYNC | 两侧镜腿是否开机、有电且互联，是否收到校时 ACK。不要强行设置 READY |
| BUSY、已受理却无画面 | 退出占用的固件页面，查看退页事件和异步错误，先发短文字再试双眼测试图 |
| DISCONNECTED 且 retry > 0 | 服务仍在等待重试，恢复后可重发当前内容。用“取消重发”清内容或“断开连接”停止重试。最终空闲还需 retry 为 0 且未在断开 |

涉及底层时，先保留可复现的失败用例，并逐段核对以下行为。

- **传输**。使用 `TRANSPORT_BREDR`，服务 0x7033，TX 0x2021，RX 0x2022。启用 RX 通知，有 CCCD 时等写成功，兼容缺少 CCCD 的固件。保留旧 GATT 回调过滤、串行写入、超时和断开后释放。
- **握手**。等双镜腿 TWS 互联，再发 `SET_TIME` 并等 ACK。现有 TWS 等待 10 秒，ACK 等待 5 秒，校时最多尝试 3 次。随后设置手机类型、排队查询固件和设置，进入 READY，查询电量并安排 2 秒后复校。TWS 恢复时已有复校和内容重发逻辑。
- **协议**。调整帧头 0xBF、命令与状态码、长度、CRC、分片大小或间隔前，核对 `NimoProtocol.kt` 与测试向量。保留 `APP_ID_NAV`、进页等待、提词器忙重试、主页拉取应答和有限重连，避免业务层重复重试。

## 5. 构建、测试与交付

准备 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。设置 `ANDROID_HOME` 或在本地 `local.properties` 指定 `sdk.dir`。首次构建需获取 Gradle 和依赖。在仓库根目录执行以下命令。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
git diff --check
git status --short
```

APK 在 `app/build/outputs/apk/debug/app-debug.apk`，测试报告在 `app/build/reports/tests/testDebugUnitTest/index.html`。用 Android Studio 运行，或在已安装 Platform Tools 且手机授权调试后执行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。

| 验证层次 | 做什么，如何记录 |
| --- | --- |
| JVM 与假会话 | 测试根为 `app/src/test/java/io/github/yingdu/`。`GlassesCoreTest.kt` 测核心协议，`regression/WireRegressionTest.kt` 测分片与坏帧，`TempleClicksTest.kt` 测去重，`sample/ExampleTest.kt` 用假会话测输入与退出。清单应覆盖未就绪、首尾边界、无关输入、退出后无发送。记录命令和结果 |
| 手机或模拟器 | 记录机型或模拟器、系统版本，检查启动不自动连接、拒权提示、旋转和后台清理。模拟器 UI 通过不能证明蓝牙互通 |
| 手机配真眼镜 | 记录固件和实际观察。手选连接至就绪，发文字、右击、发测试图并目视双眼，退页、断线恢复、取消重发、断开与停止。未执行的项标为“未实测” |

**扩展接口时**，先确认现有快照或命令能否满足需求。同步改 `GlassesSession` 与 KDoc、服务实现和必要的驱动代码，补齐错误映射、测试替身、异常与清理测试。给出可运行的调用示例，更新本指南、README 及受影响的接口文档。检查 `app/build.gradle.kts` 与 `app/src/main/AndroidManifest.xml` 的差异。保持默认离线，新增依赖、权限或外部服务时说明必要性、数据去向及拒绝后的行为。不要记录蓝牙地址、设备名、正文、音频或密钥。

## 6. 可直接复制的中文提示词

### 新增手机页面

```text
先读 AGENTS.md 和 docs/AI_DEVELOPMENT.md。在现有调试页加“设备详情”入口，用原生 View 展示电量、充电状态和固件，支持返回。复用 MainActivity 的会话与快照，区分未知和 0%，不要重复绑定或增加权限。补状态测试，构建并报告已测与未测项。
```

### 新增眼镜显示功能

```text
参考 features/HelloGlasses.kt 的 TestPattern，在 features/ 实现一张离线电量卡片。用户点击新按钮且会话就绪时，用当前快照和 Frame 绘制电量与充电状态，未知值显示“—”。用现有 AppHost 打开和退出，处理失败。测试格式化和未就绪分支，列出双眼显示的真机检查步骤。
```

### 处理设备输入

```text
按 docs/AI_DEVELOPMENT.md 的离线清单示例新增一个独立按钮，保留原问候按钮。仅当前功能收到 CLICK_RIGHT 时显示下一项，CLICK_LEFT 时显示上一项。复用宿主的输入和退出逻辑，不重复订阅。仿照 sample/ExampleTest.kt 验证首尾边界、无关输入、BUSY、退页和重开，单独说明是否实测镜腿。
```

### 排查连接问题

```text
手选已配对眼镜后一直未就绪。先根据调试页脱敏事件、snapshot.lastError 和 retry 定位最后成功阶段，再沿权限、BR/EDR、RX 订阅、TWS、校时 ACK 排查。缺少记录时列出最少需要补采的字段和断点。区分事实与推测，不绕过握手或盲改超时。能复现时补回归测试，再做最小修复。
```

### 扩展公共接口

```text
需要一个“立即刷新电量”按钮。先核对可见时轮询和 NimoClient.askBattery()，评估是否需新增 GlassesSession.refreshBattery()。若需要，复用已有 GET_BATTERY 路径，返回 Result<Unit> 表示本地受理，电量仍由 onSnapshot 更新。处理关闭、未就绪、撤权和重复点击，避免另起轮询。同步 KDoc、服务、示例、假会话、测试及相关文档，运行构建与单测，分开报告模拟和真机结果。
```

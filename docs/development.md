# 从示例到自己的眼镜功能

[返回入门](../README.md) · [接口参考](api.md) · [真机调试](debugging.md)

如果只想加一个功能，先保留默认手机页，从下方「新增一个计数器」开始。如果要自己设计手机界面，可参考「最小连接页」。两种改法分别基于原脚手架，无需依次执行。

## 代码地图

工程只有 `:app`。下表前七行相对 [app/src/main/java/io/github/yingdu/](../app/src/main/java/io/github/yingdu/)，其余相对仓库根目录。

| 位置 | 职责 |
| --- | --- |
| `MainActivity.kt`、`Legal.kt` | 手机入口、绑定、申请权限、选设备和本地开源声明 |
| `sample/DebugPage.kt`、`sample/DebugState.kt` | Android 原生 View、按钮、内存事件、设备名脱敏、状态与错误文案 |
| `features/HelloGlasses.kt` | 文字问候 HelloGlasses 和位图 TestPattern 两个示例 |
| `api/GlassesSession.kt`、`api/GlassesApp.kt` | 会话、快照、监听、错误、可选的功能生命周期及宿主 |
| `GlassesService.kt` | 本地 Binder、前台服务、设备记忆、状态分发、画面重发 |
| `NimoClient.kt`、`NimoProtocol.kt`、`TempleClicks.kt` | GATT 和握手、帧编解码与重组、镜腿输入处理 |
| `display/`、`audio/` | Frame、GlassesFonts、PixelFont 与 NimoMic。虽在子目录，包名仍为 io.github.yingdu |
| `app/src/main/AndroidManifest.xml`、`app/src/main/res/` | 启动页、服务、权限、名称与图标 |
| `app/src/main/assets/`、`tools/make_pixel_fonts.py` | 字库、许可和可选制字工具。常规构建直接使用内置字体 |
| `app/src/test/java/io/github/yingdu/` | GlassesCoreTest.kt、TempleClicksTest.kt、sample/ExampleTest.kt 和 regression/ 下的 JVM 回归测试 |
| `settings.gradle.kts`、`build.gradle.kts`、`app/build.gradle.kts` | 仓库与模块、插件版本、安装 ID 和 SDK 配置 |

## 新增一个计数器

目标是点击手机按钮后显示「计数 0」，每次收到右侧单击就加一。离开功能后停止处理输入。保持默认 Activity 的权限和连接流程。

**第一步** 在 `features/Counter.kt` 新建以下文件。这里用文字功能，沿用默认的空 `render()`。发送失败时交给手机页处理。

```kotlin
package io.github.yingdu.features

import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession

class Counter(
    private val session: GlassesSession,
    private val onFailure: (Throwable) -> Unit
) : GlassesApp {
    private var count = 0

    override fun onOpen() {
        count = 0
        showCount()
    }

    override fun onInput(input: GlassesInput) {
        if (input == GlassesInput.CLICK_RIGHT) {
            count++
            showCount()
        }
    }

    private fun showCount() {
        session.showText("计数 $count", status = "右侧单击 +1")
            .onFailure(onFailure)
    }
}
```

**第二步** 在原 [MainActivity.kt](../app/src/main/java/io/github/yingdu/MainActivity.kt) 的 `onCreate` 中替换整个 `page.text.setOnClickListener` 代码块。这里复用「发文字」按钮和现有 `failed` 方法。可在 DebugPage 中把按钮和提示改成计数器文案。

```kotlin
page.text.setOnClickListener {
    val current = session ?: return@setOnClickListener
    val counter = io.github.yingdu.features.Counter(current, ::failed)
    host?.open(counter)?.onFailure(::failed)
}
```

**第三步** 重跑 [构建命令](../README.md)，连接后点击按钮。确认右击加一，左击无变化，退出显示后右击不再更新。若要同时保留问候，给 DebugPage 增加独立按钮并在 `render` 中沿用 `text.isEnabled` 的条件。每个会话共用同一宿主，避免在 Activity 和功能内重复处理同一按键。后续加入定时器或额外监听时，在 `onClose()` 清理。

## 调用已有设备能力

以下是可放在 `features/Outputs.kt` 的独立函数。每次只在用户选择对应动作且 `session.snapshot.ready` 为真时调用一个函数。调用方处理返回值的 `onFailure`，同时观察会话错误。设置类操作会改变设备状态，先展示回报值，让用户决定是否修改。

```kotlin
package io.github.yingdu.features

import io.github.yingdu.DisplayPage
import io.github.yingdu.Frame
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSetting

fun sendNote(session: GlassesSession): Result<Unit> =
    session.showText("下一站见", page = DisplayPage.NOTE)

fun sendCard(session: GlassesSession): Result<Unit> {
    val pixels = Frame(fontPx = 24).apply {
        val top = header("清单", "1 / 3")
        text("带好钥匙", w / 2, top + 24, align = Frame.CENTER)
        box(4, 4, w - 8, h - 8)
    }.done()
    return session.showImage(pixels)
}

fun notifyGlasses(session: GlassesSession): Result<Unit> =
    session.popup("清单", "已完成")

fun chooseBrightness(session: GlassesSession, level: Int): Result<Unit> =
    session.setBrightnessLevel(level)

fun chooseHeight(session: GlassesSession, level: Int): Result<Unit> =
    session.setDisplayLevel(DisplayAxis.HEIGHT, level)

fun chooseAutoBrightness(session: GlassesSession, enabled: Boolean): Result<Unit> =
    session.setGlassesSetting(GlassesSetting.AUTO_BRIGHTNESS, enabled)
```

绑定服务后字体已初始化。默认 `Frame` 为 452 × 170 黑底画布，`text` 的 y 为顶部位置。`done()` 返回打包字节并释放位图，每帧只能调用一次。若用 `bitmap()` 取出手机预览，请自行管理位图生命周期，同一帧不要再调用 `done()`。已有同尺寸 Bitmap 可用 `Frame.toGlasses(bmp)` 转换，调用者继续持有原图。

直接使用 `sendCard` 或 `sendNote` 时自行调用 `session.quitCurrent()` 退页。宿主的 `quit()` 只处理它打开的功能。想沿用调试页「退出显示」按钮时，仿照 [TestPattern](../app/src/main/java/io/github/yingdu/features/HelloGlasses.kt)，在 `GlassesApp.render()` 中返回打包字节，由宿主负责发送。内容变化时调用 `host.redraw` 并传入原来的功能实例。

麦克风默认关闭，示例没有开麦入口。若开发音频功能，在用户主动开启前说明用途和停止方式，先订阅 `onMicFrames`，再检查可用性并调用 `micStart()`。结束时调用 `micStop()` 并移除监听。不要将原始数据打印到日志。帧类型和回调线程见 [接口参考](api.md)。

## 最小连接页

下面是一份可独立替换 `MainActivity.kt` 的示例，保留当前包名、清单和服务。只演示绑定、动态授权、手选、观察状态、断开与解绑。按钮在授权后需再点一次。该页没有通知授权、发送内容、忘记设备或开源说明入口，实际应用请按需从原页保留这些入口。与默认页一样，离开页面不自动断开，离开前可点「断开连接」。

```kotlin
package io.github.yingdu

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Button
import android.widget.Toast
import io.github.yingdu.api.*

class MainActivity : Activity(), ServiceConnection, GlassesListener {
    private lateinit var button: Button
    private var bound = false
    private var session: GlassesSession? = null
    private var picker: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        button = Button(this).apply {
            text = "等待连接服务"
            isEnabled = false
            setOnClickListener { chooseOrDisconnect() }
        }
        setContentView(button)
    }

    override fun onStart() {
        super.onStart()
        bound = bindService(Intent(this, GlassesService::class.java), this, BIND_AUTO_CREATE)
        if (!bound) message("绑定失败")
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        if (!bound) return
        val s = (binder as GlassesService.LocalBinder).session
        session = s
        s.setVisible(true)
        s.addListener(this)
    }

    private fun idle(v: GlassesSnapshot) =
        v.state == LinkState.DISCONNECTED && v.retry == 0 && !v.disconnecting

    override fun onSnapshot(value: GlassesSnapshot) {
        button.isEnabled = !value.disconnecting
        button.text = when {
            value.disconnecting -> "正在断开"
            idle(value) -> "选择已配对设备"
            value.ready -> "已就绪 · 断开连接"
            value.retry > 0 -> "等待重连 · 断开连接"
            else -> "${value.state} · 断开连接"
        }
    }

    private fun chooseOrDisconnect() {
        val s = session ?: return
        if (!idle(s.snapshot)) return s.disconnect()
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(BLUETOOTH_CONNECT), 1)
            return
        }
        val devices = s.pairedDevices().getOrElse { failed(it); return }
        if (devices.isEmpty()) return message("请先到系统设置配对")
        val address = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")
        val names = devices.map {
            it.name.orEmpty().replace(address, "").trim().ifBlank { "未命名设备" }
        }
        picker = AlertDialog.Builder(this)
            .setTitle("选择经典蓝牙眼镜，避开 _BLE")
            .setItems(names.toTypedArray()) { _, i ->
                if (session === s) s.connect(devices[i]).onFailure(::failed)
            }.show()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == 1 && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            onError(GlassesError.PERMISSION)
        }
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun failed(t: Throwable) = message((t as? GlassesException)?.error?.name ?: "操作失败")
    override fun onError(error: GlassesError) = message(error.name)

    private fun detach() {
        picker?.dismiss()
        picker = null
        session?.removeListener(this)
        session?.setVisible(false)
        session = null
        button.isEnabled = false
        button.text = "等待连接服务"
    }

    override fun onServiceDisconnected(name: ComponentName) = detach()

    override fun onStop() {
        detach()
        if (bound) unbindService(this)
        bound = false
        super.onStop()
    }
}
```

## 替换或删除默认示例

1. **只换眼镜内容**。保留 MainActivity 和 sample，替换 `HelloGlasses` 或 `TestPattern` 的引用。二者同在一个文件，两个入口都替换后再删除文件及对应 import。
2. **换手机界面**。保留 MainActivity 类名可直接替换布局和按钮。换类名时同步改清单的 MAIN / LAUNCHER Activity 和 adb 启动命令。保留非导出的 GlassesService，别在新界面再创建一份 NimoClient。
3. **移除 sample 目录**。先替换 DebugPage，处理 DebugState 中的 `idle`、`stage`、`hint`、`deviceLabel` 等扩展及引用。上面的最小页不依赖 sample。删除示例源文件时同步迁移 [ExampleTest.kt](../app/src/test/java/io/github/yingdu/sample/ExampleTest.kt) 中依赖问候和页面辅助函数的用例，保留核心与镜腿测试。
4. **验证收尾**。需要显示时，在绑定后创建宿主，页面停止时关闭它。直接发送的内容需自行退页。完全退出时调用 `shutdown()` 后解绑。保留 `Legal.show(this)` 或等效许可入口。重新构建并跑测试，再验证切后台、回前台、断开和重选设备。

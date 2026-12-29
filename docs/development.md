# Unimo 开发指南与插件扩展

[返回入门](../README.md) · [接口参考](api.md) · [真机调试](debugging.md) · [AI 开发指南](AI_DEVELOPMENT.md)

Unimo 将底层蓝牙通信与上层眼镜应用彻底解耦：新增一个眼镜应用（甚至带独立全屏配置子页）只需按「3 步新增一个 `AppModule`」注册即可，无需触碰 `GlassesService`、`NimoClient`、`NimoProtocol` 或 `ScreenRouter` 路由逻辑。

## 代码地图

工程只有一个 `:app` 模块，安装 ID 默认为 `com.unimo.app`，Kotlin 源码 `namespace` 保持 `io.github.yingdu`。下表前 13 行相对 [app/src/main/java/io/github/yingdu/](../app/src/main/java/io/github/yingdu/)，其余相对仓库根目录。

| 位置 | 职责 |
| --- | --- |
| `MainActivity.kt`、`Legal.kt` | 单 Activity 宿主（服务绑定、权限、路由返键、`detach`/`shutdown`）与本地开源许可弹窗 |
| `appcore/AppModule.kt`、`AppRegistry.kt` | 双入口插件接口与顺序唯一注册表（同时驱动主屏卡带网格与「系统设置 › 应用设置」） |
| `appcore/AppCoordinator.kt` | 封装 `AppHost`：活跃应用追踪、再点退页、取消重发、HUD 镜像分发与自动停麦 |
| `appcore/Hud2bppDecoder.kt` | 纯 Kotlin 19,210B 2bpp 帧解码为 452×170 磷光绿 ARGB 像素（手机端 HUD 实时镜像） |
| `features/HelloGlasses.kt` | `01 问候`（文字 + 右镜腿响应）与 `02 测试图`（452×170 2bpp 校准图）模块 |
| `features/ChecklistFeature.kt` | `03 清单` 示范模块（镜腿左/右单击翻项 + 独立配置子页 + `SharedPreferences` 持久化） |
| `ui/router/ScreenRouter.kt` | 纯 Kotlin 路由栈核心与 `FrameLayout` 适配器（单 Activity 切页不触发 `onStop`/`detach`） |
| `ui/theme/IndustrialTheme.kt` | V12 Industrial Tactile 色板、字阶、机械阴影 Drawable 工厂与纯 Canvas 矢量图标 |
| `ui/state/UiModels.kt`、`UiStateMapper.kt`、`EventLogStore.kt` | 不可变渲染模型、`PendingControlState` 写收敛、未知 `null -> "—"` 映射、设备名脱敏与 16 条脱敏日志环缓冲 |
| `ui/widgets/` | `TopDeviceBar`、`HudWaveguideView`、`LedBrightnessBar`、`HardwareKeyBar`、`SymbolCartridgeView`、`OpticalFrustumMath`、`OpticalFrustumView`、`DevicePickerSheet` |
| `ui/screens/` | 无底栏主屏 `HomeScreen` 与全屏无 HUD 子页 `SettingsScreen`、`OpticsPositionScreen`、`AboutGlassesScreen`、`EventLogsScreen` |
| `api/GlassesSession.kt`、`api/GlassesApp.kt` | **[只读底层]** 会话接口、快照、监听、错误枚举与 `AppHost` |
| `GlassesService.kt`、`NimoClient.kt`、`NimoProtocol.kt`、`TempleClicks.kt`、`display/`、`audio/` | **[只读底层]** 前台服务、GATT 握手、帧编解码、镜腿去重、`Frame` 点阵绘图与原始 Opus 音频 |
| `app/src/main/AndroidManifest.xml`、`app/src/main/res/` | 启动页、前台服务、蓝牙/通知权限、应用名 `Unimo` 与图标 |
| `app/src/main/assets/`、`tools/make_pixel_fonts.py` | 内置点阵字库（12px/16px）、Apache 2.0 / NOTICE / SIL OFL 许可文本 |
| `app/src/test/java/io/github/yingdu/` | 核心协议/镜腿回归测试（`GlassesCoreTest`、`TempleClicksTest`、`regression/`）与 Unimo 模块/状态/路由/光路/控件全套 JVM 单测 |

## 3 步新增一个 `AppModule`（含独立配置子页）

Unimo 的应用扩展由 `AppModule` + `AppRegistry` 双入口注册表驱动：
- 在主屏自动生成对应编号的 **Braun 符号卡带**（零长文案，点击开启、再点退出，手机 HUD 自动同步镜像）；
- 若模块声明 `hasConfigScreen = true` 并实现 `createConfigScreen(...)`，会自动出现在 **「系统设置 › 应用设置」** 列表中，点击经 `ScreenRouter` 打开全屏无 HUD 独立配置子页，且不中断眼镜当前画面。

以「`04 计数器`（镜腿右击加步长、左击减步长，并可在独立配置子页自定义步长）」为例，完整落地只需 3 步（实际参考实现也可直接对照 [ChecklistFeature.kt](../app/src/main/java/io/github/yingdu/features/ChecklistFeature.kt)）：

### 第 1 步：在 `features/` 实现 `GlassesApp` 与 `AppModule`

新建 `app/src/main/java/io/github/yingdu/features/CounterFeature.kt`：
- 业务状态留在 `GlassesApp` 内部，只处理当前功能关心的 `GlassesInput`，在 `onClose()` 停止响应并释放任务；
- 纯文字应用调用 `session.showText(...)`，受理成功后再调用 `mirror(HudPreview.Text(...))` 同步手机 HUD；图像应用覆写 `render(): ByteArray?`，由 `AppCoordinator` 自动截取 19,210B 2bpp 帧并镜像，无需手动回调 `mirror`；
- 如需配置持久化，使用纯接口封装 `SharedPreferences`（零网络、零新权限），便于 JVM 单测替换内存实现。

```kotlin
package io.github.yingdu.features

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.HudPreview
import io.github.yingdu.appcore.SymbolIcon
import io.github.yingdu.ui.screens.buildSubPageHeader
import io.github.yingdu.ui.theme.IndustrialTheme.Colors

interface CounterSettingsRepo {
    fun step(): Int
    fun setStep(value: Int)
}

class CounterApp(
    private val session: GlassesSession,
    private val stepProvider: () -> Int,
    private val onSend: (Result<Unit>) -> Unit,
    private val mirror: (HudPreview) -> Unit = {},
) : GlassesApp {
    private var count = 0
    private var active = false

    override fun onOpen() {
        count = 0
        active = true
        showCount()
    }

    override fun onInput(input: GlassesInput) {
        if (!active) return
        val step = stepProvider().coerceIn(1, 10)
        when (input) {
            GlassesInput.CLICK_RIGHT -> { count += step; showCount() }
            GlassesInput.CLICK_LEFT -> { count = (count - step).coerceAtLeast(0); showCount() }
            else -> Unit
        }
    }

    override fun onClose() {
        active = false
    }

    private fun showCount() {
        val body = "计数 $count"
        val status = "步长 ${stepProvider().coerceIn(1, 10)} · 左减右加"
        val result = session.showText(body, status = status, page = DisplayPage.PROMPTER)
        if (result.isSuccess) {
            mirror(HudPreview.Text("04 计数", body, status, DisplayPage.PROMPTER))
        }
        onSend(result)
    }
}

class CounterModule(
    private val repo: CounterSettingsRepo,
    private val onToast: (String) -> Unit = {},
) : AppModule {
    override val id: String = "counter"
    override val slotLabel: String = "04"
    override val shortTitle: String = "计数"
    override val glyphHint: String = "CNT"
    override val icon: SymbolIcon = SymbolIcon.BOARD // 也可在 SymbolIcon 与 IndustrialTheme 扩展新符号
    override val hasConfigScreen: Boolean = true

    override fun createGlassesApp(
        session: GlassesSession,
        mirror: (HudPreview) -> Unit,
        onResult: (Result<Unit>) -> Unit,
    ): GlassesApp = CounterApp(session, repo::step, onResult, mirror)

    /** 独立全屏配置子页（严格无 HUD 预览，复用 buildSubPageHeader 保持 V12 暖沙质感）。 */
    override fun createConfigScreen(
        context: Context,
        session: GlassesSession,
        onBack: () -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)
        addView(buildSubPageHeader(context, "计数设置", onBack))
        val label = TextView(context).apply { text = "当前步长：${repo.step()}" }
        val btn = Button(context).apply {
            text = "切换步长（1 / 5）"
            setOnClickListener {
                val next = if (repo.step() == 1) 5 else 1
                repo.setStep(next)
                label.text = "当前步长：$next"
                onToast("步长已改为 $next")
            }
        }
        addView(label)
        addView(btn)
    }
}
```

### 第 2 步：在 `MainActivity.kt` 注册到 `AppRegistry`

在 [MainActivity.kt](../app/src/main/java/io/github/yingdu/MainActivity.kt) 的 `onCreate` 中初始化模块并加入 `AppRegistry`：

```kotlin
registry = AppRegistry(
    listOf(
        HelloGlassesModule,
        TestPatternModule,
        checklistModule,
        counterModule, // 注册即自动增卡 + 自动进入「系统设置 › 应用设置」
    ),
)
```

无需修改 `HomeScreen`、`SettingsScreen` 或 `ScreenRouter`：
- `homeScreen.setModules(registry.modules)` 会自动把 `04 计数` 排入双列卡带网格；
- `settingsScreen.setConfigurableModules(registry.configurableModules())` 会自动把 `计数` 加入「应用设置」卡片，点击自动压入 `ScreenRoute.AppConfig("counter")`，返回时销毁重建确保每次读到最新配置；
- 若配置保存后希望实时刷新正在眼镜上运行的该应用，可仿照 `MainActivity.handleChecklistUpdated()` 在回调中检查 `coordinator?.state?.activeModuleId == module.id` 并重新 `open`。

### 第 3 步：补齐 JVM 单元测试并跑通构建门禁

在 `app/src/test/java/io/github/yingdu/features/` 新增单元测试（参考 [ChecklistFeatureTest.kt](../app/src/test/java/io/github/yingdu/features/ChecklistFeatureTest.kt)），用假会话覆盖：
1. `AppRegistry` 顺序、唯一性与 `configurableModules()` 过滤；
2. 非就绪状态（`DISCONNECTED` / `CONNECTING` / `HANDSHAKING` / `retry > 0` / `disconnecting`）拒绝启动；
3. 输入响应、边界限幅、无关输入忽略与 `HudPreview` 镜像一致性；
4. 二次点卡带、`EXITED`、`onPageLost`、`BUSY`、`onClose` 后不再发送，以及发送失败不写入镜像；
5. 配置读写与边界校验。

执行离线构建、单测与空白核验：

```sh
./gradlew --offline :app:assembleDebug :app:testDebugUnitTest
git diff --check
```

## 调用已有设备能力

业务代码只应通过 `GlassesSession`（由 `GlassesService.LocalBinder.session` 提供）与眼镜交互，严禁绕过会话直连 GATT 或发送原始协议帧。所有调用与回调都必须在主线程执行，每次仅在用户触发且 `session.snapshot.ready` 为真时调用，并同时处理同步 `Result` 失败与异步 `GlassesListener.onError`。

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
    session.popup("Unimo", "已完成")

fun chooseBrightness(session: GlassesSession, level: Int): Result<Unit> =
    session.setBrightnessLevel(level)

fun chooseHeight(session: GlassesSession, level: Int): Result<Unit> =
    session.setDisplayLevel(DisplayAxis.HEIGHT, level)

fun chooseAutoBrightness(session: GlassesSession, enabled: Boolean): Result<Unit> =
    session.setGlassesSetting(GlassesSetting.AUTO_BRIGHTNESS, enabled)
```

注意事项：
- **点阵画布**：绑定服务后字体已初始化。默认 `Frame` 为 452 × 170 黑底画布，`text` 的 `y` 为顶部坐标。`done()` 返回 19,210B 2bpp 打包字节并释放内部位图，每帧只能调用一次，不可与 `bitmap()` 混用。
- **通过协调器管理生命周期**：在 `AppModule` 中，图像类应用应覆写 `GlassesApp.render()` 返回 `Frame(...).done()`，由 `AppCoordinator` / `AppHost` 统一发送、自动镜像到手机 HUD 并在内容更新时经 `coordinator.redrawCurrent()` 重绘。
- **节流与回报收敛**：连续拖拽亮度（0..16）或视场位置（0..10）时，务必使用防抖/节流（如 `BrightnessDragController` / `OpticsDragController` 的 120ms 节流）并经 `PendingControlState` 等待固件回报收敛，不要高频向串行 GATT 队列灌包。
- **麦克风隐私**：眼镜麦克风默认关闭。若模块需要麦克风，声明 `requiresMic = true` 或经用户显式点击开关调用 `micStart()`，退页、断线或关闭时自动 `micStop()`；绝不向日志打印原始音频帧。

## 最小连接页参考

若需要脱离 Unimo 界面、仅复用底层 `GlassesService` 与 `GlassesSession` 构建极简自定义壳，可参考下列最小 `Activity` 骨架（保留非导出 `GlassesService`、主线程操作、冷启动不自动连接、避开 `_BLE`、MAC 脱敏与 `detach` 解绑，实际交付时需补齐通知权限、忘记设备与 `Legal.show(this)`）：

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
import io.github.yingdu.ui.state.UiStateMapper

class MinimalActivity : Activity(), ServiceConnection, GlassesListener {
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

    override fun onSnapshot(value: GlassesSnapshot) {
        button.isEnabled = !value.disconnecting
        button.text = when {
            value.disconnecting -> "正在断开"
            UiStateMapper.isIdle(value) -> "选择已配对设备"
            value.ready -> "已就绪 · 断开连接"
            value.retry > 0 -> "等待重连 · 断开连接"
            else -> "${UiStateMapper.stageLabel(value)} · 断开连接"
        }
    }

    private fun chooseOrDisconnect() {
        val s = session ?: return
        if (!UiStateMapper.isIdle(s.snapshot)) return s.disconnect()
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(BLUETOOTH_CONNECT), 1)
            return
        }
        val devices = s.pairedDevices().getOrElse { failed(it); return }
        if (devices.isEmpty()) return message("请先到系统设置配对")
        val names = devices.map { UiStateMapper.sanitizeDeviceLabel(it.name) }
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
    private fun failed(t: Throwable) = message((t as? GlassesException)?.error?.let(UiStateMapper::errorHint) ?: "操作失败")
    override fun onError(error: GlassesError) = message(UiStateMapper.errorHint(error))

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

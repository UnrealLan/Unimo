package io.github.yingdu

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesException
import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import io.github.yingdu.appcore.AppCoordinator
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.AppRegistry
import io.github.yingdu.appcore.CoordinatorState
import io.github.yingdu.appcore.ToggleOutcome
import io.github.yingdu.features.ChecklistModule
import io.github.yingdu.features.HelloGlassesModule
import io.github.yingdu.features.SharedPreferencesChecklistRepository
import io.github.yingdu.features.TestPatternModule
import io.github.yingdu.ui.router.ScreenRoute
import io.github.yingdu.ui.router.ScreenRouter
import io.github.yingdu.ui.screens.AboutGlassesScreen
import io.github.yingdu.ui.screens.EventLogsScreen
import io.github.yingdu.ui.screens.HomeScreen
import io.github.yingdu.ui.screens.OpticsPositionScreen
import io.github.yingdu.ui.screens.SettingsScreen
import io.github.yingdu.ui.state.AutoBrightnessSyncController
import io.github.yingdu.ui.state.EventLogStore
import io.github.yingdu.ui.state.PendingControlState
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import io.github.yingdu.ui.widgets.DevicePickerSheet

/**
 * Unimo 单 Activity 宿主：
 * - 暖沙浅色状态栏与深色系统图标（适配 WindowInsets 与软键盘）；
 * - 内置单 Activity 路由栈（[ScreenRouter]）承载主屏、系统设置及全部无 HUD 子页，
 *   切页不触发 `onStop()`/`detach()`，确保眼镜画面（如 `02 测试图`）在视场校准期间持续在线；
 * - 冷启动仅绑定 GlassesService 不自动连接，用户手选经典蓝牙眼镜后才发起连接；
 * - 全量会话调用与回调严格在主线程执行，保留权限申请与 `detach`/`shutdown` 生命周期。
 */
class MainActivity : Activity(), ServiceConnection, GlassesListener {

    private lateinit var rootContainer: FrameLayout
    private lateinit var routerContainer: FrameLayout
    private lateinit var toastPill: TextView
    private lateinit var homeScreen: HomeScreen
    private lateinit var settingsScreen: SettingsScreen
    private lateinit var opticsScreen: OpticsPositionScreen
    private lateinit var aboutGlassesScreen: AboutGlassesScreen
    private lateinit var eventLogsScreen: EventLogsScreen
    private lateinit var screenRouter: ScreenRouter
    private lateinit var devicePicker: DevicePickerSheet
    private lateinit var checklistModule: ChecklistModule
    private lateinit var registry: AppRegistry
    private lateinit var versionName: String

    private val eventLog = EventLogStore()
    private val autoBrightnessSync = AutoBrightnessSyncController()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bound = false
    private var session: GlassesSession? = null
    private var coordinator: AppCoordinator? = null
    private var previous: GlassesSnapshot? = null
    private var pendingControl: PendingControlState = PendingControlState.EMPTY
    private var lastAppSendFailed = false
    private var backCallback: OnBackInvokedCallback? = null
    private var backCallbackRegistered = false

    private val pendingExpiryRunnable = Runnable {
        val snap = session?.snapshot
        pendingControl = if (snap != null) {
            pendingControl.reconcile(snap, SystemClock.uptimeMillis())
        } else {
            PendingControlState.EMPTY
        }
        refresh()
        schedulePendingExpiry()
    }

    private val autoBrightnessSyncRunnable = Runnable {
        val current = session ?: return@Runnable
        if (::homeScreen.isInitialized && homeScreen.isBrightnessDragging) return@Runnable
        val target = autoBrightnessSync.pollDueWrite(current.snapshot, SystemClock.uptimeMillis())
            ?: return@Runnable
        current.setBrightnessLevel(target).onFailure { cause ->
            failed(cause)
        }
    }

    private val hideToastRunnable = Runnable {
        TactileMotion.animateToastHide(toastPill)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWindowChrome()
        versionName = resolveVersionName()

        checklistModule = ChecklistModule(
            repository = SharedPreferencesChecklistRepository(this),
            onToast = ::showToast,
            onItemsChanged = ::handleChecklistUpdated,
        )
        registry = AppRegistry(
            listOf(
                HelloGlassesModule,
                TestPatternModule,
                checklistModule,
            ),
        )

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Colors.SANDSTONE_BG)
        }
        routerContainer = FrameLayout(this).apply {
            setBackgroundColor(Colors.SANDSTONE_BG)
        }

        homeScreen = HomeScreen(this).apply {
            setModules(registry.modules)
            onToastRequest = ::showToast
        }
        settingsScreen = SettingsScreen(this, versionName).apply {
            setConfigurableModules(registry.configurableModules())
        }
        opticsScreen = OpticsPositionScreen(this)
        aboutGlassesScreen = AboutGlassesScreen(this)
        eventLogsScreen = EventLogsScreen(this)
        devicePicker = DevicePickerSheet(this)

        screenRouter = ScreenRouter(
            container = routerContainer,
            viewFactory = ::createRouteView,
            onRouteChanged = { _, _ ->
                hideSoftKeyboard()
                refresh()
            },
            onCanGoBackChanged = ::syncBackCallback,
        )

        toastPill = TextView(this).apply {
            visibility = View.GONE
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Colors.INK_ON_DARK)
            gravity = Gravity.CENTER
            setPadding(dp(this@MainActivity, 14f), dp(this@MainActivity, 7f), dp(this@MainActivity, 14f), dp(this@MainActivity, 7f))
            background = IndustrialTheme.roundedRectDrawable(
                context = this@MainActivity,
                fillColor = Colors.CHARCOAL,
                radiusDp = Dimens.PILL_RADIUS_DP,
                strokeColor = Colors.CHARCOAL_BORDER,
                strokeDp = 1f,
            )
            elevation = dpF(this@MainActivity, 8f)
        }

        rootContainer.addView(routerContainer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        rootContainer.addView(
            toastPill,
            FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(this@MainActivity, 54f)
            },
        )
        applySystemInsets(rootContainer)
        setContentView(rootContainer)

        bindHomeActions()
        bindSettingsAndSubPageActions()
        refresh()
    }

    private fun createRouteView(route: ScreenRoute): View? = when (route) {
        ScreenRoute.Home -> homeScreen
        ScreenRoute.Settings -> settingsScreen
        ScreenRoute.OpticsPosition -> opticsScreen
        ScreenRoute.AboutGlasses -> aboutGlassesScreen
        ScreenRoute.EventLogs -> eventLogsScreen
        is ScreenRoute.AppConfig -> {
            val currentSession = session
            if (currentSession == null) {
                showToast("正在绑定连接服务")
                null
            } else {
                registry.findById(route.moduleId)?.createConfigScreen(
                    context = this,
                    session = currentSession,
                    onBack = { screenRouter.pop() },
                )
            }
        }
    }

    private fun configureWindowChrome() {
        window.setBackgroundDrawable(ColorDrawable(Colors.SANDSTONE_BG))
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        if (Build.VERSION.SDK_INT >= 30) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
            window.decorView.post {
                window.insetsController?.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            }
        } else {
            @Suppress("DEPRECATION")
            window.statusBarColor = Colors.SANDSTONE_BG
            @Suppress("DEPRECATION")
            window.navigationBarColor = Colors.SANDSTONE_BG
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    private fun applySystemInsets(target: View) {
        target.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            insets
        }
    }

    private fun bindHomeActions() {
        homeScreen.onCapsuleClick = { handleCapsuleClick() }
        homeScreen.onSettingsClick = { screenRouter.push(ScreenRoute.Settings) }
        homeScreen.onHudQuitClick = { handleHudQuit() }
        homeScreen.onBrightnessCommit = { level, isFinal, shouldWrite ->
            handleBrightnessCommit(level, isFinal, shouldWrite)
        }
        homeScreen.onAutoBrightnessClick = {
            handleSettingToggle(
                key = GlassesSetting.AUTO_BRIGHTNESS,
                nextValue = currentUiState().keys.autoBrightness.nextCommandValue,
                onToast = "自动亮度 ON",
                offToast = "自动亮度 OFF",
            )
        }
        homeScreen.onMicClick = { handleMicToggle() }
        homeScreen.onHeadUpClick = {
            handleSettingToggle(
                key = GlassesSetting.HEAD_UP,
                nextValue = currentUiState().keys.headUp.nextCommandValue,
                onToast = "抬头显示 ON",
                offToast = "抬头显示 OFF",
            )
        }
        homeScreen.onDisplayPowerClick = {
            handleSettingToggle(
                key = GlassesSetting.DISPLAY_OFF,
                nextValue = currentUiState().keys.displayPower.nextCommandValue,
                onToast = "光机已息屏",
                offToast = "已恢复亮屏",
            )
        }
        homeScreen.onModuleClick = { module -> handleModuleClick(module) }
        homeScreen.onSendPopup = { text -> handleSendPopup(text) }
    }

    private fun bindSettingsAndSubPageActions() {
        settingsScreen.onBack = { screenRouter.pop() }
        settingsScreen.onOpenAppConfig = { module ->
            screenRouter.push(ScreenRoute.AppConfig(module.id))
        }
        settingsScreen.onOpenOptics = { screenRouter.push(ScreenRoute.OpticsPosition) }
        settingsScreen.onOpenAboutGlasses = { screenRouter.push(ScreenRoute.AboutGlasses) }
        settingsScreen.onOpenLegal = { Legal.show(this) }
        settingsScreen.onCheckUpdate = {
            showToast("当前已是最新版本 v$versionName（离线版）")
        }
        settingsScreen.onOpenLogs = { screenRouter.push(ScreenRoute.EventLogs) }
        settingsScreen.onShutdownAndExit = {
            detach(shutdown = true)
            finish()
        }

        opticsScreen.onBack = { screenRouter.pop() }
        opticsScreen.onDisplayCommit = { writes, distance, height, isFinal ->
            handleDisplayCommit(writes, distance, height, isFinal)
        }
        opticsScreen.onDisabledInteraction = {
            showToast("请先连接眼镜")
        }

        aboutGlassesScreen.onBack = { screenRouter.pop() }
        aboutGlassesScreen.onBluetoothPermissionClick = {
            if (Build.VERSION.SDK_INT >= 31 && !allowed(BLUETOOTH_CONNECT)) {
                requestPermissions(arrayOf(BLUETOOTH_CONNECT), REQUEST_BT)
            } else {
                openSettings(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName"),
                    ),
                )
            }
        }
        aboutGlassesScreen.onNotificationPermissionClick = {
            requestOrOpenNotifications()
        }
        aboutGlassesScreen.onForgetDevice = {
            session?.forgetDevice()
            eventLog.record("FORGET_DEVICE")
            showToast("已忘记本地记忆设备")
            refresh()
        }

        eventLogsScreen.onBack = { screenRouter.pop() }
        eventLogsScreen.onClearLogs = {
            eventLog.clear()
            showToast("日志已清空")
            refresh()
        }
    }

    private fun syncBackCallback(canGoBack: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        if (canGoBack && !backCallbackRegistered) {
            val cb = backCallback ?: OnBackInvokedCallback {
                screenRouter.pop()
            }.also { backCallback = it }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
            backCallbackRegistered = true
        } else if (!canGoBack && backCallbackRegistered) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backCallbackRegistered = false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::screenRouter.isInitialized && screenRouter.pop()) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        // 冷启动仅绑定服务初始化，绝不自动连接眼镜。
        bound = bindService(Intent(this, GlassesService::class.java), this, BIND_AUTO_CREATE)
        if (!bound) warn("无法绑定连接服务，请重新打开应用。")
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!bound) return
        val current = (service as GlassesService.LocalBinder).session
        session = current
        current.setVisible(true)
        current.addListener(this)
        coordinator = AppCoordinator(
            session = current,
            onStateChanged = { refresh() },
            onAppResult = { _, result ->
                result.onSuccess {
                    homeScreen.setErrorBanner(null)
                }.onFailure { cause ->
                    lastAppSendFailed = true
                    failed(cause)
                }
            },
            onMicAutoStopped = {
                eventLog.recordMic(active = false, autoStopped = true)
                refresh()
            },
        )
        refresh()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        detach()
        warn("连接服务已中断。")
    }

    override fun onStop() {
        // 退至后台释放手机页显示与监听，已手动建立的连接由前台服务继续维持。
        detach()
        if (bound) unbindService(this)
        bound = false
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideToastRunnable)
        mainHandler.removeCallbacks(pendingExpiryRunnable)
        mainHandler.removeCallbacks(autoBrightnessSyncRunnable)
        autoBrightnessSync.reset()
        if (Build.VERSION.SDK_INT >= 33 && backCallbackRegistered) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backCallbackRegistered = false
        }
        super.onDestroy()
    }

    private fun detach(shutdown: Boolean = false) {
        devicePicker.dismiss()
        mainHandler.removeCallbacks(pendingExpiryRunnable)
        mainHandler.removeCallbacks(autoBrightnessSyncRunnable)
        autoBrightnessSync.reset()
        pendingControl = PendingControlState.EMPTY

        val current = session
        current?.removeListener(this)
        current?.setVisible(false)
        if (shutdown) current?.shutdown()
        coordinator?.close()
        coordinator = null
        session = null
        previous = null
        refresh()
    }

    private fun allowed(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun bluetoothGranted(): Boolean =
        Build.VERSION.SDK_INT < 31 || allowed(BLUETOOTH_CONNECT)

    private fun notificationsEnabled(): Boolean =
        getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    private fun currentUiState() = UiStateMapper.map(
        snapshot = session?.snapshot,
        pending = pendingControl,
        nowMs = SystemClock.uptimeMillis(),
        hasActiveApp = coordinator?.state?.hasActiveApp == true,
        preferAutoBrightness = autoBrightnessSync.preferAutoBrightness,
    )

    private fun refresh() {
        val snap = session?.snapshot
        pendingControl = if (snap != null) {
            pendingControl.reconcile(snap, SystemClock.uptimeMillis())
        } else {
            PendingControlState.EMPTY
        }
        val ui = currentUiState()
        homeScreen.render(ui, coordinator?.state ?: CoordinatorState())
        settingsScreen.render(ui, eventLog.size)
        opticsScreen.render(ui.optics)
        aboutGlassesScreen.render(
            top = ui.top,
            bluetoothGranted = bluetoothGranted(),
            notificationsEnabled = notificationsEnabled(),
        )
        eventLogsScreen.render(eventLog.formatAll(), eventLog.size)
    }

    private fun schedulePendingExpiry() {
        mainHandler.removeCallbacks(pendingExpiryRunnable)
        val expiries = buildList {
            pendingControl.brightness?.let { add(it.expiresAtMs) }
            pendingControl.distance?.let { add(it.expiresAtMs) }
            pendingControl.height?.let { add(it.expiresAtMs) }
            pendingControl.settings.values.forEach { add(it.expiresAtMs) }
        }
        val earliest = expiries.minOrNull() ?: return
        val delay = (earliest - SystemClock.uptimeMillis() + 16L).coerceAtLeast(16L)
        mainHandler.postDelayed(pendingExpiryRunnable, delay)
    }

    private fun handleCapsuleClick() {
        val current = session ?: run {
            showToast("正在绑定连接服务")
            return
        }
        val ui = currentUiState()
        if (!ui.top.isIdle) {
            devicePicker.showConnectedActions(
                top = ui.top,
                onDisconnect = {
                    current.disconnect()
                    showToast("正在断开连接")
                    refresh()
                },
                onOpenBluetoothSettings = { openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                onForgetDevice = {
                    current.forgetDevice()
                    eventLog.record("FORGET_DEVICE")
                    showToast("已忘记本地记忆设备")
                    refresh()
                },
            )
            return
        }

        if (Build.VERSION.SDK_INT >= 31 && !allowed(BLUETOOTH_CONNECT)) {
            requestPermissions(arrayOf(BLUETOOTH_CONNECT), REQUEST_BT)
            return
        }
        openPairedDeviceSheet(current)
    }

    private fun openPairedDeviceSheet(current: GlassesSession) {
        val paired = current.pairedDevices().getOrElse {
            failed(it)
            return
        }
        homeScreen.setErrorBanner(null)
        devicePicker.showDeviceList(
            devices = paired,
            onSelectDevice = { device ->
                current.connect(device).onSuccess {
                    homeScreen.setErrorBanner(null)
                    showToast("正在连接眼镜…")
                }.onFailure(::failed)
                refresh()
            },
            onBleBlocked = {
                showToast("请避开 _BLE 条目，改选经典蓝牙眼镜")
            },
            onOpenBluetoothSettings = {
                openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            },
        )
    }

    private fun handleBrightnessCommit(level: Int, isFinal: Boolean, shouldWrite: Boolean) {
        val current = session ?: return
        val now = SystemClock.uptimeMillis()
        applyAutoBrightnessAction(autoBrightnessSync.onManualBrightness())
        if (!shouldWrite) {
            if (isFinal) {
                pendingControl = pendingControl.withBrightness(level, now)
                schedulePendingExpiry()
                eventLog.recordBrightness(level)
                refresh()
            }
            return
        }

        current.setBrightnessLevel(level).onSuccess {
            homeScreen.setErrorBanner(null)
            pendingControl = pendingControl.withBrightness(level, now)
            schedulePendingExpiry()
            if (isFinal) {
                eventLog.recordBrightness(level)
            }
            refresh()
        }.onFailure { cause ->
            pendingControl = pendingControl.clearBrightness()
            failed(cause)
        }
    }

    private fun handleDisplayCommit(
        writes: List<Pair<DisplayAxis, Int>>,
        finalDistance: Int?,
        finalHeight: Int?,
        isFinal: Boolean,
    ) {
        val current = session ?: return
        val now = SystemClock.uptimeMillis()
        var writeFailed = false

        for ((axis, level) in writes) {
            current.setDisplayLevel(axis, level).onSuccess {
                homeScreen.setErrorBanner(null)
                pendingControl = pendingControl.withDisplay(axis, level, now)
            }.onFailure { cause ->
                writeFailed = true
                pendingControl = pendingControl.clearDisplay(axis)
                failed(cause)
            }
        }

        if (!writeFailed && isFinal) {
            if (writes.isEmpty()) {
                // 节流末帧已下发过最终值，松手时延续一次收敛窗口并记录脱敏日志
                if (finalDistance != null && pendingControl.distance != null) {
                    pendingControl = pendingControl.withDisplay(DisplayAxis.DISTANCE, finalDistance, now)
                }
                if (finalHeight != null && pendingControl.height != null) {
                    pendingControl = pendingControl.withDisplay(DisplayAxis.HEIGHT, finalHeight, now)
                }
            }
            eventLog.recordOptics(finalDistance, finalHeight)
        }
        schedulePendingExpiry()
        refresh()
    }

    private fun handleSettingToggle(
        key: GlassesSetting,
        nextValue: Boolean,
        onToast: String,
        offToast: String,
    ) {
        val current = session ?: return
        current.setGlassesSetting(key, nextValue).onSuccess {
            homeScreen.setErrorBanner(null)
            val now = SystemClock.uptimeMillis()
            pendingControl = pendingControl.withSetting(key, nextValue, now)
            if (key == GlassesSetting.AUTO_BRIGHTNESS) {
                if (nextValue) {
                    // 开启自动亮度后清理挂起手动亮度，立即允许同步眼镜上报的自动亮度
                    pendingControl = pendingControl.clearBrightness()
                }
                applyAutoBrightnessAction(autoBrightnessSync.onAutoSettingToggled(nextValue))
                if (nextValue) {
                    val optimisticSnap = current.snapshot.copy(
                        settings = current.snapshot.settings + (GlassesSetting.AUTO_BRIGHTNESS to true),
                    )
                    applyAutoBrightnessAction(autoBrightnessSync.onSnapshot(optimisticSnap, now))
                }
            }
            schedulePendingExpiry()
            eventLog.recordSetting(key, nextValue)
            showToast(if (nextValue) onToast else offToast)
            refresh()
        }.onFailure { cause ->
            pendingControl = pendingControl.clearSetting(key)
            failed(cause)
        }
    }

    private fun handleMicToggle() {
        val coord = coordinator ?: return
        val micUi = currentUiState().keys.mic
        if (!micUi.enabled) {
            showToast("眼镜麦克风不可用")
            return
        }
        val nextOn = micUi.nextCommandValue
        coord.setMicEnabled(nextOn).onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordMic(active = nextOn)
            showToast(if (nextOn) "麦克风已开 · 断线停麦" else "麦克风已关")
            refresh()
        }.onFailure(::failed)
    }

    private fun handleModuleClick(module: AppModule) {
        val current = session
        if (current == null || !current.snapshot.ready) {
            showToast("请先连接眼镜")
            return
        }
        val coord = coordinator ?: return
        lastAppSendFailed = false
        val wasSleeping = currentUiState().keys.isScreenOff
        if (wasSleeping) {
            current.setGlassesSetting(GlassesSetting.DISPLAY_OFF, false).onSuccess {
                pendingControl = pendingControl.withSetting(
                    GlassesSetting.DISPLAY_OFF,
                    false,
                    SystemClock.uptimeMillis(),
                )
                schedulePendingExpiry()
                eventLog.recordSetting(GlassesSetting.DISPLAY_OFF, false)
            }
            coord.open(module).onSuccess {
                if (!lastAppSendFailed) {
                    homeScreen.setErrorBanner(null)
                    eventLog.recordAppOpened(module.slotLabel, module.shortTitle)
                    showToast(
                        if (module.requiresMic) "已开麦 · 断线自动停"
                        else "${module.slotLabel} ${module.shortTitle}",
                    )
                }
                refresh()
            }.onFailure(::failed)
            return
        }
        coord.toggle(module).onSuccess { outcome ->
            when (outcome) {
                ToggleOutcome.OPENED -> if (!lastAppSendFailed) {
                    homeScreen.setErrorBanner(null)
                    eventLog.recordAppOpened(module.slotLabel, module.shortTitle)
                    showToast(
                        if (module.requiresMic) "已开麦 · 断线自动停"
                        else "${module.slotLabel} ${module.shortTitle}",
                    )
                }

                ToggleOutcome.QUIT -> {
                    homeScreen.setErrorBanner(null)
                    eventLog.recordDisplayQuit(canceledResend = false)
                    showToast("已退出显示")
                }
            }
            refresh()
        }.onFailure(::failed)
    }

    private fun handleChecklistUpdated() {
        val current = session
        val coord = coordinator
        if (current != null &&
            current.snapshot.ready &&
            coord?.state?.activeModuleId == checklistModule.id &&
            !currentUiState().keys.isScreenOff
        ) {
            coord.open(checklistModule)
            refresh()
        }
    }

    private fun handleHudQuit() {
        val coord = coordinator ?: return
        val isCancelResend = currentUiState().hudQuit.isCancelResend
        coord.quitDisplay().onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordDisplayQuit(canceledResend = isCancelResend)
            showToast(if (isCancelResend) "已取消重发" else "已退出显示")
            refresh()
        }.onFailure(::failed)
    }

    private fun handleSendPopup(text: String) {
        val current = session
        if (current == null || !current.snapshot.ready) {
            showToast("请先连接眼镜")
            return
        }
        current.popup(title = "Unimo", text = text).onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordPopup(accepted = true)
            homeScreen.clearPopupInput()
            showToast("原生弹窗已发送")
            refresh()
        }.onFailure { cause ->
            eventLog.recordPopup(accepted = false)
            failed(cause)
        }
    }

    private fun requestOrOpenNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS)) {
            requestPermissions(arrayOf(POST_NOTIFICATIONS), REQUEST_NOTIFY)
        } else {
            openSettings(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            )
        }
    }

    override fun onRequestPermissionsResult(
        code: Int,
        permissions: Array<out String>,
        results: IntArray,
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        refresh()
        val granted = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (code) {
            REQUEST_BT -> if (granted) {
                homeScreen.setErrorBanner(null)
                eventLog.record("BT_PERMISSION_OK")
                val current = session
                if (screenRouter.current == ScreenRoute.Home &&
                    current != null &&
                    UiStateMapper.isIdle(current.snapshot)
                ) {
                    openPairedDeviceSheet(current)
                } else {
                    showToast("蓝牙已授权")
                }
            } else {
                onError(GlassesError.PERMISSION)
            }

            REQUEST_NOTIFY -> if (granted) {
                eventLog.record("NOTIFY_PERMISSION_OK")
                showToast("已允许连接通知")
            } else {
                warn("通知未授权，仍可连接。可在应用设置中开启。")
            }
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            warn("无法打开设置，请从系统设置进入。")
        }
    }

    override fun onSnapshot(value: GlassesSnapshot) {
        val last = previous
        if (last == null || UiStateMapper.stageLabel(last) != UiStateMapper.stageLabel(value)) {
            eventLog.recordStage(value)
        }
        if (last == null || last.lastError != value.lastError || (value.ready && !last.ready)) {
            homeScreen.setErrorBanner(value.lastError?.let(UiStateMapper::errorHint))
        }
        val now = SystemClock.uptimeMillis()
        previous = value
        pendingControl = pendingControl.reconcile(value, now)
        applyAutoBrightnessAction(autoBrightnessSync.onSnapshot(value, now))
        schedulePendingExpiry()
        refresh()
    }

    private fun applyAutoBrightnessAction(action: AutoBrightnessSyncController.SyncAction) {
        when (action) {
            AutoBrightnessSyncController.SyncAction.None -> Unit
            AutoBrightnessSyncController.SyncAction.Cancel -> {
                mainHandler.removeCallbacks(autoBrightnessSyncRunnable)
            }

            is AutoBrightnessSyncController.SyncAction.Schedule -> {
                mainHandler.removeCallbacks(autoBrightnessSyncRunnable)
                mainHandler.postDelayed(autoBrightnessSyncRunnable, action.delayMs)
            }
        }
    }

    override fun onInput(input: GlassesInput) {
        eventLog.recordInput(input)
        refresh()
    }

    override fun onPageLost(appId: Int) {
        eventLog.record("PAGE_LOST")
        refresh()
    }

    override fun onTwsReconnected() {
        eventLog.record("TWS_RECONNECTED")
        showToast("左右镜腿已重新互联")
        refresh()
    }

    override fun onError(error: GlassesError) {
        eventLog.recordError(error)
        warn(UiStateMapper.errorHint(error))
    }

    private fun failed(cause: Throwable) {
        val error = (cause as? GlassesException)?.error
        if (error != null) {
            eventLog.recordError(error)
            warn(UiStateMapper.errorHint(error))
        } else {
            warn("操作失败，请重试。")
        }
        refresh()
    }

    private fun warn(reason: String) {
        homeScreen.setErrorBanner(reason)
        showToast(reason)
    }

    private fun showToast(message: String) {
        if (message.isBlank()) return
        mainHandler.removeCallbacks(hideToastRunnable)
        TactileMotion.animateToastShow(toastPill, message)
        mainHandler.postDelayed(hideToastRunnable, TOAST_DURATION_MS)
    }

    private fun hideSoftKeyboard() {
        val focused = currentFocus ?: return
        focused.clearFocus()
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(focused.windowToken, 0)
    }

    private fun resolveVersionName(): String = try {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        info.versionName?.takeIf { it.isNotBlank() } ?: "0.1.0"
    } catch (_: PackageManager.NameNotFoundException) {
        "0.1.0"
    }

    private companion object {
        const val REQUEST_BT = 1
        const val REQUEST_NOTIFY = 2
        const val TOAST_DURATION_MS = 1_600L
    }
}

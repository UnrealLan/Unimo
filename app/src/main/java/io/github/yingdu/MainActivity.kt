package io.github.yingdu

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.app.AlertDialog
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
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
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
import io.github.yingdu.features.HelloGlassesModule
import io.github.yingdu.features.TestPatternModule
import io.github.yingdu.ui.screens.HomeScreen
import io.github.yingdu.ui.state.EventLogStore
import io.github.yingdu.ui.state.PendingControlState
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.widgets.DevicePickerSheet

/**
 * Unimo 单 Activity 宿主：
 * - 暖沙浅色状态栏与深色系统图标（适配 WindowInsets 与软键盘）；
 * - 冷启动仅绑定 GlassesService 不自动连接，用户手选经典蓝牙眼镜后才发起连接；
 * - 全量会话调用与回调严格在主线程执行，保留权限申请与 `detach`/`shutdown` 生命周期。
 */
class MainActivity : Activity(), ServiceConnection, GlassesListener {

    private lateinit var rootContainer: FrameLayout
    private lateinit var homeScreen: HomeScreen
    private lateinit var devicePicker: DevicePickerSheet

    private val registry = AppRegistry(
        listOf(
            HelloGlassesModule,
            TestPatternModule,
        ),
    )
    private val eventLog = EventLogStore()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bound = false
    private var session: GlassesSession? = null
    private var coordinator: AppCoordinator? = null
    private var previous: GlassesSnapshot? = null
    private var pendingControl: PendingControlState = PendingControlState.EMPTY
    private var systemDialog: AlertDialog? = null
    private var lastAppSendFailed = false

    private val pendingExpiryRunnable = Runnable {
        val snap = session?.snapshot
        if (snap != null) {
            pendingControl = pendingControl.reconcile(snap, SystemClock.uptimeMillis())
        } else {
            pendingControl = PendingControlState.EMPTY
        }
        refresh()
        schedulePendingExpiry()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWindowChrome()

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(IndustrialTheme.Colors.SANDSTONE_BG)
        }
        homeScreen = HomeScreen(this).apply {
            setModules(registry.modules)
        }
        devicePicker = DevicePickerSheet(this)

        rootContainer.addView(homeScreen, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        applySystemInsets(rootContainer)
        setContentView(rootContainer)

        bindHomeActions()
        refresh()
    }

    private fun configureWindowChrome() {
        window.setBackgroundDrawable(ColorDrawable(IndustrialTheme.Colors.SANDSTONE_BG))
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
            window.statusBarColor = IndustrialTheme.Colors.SANDSTONE_BG
            @Suppress("DEPRECATION")
            window.navigationBarColor = IndustrialTheme.Colors.SANDSTONE_BG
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
        homeScreen.onSettingsClick = { showInterimSystemMenu() }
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

    private fun detach(shutdown: Boolean = false) {
        devicePicker.dismiss()
        systemDialog?.dismiss()
        systemDialog = null
        mainHandler.removeCallbacks(pendingExpiryRunnable)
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

    private fun notificationsEnabled(): Boolean =
        getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    private fun currentUiState() = UiStateMapper.map(
        snapshot = session?.snapshot,
        pending = pendingControl,
        nowMs = SystemClock.uptimeMillis(),
        hasActiveApp = coordinator?.state?.hasActiveApp == true,
    )

    private fun refresh() {
        val snap = session?.snapshot
        if (snap != null) {
            pendingControl = pendingControl.reconcile(snap, SystemClock.uptimeMillis())
        } else {
            pendingControl = PendingControlState.EMPTY
        }
        val ui = currentUiState()
        homeScreen.render(ui, coordinator?.state ?: CoordinatorState())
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
            homeScreen.showToast("正在绑定连接服务")
            return
        }
        val ui = currentUiState()
        if (!ui.top.isIdle) {
            devicePicker.showConnectedActions(
                top = ui.top,
                onDisconnect = {
                    current.disconnect()
                    homeScreen.showToast("正在断开连接")
                    refresh()
                },
                onOpenBluetoothSettings = { openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                onForgetDevice = {
                    current.forgetDevice()
                    eventLog.record("FORGET_DEVICE")
                    homeScreen.showToast("已忘记本地记忆设备")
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
                    homeScreen.showToast("正在连接眼镜…")
                }.onFailure(::failed)
                refresh()
            },
            onBleBlocked = {
                homeScreen.showToast("请避开 _BLE 条目，改选经典蓝牙眼镜")
            },
            onOpenBluetoothSettings = {
                openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            },
        )
    }

    private fun handleBrightnessCommit(level: Int, isFinal: Boolean, shouldWrite: Boolean) {
        val current = session ?: return
        val now = SystemClock.uptimeMillis()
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

    private fun handleSettingToggle(
        key: GlassesSetting,
        nextValue: Boolean,
        onToast: String,
        offToast: String,
    ) {
        val current = session ?: return
        current.setGlassesSetting(key, nextValue).onSuccess {
            homeScreen.setErrorBanner(null)
            pendingControl = pendingControl.withSetting(key, nextValue, SystemClock.uptimeMillis())
            schedulePendingExpiry()
            eventLog.recordSetting(key, nextValue)
            homeScreen.showToast(if (nextValue) onToast else offToast)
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
            homeScreen.showToast("眼镜麦克风不可用")
            return
        }
        val nextOn = micUi.nextCommandValue
        coord.setMicEnabled(nextOn).onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordMic(active = nextOn)
            homeScreen.showToast(if (nextOn) "麦克风已开 · 断线停麦" else "麦克风已关")
            refresh()
        }.onFailure(::failed)
    }

    private fun handleModuleClick(module: AppModule) {
        val current = session
        if (current == null || !current.snapshot.ready) {
            homeScreen.showToast("请先连接眼镜")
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
                    homeScreen.showToast(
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
                    homeScreen.showToast(
                        if (module.requiresMic) "已开麦 · 断线自动停"
                        else "${module.slotLabel} ${module.shortTitle}",
                    )
                }

                ToggleOutcome.QUIT -> {
                    homeScreen.setErrorBanner(null)
                    eventLog.recordDisplayQuit(canceledResend = false)
                    homeScreen.showToast("已退出显示")
                }
            }
            refresh()
        }.onFailure(::failed)
    }

    private fun handleHudQuit() {
        val coord = coordinator ?: return
        val isCancelResend = currentUiState().hudQuit.isCancelResend
        coord.quitDisplay().onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordDisplayQuit(canceledResend = isCancelResend)
            homeScreen.showToast(if (isCancelResend) "已取消重发" else "已退出显示")
            refresh()
        }.onFailure(::failed)
    }

    private fun handleSendPopup(text: String) {
        val current = session
        if (current == null || !current.snapshot.ready) {
            homeScreen.showToast("请先连接眼镜")
            return
        }
        current.popup(title = "Unimo", text = text).onSuccess {
            homeScreen.setErrorBanner(null)
            eventLog.recordPopup(accepted = true)
            homeScreen.clearPopupInput()
            homeScreen.showToast("原生弹窗已发送")
        }.onFailure { cause ->
            eventLog.recordPopup(accepted = false)
            failed(cause)
        }
    }

    /** Phase 2 系统入口菜单（Phase 3 将整体替换为独立无 HUD 系统设置路由栈）。 */
    private fun showInterimSystemMenu() {
        systemDialog?.dismiss()
        val notifyStatus = if (notificationsEnabled()) "已开启" else "未开启"
        val items = arrayOf(
            "蓝牙设置",
            "保活通知（$notifyStatus）",
            "应用权限设置",
            "忘记记忆设备",
            "开源许可与隐私",
            "停止服务并退出",
        )
        systemDialog = AlertDialog.Builder(this)
            .setTitle("系统设置")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    1 -> requestOrOpenNotifications()
                    2 -> openSettings(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                    3 -> {
                        session?.forgetDevice()
                        eventLog.record("FORGET_DEVICE")
                        homeScreen.showToast("已忘记本地记忆设备")
                    }
                    4 -> Legal.show(this)
                    5 -> {
                        detach(shutdown = true)
                        finish()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
                if (current != null && UiStateMapper.isIdle(current.snapshot)) {
                    openPairedDeviceSheet(current)
                } else {
                    homeScreen.showToast("蓝牙已授权，请选择设备")
                }
            } else {
                onError(GlassesError.PERMISSION)
            }

            REQUEST_NOTIFY -> if (granted) {
                eventLog.record("NOTIFY_PERMISSION_OK")
                homeScreen.showToast("已允许连接通知")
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
        previous = value
        pendingControl = pendingControl.reconcile(value, SystemClock.uptimeMillis())
        schedulePendingExpiry()
        refresh()
    }

    override fun onInput(input: GlassesInput) {
        eventLog.recordInput(input)
    }

    override fun onPageLost(appId: Int) {
        eventLog.record("PAGE_LOST")
        refresh()
    }

    override fun onTwsReconnected() {
        eventLog.record("TWS_RECONNECTED")
        homeScreen.showToast("左右镜腿已重新互联")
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
        homeScreen.showToast(reason)
    }

    private companion object {
        const val REQUEST_BT = 1
        const val REQUEST_NOTIFY = 2
    }
}

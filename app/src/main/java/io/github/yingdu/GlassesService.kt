// Nimo Scaffold 修改：从 NimoGo 分离连接生命周期，无业务启动任务。
package io.github.yingdu

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.yingdu.api.*

/** 主线程专用。以每次注册的对象为准，移除再注册同一监听器也不会收到旧事件。 */
internal class SessionListeners {
    private class Registration(val listener: GlassesListener)
    private val entries = mutableListOf<Registration>()

    fun add(listener: GlassesListener, current: GlassesSnapshot) {
        if (entries.any { it.listener === listener }) return
        entries.add(Registration(listener))
        listener.onSnapshot(current)
    }

    fun remove(listener: GlassesListener) { entries.removeAll { it.listener === listener } }
    fun clear() = entries.clear()

    fun capture(event: GlassesListener.() -> Unit): Runnable? {
        if (entries.isEmpty()) return null
        val recipients = entries.toList()
        return Runnable {
            for (entry in recipients) if (entry in entries) entry.listener.event()
        }
    }
}

/** 本地绑定只初始化。显式 connect 才启动 connectedDevice 前台服务。 */
@SuppressLint("MissingPermission")
class GlassesService : Service() {
    inner class LocalBinder : Binder() {
        val session: GlassesSession get() = connection
    }

    private val main = Handler(Looper.getMainLooper())
    private val connection = Session()
    private val client = NimoClient(this, connection)
    private val prefs by lazy { getSharedPreferences("nimo_device", MODE_PRIVATE) }
    private var visible = false
    private var foreground = false
    private var closed = false

    override fun onCreate() {
        super.onCreate()
        GlassesFonts.init(this)
        client.batteryWatch = { visible }
    }

    override fun onBind(intent: Intent) = LocalBinder()
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onUnbind(intent: Intent): Boolean {
        connection.setVisible(false)
        return false
    }

    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection.snapshot.ready) client.resyncTime("系统时间或时区变更")
        }
    }
    private val dailySync = object : Runnable {
        override fun run() {
            if (connection.snapshot.ready) client.resyncTime("每日复校")
            main.postDelayed(this, DAY_MS)
        }
    }

    private fun notification(state: LinkState): Notification {
        val label = when (state) {
            LinkState.CONNECTING -> "正在连接眼镜"
            LinkState.HANDSHAKING -> "正在与眼镜握手"
            LinkState.READY -> "眼镜已就绪"
            LinkState.DISCONNECTED -> "等待重连"
        }
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nimo Scaffold").setContentText(label)
            .setOngoing(true).setOnlyAlertOnce(true)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setContentIntent(PendingIntent.getActivity(this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        return builder.build()
    }

    private fun beginForeground() {
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL, "眼镜连接", NotificationManager.IMPORTANCE_LOW))
        // 由可见界面绑定后手动连接，立即提升为前台。拒绝通知权限不阻止连接。
        checkNotNull(startService(Intent(this, GlassesService::class.java)))
        val n = notification(LinkState.CONNECTING)
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(NOTICE, n)
        foreground = true
        val filter = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(timeReceiver, filter)
        main.postDelayed(dailySync, DAY_MS)
    }

    private fun endForeground() {
        main.removeCallbacks(dailySync)
        if (foreground) {
            foreground = false
            runCatching { unregisterReceiver(timeReceiver) }
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    override fun onDestroy() {
        closed = true
        connection.release()
        client.close()
        main.removeCallbacksAndMessages(null)
        if (foreground) endForeground()
        super.onDestroy()
    }

    private fun requireMain() = check(Looper.myLooper() === Looper.getMainLooper()) { "请在主线程调用" }

    private fun permitted() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private inner class Session : GlassesSession, NimoListener {
        private val listeners = SessionListeners()
        private var value = GlassesSnapshot()
        private var target: PairedDevice? = null
        private var retry = 0
        private var replay: (() -> Unit)? = null
        private var rememberOnReady = false

        override val snapshot: GlassesSnapshot get() { requireMain(); return value }

        override fun addListener(listener: GlassesListener) {
            requireMain()
            if (!closed) listeners.add(listener, value)
        }

        override fun removeListener(listener: GlassesListener) {
            requireMain()
            listeners.remove(listener)
        }

        // 在这一轮驱动回调完成后才通知应用，避免监听器断开/重连时重入握手。
        private fun emit(event: GlassesListener.() -> Unit) {
            listeners.capture(event)?.let(main::post)
        }

        private fun update(next: GlassesSnapshot) {
            if (value == next) return
            value = next
            emit { onSnapshot(next) }
        }

        override fun setVisible(visible: Boolean) {
            requireMain()
            if (closed || this@GlassesService.visible == visible) return
            this@GlassesService.visible = visible
            if (!value.disconnecting) client.syncBatteryWatch()
        }

        private fun failure(reason: GlassesError): Result<Nothing> = Result.failure(GlassesException(reason))

        private fun <T> withPaired(block: (Set<BluetoothDevice>) -> Result<T>): Result<T> {
            requireMain()
            if (closed) return failure(GlassesError.CLOSED)
            if (!permitted()) return failure(GlassesError.PERMISSION)
            return try {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                    ?: return failure(GlassesError.NO_ADAPTER)
                if (!adapter.isEnabled) return failure(GlassesError.BLUETOOTH_OFF)
                block(adapter.bondedDevices.orEmpty())
            } catch (_: SecurityException) {
                failure(GlassesError.PERMISSION)
            }
        }

        override fun pairedDevices() = withPaired { devices ->
            val last = prefs.getString(LAST, null)
            Result.success(devices.map { device ->
                val name = device.name
                PairedDevice(device.address, name, NimoClient.isNimoName(name), device.address == last)
            }.sortedWith(compareByDescending<PairedDevice> { it.likelyNimo }
                .thenByDescending { it.remembered }.thenBy { it.name }))
        }

        override fun connect(device: PairedDevice): Result<Unit> = withPaired { devices ->
            if (target != null) return@withPaired failure(GlassesError.ALREADY_CONNECTING)
            val chosen = devices.firstOrNull { it.address == device.address }
                ?: return@withPaired failure(GlassesError.UNPAIRED)
            try {
                beginForeground()
            } catch (_: RuntimeException) {
                endForeground()
                return@withPaired failure(GlassesError.FOREGROUND)
            }
            target = device
            rememberOnReady = true
            client.connect(chosen)
            Result.success(Unit)
        }

        override fun forgetDevice() {
            requireMain()
            rememberOnReady = false
            prefs.edit().remove(LAST).apply()
        }

        override fun disconnect() {
            requireMain()
            if (target == null || value.disconnecting) return
            replay = null
            retry = 0
            update(value.copy(disconnecting = true, retry = 0, micRequested = false))
            client.disconnect()
        }

        fun release() {
            listeners.clear()
            replay = null
            visible = false
        }

        override fun shutdown() {
            requireMain()
            if (closed) return
            closed = true
            disconnect()
            release()
            if (target == null) endForeground()
        }

        private inline fun ready(action: () -> Unit): Result<Unit> {
            requireMain()
            if (closed) return failure(GlassesError.CLOSED)
            if (!value.ready) return failure(GlassesError.NOT_READY)
            if (!permitted()) {
                disconnect()
                return failure(GlassesError.PERMISSION)
            }
            action()
            return Result.success(Unit)
        }

        override fun showText(text: String, status: String?, page: DisplayPage): Result<Unit> = ready {
            // 应用长度 u16 包括 4 字节资源头、提词器 13 字节头、两个换行和结尾 0。
            val limit = if (page == DisplayPage.PROMPTER) 65535 - 20 else 65535 - 4
            if (text.toByteArray().size > limit || (status?.toByteArray()?.size ?: 0) > 65535 - 4 ||
                (page == DisplayPage.NOTE && status != null)) return failure(GlassesError.INVALID_ARGUMENT)
            val send = { client.page = page; client.showText(text, status) }
            replay = send
            send()
        }

        override fun showImage(packed2bpp: ByteArray): Result<Unit> = ready {
            val w = NimoProtocol.NAV_LARGE_MAP_WIDTH
            val h = NimoProtocol.NAV_LARGE_MAP_HEIGHT
            if (packed2bpp.size != w * h / 4) return failure(GlassesError.INVALID_ARGUMENT)
            val copy = packed2bpp.copyOf()
            val send = { client.showImage(copy, w, h) }
            replay = send
            send()
        }

        override fun quitCurrent(): Result<Unit> {
            requireMain()
            replay = null
            if (closed) return failure(GlassesError.CLOSED)
            if (!value.ready) return Result.success(Unit)
            return ready {
                micStop()
                client.quitCurrent()
            }
        }

        override fun setBrightnessLevel(level: Int): Result<Unit> = ready {
            if (level !in 0..NimoProtocol.MAX_BRIGHTNESS_LEVEL) return failure(GlassesError.INVALID_ARGUMENT)
            client.setBrightnessLevel(level)
        }

        override fun setDisplayLevel(axis: DisplayAxis, level: Int): Result<Unit> = ready {
            if (level !in 0..NimoProtocol.DISPLAY_LEVEL_MAX) return failure(GlassesError.INVALID_ARGUMENT)
            client.setDisplayLevel(axis.key, level)
        }

        override fun setGlassesSetting(key: GlassesSetting, on: Boolean): Result<Unit> = ready {
            client.setGlassesSetting(key.key, on)
        }

        override fun popup(title: String, text: String): Result<Unit> = ready { client.sendNotification(title, text) }

        override fun micStart(): Result<Unit> = ready {
            if (!client.micAvailable) return failure(GlassesError.MIC_UNAVAILABLE)
            if (!client.micStart()) return failure(GlassesError.SUBSCRIPTION)
            if (client.micOn) update(value.copy(micRequested = true))
        }

        override fun micStop(): Result<Unit> = ready {
            client.micStop()
            update(value.copy(micRequested = false))
        }

        override fun onRetry(attempt: Int) { retry = attempt }

        override fun onLinkState(state: LinkState) {
            if (state != LinkState.DISCONNECTED) retry = 0
            if (state == LinkState.READY && rememberOnReady) {
                prefs.edit().putString(LAST, target?.address).apply()
                rememberOnReady = false
            }
            update(GlassesSnapshot(state, target?.name, retry = retry,
                micAvailable = state == LinkState.READY && client.micAvailable,
                disconnecting = value.disconnecting,
                lastError = if (state == LinkState.READY) null else value.lastError))
            if (foreground && !value.disconnecting) runCatching {
                getSystemService(NotificationManager::class.java)?.notify(NOTICE, notification(state))
            }
            if (state == LinkState.READY) replay?.invoke()
        }

        override fun onStopped() {
            replay = null
            target = null
            retry = 0
            update(GlassesSnapshot(lastError = value.lastError))
            endForeground()
        }

        override fun onFailure(error: GlassesError) {
            if (error == GlassesError.BUSY) {
                replay = null
                micStop()
            }
            update(value.copy(lastError = error))
            emit { onError(error) }
        }

        override fun onInput(input: GlassesInput) {
            if (!value.ready) return
            if (input == GlassesInput.EXITED) {
                replay = null
                micStop()
            }
            emit { onInput(input) }
        }

        override fun onPageLost(appId: Int) {
            replay = null
            micStop()
            emit { onPageLost(appId) }
        }

        override fun onPrompterRefused() = onFailure(GlassesError.BUSY)
        override fun onTwsReconnected() {
            if (!value.ready) return
            replay?.invoke()
            emit { onTwsReconnected() }
        }

        override fun onMicFrames(frames: List<NimoMic.Frame>) {
            listeners.capture {
                if (value.ready && value.micRequested) onMicFrames(frames)
            }?.run()
        }

        override fun onBattery(level: Int, charging: Boolean) =
            update(value.copy(battery = level.takeIf { it in 0..100 }, charging = charging))
        override fun onFirmware(version: String) = update(value.copy(firmware = version))
        override fun onBrightnessLevel(level: Int) = update(value.copy(brightness = level))
        override fun onAutoBrightnessLevel(level: Int) = update(value.copy(autoBrightness = level))
        override fun onDisplayLevel(key: Int, level: Int) {
            val axis = DisplayAxis.entries.firstOrNull { it.key == key } ?: return
            update(value.copy(display = value.display + (axis to level)))
        }
        override fun onGlassesSetting(key: Int, on: Boolean) {
            val setting = GlassesSetting.entries.firstOrNull { it.key == key } ?: return
            update(value.copy(settings = value.settings + (setting to on)))
        }

        override fun onLog(msg: String) = Unit
    }

    private companion object {
        const val LAST = "last_paired"
        const val CHANNEL = "nimo_connection"
        const val NOTICE = 7033
        const val DAY_MS = 86_400_000L
    }
}

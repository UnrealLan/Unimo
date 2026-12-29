// 连接流程参考 MentraOS 旧版 Nimo 驱动（Apache License 2.0，提交 2c91f97be）。
// Nimo Scaffold 修改：隔离会话、校验 GATT 回调、限制恢复并提供无业务的退出路径。
package io.github.yingdu

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.yingdu.api.GlassesError

/** 镜腿与头部事件。HOME_WAKE 仅表示固件主页因抬头发起拉取。 */
enum class GlassesInput { CLICK_RIGHT, CLICK_LEFT, DOUBLE_RIGHT, DOUBLE_LEFT, LONG_PRESS, HEAD_UP, HEAD_DOWN, EXITED, HOME_WAKE }

enum class LinkState { DISCONNECTED, CONNECTING, HANDSHAKING, READY }

/** 文字显示在哪个页面。 */
enum class DisplayPage { PROMPTER, NOTE }

interface NimoListener {
    fun onFailure(error: GlassesError) {}
    fun onRetry(attempt: Int) {}
    fun onStopped() {}

    /** 眼镜当前的开关设置（抬头显示、息屏模式、自动亮度），连接后读取、修改后回报。 */
    fun onGlassesSetting(key: Int, on: Boolean) {}
    /** 眼镜两次拒绝打开提词器页面（状态 7：设备忙，多半是官方 app 的提词器会话还没结束）。 */
    fun onPrompterRefused() {}
    /** 眼镜现在的亮度档位（0..16，连接时读到的）。 */
    fun onBrightnessLevel(level: Int) {}
    /** 画面上下或远近的当前档（0..10）。key 是 SET_HEIGHT_LEVEL 或 SET_DISTANCE。 */
    fun onDisplayLevel(key: Int, level: Int) {}
    /** 眼镜上报的自动亮度档位（0..16）。 */
    fun onAutoBrightnessLevel(level: Int) {}
    fun onLinkState(state: LinkState)
    fun onInput(input: GlassesInput)
    fun onBattery(level: Int, charging: Boolean)
    fun onFirmware(version: String)
    /**
     * 两条镜腿之间的连接（TWS）断开后又连上了。手机只连着一条镜腿，另一条靠 TWS 同步画面；
     * 重新连上的那一边不知道现在开着什么页面，要重新打开页面、补发画面，否则只有半边显示。
     */
    fun onTwsReconnected() {}
    /** 眼镜报我们打开的页面退出了（不是长按镜腿、也不是我们自己退的）：多半是刚打开就被眼镜退掉，眼镜上其实没在显示。 */
    fun onPageLost(appId: Int) {}
    fun onLog(msg: String)
    /** 眼镜麦克风的音频帧（开麦后才有）。 */
    fun onMicFrames(frames: List<NimoMic.Frame>) {}
}

/**
 * 旧固件（无动态画布）下的最小 Nimo 客户端。
 * 连接要点（来自 MentraOS 驱动的注释）：
 *  1. 眼镜要先在系统里完成经典蓝牙配对（原厂 app 配对过就行）；
 *  2. 数据通道是跑在 BR/EDR 上的 GATT 服务 0x7033，所以用 TRANSPORT_BREDR 连接；
 *  3. 连上后等眼镜报告 TWS（两条镜腿）连接状态，再同步时间，收到 ACK 才算握手完成；
 *  4. 文字使用固件提词器或笔记页，图片使用 NAV 大图资源。
 * 所有状态只在主线程上读写。
 */
@SuppressLint("MissingPermission")
internal class NimoClient(private val context: Context, private val listener: NimoListener) {

    /** 显式写入亮度档位（0..16）。 */
    fun setBrightnessLevel(level: Int) {
        if (state != LinkState.READY) return
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_BRIGHTNESS,
            byteArrayOf(level.coerceIn(0, NimoProtocol.MAX_BRIGHTNESS_LEVEL).toByte())))
    }

    /** 画面上下或远近（0..10）。眼镜会记住，拖动时马上生效。 */
    fun setDisplayLevel(key: Int, level: Int) {
        if (state != LinkState.READY) return
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, key,
            byteArrayOf(level.coerceIn(0, NimoProtocol.DISPLAY_LEVEL_MAX).toByte())))
    }

    companion object {
        /** 百分比 → 0..16 档（官方是直接舍去小数）。 */
        fun brightnessLevel(percent: Int): Int = (percent.coerceIn(0, 100) / 100.0 * NimoProtocol.MAX_BRIGHTNESS_LEVEL).toInt()
        private const val TWS_TIMEOUT_MS = 10_000L
        private const val ACK_TIMEOUT_MS = 5_000L
        /** 麦克风特征值的属性句柄（实测）。 */
        private const val MIC_HANDLE = 3
        /** App 在前台时隔这么久问一次电量。后台不问。 */
        private const val BATTERY_POLL_MS = 60_000L
        /** 发完数据后，多久放回均衡连接间隔。 */
        private const val LINK_BOOST_MS = 3_000L
        private const val WRITE_WATCHDOG_MS = 1_000L
        private const val RECONNECT_DELAY_MS = 5_000L
        /** 本次手动会话的重连上限。 */
        private const val RECONNECT_MAX_TRIES = 20
        private const val SET_TIME_MAX_ATTEMPTS = 3
        /** 打开页面后在这些时间点先发图（不等"已打开"的确认）。 */
        private val EARLY_IMAGE_MS = longArrayOf(100, 500, 900)
        /** 打开页面后等多久没收到确认就当作已打开，正式发最后一次。 */
        private const val NAV_ENTER_WAIT_MS = 1_300L
        private const val PAGE_EXIT_WAIT_MS = 500L
        /** 主页回执中的定时拉取间隔。 */
        private const val DASH_PULL_INTERVAL_SEC = 60
        /**
         * 提词器页面第 1 行是状态栏，第 2 行空着，下面 5 行在框里。
         * 正文前加两个换行，让正文从框内第一行开始（实测）。
         */
        const val PROMPTER_TOP_PADDING = "\n\n"

        fun isNimoName(name: String?): Boolean {
            val lower = name?.lowercase() ?: return false
            return lower.startsWith(NimoBLE.NAME_PREFIX) && !lower.endsWith(NimoBLE.BLE_NAME_SUFFIX)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    // 退出页面只取消显示任务，不干扰蓝牙回调、校时及查询。
    private val display = Handler(Looper.getMainLooper())
    private val callbacks = Handler(Looper.getMainLooper())
    private var device: BluetoothDevice? = null
    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var rx: BluetoothGattCharacteristic? = null
    private val assembler = NimoReceiveAssembler()

    var state = LinkState.DISCONNECTED
        private set
    private var wantConnected = false
    /** 主动断开期间不再接受新指令或自动重连。 */
    private var userDrop = false
    /** 退页指令已经写完，可以断开蓝牙。 */
    private var dropAfterWrites = false
    private var dropFinished = false
    private var twsConnected = false
    /** 我们当前打开的眼镜页面（appId），null 表示没有。 */
    private var enteredApp: Int? = null
    /** 正在等待眼镜确认打开的页面。 */
    private var enteringApp: Int? = null
    private var enterTimeout: Runnable? = null
    private var enterAllowedAt = 0L
    private val afterPageExit = Runnable { flush() }
    private var session = (System.currentTimeMillis() / 1000 % 10_000).toInt()
    private val random = java.security.SecureRandom()

    /**
     * 图片显示在导航页（appId 1）的大图区域：试过语音笔记、AI 对话、提词器页都不显示图片；
     * 眼镜没有别的原生画布，所以在手机上画好图再推给眼镜。
     */
    private val imageApp = NimoProtocol.APP_ID_NAV
    private val imageRes = NimoProtocol.NAV_RES_LARGE_MAP

    /** 文字显示在哪个页面；切换后下一次显示会自动进入新页面。 */
    var page = DisplayPage.PROMPTER

    private val pageAppId get() =
        if (page == DisplayPage.PROMPTER) NimoProtocol.APP_ID_PROMPTER else NimoProtocol.APP_ID_ASR_NOTE

    /** 待发送的内容：一页文字（可带提词器状态行）或一张图片。只保留最新的一份。 */
    private sealed class Content {
        class Text(val text: String, val status: String?) : Content()
        class Image(val packed2bpp: ByteArray, val width: Int, val height: Int) : Content()
    }
    private var pending: Content? = null
    private var flushWhenIdle = false
    private var setTimeAttempts = 0

    private class Write(val bytes: ByteArray, val pageContent: Boolean = false)
    private val writeQueue = ArrayDeque<Write>()
    /**
     * 写别的特征值 / 描述符（麦克风的开关、打开通知）：和发数据共用"同一时刻只能一个 GATT 操作"的顺序，优先执行。
     * 返回 true 表示已经发起、要等回调；false 表示没发起（跳过）。
     */
    private val gattOps = ArrayDeque<() -> Boolean>()
    /** 麦克风的特征值（属性句柄 3，实测；UUID 在连上后的日志里）。 */
    private var mic: BluetoothGattCharacteristic? = null
    private var writeInFlight = false
    private var writeRetries = 0
    private var retryScheduled = false
    private var watchdog: Runnable? = null

    private class PendingAck(val onResult: (Boolean) -> Unit, val timeout: Runnable)
    private val pendingAcks = mutableMapOf<Int, PendingAck>()


    // ---------- 对外接口 ----------

    fun connect(target: BluetoothDevice) {
        if (wantConnected || userDrop) return
        noAnswer = 0
        failedAttempts = 0
        wantConnected = true
        dropFinished = false
        device = target
        openGatt()
    }

    /** 先阻止重连，串行发送停麦、退页和临时屏控恢复，超时也关闭本会话的 GATT。 */
    fun disconnect() {
        if (userDrop || !wantConnected) return
        wantConnected = false
        userDrop = true
        main.removeCallbacksAndMessages(null)
        display.removeCallbacksAndMessages(null)
        pending = null
        writeQueue.clear()
        retryScheduled = false
        gattOps.clear()
        flushWhenIdle = false
        if (state != LinkState.READY || gatt == null || tx == null) {
            beginRadioDrop()
            return
        }
        main.postDelayed(radioDropTimeout, 4_500)
        val g = gatt
        val c = mic
        if (micNeedsStop && g != null && c != null) gattOps.addLast { writeMic(g, c, NimoMic.STOP) }
        micOn = false
        (enteredApp ?: enteringApp)?.let {
            writeQueue.addLast(Write(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_CONTROL_INSTRUCTION,
                NimoProtocol.CTRL_QUIT_APP, byteArrayOf(it.toByte()), needsAck = false)))
        }
        if (blanked) writeQueue.addLast(Write(NimoFrameCodec.encodeFrame(
            NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_DISPLAY_OFF, byteArrayOf(0), needsAck = false)))
        dropAfterWrites = true
        drainWrites()
    }

    /** 服务销毁时不能再等异步回调。 */
    fun close() {
        wantConnected = false
        userDrop = false
        dropAfterWrites = false
        device = null
        releaseGatt()
        needUnblankOnConnect = false
        state = LinkState.DISCONNECTED
    }

    /** 在眼镜上显示一整页文字（覆盖上一页）。未就绪时暂存，握手完成后自动发出。 */
    fun showText(text: String, status: String? = null) {
        if (userDrop) return
        pending = Content.Text(text.ifEmpty { " " }, status)
        if (state == LinkState.READY) flush()
    }

    /**
     * 在导航页的大图区域显示一张 2bpp 图片（452×170）。
     * 格式来自 MentraOS 驱动，实机验证过。
     */
    fun showImage(packed2bpp: ByteArray, width: Int, height: Int) {
        if (userDrop) return
        pending = Content.Image(packed2bpp, width, height)
        if (state == LinkState.READY) flush()
    }

    /**
     * 眼镜的通知弹窗（固件自带）：cmd=0x09 key=0x01，固定 319 字节：
     * 图标类型(1) + 标题(51 字节 UTF-8) + 时间(9) + 正文长度(2) + 正文(256 字节 UTF-8)。格式来自 MentraOS 驱动。
     */
    fun sendNotification(title: String, content: String) {
        if (userDrop || state != LinkState.READY) return
        sendFrame(notificationFrame(title, content))
    }

    private fun notificationFrame(title: String, content: String): ByteArray {
        val payload = ByteArray(319)
        payload[0] = NimoProtocol.NOTIFICATION_ICON_OTHER.toByte()
        utf8Into(payload, 1, title, 51)
        NimoFrameCodec.encodeDeviceTime().copyInto(payload, 52)
        val clen = utf8Into(payload, 63, content, 256)
        payload[61] = (clen and 0xFF).toByte()
        payload[62] = ((clen shr 8) and 0xFF).toByte()
        return NimoFrameCodec.encodeFrame(
            NimoProtocol.CMD_CONTROL_NOTIFICATION, NimoProtocol.NOTIFICATION_SEND, payload)
    }

    /** 写入 UTF-8，超长时在字符边界截断；返回写入的字节数。 */
    private fun utf8Into(dest: ByteArray, offset: Int, text: String, maxLen: Int): Int {
        var bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxLen) {
            var end = maxLen
            while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
            bytes = bytes.copyOfRange(0, end)
        }
        bytes.copyInto(dest, offset)
        return bytes.size
    }

    /** 退出我们打开的眼镜页面，眼镜回到官方主界面（"收起显示"）。 */
    fun quitCurrent() {
        if (userDrop) return
        val app = enteredApp ?: enteringApp
        clearPage()
        if (app == null) return
        // AppHost 切换功能会先退出，再立即请求下一页。给固件留出返回主页的时间。
        enterAllowedAt = android.os.SystemClock.uptimeMillis() + PAGE_EXIT_WAIT_MS
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_CONTROL_INSTRUCTION, NimoProtocol.CTRL_QUIT_APP, byteArrayOf(app.toByte())))
    }

    private fun clearPage() {
        display.removeCallbacksAndMessages(null)
        pressAt = 0L
        pendingClickRight = null
        pending = null
        flushWhenIdle = false
        enteredApp = null
        enteringApp = null
        enterTimeout = null
        reopenNext = false
        prompterRetried = false
        resendAfterEnter = false
        earlySent = false
        writeQueue.removeAll { it.pageContent }
        if (blanked) unblankScreen()
    }

    private fun reportDisplayOff() {
        if (state == LinkState.READY) sendFrame(NimoFrameCodec.encodeFrame(
            NimoProtocol.CMD_GET_PARAMETER, NimoProtocol.SET_DISPLAY_OFF))
    }

    /** 设置眼镜的开关项（抬头显示 0x0D、息屏模式 0x0F、自动亮度 0x0E），成功后回报新状态。 */
    fun setGlassesSetting(key: Int, on: Boolean) {
        if (userDrop || state != LinkState.READY) return
        sendAwaitingAck(NimoProtocol.CMD_SET_PARAMETER, key, byteArrayOf(if (on) 1 else 0)) { ok ->
            if (ok) sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, key))
            else listener.onFailure(GlassesError.REJECTED)
        }
    }

    // ---------- 连接 ----------

    /** 呼叫了但一直没连上的次数。连上后清零。 */
    private var noAnswer = 0
    /** 这次 connectGatt 是什么时候发出的。刚发出就来的「已断开」是系统的空回调，不能当成眼镜关机。 */
    private var connectStartedAt = 0L
    private val connectTimeout = Runnable {
        if (state == LinkState.CONNECTING || state == LinkState.HANDSHAKING)
            failLink(GlassesError.CONNECT, unanswered = state == LinkState.CONNECTING)
    }
    private var failedAttempts = 0
    private val reconnectRun = Runnable { if (wantConnected && gatt == null) openGatt() }

    private fun hasPermission() = android.os.Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun openGatt() {
        val d = device ?: return
        if (!hasPermission()) {
            failLink(GlassesError.PERMISSION, terminal = true)
            return
        }
        try {
            if (d.bondState != BluetoothDevice.BOND_BONDED) {
                failLink(GlassesError.UNPAIRED, terminal = true)
                return
            }
            setState(LinkState.CONNECTING)
            connectStartedAt = android.os.SystemClock.uptimeMillis()
            // BR/EDR 直接连接。部分固件不接受主动协商大 MTU。
            gatt = d.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_BREDR)
            if (gatt == null) failLink(GlassesError.CONNECT, unanswered = true)
            else main.postDelayed(connectTimeout, 20_000)
        } catch (_: SecurityException) {
            failLink(GlassesError.PERMISSION, terminal = true)
        } catch (_: RuntimeException) {
            failLink(GlassesError.CONNECT, unanswered = true)
        }
    }

    private fun releaseGatt() {
        val old = gatt
        gatt = null
        resetSession()
        runCatching { old?.disconnect() }
        runCatching { old?.close() }
    }

    private fun failLink(error: GlassesError, unanswered: Boolean = false, terminal: Boolean = false) {
        if (userDrop) { finishUserDrop(); return }
        releaseGatt()
        if (unanswered) noAnswer++ else noAnswer = 0
        failedAttempts++
        val retry = wantConnected && !terminal && noAnswer < 2 && failedAttempts <= RECONNECT_MAX_TRIES
        wantConnected = retry
        if (retry) {
            main.postDelayed(reconnectRun, RECONNECT_DELAY_MS)
            listener.onRetry(failedAttempts)
        }
        setState(LinkState.DISCONNECTED)
        listener.onFailure(error)
        if (!retry) {
            if (!terminal) listener.onFailure(GlassesError.RETRIES_EXHAUSTED)
            device = null
            needUnblankOnConnect = false
            listener.onStopped()
        }
    }

    private val radioDropTimeout = Runnable {
        if (dropFinished) return@Runnable
        log("断开蓝牙超时，直接关掉本地连接")
        finishUserDrop()
    }

    /** 退页数据发完：只 disconnect，等回调或 1.5 秒后再 close，避免立刻 close 把断开指令取消。 */
    private fun beginRadioDrop() {
        if (dropFinished) return
        val g = gatt ?: run { finishUserDrop(); return }
        log("正在断开蓝牙")
        main.removeCallbacks(radioDropTimeout)
        main.postDelayed(radioDropTimeout, 1_500)
        if (runCatching { g.disconnect() }.isFailure) finishUserDrop()
    }

    private fun finishUserDrop() {
        if (dropFinished) return
        dropFinished = true
        userDrop = false
        dropAfterWrites = false
        val old = gatt
        gatt = null
        device = null
        resetSession()
        needUnblankOnConnect = false
        runCatching { old?.close() }
        setState(LinkState.DISCONNECTED)
        listener.onStopped()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            callbacks.post {
                if (g !== gatt) return@post
                if (userDrop) {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) finishUserDrop()
                    return@post
                }
                if (!hasPermission()) { failLink(GlassesError.PERMISSION, terminal = true); return@post }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (status != BluetoothGatt.GATT_SUCCESS || !runCatching { g.discoverServices() }.getOrDefault(false))
                        failLink(GlassesError.DISCOVERY)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val neverUp = state == LinkState.CONNECTING
                    val age = android.os.SystemClock.uptimeMillis() - connectStartedAt
                    // 某些手机刚发起连接即收到空回调，仍由 20 秒总超时兜底。
                    if (neverUp && age in 0..1_500 && status in listOf(0, 133, 8)) return@post
                    failLink(if (neverUp) GlassesError.CONNECT else GlassesError.LINK_LOST, neverUp)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            callbacks.post {
                if (g !== gatt || userDrop || state != LinkState.CONNECTING || rx != null) return@post
                if (!hasPermission()) { failLink(GlassesError.PERMISSION, terminal = true); return@post }
                val service = g.getService(NimoBLE.SERVICE_UUID)
                if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                    log("没找到 Nimo 数据服务（status=$status），断开重试")
                    failLink(GlassesError.DISCOVERY)
                    return@post
                }
                tx = service.getCharacteristic(NimoBLE.CHAR_TX)
                rx = service.getCharacteristic(NimoBLE.CHAR_RX)
                val r = rx
                if (tx == null || r == null) {
                    log("缺少收发特征值，断开重试")
                    failLink(GlassesError.DISCOVERY)
                    return@post
                }
                // 连上后用省电连接间隔（待机时的耗电主要在这里）；真正发图、发字时才临时提到高优先级，停了几秒再放回来（见 boostLink）
                linkHigh = false
                val prio = try { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER) } catch (_: Exception) { false }
                log(if (prio) "连接间隔：省电（发数据时临时提速）" else "请求省电连接间隔失败（不影响使用）")
                findMic(g)
                enableNotifications(g, r)
            }
        }

        @Deprecated("API 33 以下使用")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = c.value ?: return
            onCharacteristicChanged(g, c, data.copyOf())
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            callbacks.post {
                if (g !== gatt || userDrop) return@post
                if (!hasPermission()) { failLink(GlassesError.PERMISSION, terminal = true); return@post }
                if (c === rx) handleRx(value)
                else if (c === mic && micOn) onMicData(value)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            callbacks.postDelayed({
                if (g !== gatt || !writeInFlight || (c !== tx && c !== mic)) return@postDelayed
                finishWrite(status)
            }, NimoBLE.INTER_FRAME_DELAY_MS)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            callbacks.post {
                if (g !== gatt || d.uuid != NimoBLE.CCCD) return@post
                if (d.characteristic === rx && !userDrop && state == LinkState.CONNECTING) {
                    if (status == BluetoothGatt.GATT_SUCCESS) startHandshake()
                    else failLink(GlassesError.SUBSCRIPTION)
                } else if (d.characteristic === mic && writeInFlight) finishWrite(status)
            }
        }
    }

    private fun finishWrite(status: Int) {
        watchdog?.let { main.removeCallbacks(it) }
        writeInFlight = false
        if (status != BluetoothGatt.GATT_SUCCESS && !userDrop) failLink(GlassesError.WRITE)
        else drainWrites()
    }

    @Suppress("DEPRECATION")
    private fun enableNotifications(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
        try {
            if (!g.setCharacteristicNotification(c, true)) {
                failLink(GlassesError.SUBSCRIPTION)
                return
            }
            // 部分固件没有 CCCD，仍须通过 TWS 与校时 ACK。
            val d = c.getDescriptor(NimoBLE.CCCD)
            if (d == null) { startHandshake(); return }
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!g.writeDescriptor(d)) failLink(GlassesError.SUBSCRIPTION)
        } catch (_: SecurityException) {
            failLink(GlassesError.PERMISSION, terminal = true)
        } catch (_: RuntimeException) {
            failLink(GlassesError.SUBSCRIPTION)
        }
    }

    // ---------- 握手 ----------

    private fun startHandshake() {
        if (state == LinkState.HANDSHAKING || state == LinkState.READY) return
        setState(LinkState.HANDSHAKING)
        log("握手：等待镜腿连接状态")
        if (twsConnected) { syncTime(); return }
        main.postDelayed({
            if (state == LinkState.HANDSHAKING && !twsConnected) {
                log("等待镜腿状态超时，断开重试（两条镜腿都开机了吗？）")
                failLink(GlassesError.TWS_TIMEOUT)
            }
        }, TWS_TIMEOUT_MS)
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, NimoProtocol.GET_TWS_STATUS))
    }

    private fun onTws(connected: Boolean) {
        val wasConnected = twsConnected
        twsConnected = connected
        if (!connected && wasConnected && state == LinkState.HANDSHAKING) {
            failLink(GlassesError.TWS_TIMEOUT)
        } else if (connected && !wasConnected && state == LinkState.HANDSHAKING) {
            setTimeAttempts = 0
            syncTime()
        } else if (state == LinkState.READY && connected != wasConnected) {
            main.removeCallbacks(twsResync)
            if (connected) {
                log("两条镜腿重新连上了：稍后重新同步画面")
                main.postDelayed(twsResync, 1_500)     // 等连接稳定（来回断连时只同步最后一次）
            } else log("两条镜腿之间断开了（这时只有一边能显示）")
        }
    }

    /** 重新给眼镜校时（手机改了时间 / 换了时区、每天一次）。 */
    fun resyncTime(why: String) {
        if (state != LinkState.READY) return
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_TIME, NimoFrameCodec.encodeDeviceTime()))
        log("重新给眼镜校时（$why）")
    }

    /** TWS 重新连上后：重新校时，下一份内容先把页面重开一次，交给上层补发当前画面。 */
    private val twsResync = Runnable {
        if (state != LinkState.READY || !twsConnected) return@Runnable
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_TIME, NimoFrameCodec.encodeDeviceTime()))
        reopenBeforeNextContent()
        listener.onTwsReconnected()
    }

    /** 握手完成后 2 秒再校一次时（见 finishHandshake）。 */
    private val timeRecheck = Runnable { resyncTime("连上后复核，两条镜腿对齐") }

    private fun syncTime() {
        if (state != LinkState.HANDSHAKING || gatt == null || !twsConnected) return
        setTimeAttempts++
        sendAwaitingAck(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_TIME, NimoFrameCodec.encodeDeviceTime()) { ok ->
            when {
                ok -> finishHandshake()
                setTimeAttempts < SET_TIME_MAX_ATTEMPTS -> main.postDelayed({ syncTime() }, 500)
                else -> failLink(GlassesError.CLOCK_SYNC)
            }
        }
    }

    private fun finishHandshake() {
        if (state != LinkState.HANDSHAKING || !twsConnected || userDrop) return
        log("握手完成")
        failedAttempts = 0
        noAnswer = 0
        main.removeCallbacks(connectTimeout)
        sendFrame(NimoFrameCodec.encodeFrame(
            NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_PHONE_TYPE,
            byteArrayOf(NimoProtocol.PHONE_TYPE_OTHER.toByte()), needsAck = false))
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, NimoProtocol.GET_VERSION))
        for (k in listOf(NimoProtocol.SET_HEADUP_DISPLAY, NimoProtocol.SET_DISPLAY_OFF, NimoProtocol.SET_AUTO_BRIGHTNESS, NimoProtocol.SET_BRIGHTNESS,
            NimoProtocol.SET_HEIGHT_LEVEL, NimoProtocol.SET_DISTANCE))
            sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, k))
        if (needUnblankOnConnect) {
            needUnblankOnConnect = false
            sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_DISPLAY_OFF, byteArrayOf(0)))
            reportDisplayOff()
        }
        if (state != LinkState.HANDSHAKING || gatt == null) return
        setState(LinkState.READY)
        // 握手时只校了连着的那一边；隔 2 秒再校一次，让另一条镜腿也跟上（两边要一致）。
        main.removeCallbacks(timeRecheck)
        main.postDelayed(timeRecheck, 2_000)
        flush()
        askBattery()
        if (batteryWatch?.invoke() == true) main.postDelayed(batteryPoll, BATTERY_POLL_MS)
    }

    /** 仅在手机界面可见时轮询电量。 */
    var batteryWatch: (() -> Boolean)? = null
    private val batteryPoll = Runnable { pollBattery() }

    /** 前台状态变了：开着就马上问一次，然后每分钟一次；关着就停。 */
    fun syncBatteryWatch() {
        main.removeCallbacks(batteryPoll)
        if (batteryWatch?.invoke() == true) pollBattery()
    }

    /** 连上时马上问一次。之后只在 App 打开时大约一分钟问一次，待机不再问。 */
    private fun askBattery() {
        if (tx == null || userDrop) return
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, NimoProtocol.GET_BATTERY))
    }

    private fun pollBattery() {
        if (state != LinkState.READY || batteryWatch?.invoke() != true) return
        askBattery()
        main.postDelayed(batteryPoll, BATTERY_POLL_MS)
    }

    // ---------- 显示文字 ----------

    private fun flush() {
        if (userDrop || state != LinkState.READY) return
        val c = pending ?: return
        val wait = enterAllowedAt - android.os.SystemClock.uptimeMillis()
        if (wait > 0) {
            display.removeCallbacks(afterPageExit)
            display.postDelayed(afterPageExit, wait)
            return
        }
        // 避免堆积内容，队列清空后只发送最新的一份。
        if (writeQueue.size > 2 || writeInFlight && writeQueue.isNotEmpty()) { flushWhenIdle = true; return }
        val target = if (c is Content.Image) imageApp else pageAppId
        val reopen = reopenNext && enteringApp == null && enteredApp == target
        reopenNext = false
        if (enteredApp != target || reopen) {
            if (enteringApp != null) return   // 进页中先等确认，再切到最新目标
            val current = enteredApp
            if (current != null) {
                // 眼镜不会从一个页面直接跳进另一个页面：要先退出当前页面，
                // 等眼镜回到主界面后再进入新页面。
                // 退出后眼镜会先回到官方主界面，为了不让它闪一下，切换期间先把屏幕关掉，新内容发完再打开。
                log("切换页面：先息屏并退出当前页面")
                blankScreen()
                sendFrame(NimoFrameCodec.encodeFrame(
                    NimoProtocol.CMD_CONTROL_INSTRUCTION, NimoProtocol.CTRL_QUIT_APP, byteArrayOf(current.toByte())))
                enteredApp = null
                enteringApp = target
                display.postDelayed({
                    if (enteringApp == target) { enteringApp = null; enterApp(target); if (enteredApp == target) flush() }
                }, PAGE_EXIT_WAIT_MS)
                return
            }
            enterApp(target)
            if (enteredApp != target) return
        }
        pending = null
        when (c) {
            is Content.Text -> sendTextContent(c)
            is Content.Image -> sendImageContent(c)
        }
        // 新内容已经发出，稍等眼镜画完再亮屏
        if (blanked) display.postDelayed({ unblankScreen() }, 350)
    }

    private var blanked = false
    private var needUnblankOnConnect = false

    /** TWS 恢复时让两侧重新进入仍在显示的页面。 */
    private var reopenNext = false
    private fun reopenBeforeNextContent() { if (state == LinkState.READY && enteredApp != null) reopenNext = true }

    private val unblankSafety = Runnable { unblankScreen() }

    private fun blankScreen() {
        blanked = true
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_DISPLAY_OFF, byteArrayOf(1)))
        reportDisplayOff()
        // 保险：无论如何 4 秒后一定亮屏，避免卡在黑屏
        display.removeCallbacks(unblankSafety)
        display.postDelayed(unblankSafety, 4_000)
    }

    private fun unblankScreen() {
        if (!blanked) return
        blanked = false
        display.removeCallbacks(unblankSafety)
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_SET_PARAMETER, NimoProtocol.SET_DISPLAY_OFF, byteArrayOf(0)))
        reportDisplayOff()
    }

    private fun sendTextContent(c: Content.Text) {
        if (page == DisplayPage.PROMPTER) {
            NimoFrameCodec.updateContentFrames(
                NimoProtocol.APP_ID_PROMPTER, 0, NimoProtocol.PROMPTER_RES_TEXT,
                NimoProtocol.WIDGET_TEXT_PROMPTER, NimoFrameCodec.prompterTextContent(PROMPTER_TOP_PADDING + c.text)
            ).forEach { sendFrame(it, pageContent = true) }
            c.status?.let { st ->
                NimoFrameCodec.updateContentFrames(
                    NimoProtocol.APP_ID_PROMPTER, 0, NimoProtocol.PROMPTER_RES_STATUS,
                    NimoProtocol.WIDGET_TEXT_PROMPTER, st.ifEmpty { " " }.toByteArray(Charsets.UTF_8)
                ).forEach { sendFrame(it, pageContent = true) }
            }
        } else {
            NimoFrameCodec.updateContentFrames(
                NimoProtocol.APP_ID_ASR_NOTE, 0, 0, NimoProtocol.WIDGET_TEXT_NEW, c.text.toByteArray(Charsets.UTF_8)
            ).forEach { sendFrame(it, pageContent = true) }
        }
    }

    private fun sendImageContent(c: Content.Image) {
        val frames = NimoFrameCodec.updateContentFrames(
            imageApp, 0, imageRes, NimoProtocol.WIDGET_PICTURE,
            NimoFrameCodec.imageContent(c.packed2bpp, c.width, c.height))
        frames.forEach { sendFrame(it, pageContent = true) }
        val serial = ++imageSerial
        if (resendAfterEnter) {
            resendAfterEnter = false
            display.postDelayed({
                // 这期间没有发过新图、页面也还开着，才补发
                if (serial == imageSerial && enteredApp == imageApp && state == LinkState.READY && pending == null) frames.forEach { sendFrame(it, pageContent = true) }
            }, 1200)
        }
    }

    /** 进入固件页面，保留首图预发与超时补发。 */
    private fun enterApp(appId: Int) {
        enteringApp = appId
        val payload = if (appId == NimoProtocol.APP_ID_PROMPTER) {
            session++
            NimoFrameCodec.enterPrompterPayload(session, ByteArray(16).also { random.nextBytes(it) })
        } else byteArrayOf(appId.toByte(), NimoProtocol.APP_MODE_STANDALONE.toByte())
        log(when (appId) {
            NimoProtocol.APP_ID_PROMPTER -> "打开提词器页面"
            NimoProtocol.APP_ID_NAV -> "打开导航页"
            NimoProtocol.APP_ID_ASR_NOTE -> "打开语音笔记页"
            else -> "打开页面 $appId"
        })
        sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_CONTROL_INSTRUCTION, NimoProtocol.CTRL_ENTER_APP, payload), pageContent = true)
        enterTimeout?.let { display.removeCallbacks(it) }
        val t = Runnable {
            if (enteringApp == appId) {
                log("没收到页面打开的确认，直接发送内容")
                onAppEntered(appId)
            }
        }
        enterTimeout = t
        display.postDelayed(t, when {
            appId == NimoProtocol.APP_ID_PROMPTER -> 3_000L
            else -> NAV_ENTER_WAIT_MS
        })
        // 眼镜在这条路上一般不回"已打开"，也就不知道页面什么时候能收图：隔一会儿就发一次，
        // 哪次先被接住就先显示出来；到超时再正式发最后一次（顶替原来的"补发"）。
        // 一张图要一两百毫秒才传完，所以不能发得更密，否则堆在队列里反而更慢
        earlySent = false
        if (appId == imageApp) for (at in EARLY_IMAGE_MS) display.postDelayed({
            val c = pending as? Content.Image ?: return@postDelayed
            if (enteringApp != appId || state != LinkState.READY) return@postDelayed
            // 上一份已经在队列里：不再叠一份。叠多了，5 秒后的下一张要等这些重复的图发完。
            if (writeQueue.size > 8) return@postDelayed
            earlySent = true
            NimoFrameCodec.updateContentFrames(imageApp, 0, imageRes, NimoProtocol.WIDGET_PICTURE,
                NimoFrameCodec.imageContent(c.packed2bpp, c.width, c.height)).forEach { sendFrame(it, pageContent = true) }
            if (blanked) display.postDelayed({ unblankScreen() }, 350)
        }, at)
    }

    /** 这次打开页面已经抢发过图了（超时后那次正式发送就当作补发，不再额外补发）。 */
    private var earlySent = false

    /** 这次连接里提词器被拒后已经退出重试过一次。 */
    private var prompterRetried = false

    private fun onAppEntered(appId: Int) {
        if (appId == NimoProtocol.APP_ID_PROMPTER) prompterRetried = false
        enterTimeout?.let { display.removeCallbacks(it) }
        enterTimeout = null
        enteringApp = null
        enteredApp = appId
        resendAfterEnter = !earlySent
        earlySent = false
        display.postDelayed({ flush() }, 150)
    }

    /** 刚打开页面后的第一张图要补发一次：实测眼镜刚进入页面时常常丢掉第一张（连上后、恢复显示后都只看到状态栏）。 */
    private var resendAfterEnter = false
    private var imageSerial = 0

    // ---------- 收包 ----------

    private fun handleRx(packet: ByteArray) {
        assembler.cleanup()
        for (frame in assembler.ingest(packet)) {
            val f = NimoFrameCodec.decode(frame) ?: continue
            val cmd = f.cmd ?: continue
            val key = f.key ?: continue
            val data = f.data ?: ByteArray(0)
            if (cmd == NimoProtocol.CMD_INSTRUCTION_REPORT) handleReport(key, data)
            else handleResponse(cmd, key, f.statusCode ?: 1, data)
        }
    }

    private fun handleReport(key: Int, data: ByteArray) {
        when (key) {
            NimoProtocol.REPORT_INPUT -> if (data.isNotEmpty()) handleInput(data[0].toInt() and 0xFF)
            NimoProtocol.REPORT_APP -> if (data.size >= 2) {
                val appId = data[0].toInt() and 0xFF
                val phase = data[1].toInt() and 0xFF
                if (phase == NimoProtocol.STATE_ENTER) {
                    if (enteringApp == appId) onAppEntered(appId)
                    else if (appId != enteredApp && enteringApp == null) {
                        val lost = enteredApp ?: return
                        clearPage()
                        listener.onPageLost(lost)
                    }
                } else if (phase == NimoProtocol.STATE_EXIT && appId == enteredApp) {
                    log("眼镜上报：页面 $appId 已退出")
                    clearPage()
                    listener.onPageLost(appId)
                }
            }
            NimoProtocol.REPORT_TWS -> if (data.isNotEmpty()) onTws((data[0].toInt() and 0xFF) >= 1)
            NimoProtocol.REPORT_DASH_WAKE -> onDashWake(data)
            NimoProtocol.REPORT_BUSINESS -> if (data.isNotEmpty()) {
                val v = data.copyOfRange(1, data.size)
                when (data[0].toInt() and 0xFF) {
                    // 心跳里的 TWS 字节位置没核实过：只在握手时参考；连上以后只认眼镜专门发的 TWS 状态上报（key 3），免得误判断连、反复重开页面
                    NimoProtocol.BUSINESS_HEARTBEAT -> if (v.size >= 10 && state == LinkState.HANDSHAKING) onTws((v[8].toInt() and 0xFF) >= 1)
                    NimoProtocol.BUSINESS_BATTERY -> if (v.size >= 4) battery(v)
                    NimoProtocol.BUSINESS_AUTO_BRIGHTNESS -> if (v.isNotEmpty()) listener.onAutoBrightnessLevel((v[0].toInt() and 0xFF).coerceIn(0, NimoProtocol.MAX_BRIGHTNESS_LEVEL))
                }
            }
        }
    }

    private val inputNames = mapOf(
        0x01 to "抬头", 0x02 to "低头", 0x03 to "右单击", 0x04 to "右双击", 0x05 to "右长按",
        0x06 to "右按下", 0x07 to "右松开", 0x13 to "左单击", 0x14 to "左双击", 0x15 to "左长按",
        0x16 to "左按下", 0x17 to "左松开")

    /** 最近一次抬头/低头的时间（导航页里抬头低头时眼镜还会顺带发一条 cmd=7 key=9 状态 05，那不是退出）。 */
    private var lastHeadAt = 0L
    /** 抬头期间页面附带的 05 不当成长按退出。 */
    private var headUpActive = false
    private fun headHeldNow() = headUpActive && android.os.SystemClock.uptimeMillis() - lastHeadAt < 20_000

    /** 最近一次收到"整理好的手势"（单击/双击/长按）的时间，用来判断要不要自己从按下/松开合成。 */
    private var lastGestureAt = 0L
    /** 导航页上最近一次按下、松开或单击的时间。单击时眼镜也会顺带发 05，那不是长按退出。 */
    private var lastNavTouchAt = 0L
    /** 同一点击可能同时来自输入上报和页面转发。 */
    private var temple = TempleClicks()

    private fun navTouchJustNow(windowMs: Long) =
        android.os.SystemClock.uptimeMillis() - lastNavTouchAt < windowMs

    private fun handleInput(code: Int) {
        log("镜腿/头部：${inputNames[code] ?: "未知"}")
        val input = when (code) {
            NimoProtocol.INPUT_CLICK_RIGHT -> GlassesInput.CLICK_RIGHT
            NimoProtocol.INPUT_CLICK_LEFT -> GlassesInput.CLICK_LEFT
            NimoProtocol.INPUT_DOUBLE_CLICK_RIGHT -> GlassesInput.DOUBLE_RIGHT
            NimoProtocol.INPUT_DOUBLE_CLICK_LEFT -> GlassesInput.DOUBLE_LEFT
            NimoProtocol.INPUT_LONG_PRESS_RIGHT, NimoProtocol.INPUT_LONG_PRESS_LEFT -> GlassesInput.LONG_PRESS
            NimoProtocol.INPUT_HEAD_UP -> GlassesInput.HEAD_UP
            NimoProtocol.INPUT_HEAD_DOWN -> GlassesInput.HEAD_DOWN
            NimoProtocol.INPUT_TOUCH_PRESS_RIGHT, NimoProtocol.INPUT_TOUCH_PRESS_LEFT -> { onTouchPress(code); return }
            NimoProtocol.INPUT_TOUCH_RELEASE_RIGHT, NimoProtocol.INPUT_TOUCH_RELEASE_LEFT -> { onTouchRelease(code); return }
            else -> return
        }
        if (input == GlassesInput.HEAD_UP || input == GlassesInput.HEAD_DOWN) {
            lastHeadAt = android.os.SystemClock.uptimeMillis()
            headUpActive = input == GlassesInput.HEAD_UP
        }
        val clickLike = code == NimoProtocol.INPUT_CLICK_RIGHT || code == NimoProtocol.INPUT_CLICK_LEFT ||
            code == NimoProtocol.INPUT_DOUBLE_CLICK_RIGHT || code == NimoProtocol.INPUT_DOUBLE_CLICK_LEFT
        val now = android.os.SystemClock.uptimeMillis()
        // 短按有时也会带一条「右长按」。按住还不到长按的时间就不当退出，也不取消正在合成的单击。
        if (code == NimoProtocol.INPUT_LONG_PRESS_RIGHT && enteredApp == NimoProtocol.APP_ID_NAV &&
            pressAt != 0L && now - pressAt < 700) {
            log("导航页短按带出的长按，不当退出")
            return
        }
        if (clickLike && !temple.tryDeliver(now, code)) {
            log("同一次按键报了两遍，忽略")
            cancelSynth()
            return
        }
        // 眼镜已经报了整理好的手势：按住松开后不要再合成一次
        if (clickLike || code == NimoProtocol.INPUT_LONG_PRESS_RIGHT || code == NimoProtocol.INPUT_LONG_PRESS_LEFT) {
            lastGestureAt = now
            cancelSynth()
        }
        // 除了右长按以外的镜腿 / 头部操作：提词器里眼镜会顺带发一条 cmd=7 key=9 状态 05，要分得开
        if (code != NimoProtocol.INPUT_LONG_PRESS_RIGHT) lastOtherInputAt = android.os.SystemClock.uptimeMillis()
        if (clickLike) lastNavTouchAt = android.os.SystemClock.uptimeMillis()
        if (code == NimoProtocol.INPUT_LONG_PRESS_RIGHT && enteredApp == NimoProtocol.APP_ID_NAV) {
            // 导航页里长按右镜腿是眼镜自己的"退出"，不当作我们的操作
            onUserExited("长按镜腿")
            return
        }
        if (code == NimoProtocol.INPUT_LONG_PRESS_RIGHT && enteredApp == NimoProtocol.APP_ID_PROMPTER) { onPrompterLongPress(); return }
        listener.onInput(input)
    }

    // ---- 在导航页里，眼镜可能只上报"按下/松开"而不上报单击，这里自己合成手势 ----
    private var pressAt = 0L
    private var pendingClickRight: Boolean? = null
    private val synthClick = Runnable {
        val right = pendingClickRight ?: return@Runnable
        pendingClickRight = null
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastGestureAt < 600) return@Runnable
        val code = if (right) NimoProtocol.INPUT_CLICK_RIGHT else NimoProtocol.INPUT_CLICK_LEFT
        if (!temple.tryDeliver(now, code)) return@Runnable
        lastGestureAt = now
        log("（由按下/松开合成）${if (right) "右" else "左"}单击")
        listener.onInput(if (right) GlassesInput.CLICK_RIGHT else GlassesInput.CLICK_LEFT)
    }

    private fun cancelSynth() { display.removeCallbacks(synthClick); pendingClickRight = null }

    private fun onTouchPress(code: Int) {
        pressAt = android.os.SystemClock.uptimeMillis()
        lastNavTouchAt = android.os.SystemClock.uptimeMillis()
    }

    private fun onTouchRelease(code: Int) {
        lastNavTouchAt = android.os.SystemClock.uptimeMillis()
        if (pressAt == 0L) return
        val right = code == NimoProtocol.INPUT_TOUCH_RELEASE_RIGHT
        val held = android.os.SystemClock.uptimeMillis() - pressAt
        pressAt = 0L
        if (held > 700) {
            display.postDelayed({
                if (android.os.SystemClock.uptimeMillis() - lastGestureAt > 600) {
                    if (right && enteredApp == NimoProtocol.APP_ID_NAV) {
                        // NAV 右长按后固件等待手机补发退出指令。
                        log("（由按下/松开合成）右长按：退出页面")
                        onUserExited("长按镜腿")
                    } else {
                        log("（由按下/松开合成）长按")
                        listener.onInput(GlassesInput.LONG_PRESS)
                    }
                }
            }, 400)
            return
        }
        if (pendingClickRight == right) {
            // 第二次松开：双击
            cancelSynth()
            display.postDelayed({
                val now = android.os.SystemClock.uptimeMillis()
                val code = if (right) NimoProtocol.INPUT_DOUBLE_CLICK_RIGHT else NimoProtocol.INPUT_DOUBLE_CLICK_LEFT
                if (now - lastGestureAt > 600 && temple.tryDeliver(now, code)) {
                    log("（由按下/松开合成）${if (right) "右" else "左"}双击")
                    lastGestureAt = now
                    listener.onInput(if (right) GlassesInput.DOUBLE_RIGHT else GlassesInput.DOUBLE_LEFT)
                }
            }, 300)
            return
        }
        cancelSynth()
        pendingClickRight = right
        display.postDelayed(synthClick, 400)
    }

    /**
     * 官方主界面上抬头时（以及之后按刷新间隔定时），眼镜会发来 01 [起因] 03 01 04 00 [序号] 00 00 00；
     * 回一条确认：发给 app 0 / 资源 0xFF / 类型 3，内容 01 00 [序号] 00 00 00 01 04 [刷新间隔秒，2 字节] （实测这样眼镜才不重复上报）。
     */

    private fun onDashWake(data: ByteArray) {
        val pull = NimoFrameCodec.parseDashPull(data) ?: return
        val content = NimoFrameCodec.dashPullState(NimoProtocol.DASH_STATE_ACCEPTED,
            pull.requestId, pull.left, pull.right, DASH_PULL_INTERVAL_SEC)
        NimoFrameCodec.updateContentFrames(NimoProtocol.APP_ID_HOME, 0, NimoProtocol.DASH_RES_STATE,
            NimoProtocol.DASH_RES_TYPE_STATE, content).forEach { sendFrame(it) }
        if (data[1].toInt() == 0) listener.onInput(GlassesInput.HOME_WAKE)
    }

    /** 最近一次收到「右长按以外」的镜腿 / 头部操作的时间（uptime）。 */
    private var lastOtherInputAt = 0L

    /**
     * 提词器里眼镜发来 cmd=7 key=9 状态 05。以前一律当成长按右镜腿退出，但实测左单击、右单击时也会顺带发这一条
     * （2026-10-22 日志：「左单击（13）」紧接着就被当成长按退出了；和导航页里抬头低头时一样）。
     * 真正的长按眼镜会另外报「右长按（05）」（走 handleInput），所以这条只在前 1.5 秒、后 0.4 秒内
     * 都没有别的镜腿 / 头部操作时才算长按。
     */
    private fun onPrompterAction05() {
        if (headHeldNow()) { log("提词器里头正抬着，眼镜发来 05，不算长按"); return }
        if (android.os.SystemClock.uptimeMillis() - lastOtherInputAt < 1_500) { log("提词器里眼镜随镜腿操作发来 05，不算长按"); return }
        display.postDelayed({
            if (enteredApp != NimoProtocol.APP_ID_PROMPTER) return@postDelayed
            if (headHeldNow() || android.os.SystemClock.uptimeMillis() - lastOtherInputAt < 1_900) log("提词器里眼镜随镜腿操作发来 05，不算长按")
            else { log("提词器里眼镜发来 05，当作长按右镜腿"); onPrompterLongPress() }
        }, 400)
    }

    /**
     * 提词器里长按右镜腿：眼镜显示「正在退出」，然后等手机把会话结束掉（官方 app 会发退出指令）。发退出指令，当作用户退出了页面。
     * （试过「按住满 2 秒才退出」：提词器里眼镜不报按下 / 松开，量不出按了多久，只能改成按两次，结果眼镜退出后又被重新打开；
     *   当初「碰一下就退出」其实是单击时顺带的 05 被误当成长按，见 onPrompterAction05。2026-10-22）
     */
    private fun onPrompterLongPress() {
        if (enteredApp != NimoProtocol.APP_ID_PROMPTER) return
        onUserExited("长按右镜腿")
    }

    /** 眼镜自己退出了我们的页面（长按右镜腿）。补发退出，结束眼镜上挂着的「正在退出」。 */
    private fun onUserExited(how: String) {
        log("眼镜退出了当前页面（$how）")
        quitCurrent()
        listener.onInput(GlassesInput.EXITED)
    }

    /**
     * 导航页发来 cmd=7 key=9 状态 05：长按右镜腿退出时会有，但实测抬头/低头时也会顺带发一条，
     * 此时页面可能仍在显示。
     * 所以前 1.5 秒、后 0.4 秒内有抬头低头的就不算退出。
     */
    private fun onNavAction05() {
        val now = android.os.SystemClock.uptimeMillis()
        if (headHeldNow() || now - lastHeadAt < 1_500) { log("眼镜随抬头/低头发来 05，页面还开着，不算退出"); return }
        if (navTouchJustNow(1_500)) { log("导航页里 05 紧跟着单击，不算退出"); return }
        display.postDelayed({
            if (enteredApp != NimoProtocol.APP_ID_NAV) return@postDelayed
            if (android.os.SystemClock.uptimeMillis() - lastHeadAt < 1_900 || navTouchJustNow(1_900))
                log("导航页里这次 05 是单击带出来的，不算退出")
            else onUserExited("长按镜腿")
        }, 400)
    }

    private fun handleResponse(cmd: Int, key: Int, status: Int, data: ByteArray) {
        // cmd=7 key=9：眼镜把当前页面收到的镜腿操作转发给手机，数据就是操作代码
        // （实测：提词器里右单击 → 03；导航页长按右镜腿 → 05，此时眼镜已经退出页面）。
        // 打开页面被拒（状态 7 = 未就绪 / 设备忙；官方 app 的状态码表）：提词器先退出再试一次，再次拒绝则上报忙并取消当前内容
        if (cmd == NimoProtocol.CMD_CONTROL_INSTRUCTION && key == NimoProtocol.CTRL_ENTER_APP && status == NimoProtocol.STATUS_BUSY) {
            val appId = data.firstOrNull()?.toInt()?.and(0xFF)
            log("眼镜拒绝打开页面 ${appId ?: "?"}（状态 7：设备忙 / 未就绪）")
            if ((appId == null || appId == NimoProtocol.APP_ID_PROMPTER) && enteringApp == NimoProtocol.APP_ID_PROMPTER) {
                enterTimeout?.let { display.removeCallbacks(it) }; enterTimeout = null
                if (!prompterRetried) {
                    prompterRetried = true
                    log("提词器可能还被别的会话占着：先退出提词器，再打开一次")
                    sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_CONTROL_INSTRUCTION, NimoProtocol.CTRL_QUIT_APP,
                        byteArrayOf(NimoProtocol.APP_ID_PROMPTER.toByte())))
                    display.postDelayed({ if (enteringApp == NimoProtocol.APP_ID_PROMPTER && state == LinkState.READY) enterApp(NimoProtocol.APP_ID_PROMPTER) }, 700)
                } else {
                    clearPage()
                    listener.onPrompterRefused()
                }
            } else if (enteringApp != null && (appId == null || enteringApp == appId)) {
                clearPage()
                listener.onFailure(GlassesError.BUSY)
            }
            return
        }
        if (cmd == NimoProtocol.CMD_CONTROL_INSTRUCTION && key == 9) {
            // 操作码有时在状态字节，有时在数据第一字节。只认状态的话，导航页上的单击会被丢掉。
            val code = when {
                status in inputNames -> status
                data.isNotEmpty() && (data[0].toInt() and 0xFF) in inputNames -> data[0].toInt() and 0xFF
                else -> 0
            }
            when (code) {
                NimoProtocol.INPUT_LONG_PRESS_RIGHT -> when (enteredApp) {
                    NimoProtocol.APP_ID_NAV -> onNavAction05()
                    NimoProtocol.APP_ID_PROMPTER -> onPrompterAction05()
                    else -> {}
                }
                // 部分固件只通过页面按键转发单击。
                NimoProtocol.INPUT_CLICK_RIGHT, NimoProtocol.INPUT_CLICK_LEFT,
                NimoProtocol.INPUT_DOUBLE_CLICK_RIGHT, NimoProtocol.INPUT_DOUBLE_CLICK_LEFT ->
                    if (enteredApp == NimoProtocol.APP_ID_NAV || enteredApp == NimoProtocol.APP_ID_PROMPTER ||
                        enteredApp == NimoProtocol.APP_ID_ASR_NOTE) handleInput(code)
                // 提词器页也可能只通过这里转发头部事件。
                NimoProtocol.INPUT_HEAD_UP, NimoProtocol.INPUT_HEAD_DOWN ->
                    if (enteredApp == NimoProtocol.APP_ID_PROMPTER) { log("提词器页面经页面按键转发了抬头 / 低头"); handleInput(code) }
                    else {}
                0 -> {
                    if (status != 0 || data.isNotEmpty())
                        log("页面按键没认出来 status=$status")
                }
                else -> {}
            }
            return
        }
        if (status != 0) log("眼镜回复 cmd=$cmd key=$key status=$status")
        pendingAcks.remove((cmd shl 8) or key)?.let {
            main.removeCallbacks(it.timeout)
            it.onResult(status == 0)
        }
        if (cmd == NimoProtocol.CMD_SET_PARAMETER && key in listOf(
                NimoProtocol.SET_BRIGHTNESS, NimoProtocol.SET_HEIGHT_LEVEL, NimoProtocol.SET_DISTANCE)) {
            if (status == 0) sendFrame(NimoFrameCodec.encodeFrame(NimoProtocol.CMD_GET_PARAMETER, key))
            else listener.onFailure(GlassesError.REJECTED)
        }
        if (cmd != NimoProtocol.CMD_GET_PARAMETER || status != 0) return
        when (key) {
            NimoProtocol.GET_BATTERY -> if (data.size >= 4) battery(data)
            NimoProtocol.GET_TWS_STATUS -> if (data.isNotEmpty()) onTws((data[0].toInt() and 0xFF) >= 1)
            NimoProtocol.SET_HEADUP_DISPLAY, NimoProtocol.SET_DISPLAY_OFF, NimoProtocol.SET_AUTO_BRIGHTNESS ->
                if (data.isNotEmpty()) listener.onGlassesSetting(key, data[0].toInt() != 0)
            NimoProtocol.SET_BRIGHTNESS -> if (data.isNotEmpty()) {
                val lvl = (data[0].toInt() and 0xFF).coerceIn(0, NimoProtocol.MAX_BRIGHTNESS_LEVEL)
                log("眼镜亮度：$lvl 档"); listener.onBrightnessLevel(lvl)
            }
            NimoProtocol.SET_HEIGHT_LEVEL, NimoProtocol.SET_DISTANCE -> if (data.isNotEmpty()) {
                val lvl = (data[0].toInt() and 0xFF).coerceIn(0, NimoProtocol.DISPLAY_LEVEL_MAX)
                log(if (key == NimoProtocol.SET_HEIGHT_LEVEL) "画面上下：$lvl" else "画面远近：$lvl")
                listener.onDisplayLevel(key, lvl)
            }
            NimoProtocol.GET_VERSION -> if (data.size >= 4) {
                val v = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8) or
                    ((data[2].toInt() and 0xFF) shl 16) or ((data[3].toInt() and 0xFF) shl 24)
                listener.onFirmware("${(v ushr 28) and 0xF}.${(v ushr 21) and 0x7F}.${(v ushr 12) and 0x1FF}.${v and 0xFFF}")
            }
        }
    }

    private fun battery(d: ByteArray) {
        val level = minOf(d[0].toInt() and 0xFF, d[1].toInt() and 0xFF)
        listener.onBattery(level, d[2].toInt() == 1 || d[3].toInt() == 1)
    }

    // ---------- 写队列（Android 同一时刻只允许一个 GATT 操作） ----------

    private fun sendAwaitingAck(cmd: Int, key: Int, payload: ByteArray, onResult: (Boolean) -> Unit) {
        val ackKey = (cmd shl 8) or key
        pendingAcks.remove(ackKey)?.let { main.removeCallbacks(it.timeout); it.onResult(false) }
        val timeout = Runnable { pendingAcks.remove(ackKey)?.onResult?.invoke(false) }
        pendingAcks[ackKey] = PendingAck(onResult, timeout)
        main.postDelayed(timeout, ACK_TIMEOUT_MS)
        sendFrame(NimoFrameCodec.encodeFrame(cmd, key, payload, needsAck = true))
    }

    private fun sendFrame(frame: ByteArray, pageContent: Boolean = false) {
        if (userDrop || tx == null) return
        writeQueue.addLast(Write(frame, pageContent))
        drainWrites()
    }

    @Suppress("DEPRECATION")
    private fun writeRaw(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = tx ?: return false
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT // 超过 MTU 时自动走长写
        c.value = bytes
        return try { g.writeCharacteristic(c) } catch (e: Exception) { false }
    }

    private fun drainWrites() {
        if (writeInFlight || retryScheduled) return
        if (gatt != null && !hasPermission()) {
            failLink(GlassesError.PERMISSION, terminal = true)
            return
        }
        while (gattOps.isNotEmpty() && gatt != null) {
            val op = gattOps.removeFirst()
            writeInFlight = true
            val started = try { op() } catch (e: Exception) { false }
            if (started) { armWatchdog(); return }
            writeInFlight = false
            if (!userDrop) {
                failLink(GlassesError.WRITE)
                return
            }
        }
        val write = writeQueue.removeFirstOrNull() ?: run {
            if (dropAfterWrites && gattOps.isEmpty()) {
                dropAfterWrites = false
                beginRadioDrop()
                return
            }
            if (flushWhenIdle) { flushWhenIdle = false; main.post { flush() } }
            return
        }
        if (gatt == null) { writeQueue.clear(); return }
        boostLink()
        writeInFlight = true
        if (!writeRaw(write.bytes)) {
            writeInFlight = false
            if (++writeRetries > 3) {
                failLink(GlassesError.WRITE)
                return
            }
            writeQueue.addFirst(write)
            retryScheduled = true
            main.postDelayed({
                retryScheduled = false
                drainWrites()
            }, 100)
            return
        }
        writeRetries = 0
        armWatchdog()
    }

    /** 现在的连接优先级是不是高（发图发字时才是）。 */
    private var linkHigh = false
    /** 发完一阵子后放回省电连接间隔。 */
    private val linkIdle = Runnable { setLinkPriority(false) }

    /** 有数据要发：临时提到高优先级（连接间隔短，发得快；耗电高）。停下 3 秒后由 linkIdle 放回省电。 */
    private fun boostLink() {
        setLinkPriority(true)
        main.removeCallbacks(linkIdle)
        main.postDelayed(linkIdle, LINK_BOOST_MS)
    }

    private fun setLinkPriority(high: Boolean) {
        val g = gatt ?: return
        if (high == linkHigh) return
        linkHigh = high
        val p = if (high) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER
        runCatching { g.requestConnectionPriority(p) }
    }

    private fun armWatchdog() {
        watchdog?.let { main.removeCallbacks(it) }
        // 回调没有序号。超时后换连接，避免旧写回调解锁下一次写入。
        val w = Runnable { if (writeInFlight) failLink(GlassesError.WRITE) }
        watchdog = w
        main.postDelayed(w, WRITE_WATCHDOG_MS)
    }

    // ---------- 麦克风 ----------

    /** 仅探测可选特征，不订阅或开启。 */
    private fun findMic(g: BluetoothGatt) {
        val all = g.services.flatMap { it.characteristics }
        mic = all.firstOrNull { it.instanceId == MIC_HANDLE && it !== rx && it !== tx }
    }

    val micAvailable get() = mic != null
    var micOn = false; private set
    /** 麦克风的通知已经打开（每次连上只写一次描述符；间歇开麦时不用反复写）。 */
    private var micNotifyOn = false
    private var micNeedsStop = false

    /** 开麦：打开通知，再写 52 01 00 00。 */
    @Suppress("DEPRECATION")
    fun micStart(): Boolean {
        val g = gatt ?: return false
        val c = mic ?: run { log("没找到眼镜麦克风"); return false }
        if (userDrop || state != LinkState.READY) return false
        if (micOn) return true
        if (!micNotifyOn) {
            if (!runCatching { g.setCharacteristicNotification(c, true) }.getOrDefault(false)) return false
            micNotifyOn = true
            val d = c.getDescriptor(NimoBLE.CCCD)
            if (d != null) gattOps.addLast {
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(d)
            }
        }
        gattOps.addLast { writeMic(g, c, NimoMic.START) }
        micOn = true
        log("眼镜麦克风：开")
        drainWrites()
        return true
    }

    fun micStop() {
        val g = gatt; val c = mic
        if (micOn && g != null && c != null) { gattOps.addLast { writeMic(g, c, NimoMic.STOP) }; drainWrites(); log("眼镜麦克风：关") }
        micOn = false
    }

    @Suppress("DEPRECATION")
    private fun writeMic(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray): Boolean {
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        c.value = v
        val started = g.writeCharacteristic(c)
        if (started) micNeedsStop = v === NimoMic.START
        return started
    }

    private fun onMicData(v: ByteArray) {
        if (!micOn || userDrop || state != LinkState.READY) return
        val frames = NimoMic.parse(v)
        if (frames.isNotEmpty()) listener.onMicFrames(frames)
    }

    private fun resetSession() {
        main.removeCallbacksAndMessages(null)
        callbacks.removeCallbacksAndMessages(null)
        needUnblankOnConnect = needUnblankOnConnect || blanked
        blanked = false
        clearPage()
        enterAllowedAt = 0L
        temple = TempleClicks()
        lastGestureAt = 0L
        lastHeadAt = 0L
        headUpActive = false
        lastOtherInputAt = 0L
        lastNavTouchAt = 0L
        setTimeAttempts = 0
        writeRetries = 0
        twsConnected = false
        linkHigh = false
        tx = null
        rx = null
        assembler.reset()
        writeQueue.clear()
        retryScheduled = false
        gattOps.clear()
        mic = null
        micOn = false
        micNotifyOn = false
        micNeedsStop = false
        writeInFlight = false
        watchdog = null
        pendingAcks.clear()
    }

    private fun setState(s: LinkState) {
        if (state == s) return
        state = s
        listener.onLinkState(s)
    }

    private fun log(msg: String) = listener.onLog(msg)
}

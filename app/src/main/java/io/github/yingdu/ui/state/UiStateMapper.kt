package io.github.yingdu.ui.state

import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.NimoBLE
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot

/**
 * 纯函数状态映射：将底层 [GlassesSnapshot] 映射为 V12 渲染模型。
 *
 * 工程不变量：
 * 1. 未知电量、固件、亮度与设置保留 null -> "—"（2 位数显用 "--"），绝不伪装为 0% 或已关闭。
 * 2. 四键极性统一为「启用/亮屏=点亮，关闭/息屏/未知/未连接=暗灰凹陷」：
 *    `DISPLAY_OFF == false` 点亮信号橙；`DISPLAY_OFF == true`、未知或未连接暗灰凹陷。
 * 3. 设备名脱敏剔除 MAC 地址，且状态阶段与日志绝不泄漏原始设备名或地址。
 */
object UiStateMapper {

    const val UNKNOWN = "—"
    const val UNKNOWN_DIGITS = "--"

    // 部分蓝牙设备会把 MAC 地址作为名称，界面必须剥离。
    private val ADDRESS_REGEX = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")

    /** 等待重试时底层状态为 DISCONNECTED，此时仍处于活动会话，允许手动断开或取消重发。 */
    fun isIdle(snapshot: GlassesSnapshot): Boolean =
        snapshot.state == LinkState.DISCONNECTED && snapshot.retry == 0 && !snapshot.disconnecting

    fun stageLabel(snapshot: GlassesSnapshot): String = when {
        snapshot.disconnecting -> "正在断开"
        snapshot.retry > 0 -> "等待第 ${snapshot.retry} 次重连"
        snapshot.state == LinkState.CONNECTING -> "正在连接"
        snapshot.state == LinkState.HANDSHAKING -> "正在握手"
        snapshot.ready -> "已就绪"
        else -> "未连接"
    }

    fun sanitizeDeviceLabel(name: String?): String =
        name?.replace(ADDRESS_REGEX, "")?.trim()?.takeIf { it.isNotEmpty() } ?: "未命名设备"

    fun isBleBypassName(name: String?): Boolean =
        name?.trim()?.lowercase()?.endsWith(NimoBLE.BLE_NAME_SUFFIX) == true

    fun batteryBars(battery: Int?): Int? {
        val level = battery?.takeIf { it in 0..100 } ?: return null
        return if (level == 0) 0 else ((level + 19) / 20).coerceIn(1, 5)
    }

    fun settingLabel(value: Boolean?): String = when (value) {
        true -> "开"
        false -> "关"
        null -> UNKNOWN
    }

    fun detailsText(snapshot: GlassesSnapshot): String {
        val charge = chargingLabel(snapshot.charging)
        val bat = snapshot.battery?.let { "$it%" } ?: UNKNOWN
        val fw = snapshot.firmware?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN
        return "电量 $bat  ·  $charge\n固件 $fw"
    }

    fun chargingLabel(charging: Boolean?): String = when (charging) {
        true -> "充电中"
        false -> "未充电"
        null -> "充电状态未知"
    }

    fun inputLabel(input: GlassesInput): String = when (input) {
        GlassesInput.CLICK_LEFT -> "左侧单击"
        GlassesInput.CLICK_RIGHT -> "右侧单击"
        GlassesInput.DOUBLE_LEFT -> "左侧双击"
        GlassesInput.DOUBLE_RIGHT -> "右侧双击"
        GlassesInput.LONG_PRESS -> "长按"
        GlassesInput.HEAD_UP -> "抬头"
        GlassesInput.HEAD_DOWN -> "低头"
        GlassesInput.EXITED -> "退出页面"
        GlassesInput.HOME_WAKE -> "唤醒主页"
    }

    fun errorHint(error: GlassesError): String = when (error) {
        GlassesError.PERMISSION -> "请在应用设置中允许附近设备权限。"
        GlassesError.NO_ADAPTER -> "此手机没有可用的蓝牙适配器。"
        GlassesError.BLUETOOTH_OFF -> "请在系统蓝牙设置中开启蓝牙，再选择设备。"
        GlassesError.UNPAIRED -> "设备未配对，请先到系统蓝牙设置配对。"
        GlassesError.ALREADY_CONNECTING -> "请先断开当前设备。"
        GlassesError.FOREGROUND -> "无法启动连接服务，请回到应用后重试。"
        GlassesError.NOT_READY -> "请等眼镜就绪后再试。"
        GlassesError.BUSY -> "眼镜忙，请退出其他应用的显示页面后重试。"
        GlassesError.TWS_TIMEOUT -> "左右镜腿互联超时，请检查两侧电量和佩戴状态。"
        GlassesError.CLOCK_SYNC -> "眼镜未确认校时，请重新连接。"
        GlassesError.LINK_LOST -> "连接中断，请让眼镜靠近手机。"
        GlassesError.RETRIES_EXHAUSTED -> "重连已停止，请检查眼镜后手动连接。"
        GlassesError.CLOSED -> "连接服务已停止，请重新打开应用。"
        GlassesError.CONNECT, GlassesError.DISCOVERY, GlassesError.SUBSCRIPTION ->
            "连接失败，请确认选择了经典蓝牙设备，并关闭占用眼镜的应用。"
        GlassesError.WRITE, GlassesError.REJECTED -> "眼镜未接受操作，请检查连接后重试。"
        GlassesError.INVALID_ARGUMENT -> "请检查发送内容的格式。"
        GlassesError.MIC_UNAVAILABLE -> "眼镜麦克风不可用。"
    }

    /**
     * 综合会话快照、待确认写操作和当前活跃投屏状态，生成完整只读渲染模型。
     */
    fun map(
        snapshot: GlassesSnapshot?,
        pending: PendingControlState = PendingControlState.EMPTY,
        nowMs: Long = 0L,
        hasActiveApp: Boolean = false,
        preferAutoBrightness: Boolean = true,
    ): UnimoUiState {
        val snap = snapshot ?: GlassesSnapshot()
        val activePending = pending.reconcile(snap, nowMs)
        val ready = snap.ready
        val idle = isIdle(snap)

        val linkVisual = when {
            snap.disconnecting -> LinkVisualState.DISCONNECTING
            ready -> LinkVisualState.READY
            snap.retry > 0 -> LinkVisualState.RETRYING
            snap.state == LinkState.CONNECTING || snap.state == LinkState.HANDSHAKING ->
                LinkVisualState.CONNECTING
            else -> LinkVisualState.DISCONNECTED
        }

        val statusLabel = when {
            snapshot == null -> "绑定中"
            snap.disconnecting -> "断开中"
            ready -> "在线"
            snap.retry > 0 -> "R#${snap.retry}"
            snap.state == LinkState.CONNECTING -> "连接中"
            snap.state == LinkState.HANDSHAKING -> "握手中"
            else -> "未连接"
        }

        val batteryPercent = if (ready) snap.battery?.takeIf { it in 0..100 } else null
        val batteryText = batteryPercent?.let { "$it%" } ?: UNKNOWN
        val charging = if (ready) snap.charging else null
        val chargingText = chargingLabel(charging)
        val batteryDetailText = if (batteryPercent == null && charging == null) {
            UNKNOWN
        } else {
            "$batteryText · $chargingText"
        }
        val firmwareText = if (ready) {
            snap.firmware?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN
        } else {
            UNKNOWN
        }
        val deviceDisplayName = when {
            snapshot == null || idle -> "未连接"
            snap.retry > 0 -> "${sanitizeDeviceLabel(snap.deviceName)} (重连中)"
            else -> sanitizeDeviceLabel(snap.deviceName)
        }
        val linkDetailText = when {
            snapshot == null -> "等待连接服务"
            ready -> "BR/EDR · 已就绪"
            snap.disconnecting -> "正在断开"
            snap.retry > 0 -> "等待第 ${snap.retry} 次重连"
            snap.state == LinkState.CONNECTING -> "正在连接"
            snap.state == LinkState.HANDSHAKING -> "正在握手"
            else -> "已断开"
        }

        val top = TopStatusUi(
            linkState = linkVisual,
            capsuleOnline = ready || snap.retry > 0 || linkVisual == LinkVisualState.CONNECTING,
            statusLabel = statusLabel,
            stageLabel = if (snapshot == null) "等待连接服务" else stageLabel(snap),
            deviceDisplayName = deviceDisplayName,
            batteryPercent = batteryPercent,
            batteryBars = batteryBars(batteryPercent),
            batteryText = batteryText,
            charging = charging,
            chargingText = chargingText,
            batteryDetailText = batteryDetailText,
            firmwareText = firmwareText,
            linkDetailText = linkDetailText,
            isIdle = idle,
        )

        // HUD 四枚纯图标硬件键：先解析自动亮度状态，供 16 格亮度条联动自动亮度回报
        val autoPending = activePending.settings[GlassesSetting.AUTO_BRIGHTNESS]
        val effectiveAuto = if (!ready) null else autoPending?.target ?: snap.settings[GlassesSetting.AUTO_BRIGHTNESS]
        val autoLit = ready && effectiveAuto == true
        val autoKey = HardwareKeyUi(
            enabled = ready,
            lit = autoLit,
            rawValue = effectiveAuto,
            pending = ready && autoPending != null,
            nextCommandValue = !autoLit,
        )

        // 16 格亮度条：自动亮度开启且无手动覆盖/在途写命令时，优先同步眼镜上报的 autoBrightness
        val briPending = activePending.brightness
        val followAuto = autoLit && preferAutoBrightness
        val effectiveBri = when {
            !ready -> null
            briPending != null -> briPending.target
            followAuto -> snap.autoBrightness ?: snap.brightness
            else -> snap.brightness
        }
        val brightness = BrightnessUi(
            enabled = ready,
            level = effectiveBri,
            autoLevel = if (ready) snap.autoBrightness else null,
            displayText = effectiveBri?.toString()?.padStart(2, '0') ?: UNKNOWN_DIGITS,
            detailText = effectiveBri?.toString() ?: UNKNOWN,
            pending = ready && briPending != null,
            isAutoActive = followAuto,
        )

        val micLit = ready && snap.micRequested
        val micKey = HardwareKeyUi(
            enabled = ready && snap.micAvailable,
            lit = micLit,
            rawValue = if (ready) snap.micRequested else null,
            pending = false,
            nextCommandValue = !micLit,
        )

        val headPending = activePending.settings[GlassesSetting.HEAD_UP]
        val effectiveHead = if (!ready) null else headPending?.target ?: snap.settings[GlassesSetting.HEAD_UP]
        val headLit = ready && effectiveHead == true
        val headKey = HardwareKeyUi(
            enabled = ready,
            lit = headLit,
            rawValue = effectiveHead,
            pending = ready && headPending != null,
            nextCommandValue = !headLit,
        )

        // 屏幕开关（DISPLAY_OFF）：亮屏 DISPLAY_OFF == false 点亮信号橙；息屏 DISPLAY_OFF == true / 未知 / 未连接暗灰凹陷
        val dispOffPending = activePending.settings[GlassesSetting.DISPLAY_OFF]
        val effectiveDispOff = if (!ready) null else dispOffPending?.target ?: snap.settings[GlassesSetting.DISPLAY_OFF]
        val displayLit = ready && effectiveDispOff == false
        val displayPowerKey = HardwareKeyUi(
            enabled = ready,
            lit = displayLit,
            rawValue = effectiveDispOff?.let { !it },
            pending = ready && dispOffPending != null,
            // 当前亮屏（DISPLAY_OFF == false）时点按发送 true 息屏；否则发送 false 唤醒亮屏
            nextCommandValue = effectiveDispOff == false,
        )

        val keys = HardwareKeysUi(
            autoBrightness = autoKey,
            mic = micKey,
            headUp = headKey,
            displayPower = displayPowerKey,
            micShowSlash = !micLit,
            micAvailable = ready && snap.micAvailable,
            displayOffRaw = effectiveDispOff,
        )

        // 2D 视场位置
        val distPending = activePending.distance
        val hgtPending = activePending.height
        val effectiveDist = if (!ready) null else distPending?.target ?: snap.display[DisplayAxis.DISTANCE]
        val effectiveHgt = if (!ready) null else hgtPending?.target ?: snap.display[DisplayAxis.HEIGHT]
        val distText = effectiveDist?.toString()?.padStart(2, '0') ?: UNKNOWN_DIGITS
        val hgtText = effectiveHgt?.toString()?.padStart(2, '0') ?: UNKNOWN_DIGITS
        val opticsSummary = if (!ready || (effectiveDist == null && effectiveHgt == null)) {
            UNKNOWN
        } else {
            val dPart = effectiveDist?.toString()?.padStart(2, '0') ?: UNKNOWN
            val hPart = effectiveHgt?.toString()?.padStart(2, '0') ?: UNKNOWN
            "距 $dPart · 高 $hPart"
        }
        val optics = OpticsUi(
            enabled = ready,
            distance = effectiveDist,
            height = effectiveHgt,
            distanceText = distText,
            heightText = hgtText,
            summaryText = opticsSummary,
            distancePending = ready && distPending != null,
            heightPending = ready && hgtPending != null,
        )

        // HUD 右上角条件浮现 × 退出 / × 取消重发
        val isCancelResend = !ready && snap.retry > 0 && !snap.disconnecting
        val showQuit = isCancelResend || (ready && hasActiveApp && !keys.isScreenOff)
        val hudQuit = HudQuitUi(
            visible = showQuit,
            label = if (isCancelResend) "× 取消重发" else "× 退出",
            isCancelResend = isCancelResend,
        )

        return UnimoUiState(
            top = top,
            brightness = brightness,
            keys = keys,
            optics = optics,
            hudQuit = hudQuit,
            canSendPopup = ready,
            canLaunchApps = ready,
            errorHint = snap.lastError?.let(::errorHint),
        )
    }
}

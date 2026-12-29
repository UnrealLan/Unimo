package io.github.yingdu.ui.state

import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot

/** 顶部胶囊与链路指示的视觉状态。 */
enum class LinkVisualState {
    READY,
    RETRYING,
    CONNECTING,
    DISCONNECTING,
    DISCONNECTED,
}

/** 顶部在线与 5 格电量胶囊渲染模型。未知电量/固件保留 null -> "—"。 */
data class TopStatusUi(
    val linkState: LinkVisualState,
    val capsuleOnline: Boolean,
    val statusLabel: String,
    val stageLabel: String,
    val deviceDisplayName: String,
    val batteryPercent: Int?,
    val batteryBars: Int?,
    val batteryText: String,
    val charging: Boolean?,
    val chargingText: String,
    val batteryDetailText: String,
    val firmwareText: String,
    val linkDetailText: String,
    val isIdle: Boolean,
)

/** 单个硬件圆柱键的渲染与切换意图模型。 */
data class HardwareKeyUi(
    val enabled: Boolean,
    val lit: Boolean,
    val rawValue: Boolean?,
    val pending: Boolean,
    val nextCommandValue: Boolean,
)

/** HUD 底部四枚纯图标硬件键状态（无额外 LED 状态点）。 */
data class HardwareKeysUi(
    val autoBrightness: HardwareKeyUi,
    val mic: HardwareKeyUi,
    val headUp: HardwareKeyUi,
    val displayPower: HardwareKeyUi,
    val micShowSlash: Boolean,
    val micAvailable: Boolean,
    val displayOffRaw: Boolean?,
) {
    /** 仅当已就绪且明确回报息屏（DISPLAY_OFF == true）时为 true。 */
    val isScreenOff: Boolean get() = displayPower.enabled && displayOffRaw == true
}

/** 16 格实体 LED 亮度条渲染模型。未知或未连接时 level == null，文案为 "--"。 */
data class BrightnessUi(
    val enabled: Boolean,
    val level: Int?,
    val autoLevel: Int?,
    val displayText: String,
    val detailText: String,
    val pending: Boolean,
    val isAutoActive: Boolean = false,
)

/** 2D 视场位置渲染模型（距离与高度各 0..10，未知保留 null -> "—" / "--"）。 */
data class OpticsUi(
    val enabled: Boolean,
    val distance: Int?,
    val height: Int?,
    val distanceText: String,
    val heightText: String,
    val summaryText: String,
    val distancePending: Boolean,
    val heightPending: Boolean,
)

/** HUD 右上角条件退出按钮状态。 */
data class HudQuitUi(
    val visible: Boolean,
    val label: String,
    val isCancelResend: Boolean,
)

/** 主屏与设置页共用的完整只读渲染状态。 */
data class UnimoUiState(
    val top: TopStatusUi,
    val brightness: BrightnessUi,
    val keys: HardwareKeysUi,
    val optics: OpticsUi,
    val hudQuit: HudQuitUi,
    val canSendPopup: Boolean,
    val canLaunchApps: Boolean,
    val errorHint: String?,
)

data class PendingInt(val target: Int, val expiresAtMs: Long)

data class PendingBool(val target: Boolean, val expiresAtMs: Long)

/**
 * 写操作防抖与设备回报收敛状态。
 * 在固件尚未回报新档位/开关前的短暂窗口内保持本地目标值，回报一致、超时或断线后自动收敛。
 */
data class PendingControlState(
    val brightness: PendingInt? = null,
    val distance: PendingInt? = null,
    val height: PendingInt? = null,
    val settings: Map<GlassesSetting, PendingBool> = emptyMap(),
) {
    fun withBrightness(
        level: Int,
        nowMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): PendingControlState = copy(brightness = PendingInt(level, nowMs + windowMs))

    fun withDisplay(
        axis: DisplayAxis,
        level: Int,
        nowMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): PendingControlState = when (axis) {
        DisplayAxis.DISTANCE -> copy(distance = PendingInt(level, nowMs + windowMs))
        DisplayAxis.HEIGHT -> copy(height = PendingInt(level, nowMs + windowMs))
    }

    fun withSetting(
        key: GlassesSetting,
        on: Boolean,
        nowMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): PendingControlState = copy(settings = settings + (key to PendingBool(on, nowMs + windowMs)))

    fun clearBrightness(): PendingControlState = copy(brightness = null)

    fun clearDisplay(axis: DisplayAxis): PendingControlState = when (axis) {
        DisplayAxis.DISTANCE -> copy(distance = null)
        DisplayAxis.HEIGHT -> copy(height = null)
    }

    fun clearSetting(key: GlassesSetting): PendingControlState = copy(settings = settings - key)

    /** 依据最新快照与当前时间清理已收敛、超时或断线失效的待确认项。 */
    fun reconcile(snapshot: GlassesSnapshot, nowMs: Long): PendingControlState {
        if (!snapshot.ready) return EMPTY
        val nextBri = brightness?.takeIf { nowMs < it.expiresAtMs && snapshot.brightness != it.target }
        val nextDist = distance?.takeIf {
            nowMs < it.expiresAtMs && snapshot.display[DisplayAxis.DISTANCE] != it.target
        }
        val nextHgt = height?.takeIf {
            nowMs < it.expiresAtMs && snapshot.display[DisplayAxis.HEIGHT] != it.target
        }
        val nextSettings = settings.filter { (key, pending) ->
            nowMs < pending.expiresAtMs && snapshot.settings[key] != pending.target
        }
        return PendingControlState(
            brightness = nextBri,
            distance = nextDist,
            height = nextHgt,
            settings = nextSettings,
        )
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 1_800L
        val EMPTY = PendingControlState()
    }
}

/** 脱敏后的单条事件日志。 */
data class LogEntry(
    val timestamp: String,
    val message: String,
) {
    fun formatted(): String = "$timestamp  $message"
}

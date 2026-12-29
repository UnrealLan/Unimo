package io.github.yingdu.ui.state

import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot

/**
 * 纯 Kotlin 前台自动亮度同步状态机（无 Android 依赖，便于 JVM 单测）：
 * 1. 当眼镜开启 `AUTO_BRIGHTNESS` 并通过 `BUSINESS_AUTO_BRIGHTNESS` 上报环境光目标档位
 *    （`snapshot.autoBrightness`）时，优先让 HUD 亮度条跟随该自动亮度档位；
 * 2. 遵循 Nimo 协议约定（开着自动亮度时由前台 App 平滑回写 `setBrightnessLevel`），
 *    带短防抖与最小写间隔，避免光线微弱抖动频繁唤醒高功耗蓝牙连接间隔；
 * 3. 当用户在自动亮度开启期间手动拖动亮度条，优先保留用户的手动档位，
 *    直到环境光上报新档位或重新开关自动亮度才恢复自动跟随；
 * 4. 退后台 / 断线时自动重置并取消一切挂起写入。
 */
internal class AutoBrightnessSyncController(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val minGapMs: Long = DEFAULT_MIN_GAP_MS,
) {
    sealed interface SyncAction {
        /** 保持现状，不改动已有定时。 */
        data object None : SyncAction

        /** 取消尚未触发的自动回写定时。 */
        data object Cancel : SyncAction

        /** 应在 [delayMs] 毫秒后调用 [pollDueWrite] 检查并下发自动亮度。 */
        data class Schedule(val delayMs: Long) : SyncAction
    }

    /** 自动亮度开启期间，用户是否刚刚手动调节过亮度（在下次环境光变化前暂停自动覆盖）。 */
    var manualOverrideActive: Boolean = false
        private set

    private var lastObservedAutoLevel: Int? = null
    private var pendingTarget: Int? = null
    private var dueAtMs: Long = 0L
    private var lastWriteAtMs: Long = Long.MIN_VALUE

    /** 当前是否应让界面优先显示 `snapshot.autoBrightness`。 */
    val preferAutoBrightness: Boolean get() = !manualOverrideActive

    /** 收到新快照时推进同步状态，返回调用方需要执行的定时器动作。 */
    fun onSnapshot(snapshot: GlassesSnapshot, nowMs: Long): SyncAction {
        if (!snapshot.ready) {
            reset()
            return SyncAction.Cancel
        }

        val autoOn = snapshot.settings[GlassesSetting.AUTO_BRIGHTNESS] == true
        val autoLevel = snapshot.autoBrightness

        if (!autoOn) {
            manualOverrideActive = false
            lastObservedAutoLevel = autoLevel
            return clearPending()
        }

        // 环境光上报档位发生变化时解除手动覆盖，恢复自动跟随
        if (autoLevel != null && autoLevel != lastObservedAutoLevel) {
            manualOverrideActive = false
        }
        lastObservedAutoLevel = autoLevel

        if (manualOverrideActive || autoLevel == null) {
            return clearPending()
        }

        // 固件亮度已经与自动目标一致，无需再写
        if (snapshot.brightness == autoLevel) {
            return clearPending()
        }

        // 同一目标已排期且尚未到期则维持原定时器，避免抖动无限推迟
        if (pendingTarget == autoLevel && dueAtMs > 0L) {
            return SyncAction.None
        }

        val minNextWriteAt = if (lastWriteAtMs == Long.MIN_VALUE) {
            nowMs
        } else {
            lastWriteAtMs + minGapMs
        }
        val scheduledAt = maxOf(nowMs + debounceMs, minNextWriteAt)
        pendingTarget = autoLevel
        dueAtMs = scheduledAt
        return SyncAction.Schedule((scheduledAt - nowMs).coerceAtLeast(0L))
    }

    /** 定时器到期后读取待写入的自动亮度目标档位；若条件不再满足返回 `null`。 */
    fun pollDueWrite(snapshot: GlassesSnapshot, nowMs: Long): Int? {
        val target = pendingTarget ?: return null
        if (nowMs < dueAtMs) return null
        pendingTarget = null
        dueAtMs = 0L

        if (!snapshot.ready) return null
        if (snapshot.settings[GlassesSetting.AUTO_BRIGHTNESS] != true) return null
        if (manualOverrideActive) return null
        val currentAuto = snapshot.autoBrightness ?: return null
        if (currentAuto != target || snapshot.brightness == target) return null

        lastWriteAtMs = nowMs
        return target
    }

    /** 用户手动点拖亮度条时调用，立即取消挂起自动回写并暂停自动覆盖，直到下次环境光变化。 */
    fun onManualBrightness(): SyncAction {
        manualOverrideActive = true
        return clearPending()
    }

    /** 用户主动切换自动亮度开关时调用，开启时立即恢复自动跟随。 */
    fun onAutoSettingToggled(on: Boolean): SyncAction {
        manualOverrideActive = false
        if (!on) {
            return clearPending()
        }
        // 重新开启时重置写节流窗口，便于立即响应当前环境光
        lastWriteAtMs = Long.MIN_VALUE
        return clearPending()
    }

    /** 断线或 Activity 退后台解绑时彻底重置。 */
    fun reset() {
        manualOverrideActive = false
        lastObservedAutoLevel = null
        pendingTarget = null
        dueAtMs = 0L
        lastWriteAtMs = Long.MIN_VALUE
    }

    private fun clearPending(): SyncAction {
        val hadPending = pendingTarget != null
        pendingTarget = null
        dueAtMs = 0L
        return if (hadPending) SyncAction.Cancel else SyncAction.None
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 300L
        const val DEFAULT_MIN_GAP_MS = 750L
    }
}

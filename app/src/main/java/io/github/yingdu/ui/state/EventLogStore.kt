package io.github.yingdu.ui.state

import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 16 条脱敏内存事件环缓冲。
 *
 * 隐私红线：禁止写入蓝牙地址、原始设备名、用户正文与音频数据。
 * 所有结构化记录入口仅接收枚举、编号与数值；通用入口额外执行 MAC/控制字符清洗与截断。
 */
class EventLogStore(
    private val maxEntries: Int = MAX_ENTRIES,
    private val clock: () -> String = ::defaultClock,
) {
    init {
        require(maxEntries > 0) { "maxEntries 必须大于 0" }
    }

    private val buffer = ArrayDeque<LogEntry>(maxEntries)

    val entries: List<LogEntry> get() = buffer.toList()
    val size: Int get() = buffer.size

    fun record(message: String) {
        val clean = sanitize(message)
        if (clean.isEmpty()) return
        if (buffer.size >= maxEntries) buffer.removeLast()
        buffer.addFirst(LogEntry(timestamp = clock(), message = clean))
    }

    fun recordStage(snapshot: GlassesSnapshot) {
        val stage = UiStateMapper.stageLabel(snapshot)
        val suffix = if (snapshot.ready) {
            snapshot.firmware?.trim()?.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        } else {
            ""
        }
        record("$stage$suffix")
    }

    fun recordAppOpened(slotLabel: String, shortTitle: String) =
        record("$slotLabel $shortTitle · OK")

    fun recordDisplayQuit(canceledResend: Boolean = false) =
        record(if (canceledResend) "CANCEL_RESEND" else "QUIT_DISPLAY")

    fun recordBrightness(level: Int) =
        record("BRIGHTNESS · ${level.coerceIn(0, 16)}")

    fun recordOptics(distance: Int?, height: Int?) {
        val d = distance?.toString() ?: UiStateMapper.UNKNOWN
        val h = height?.toString() ?: UiStateMapper.UNKNOWN
        record("OPTICS · D=$d H=$h")
    }

    fun recordSetting(key: GlassesSetting, on: Boolean) =
        record("${key.name} · ${if (on) "ON" else "OFF"}")

    fun recordMic(active: Boolean, autoStopped: Boolean = false) = when {
        active -> record("MIC_START")
        autoStopped -> record("MIC_AUTO_STOP")
        else -> record("MIC_STOP")
    }

    /** 仅记录发送结果，绝不记录用户弹窗正文或标题。 */
    fun recordPopup(accepted: Boolean) =
        record(if (accepted) "POPUP · OK" else "POPUP · ERR")

    fun recordInput(input: GlassesInput) =
        record("INPUT · ${UiStateMapper.inputLabel(input)}")

    fun recordError(error: GlassesError) =
        record("ERR · ${error.name}")

    fun clear() = buffer.clear()

    fun formatAll(emptyPlaceholder: String = UiStateMapper.UNKNOWN): String =
        if (buffer.isEmpty()) emptyPlaceholder else buffer.joinToString("\n") { it.formatted() }

    companion object {
        const val MAX_ENTRIES = 16
        private const val MAX_MESSAGE_LENGTH = 96

        private val CLOCK_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        private val MAC_COLON_DASH = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}")
        private val MAC_COMPACT = Regex("(?i)[0-9a-f]{12}")
        private val WHITESPACE_CONTROL = Regex("[\\p{Cntrl}\\s]+")

        private fun defaultClock(): String = LocalTime.now().format(CLOCK_FORMATTER)

        /** 兜底脱敏：替换蓝牙地址、折叠换行与控制字符、限制长度。 */
        fun sanitize(raw: String): String {
            val masked = raw
                .replace(MAC_COLON_DASH, "[ADDR]")
                .replace(MAC_COMPACT, "[ADDR]")
                .replace(WHITESPACE_CONTROL, " ")
                .trim()
            return if (masked.length > MAX_MESSAGE_LENGTH) {
                masked.take(MAX_MESSAGE_LENGTH - 1) + "…"
            } else {
                masked
            }
        }
    }
}

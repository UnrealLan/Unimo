package io.github.yingdu.sample

import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesSnapshot

/** 等待重试时驱动也会报告 DISCONNECTED，此时仍需允许手动断开。 */
internal val GlassesSnapshot.idle: Boolean
    get() = state == LinkState.DISCONNECTED && retry == 0 && !disconnecting

internal fun GlassesSnapshot.stage(): String = when {
    disconnecting -> "正在断开"
    retry > 0 -> "等待第 ${retry} 次重连"
    state == LinkState.CONNECTING -> "正在连接"
    state == LinkState.HANDSHAKING -> "正在握手"
    ready -> "已就绪"
    else -> "未连接"
}

// 部分设备会把地址当作名称。界面不显示地址，日志也不记录设备名。
private val address = Regex("(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|[0-9a-f]{12}")
internal fun deviceLabel(name: String?): String =
    name?.replace(address, "")?.trim()?.takeIf { it.isNotEmpty() } ?: "未命名设备"

internal fun GlassesSnapshot.details(): String {
    val charge = when (charging) {
        true -> "充电中"
        false -> "未充电"
        null -> "充电状态未知"
    }
    return "电量 ${battery?.let { "$it%" } ?: "—"}  ·  $charge\n固件 ${firmware?.ifBlank { null } ?: "—"}"
}

internal fun GlassesInput.label(): String = when (this) {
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

internal fun GlassesError.hint(): String = when (this) {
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

package io.github.yingdu.api

import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.NimoMic
import io.github.yingdu.NimoProtocol

/** 从 pairedDevices 选择。标识仅用于本地匹配，避免将地址写入日志或界面。 */
class PairedDevice internal constructor(
    internal val address: String,
    val name: String?,
    val likelyNimo: Boolean,
    val remembered: Boolean,
)

enum class DisplayAxis(internal val key: Int) {
    HEIGHT(NimoProtocol.SET_HEIGHT_LEVEL), DISTANCE(NimoProtocol.SET_DISTANCE)
}

enum class GlassesSetting(internal val key: Int) {
    HEAD_UP(NimoProtocol.SET_HEADUP_DISPLAY),
    AUTO_BRIGHTNESS(NimoProtocol.SET_AUTO_BRIGHTNESS),
    DISPLAY_OFF(NimoProtocol.SET_DISPLAY_OFF)
}

enum class GlassesError {
    CLOSED, PERMISSION, NO_ADAPTER, BLUETOOTH_OFF, UNPAIRED, ALREADY_CONNECTING, FOREGROUND,
    NOT_READY, INVALID_ARGUMENT, MIC_UNAVAILABLE, CONNECT, DISCOVERY, SUBSCRIPTION, TWS_TIMEOUT,
    CLOCK_SYNC, WRITE, REJECTED, BUSY, LINK_LOST, RETRIES_EXHAUSTED
}

class GlassesException(val error: GlassesError) : Exception(error.name)

/** 空值表示尚无设备回报。retry 是已安排的重试序号，0 表示未排队。 */
data class GlassesSnapshot(
    val state: LinkState = LinkState.DISCONNECTED,
    val deviceName: String? = null,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val firmware: String? = null,
    val brightness: Int? = null,
    val autoBrightness: Int? = null,
    val display: Map<DisplayAxis, Int> = emptyMap(),
    val settings: Map<GlassesSetting, Boolean> = emptyMap(),
    val micAvailable: Boolean = false,
    val micRequested: Boolean = false,
    val retry: Int = 0,
    val disconnecting: Boolean = false,
    val lastError: GlassesError? = null,
) {
    val ready get() = state == LinkState.READY && !disconnecting
}

interface GlassesListener {
    fun onSnapshot(value: GlassesSnapshot) {}
    fun onInput(input: GlassesInput) {}
    fun onPageLost(appId: Int) {}
    fun onTwsReconnected() {}
    fun onError(error: GlassesError) {}
    /** 显式启用期间同步回调。帧为原始 Opus，请勿修改字节或阻塞主线程。 */
    fun onMicFrames(frames: List<NimoMic.Frame>) {}
}

/**
 * 在可见 Activity 通过 BIND_AUTO_CREATE 绑定 GlassesService，取得 LocalBinder.session。
 * 绑定时初始化字体和客户端，不自动连接。所有调用及回调均在主线程，跨线程调用抛 IllegalStateException。
 * Result 失败携带 GlassesException。成功只表示本地受理，异步结果见快照与监听器。
 * 解绑前移除监听并 setVisible(false)，已手动启动的会话在后台继续。
 */
interface GlassesSession {
    val snapshot: GlassesSnapshot
    val micAvailable get() = snapshot.micAvailable
    /** 首次注册立即交付当前快照，同一实例重复注册无效。 */
    fun addListener(listener: GlassesListener)
    /** 取消本次订阅尚未交付的事件。重新注册从最新快照开始。 */
    fun removeListener(listener: GlassesListener)
    /** 可见期间约每分钟查一次电量。 */
    fun setVisible(visible: Boolean)
    /** 只列系统已配对设备。API 31 起需由 Activity 先申请 BLUETOOTH_CONNECT。 */
    fun pairedDevices(): Result<List<PairedDevice>>
    /** 手动连接并启动前台通知，握手成功才记住。切换设备前须先断开。 */
    fun connect(device: PairedDevice): Result<Unit>
    /** 清除本地记忆，不影响系统配对或当前连接。 */
    fun forgetDevice()
    /** 立即取消重试和待发内容，异步退页及释放。断开后可再次连接。 */
    fun disconnect()
    /** 完全停止并清除订阅，调用者随后应解绑。再次使用须重新绑定。 */
    fun shutdown()

    /** PROMPTER 支持可选状态行，NOTE 仅显示正文。长度受协议 u16 限制。 */
    fun showText(text: String, status: String? = null, page: DisplayPage = DisplayPage.PROMPTER): Result<Unit>
    /** 452×170，19,210 字节，高位像素在前，0 最亮。调用时复制。 */
    fun showImage(packed2bpp: ByteArray): Result<Unit>
    /** 取消活动内容与麦克风，保留连接。断线重试中也可取消重发。 */
    fun quitCurrent(): Result<Unit>
    /** 0..16，设置类接口只在设备回报后更新快照。 */
    fun setBrightnessLevel(level: Int): Result<Unit>
    /** 上下或远近，0..10。 */
    fun setDisplayLevel(axis: DisplayAxis, level: Int): Result<Unit>
    fun setGlassesSetting(key: GlassesSetting, on: Boolean): Result<Unit>
    /** 固件弹窗，UTF-8 标题/正文分别按 51/256 字节截断。 */
    fun popup(title: String, text: String): Result<Unit>
    /** 默认关闭，断线后需重新开启。 */
    fun micStart(): Result<Unit>
    fun micStop(): Result<Unit>
}

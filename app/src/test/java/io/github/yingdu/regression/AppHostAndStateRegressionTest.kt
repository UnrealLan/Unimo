package io.github.yingdu.regression

import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.api.AppHost
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import io.github.yingdu.api.PairedDevice
import io.github.yingdu.features.HelloGlasses
import io.github.yingdu.ui.state.UiStateMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 原 `sample/ExampleTest.kt` 无损迁移的回归测试集：
 * 验证 `AppHost` + `HelloGlasses` 最小权限交互与 `UiStateMapper` 状态/脱敏语义。
 */
class AppHostAndStateRegressionTest {
    private val session = StrictGreetingSession()
    private val host = AppHost(session)
    private val hello = HelloGlasses(session) { it.getOrThrow() }

    @Test fun bindingAndHandshakeDoNotShowContent() {
        for (state in LinkState.entries - LinkState.READY) {
            session.snapshot = GlassesSnapshot(state)
            assertTrue(host.open(hello).isFailure)
        }
        session.snapshot = GlassesSnapshot(LinkState.READY, disconnecting = true)
        assertTrue(host.open(hello).isFailure)
        assertTrue(session.texts.isEmpty())
    }

    @Test fun onlyRightClickUpdatesAnOpenGreeting() {
        host.open(hello).getOrThrow()
        session.listener!!.onInput(GlassesInput.CLICK_LEFT)
        session.listener!!.onInput(GlassesInput.HEAD_UP)
        assertEquals(listOf("你好，Nimo！"), session.texts)
        session.listener!!.onInput(GlassesInput.CLICK_RIGHT)
        assertEquals(listOf("你好，Nimo！", "收到右侧单击"), session.texts)
        host.quit()
        session.listener!!.onInput(GlassesInput.CLICK_RIGHT)
        host.close()
        assertEquals(2, session.texts.size)
        assertEquals(1, session.exits)
        assertNull(session.listener)
    }

    @Test fun busyLostOrExitedPagesStopHandlingClicks() {
        host.open(hello).getOrThrow()
        session.listener!!.onError(GlassesError.BUSY)
        session.listener!!.onInput(GlassesInput.CLICK_RIGHT)
        host.open(hello).getOrThrow()
        session.listener!!.onPageLost(1)
        session.listener!!.onInput(GlassesInput.CLICK_RIGHT)
        host.open(hello).getOrThrow()
        session.listener!!.onInput(GlassesInput.EXITED)
        session.listener!!.onInput(GlassesInput.CLICK_RIGHT)
        assertEquals(3, session.exits)
        assertEquals(3, session.texts.size)
    }

    @Test fun waitingForRetryStillAllowsCancellingOutput() {
        host.open(hello).getOrThrow()
        val waiting = GlassesSnapshot(retry = 2)
        session.listener!!.onSnapshot(waiting)
        assertFalse(UiStateMapper.isIdle(waiting))
        assertEquals("等待第 2 次重连", UiStateMapper.stageLabel(waiting))
        assertEquals(0, session.exits)
        host.quit()
        assertEquals(1, session.exits)
        assertTrue(UiStateMapper.isIdle(GlassesSnapshot()))
    }

    @Test fun unknownReportsAndZeroBatteryRemainDistinct() {
        val value = GlassesSnapshot(LinkState.READY)
        assertTrue(UiStateMapper.detailsText(value).contains("电量 —"))
        assertTrue(UiStateMapper.detailsText(value).contains("充电状态未知"))
        val info = UiStateMapper.detailsText(value.copy(battery = 0, charging = false, firmware = "1.2"))
        assertEquals("电量 0%  ·  未充电\n固件 1.2", info)
        assertEquals("正在断开", UiStateMapper.stageLabel(value.copy(disconnecting = true)))
    }

    @Test fun redactAddressesAndKeepNamesOutOfStageEvents() {
        assertEquals("未命名设备", UiStateMapper.sanitizeDeviceLabel("AB:CD:00:11:22:33"))
        assertEquals("Nimo", UiStateMapper.sanitizeDeviceLabel("Nimo ab-cd-00-11-22-33"))
        assertEquals("未命名设备", UiStateMapper.sanitizeDeviceLabel("abcd00112233"))
        val snapshot = GlassesSnapshot(LinkState.READY, deviceName = "private name")
        assertEquals("已就绪", UiStateMapper.stageLabel(snapshot))
        assertEquals("右侧单击", UiStateMapper.inputLabel(GlassesInput.CLICK_RIGHT))
    }
}

/** 回归测试只允许订阅、发文字和退出。意外连接、开麦或写设置会直接使测试失败。 */
private class StrictGreetingSession : GlassesSession {
    override var snapshot = GlassesSnapshot(LinkState.READY)
    var listener: GlassesListener? = null
    val texts = mutableListOf<String>()
    var exits = 0

    override fun addListener(listener: GlassesListener) {
        this.listener = listener
        listener.onSnapshot(snapshot)
    }

    override fun removeListener(listener: GlassesListener) {
        assertSame(this.listener, listener)
        this.listener = null
    }

    override fun showText(text: String, status: String?, page: DisplayPage): Result<Unit> {
        texts.add(text)
        return Result.success(Unit)
    }

    override fun quitCurrent(): Result<Unit> {
        exits++
        return Result.success(Unit)
    }

    private fun unexpected(): Nothing = error("示例不应调用此接口")
    override fun setVisible(visible: Boolean) = unexpected()
    override fun pairedDevices() = unexpected()
    override fun connect(device: PairedDevice) = unexpected()
    override fun forgetDevice() = unexpected()
    override fun disconnect() = unexpected()
    override fun shutdown() = unexpected()
    override fun showImage(packed2bpp: ByteArray) = unexpected()
    override fun setBrightnessLevel(level: Int) = unexpected()
    override fun setDisplayLevel(axis: DisplayAxis, level: Int) = unexpected()
    override fun setGlassesSetting(key: GlassesSetting, on: Boolean) = unexpected()
    override fun popup(title: String, text: String) = unexpected()
    override fun micStart() = unexpected()
    override fun micStop() = unexpected()
}

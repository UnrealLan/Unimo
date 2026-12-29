package io.github.yingdu.ui.state

import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateMapperTest {

    @Test
    fun unknownMetricsRemainNullAndRenderDashDistinctFromZero() {
        val readyUnknown = GlassesSnapshot(state = LinkState.READY)
        val ui = UiStateMapper.map(readyUnknown)

        assertNull(ui.top.batteryPercent)
        assertNull(ui.top.batteryBars)
        assertEquals("—", ui.top.batteryText)
        assertEquals("充电状态未知", ui.top.chargingText)
        assertEquals("—", ui.top.batteryDetailText)
        assertEquals("—", ui.top.firmwareText)
        assertNull(ui.brightness.level)
        assertEquals("--", ui.brightness.displayText)
        assertEquals("—", ui.brightness.detailText)
        assertNull(ui.optics.distance)
        assertNull(ui.optics.height)
        assertEquals("--", ui.optics.distanceText)
        assertEquals("--", ui.optics.heightText)
        assertEquals("—", ui.optics.summaryText)
        assertEquals("—", UiStateMapper.settingLabel(null))

        val zeroBattery = readyUnknown.copy(
            battery = 0,
            charging = false,
            firmware = "V0.1.1.4",
            brightness = 0,
            display = mapOf(DisplayAxis.DISTANCE to 0, DisplayAxis.HEIGHT to 0),
        )
        val zeroUi = UiStateMapper.map(zeroBattery)
        assertEquals(0, zeroUi.top.batteryPercent)
        assertEquals(0, zeroUi.top.batteryBars)
        assertEquals("0%", zeroUi.top.batteryText)
        assertEquals("0% · 未充电", zeroUi.top.batteryDetailText)
        assertEquals("V0.1.1.4", zeroUi.top.firmwareText)
        assertEquals(0, zeroUi.brightness.level)
        assertEquals("00", zeroUi.brightness.displayText)
        assertEquals("距 00 · 高 00", zeroUi.optics.summaryText)
    }

    @Test
    fun fourHardwareKeysFollowExactV12Polarity() {
        // 1. 亮屏 DISPLAY_OFF == false -> 屏幕键信号橙点亮；其余按各自开关状态
        val screenOnSnap = GlassesSnapshot(
            state = LinkState.READY,
            micAvailable = true,
            micRequested = false,
            settings = mapOf(
                GlassesSetting.AUTO_BRIGHTNESS to true,
                GlassesSetting.HEAD_UP to true,
                GlassesSetting.DISPLAY_OFF to false,
            ),
        )
        val screenOnUi = UiStateMapper.map(screenOnSnap, hasActiveApp = true)
        assertTrue(screenOnUi.keys.autoBrightness.lit)
        assertFalse(screenOnUi.keys.autoBrightness.nextCommandValue)
        assertTrue(screenOnUi.keys.headUp.lit)
        assertFalse(screenOnUi.keys.headUp.nextCommandValue)
        assertTrue(screenOnUi.keys.displayPower.lit)
        assertFalse(screenOnUi.keys.isScreenOff)
        assertTrue(screenOnUi.keys.displayPower.nextCommandValue) // 点按发送 DISPLAY_OFF=true 息屏
        assertFalse(screenOnUi.keys.mic.lit)
        assertTrue(screenOnUi.keys.micShowSlash)
        assertTrue(screenOnUi.keys.mic.enabled)
        assertTrue(screenOnUi.hudQuit.visible)
        assertEquals("× 退出", screenOnUi.hudQuit.label)

        // 2. 息屏 DISPLAY_OFF == true -> 屏幕键暗灰凹陷，HUD 退出胶囊隐藏
        val screenOffSnap = screenOnSnap.copy(
            micRequested = true,
            settings = mapOf(
                GlassesSetting.AUTO_BRIGHTNESS to false,
                GlassesSetting.HEAD_UP to false,
                GlassesSetting.DISPLAY_OFF to true,
            ),
        )
        val screenOffUi = UiStateMapper.map(screenOffSnap, hasActiveApp = true)
        assertFalse(screenOffUi.keys.autoBrightness.lit)
        assertTrue(screenOffUi.keys.autoBrightness.nextCommandValue)
        assertFalse(screenOffUi.keys.headUp.lit)
        assertTrue(screenOffUi.keys.headUp.nextCommandValue)
        assertFalse(screenOffUi.keys.displayPower.lit)
        assertTrue(screenOffUi.keys.isScreenOff)
        assertFalse(screenOffUi.keys.displayPower.nextCommandValue) // 点按发送 DISPLAY_OFF=false 唤醒
        assertTrue(screenOffUi.keys.mic.lit)
        assertFalse(screenOffUi.keys.micShowSlash)
        assertFalse(screenOffUi.hudQuit.visible)

        // 3. 未知设置（ready 但未回报 DISPLAY_OFF）-> 暗灰凹陷且保留 null
        val unknownSettingUi = UiStateMapper.map(GlassesSnapshot(state = LinkState.READY))
        assertFalse(unknownSettingUi.keys.displayPower.lit)
        assertNull(unknownSettingUi.keys.displayOffRaw)
        assertFalse(unknownSettingUi.keys.isScreenOff)
        assertNull(unknownSettingUi.keys.autoBrightness.rawValue)
        assertNull(unknownSettingUi.keys.headUp.rawValue)

        // 4. 未连接或断开中 -> 即使设置映射有残留值也全部暗灰不可点
        for (state in listOf(
            GlassesSnapshot(LinkState.DISCONNECTED, settings = mapOf(GlassesSetting.DISPLAY_OFF to false)),
            GlassesSnapshot(LinkState.DISCONNECTED, retry = 2, settings = mapOf(GlassesSetting.DISPLAY_OFF to false)),
            GlassesSnapshot(LinkState.READY, disconnecting = true, settings = mapOf(GlassesSetting.DISPLAY_OFF to false)),
        )) {
            val ui = UiStateMapper.map(state, hasActiveApp = true)
            assertFalse(ui.keys.autoBrightness.enabled)
            assertFalse(ui.keys.autoBrightness.lit)
            assertFalse(ui.keys.mic.enabled)
            assertFalse(ui.keys.mic.lit)
            assertTrue(ui.keys.micShowSlash)
            assertFalse(ui.keys.headUp.enabled)
            assertFalse(ui.keys.headUp.lit)
            assertFalse(ui.keys.displayPower.enabled)
            assertFalse(ui.keys.displayPower.lit)
        }
    }

    @Test
    fun pendingControlStateHoldsTargetUntilEchoExpiresOrDisconnects() {
        val base = GlassesSnapshot(
            state = LinkState.READY,
            brightness = 5,
            display = mapOf(DisplayAxis.DISTANCE to 2, DisplayAxis.HEIGHT to 3),
            settings = mapOf(GlassesSetting.DISPLAY_OFF to false),
        )
        val pending = PendingControlState.EMPTY
            .withBrightness(level = 12, nowMs = 1_000L)
            .withDisplay(DisplayAxis.DISTANCE, level = 8, nowMs = 1_000L)
            .withSetting(GlassesSetting.DISPLAY_OFF, on = true, nowMs = 1_000L)

        // 窗口内展示目标值
        val inFlight = UiStateMapper.map(base, pending, nowMs = 2_000L)
        assertEquals(12, inFlight.brightness.level)
        assertTrue(inFlight.brightness.pending)
        assertEquals(8, inFlight.optics.distance)
        assertTrue(inFlight.optics.distancePending)
        assertFalse(inFlight.keys.displayPower.lit)
        assertTrue(inFlight.keys.displayPower.pending)

        // 固件回报匹配后收敛，pending 清除
        val echoed = base.copy(
            brightness = 12,
            display = mapOf(DisplayAxis.DISTANCE to 8, DisplayAxis.HEIGHT to 3),
            settings = mapOf(GlassesSetting.DISPLAY_OFF to true),
        )
        val converged = pending.reconcile(echoed, nowMs = 2_100L)
        assertEquals(PendingControlState.EMPTY, converged)

        // 超过 1.8s 未回报自动回退到设备真实快照
        val expiredUi = UiStateMapper.map(base, pending, nowMs = 2_800L)
        assertEquals(5, expiredUi.brightness.level)
        assertFalse(expiredUi.brightness.pending)
        assertEquals(2, expiredUi.optics.distance)
        assertTrue(expiredUi.keys.displayPower.lit)

        // 断线时立刻清空全部待确认项
        assertEquals(
            PendingControlState.EMPTY,
            pending.reconcile(GlassesSnapshot(LinkState.DISCONNECTED, retry = 1), nowMs = 1_500L),
        )
    }

    @Test
    fun retryShowsCancelResendPillAndSanitizesDeviceNamesAndLogs() {
        val retrying = GlassesSnapshot(
            state = LinkState.DISCONNECTED,
            deviceName = "Nimo AB:CD:00:11:22:33",
            retry = 2,
        )
        val retryUi = UiStateMapper.map(retrying)
        assertFalse(retryUi.top.isIdle)
        assertEquals(LinkVisualState.RETRYING, retryUi.top.linkState)
        assertEquals("R#2", retryUi.top.statusLabel)
        assertEquals("等待第 2 次重连", retryUi.top.stageLabel)
        assertEquals("Nimo (重连中)", retryUi.top.deviceDisplayName)
        assertTrue(retryUi.hudQuit.visible)
        assertTrue(retryUi.hudQuit.isCancelResend)
        assertEquals("× 取消重发", retryUi.hudQuit.label)

        assertEquals("未命名设备", UiStateMapper.sanitizeDeviceLabel("AB:CD:00:11:22:33"))
        assertEquals("Nimo", UiStateMapper.sanitizeDeviceLabel("Nimo ab-cd-00-11-22-33"))
        assertEquals("未命名设备", UiStateMapper.sanitizeDeviceLabel("abcd00112233"))
        assertEquals("Nimo_", UiStateMapper.sanitizeDeviceLabel("Nimo_abcd00112233"))
        assertTrue(UiStateMapper.isBleBypassName("Nimo_G2_BLE"))
        assertFalse(UiStateMapper.isBleBypassName("Nimo Glasses"))
        assertEquals("右侧单击", UiStateMapper.inputLabel(GlassesInput.CLICK_RIGHT))
        assertTrue(UiStateMapper.errorHint(GlassesError.MIC_UNAVAILABLE).isNotBlank())

        // 16 条日志环缓冲与隐私脱敏
        var seq = 0
        val store = EventLogStore(clock = { "13:58:${(seq++).toString().padStart(2, '0')}" })
        repeat(20) { idx -> store.record("EVT_$idx") }
        assertEquals(16, store.size)
        assertEquals("EVT_19", store.entries.first().message)
        assertEquals("EVT_4", store.entries.last().message)

        store.clear()
        assertEquals("—", store.formatAll())
        store.record("连接 aa:bb:cc:dd:ee:ff\n换行")
        assertFalse(store.entries.first().message.contains("aa:bb", ignoreCase = true))
        assertFalse(store.entries.first().message.contains('\n'))

        store.recordStage(GlassesSnapshot(LinkState.READY, deviceName = "Private Glasses", firmware = "V0.1.1.4"))
        assertFalse(store.entries.first().message.contains("Private"))
        assertTrue(store.entries.first().message.contains("已就绪"))
        assertTrue(store.entries.first().message.contains("V0.1.1.4"))

        store.recordPopup(accepted = true)
        assertEquals("POPUP · OK", store.entries.first().message)
    }

    @Test
    fun autoBrightnessSyncsHudBarAndRespectsManualOverrideAndFallback() {
        val base = GlassesSnapshot(
            state = LinkState.READY,
            brightness = 5,
            autoBrightness = 13,
            settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to true),
        )

        // 1. 开启自动亮度且无手动覆盖：亮度条实时同步 autoBrightness
        val synced = UiStateMapper.map(base, preferAutoBrightness = true)
        assertEquals(13, synced.brightness.level)
        assertEquals("13", synced.brightness.displayText)
        assertEquals("13", synced.brightness.detailText)
        assertTrue(synced.brightness.isAutoActive)

        // 2. 开启自动亮度但尚未收到环境光上报：平稳回退到已知 brightness，不闪成 "--"
        val waitingAuto = UiStateMapper.map(base.copy(autoBrightness = null), preferAutoBrightness = true)
        assertEquals(5, waitingAuto.brightness.level)
        assertEquals("05", waitingAuto.brightness.displayText)
        assertTrue(waitingAuto.brightness.isAutoActive)

        // 3. 在途手动写命令优先于 autoBrightness
        val pendingManual = PendingControlState.EMPTY.withBrightness(level = 9, nowMs = 1_000L)
        val inFlight = UiStateMapper.map(base, pending = pendingManual, nowMs = 1_500L, preferAutoBrightness = true)
        assertEquals(9, inFlight.brightness.level)
        assertTrue(inFlight.brightness.pending)

        // 4. 手动覆盖期间（preferAutoBrightness = false）：使用 brightness 而不回弹到旧 autoBrightness
        val overridden = UiStateMapper.map(base.copy(brightness = 9), preferAutoBrightness = false)
        assertEquals(9, overridden.brightness.level)
        assertFalse(overridden.brightness.isAutoActive)

        // 5. 关闭自动亮度：忽略残留 autoBrightness，回归手动 brightness
        val autoOff = UiStateMapper.map(
            base.copy(settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to false)),
            preferAutoBrightness = true,
        )
        assertEquals(5, autoOff.brightness.level)
        assertFalse(autoOff.brightness.isAutoActive)
    }
}

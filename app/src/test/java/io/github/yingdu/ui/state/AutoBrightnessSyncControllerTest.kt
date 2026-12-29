package io.github.yingdu.ui.state

import io.github.yingdu.LinkState
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import io.github.yingdu.ui.state.AutoBrightnessSyncController.SyncAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBrightnessSyncControllerTest {

    @Test
    fun schedulesDebouncedSyncAndRespectsMinGap() {
        val controller = AutoBrightnessSyncController(debounceMs = 300L, minGapMs = 750L)
        val snap = GlassesSnapshot(
            state = LinkState.READY,
            brightness = 5,
            autoBrightness = 12,
            settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to true),
        )

        val first = controller.onSnapshot(snap, nowMs = 1_000L)
        assertEquals(SyncAction.Schedule(300L), first)
        assertTrue(controller.preferAutoBrightness)
        // 未到期不下发
        assertNull(controller.pollDueWrite(snap, nowMs = 1_200L))
        // 到期后返回目标档位
        assertEquals(12, controller.pollDueWrite(snap, nowMs = 1_300L))

        // 固件回写一致后无需重复排期
        val syncedSnap = snap.copy(brightness = 12)
        assertEquals(SyncAction.None, controller.onSnapshot(syncedSnap, nowMs = 1_350L))

        // 紧接着环境光变化到 15，应受 minGapMs 约束延迟到 1300 + 750 = 2050ms
        val brighter = syncedSnap.copy(autoBrightness = 15)
        assertEquals(SyncAction.Schedule(650L), controller.onSnapshot(brighter, nowMs = 1_400L))
        assertNull(controller.pollDueWrite(brighter, nowMs = 1_900L))
        assertEquals(15, controller.pollDueWrite(brighter, nowMs = 2_050L))
    }

    @Test
    fun manualOverrideHoldsUntilAmbientLightChangesOrAutoRetoggled() {
        val controller = AutoBrightnessSyncController(debounceMs = 300L, minGapMs = 750L)
        val snap = GlassesSnapshot(
            state = LinkState.READY,
            brightness = 6,
            autoBrightness = 11,
            settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to true),
        )
        assertEquals(SyncAction.Schedule(300L), controller.onSnapshot(snap, nowMs = 100L))

        // 用户手动调亮度：取消挂起自动回写，暂停自动覆盖
        assertEquals(SyncAction.Cancel, controller.onManualBrightness())
        assertTrue(controller.manualOverrideActive)
        assertFalse(controller.preferAutoBrightness)

        // 固件回报用户手动档位 14，此时 autoBrightness 仍是旧值 11，不应回弹覆盖
        val manualSnap = snap.copy(brightness = 14)
        assertEquals(SyncAction.None, controller.onSnapshot(manualSnap, nowMs = 500L))
        assertFalse(controller.preferAutoBrightness)
        assertNull(controller.pollDueWrite(manualSnap, nowMs = 1_500L))

        // 环境光变化并上报新档位 4：解除手动覆盖，恢复自动跟随
        val darkerSnap = manualSnap.copy(autoBrightness = 4)
        assertEquals(SyncAction.Schedule(300L), controller.onSnapshot(darkerSnap, nowMs = 2_000L))
        assertTrue(controller.preferAutoBrightness)
        assertEquals(4, controller.pollDueWrite(darkerSnap, nowMs = 2_300L))

        // 再次手动覆盖后，关闭再重新开启自动亮度应立即恢复跟随
        controller.onManualBrightness()
        assertFalse(controller.preferAutoBrightness)
        controller.onAutoSettingToggled(false)
        controller.onAutoSettingToggled(true)
        assertTrue(controller.preferAutoBrightness)
    }

    @Test
    fun turnsOffAndDisconnectCancelsPendingSync() {
        val controller = AutoBrightnessSyncController(debounceMs = 300L, minGapMs = 750L)
        val autoOn = GlassesSnapshot(
            state = LinkState.READY,
            brightness = 4,
            autoBrightness = 10,
            settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to true),
        )
        assertEquals(SyncAction.Schedule(300L), controller.onSnapshot(autoOn, nowMs = 100L))

        // 关闭自动亮度立即取消挂起写入
        val autoOff = autoOn.copy(settings = mapOf(GlassesSetting.AUTO_BRIGHTNESS to false))
        assertEquals(SyncAction.Cancel, controller.onSnapshot(autoOff, nowMs = 200L))
        assertNull(controller.pollDueWrite(autoOff, nowMs = 600L))

        // 断线彻底重置
        assertEquals(SyncAction.Schedule(300L), controller.onSnapshot(autoOn, nowMs = 700L))
        assertEquals(SyncAction.Cancel, controller.onSnapshot(GlassesSnapshot(LinkState.DISCONNECTED), nowMs = 800L))
        assertTrue(controller.preferAutoBrightness)
    }
}

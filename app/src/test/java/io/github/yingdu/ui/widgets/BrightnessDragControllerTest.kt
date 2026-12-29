package io.github.yingdu.ui.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessDragControllerTest {

    @Test
    fun fractionMapsAcrossFullZeroToSixteenRange() {
        assertEquals(0, BrightnessDragController.levelFromFraction(-0.5f))
        assertEquals(0, BrightnessDragController.levelFromFraction(0f))
        assertEquals(16, BrightnessDragController.levelFromFraction(1f))
        assertEquals(16, BrightnessDragController.levelFromFraction(1.5f))

        for (segment in 1..16) {
            val center = (segment - 0.5f) / 16f
            assertEquals(
                "第 $segment 格中心应精确映射到档位 $segment",
                segment,
                BrightnessDragController.levelFromFraction(center),
            )
        }
    }

    @Test
    fun quickTapCommitsOnceOnRelease() {
        val controller = BrightnessDragController(throttleMs = 120L)
        assertEquals(120L, controller.onDown(level = 11, nowMs = 1_000L))
        assertEquals(11, controller.draggingLevel)
        assertTrue(controller.isDragging)
        // 未到节流窗口不提前下发
        assertNull(controller.pollThrottled(nowMs = 1_050L))

        // 松手仅提交一次写命令
        val up = controller.onUp()
        assertEquals(11 to true, up)
        assertFalse(controller.isDragging)
        assertNull(controller.draggingLevel)
        assertNull(controller.onUp())
    }

    @Test
    fun continuousDragThrottlesAndAvoidsDuplicateWriteOnUp() {
        val controller = BrightnessDragController(throttleMs = 120L)
        controller.onDown(level = 4, nowMs = 0L)
        assertNull(controller.onMove(level = 7, nowMs = 60L))
        assertEquals(7, controller.draggingLevel)

        // 120ms 到期下发一次中间帧
        assertEquals(7, controller.pollThrottled(nowMs = 120L))
        // 同档位重复轮询不重复发包
        assertNull(controller.pollThrottled(nowMs = 240L))

        // 拖动到 14 并在下一个节流点下发
        assertEquals(14, controller.onMove(level = 14, nowMs = 250L))
        // 松手时仍是 14，不再重复发蓝牙写命令
        assertEquals(14 to false, controller.onUp())

        // 再次拖动到 15 后在节流窗口内松手，必须补发最终值 15
        controller.onDown(level = 12, nowMs = 500L)
        assertEquals(12, controller.pollThrottled(nowMs = 620L))
        assertNull(controller.onMove(level = 15, nowMs = 660L))
        assertEquals(15 to true, controller.onUp())
    }

    @Test
    fun cancelDropsDragWithoutDispatching() {
        val controller = BrightnessDragController(throttleMs = 120L)
        controller.onDown(level = 9, nowMs = 100L)
        controller.cancel()
        assertFalse(controller.isDragging)
        assertNull(controller.pollThrottled(nowMs = 500L))
        assertNull(controller.onUp())
    }
}

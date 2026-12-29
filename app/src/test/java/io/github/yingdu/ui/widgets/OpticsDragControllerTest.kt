package io.github.yingdu.ui.widgets

import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.ui.widgets.OpticalFrustumMath.DragTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticsDragControllerTest {

    @Test
    fun railDragDispatchesOnlyTargetAxis() {
        val controller = OpticsDragController(throttleMs = 120L)
        val p7 = OpticalFrustumMath.project(distance = 7, height = 2)

        assertEquals(120L, controller.onDown(DragTarget.DISTANCE_RAIL, p7.thumbDist.x, p7.thumbDist.y, 1_000L))
        assertEquals(7, controller.draggingDistance)
        assertNull(controller.draggingHeight)
        assertTrue(controller.pollThrottled(1_050L).isEmpty())

        val release = controller.onUp()!!
        assertEquals(7, release.distance)
        assertNull(release.height)
        assertEquals(listOf(DisplayAxis.DISTANCE to 7), release.writes)
        assertFalse(controller.isDragging)

        // 仅拖高度轨时不得修改视距轴
        val p9 = OpticalFrustumMath.project(distance = 2, height = 9)
        controller.onDown(DragTarget.HEIGHT_RAIL, p9.thumbHgt.x, p9.thumbHgt.y, 2_000L)
        assertNull(controller.draggingDistance)
        assertEquals(9, controller.draggingHeight)
        val hgtRelease = controller.onUp()!!
        assertNull(hgtRelease.distance)
        assertEquals(9, hgtRelease.height)
        assertEquals(listOf(DisplayAxis.HEIGHT to 9), hgtRelease.writes)
    }

    @Test
    fun virtualPlaneDragThrottlesBothAxesAndAvoidsDuplicateReleaseWrites() {
        val controller = OpticsDragController(throttleMs = 120L)
        val start = OpticalFrustumMath.project(distance = 3, height = 4).center
        val mid = OpticalFrustumMath.project(distance = 8, height = 7).center
        val end = OpticalFrustumMath.project(distance = 8, height = 9).center

        controller.onDown(DragTarget.VIRTUAL_PLANE, start.x, start.y, 0L)
        assertTrue(controller.onMove(mid.x, mid.y, 50L).isEmpty())

        // 节流窗口到达后同时下发变更的两轴
        assertEquals(
            listOf(DisplayAxis.DISTANCE to 8, DisplayAxis.HEIGHT to 7),
            controller.pollThrottled(120L),
        )
        // 无新变化不重复下发
        assertTrue(controller.pollThrottled(240L).isEmpty())

        // 超过节流间隔后仅高度变化到 9：立刻只下发高度轴，不重复下发距离 8
        assertEquals(
            listOf(DisplayAxis.HEIGHT to 9),
            controller.onMove(end.x, end.y, 250L),
        )
        // 松手时无新变化，不重复发包
        val noDupRelease = controller.onUp()!!
        assertEquals(8, noDupRelease.distance)
        assertEquals(9, noDupRelease.height)
        assertTrue(noDupRelease.writes.isEmpty())

        // 节流窗口内拖动后松手：仅补发尚未下发的最终轴变更
        val nextStart = OpticalFrustumMath.project(distance = 2, height = 3).center
        val nextEnd = OpticalFrustumMath.project(distance = 2, height = 6).center
        controller.onDown(DragTarget.VIRTUAL_PLANE, nextStart.x, nextStart.y, 500L)
        assertEquals(
            listOf(DisplayAxis.DISTANCE to 2, DisplayAxis.HEIGHT to 3),
            controller.pollThrottled(620L),
        )
        assertTrue(controller.onMove(nextEnd.x, nextEnd.y, 660L).isEmpty())
        val finalRelease = controller.onUp()!!
        assertEquals(2, finalRelease.distance)
        assertEquals(6, finalRelease.height)
        assertEquals(listOf(DisplayAxis.HEIGHT to 6), finalRelease.writes)
    }

    @Test
    fun cancelDropsDragWithZeroWrites() {
        val controller = OpticsDragController(throttleMs = 120L)
        val pt = OpticalFrustumMath.project(distance = 5, height = 5).center
        controller.onDown(DragTarget.VIRTUAL_PLANE, pt.x, pt.y, 100L)
        controller.cancel()
        assertFalse(controller.isDragging)
        assertTrue(controller.pollThrottled(500L).isEmpty())
        assertNull(controller.onUp())
    }
}

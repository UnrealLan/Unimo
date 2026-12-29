package io.github.yingdu.ui.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticalFrustumMathTest {

    private val eps = 1e-3f

    @Test
    fun all121CombinationsStayStrictlyInsideFrustumBoundariesWithZeroOverflow() {
        var count = 0
        for (dist in 0..10) {
            for (height in 0..10) {
                count++
                val p = OpticalFrustumMath.project(dist, height)

                val backUpper = OpticalFrustumMath.upperBackBoundaryY(p.topLeft.x)
                val backLower = OpticalFrustumMath.lowerBackBoundaryY(p.bottomLeft.x)
                val frontUpper = OpticalFrustumMath.upperFrontBoundaryY(p.topRight.x)
                val frontLower = OpticalFrustumMath.lowerFrontBoundaryY(p.bottomRight.x)

                // 屏幕坐标系 y 向下增大：上角 y >= 上边界，下角 y <= 下边界
                assertTrue(
                    "($dist,$height) topLeft.y=${p.topLeft.y} 超出后上边界 $backUpper",
                    p.topLeft.y >= backUpper - eps,
                )
                assertTrue(
                    "($dist,$height) bottomLeft.y=${p.bottomLeft.y} 超出后下边界 $backLower",
                    p.bottomLeft.y <= backLower + eps,
                )
                assertTrue(
                    "($dist,$height) topRight.y=${p.topRight.y} 超出前上边界 $frontUpper",
                    p.topRight.y >= frontUpper - eps,
                )
                assertTrue(
                    "($dist,$height) bottomRight.y=${p.bottomRight.y} 超出前下边界 $frontLower",
                    p.bottomRight.y <= frontLower + eps,
                )

                // 非退化正面积梯形，位于眼球右侧且在高度轨左侧
                assertTrue("($dist,$height) x1 < x2", p.topLeft.x < p.topRight.x)
                assertTrue("($dist,$height) x1 > EX", p.topLeft.x > OpticalFrustumMath.EX)
                assertTrue("($dist,$height) x2 < HGT_X", p.topRight.x < OpticalFrustumMath.HGT_X)
                assertTrue("($dist,$height) back edge height > 0", p.topLeft.y < p.bottomLeft.y)
                assertTrue("($dist,$height) front edge height > 0", p.topRight.y < p.bottomRight.y)

                // 四角均位于 326×264 逻辑画布内
                val corners = listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft)
                for (c in corners) {
                    assertTrue("($dist,$height) x=${c.x} 越界", c.x in 0f..OpticalFrustumMath.VIEW_WIDTH)
                    assertTrue("($dist,$height) y=${c.y} 越界", c.y in 0f..OpticalFrustumMath.VIEW_HEIGHT)
                }
            }
        }
        assertEquals(121, count)
    }

    @Test
    fun extremeHeightLevelsHugFrustumRaysExactly() {
        for (dist in 0..10) {
            val low = OpticalFrustumMath.project(dist, 0)
            assertEquals(OpticalFrustumMath.EY, low.bottomRight.y, eps)
            assertEquals(OpticalFrustumMath.lowerBackBoundaryY(low.bottomLeft.x), low.bottomLeft.y, eps)

            val high = OpticalFrustumMath.project(dist, 10)
            assertEquals(OpticalFrustumMath.upperFrontBoundaryY(high.topRight.x), high.topRight.y, eps)
            assertEquals(OpticalFrustumMath.upperBackBoundaryY(high.topLeft.x), high.topLeft.y, eps)
        }
    }

    @Test
    fun projectionIsMonotonicAcrossDistanceAndHeightAxes() {
        for (height in 0..10) {
            for (dist in 0 until 10) {
                val near = OpticalFrustumMath.project(dist, height)
                val far = OpticalFrustumMath.project(dist + 1, height)
                assertTrue(far.topLeft.x > near.topLeft.x)
                assertTrue(far.topRight.x > near.topRight.x)
                assertTrue(far.thumbDist.x > near.thumbDist.x)
                assertTrue((far.bottomRight.y - far.topRight.y) > (near.bottomRight.y - near.topRight.y))
            }
        }
        for (dist in 0..10) {
            for (height in 0 until 10) {
                val lower = OpticalFrustumMath.project(dist, height)
                val higher = OpticalFrustumMath.project(dist, height + 1)
                assertTrue(higher.topLeft.y < lower.topLeft.y)
                assertTrue(higher.topRight.y < lower.topRight.y)
                assertTrue(higher.bottomLeft.y < lower.bottomLeft.y)
                assertTrue(higher.bottomRight.y < lower.bottomRight.y)
                assertTrue(higher.thumbHgt.y < lower.thumbHgt.y)
            }
        }
    }

    @Test
    fun inverseDragRecoversAll121LevelsFromRailsAndPlaneCenter() {
        for (dist in 0..10) {
            for (height in 0..10) {
                val proj = OpticalFrustumMath.project(dist, height)
                assertEquals(dist, OpticalFrustumMath.distanceFromRailX(proj.thumbDist.x))
                assertEquals(height, OpticalFrustumMath.heightFromRailY(proj.thumbHgt.y))
                assertEquals(
                    OpticalFrustumMath.Levels(dist, height),
                    OpticalFrustumMath.levelsFromPlanePoint(proj.center.x, proj.center.y),
                )
            }
        }
    }

    @Test
    fun clampsOutOfRangeInputsAndClassifiesHitTargets() {
        val clampedLow = OpticalFrustumMath.project(-5, -3)
        assertEquals(0, clampedLow.distance)
        assertEquals(0, clampedLow.height)

        val clampedHigh = OpticalFrustumMath.project(99, 42)
        assertEquals(10, clampedHigh.distance)
        assertEquals(10, clampedHigh.height)

        assertEquals(0, OpticalFrustumMath.distanceFromRailX(-50f))
        assertEquals(10, OpticalFrustumMath.distanceFromRailX(500f))
        assertEquals(0, OpticalFrustumMath.heightFromRailY(500f))
        assertEquals(10, OpticalFrustumMath.heightFromRailY(-50f))

        val mid = OpticalFrustumMath.project(4, 3)
        assertEquals(
            OpticalFrustumMath.DragTarget.DISTANCE_RAIL,
            OpticalFrustumMath.hitTest(mid.thumbDist.x, mid.thumbDist.y, mid),
        )
        assertEquals(
            OpticalFrustumMath.DragTarget.HEIGHT_RAIL,
            OpticalFrustumMath.hitTest(mid.thumbHgt.x, mid.thumbHgt.y, mid),
        )
        assertEquals(
            OpticalFrustumMath.DragTarget.VIRTUAL_PLANE,
            OpticalFrustumMath.hitTest(mid.center.x, mid.center.y, mid),
        )
        assertEquals(
            OpticalFrustumMath.DragTarget.NONE,
            OpticalFrustumMath.hitTest(5f, 5f, mid),
        )
    }

    @Test
    fun continuousProjectionMatchesIntegersAndStaysInsideFrustumForSubSteps() {
        for (di in 0..20) {
            for (hi in 0..20) {
                val d = di * 0.5f
                val h = hi * 0.5f
                val p = OpticalFrustumMath.projectContinuous(d, h)
                assertTrue(p.topLeft.y >= OpticalFrustumMath.upperBackBoundaryY(p.topLeft.x) - eps)
                assertTrue(p.bottomLeft.y <= OpticalFrustumMath.lowerBackBoundaryY(p.bottomLeft.x) + eps)
                assertTrue(p.topRight.y >= OpticalFrustumMath.upperFrontBoundaryY(p.topRight.x) - eps)
                assertTrue(p.bottomRight.y <= OpticalFrustumMath.lowerFrontBoundaryY(p.bottomRight.x) + eps)
                if (di % 2 == 0 && hi % 2 == 0) {
                    assertEquals(OpticalFrustumMath.project(di / 2, hi / 2), p)
                }
            }
        }
    }
}

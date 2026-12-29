package io.github.yingdu.ui.widgets

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 纯 Kotlin 2D 真透视视锥光路几何计算（无 Android 依赖）。
 * 坐标系固定 326×264，与 V12 视觉蓝图 `v4-final.js` 完全一致，
 * 数学上保证全部 11×11 = 121 个 `(distance, height)` 组合四角严格位于上下视锥射线内、零越界。
 */
object OpticalFrustumMath {

    const val VIEW_WIDTH = 326f
    const val VIEW_HEIGHT = 264f

    const val MIN_LEVEL = 0
    const val MAX_LEVEL = 10

    // 眼球原点
    const val EX = 26f
    const val EY = 204f

    // 底部视距轨（近 -> 远）
    const val DIST_X0 = 104f
    const val DIST_X1 = 248f
    const val DIST_Y = 230f

    // 右侧高度轨（低 -> 高）
    const val HGT_X = 296f
    const val HGT_Y0 = 204f
    const val HGT_Y1 = 30f

    // 透视射线斜率常数
    const val K_BACK = 0.66f
    const val M_TOP_BACK = -0.95f
    const val M_TOP_FRONT = -0.60f
    const val M_BOT_BACK = -0.22f
    const val M_BOT_FRONT = 0f
    const val DM_FRONT = 0.27f
    const val DM_BACK = 0.37f

    // 边界辅助射线终点
    const val RAY_TOP_BACK_END_Y = 18f
    const val RAY_FRONT_END_X = 266f

    // 解析反解中心常数：确保多边形中心往返反解在全部 121 档零漂移
    private const val CENTER_X_FACTOR = (1f + K_BACK) * 0.5f
    private val CENTER_SLOPE_MIN =
        (K_BACK * (abs(M_BOT_BACK) + DM_BACK * 0.5f) + DM_FRONT * 0.5f) / (1f + K_BACK)
    private val CENTER_SLOPE_MAX =
        (K_BACK * (abs(M_TOP_BACK) - DM_BACK * 0.5f) + (abs(M_TOP_FRONT) - DM_FRONT * 0.5f)) / (1f + K_BACK)

    data class Point(val x: Float, val y: Float)

    data class Levels(val distance: Int, val height: Int)

    data class ContinuousLevels(val distance: Float, val height: Float)

    enum class DragTarget {
        NONE,
        DISTANCE_RAIL,
        HEIGHT_RAIL,
        VIRTUAL_PLANE,
    }

    /** 某一 `(distance, height)` 档位对应的完整光路投影几何。 */
    data class Projection(
        val distance: Int,
        val height: Int,
        val topLeft: Point,
        val topRight: Point,
        val bottomRight: Point,
        val bottomLeft: Point,
        val thumbDist: Point,
        val thumbHgt: Point,
        val guideVStart: Point,
        val guideVEnd: Point,
        val guideHStart: Point,
        val guideHEnd: Point,
        val glowLine1Start: Point,
        val glowLine1End: Point,
        val glowLine2Start: Point,
        val glowLine2End: Point,
    ) {
        val center: Point
            get() = Point(
                x = (topLeft.x + topRight.x) * 0.5f,
                y = (topLeft.y + bottomLeft.y + topRight.y + bottomRight.y) * 0.25f,
            )

        /** 双线性插值返回虚像屏内部的归一化点 `u, v ∈ [0, 1]`。 */
        fun quadPoint(u: Float, v: Float): Point {
            val x = topLeft.x + (topRight.x - topLeft.x) * u
            val topY = topLeft.y + (topRight.y - topLeft.y) * u
            val botY = bottomLeft.y + (bottomRight.y - bottomLeft.y) * u
            return Point(x, topY + (botY - topY) * v)
        }
    }

    /** 给定 x 处的后边上视锥边界 y（屏幕坐标系，y 越小越高）。 */
    fun upperBackBoundaryY(x: Float): Float = EY + (x - EX) * M_TOP_BACK

    /** 给定 x 处的后边下视锥边界 y。 */
    fun lowerBackBoundaryY(x: Float): Float = EY + (x - EX) * M_BOT_BACK

    /** 给定 x 处的前边上视锥边界 y。 */
    fun upperFrontBoundaryY(x: Float): Float = EY + (x - EX) * M_TOP_FRONT

    /** 给定 x 处的前边下视锥边界 y（水平视线）。 */
    fun lowerFrontBoundaryY(x: Float): Float = EY + (x - EX) * M_BOT_FRONT

    val topBackRayEnd: Point = Point(
        x = EX + (EY - RAY_TOP_BACK_END_Y) / abs(M_TOP_BACK),
        y = RAY_TOP_BACK_END_Y,
    )
    val topFrontRayEnd: Point = Point(RAY_FRONT_END_X, upperFrontBoundaryY(RAY_FRONT_END_X))
    val botBackRayEnd: Point = Point(RAY_FRONT_END_X, lowerBackBoundaryY(RAY_FRONT_END_X))
    val botFrontRayEnd: Point = Point(RAY_FRONT_END_X, EY)

    /** 计算指定 `(distance, height)` 档位（自动限幅至 0..10）的 2D 透视投影。 */
    fun project(distance: Int, height: Int): Projection =
        projectContinuous(
            distance = distance.coerceIn(MIN_LEVEL, MAX_LEVEL).toFloat(),
            height = height.coerceIn(MIN_LEVEL, MAX_LEVEL).toFloat(),
        )

    /**
     * 连续浮点坐标投影（自动限幅至 `0f..10f`），用于 60/120fps 丝滑跟手拖拽与回弹过渡；
     * 当入参为整数时，几何结果与 [project] 完全一致，严格保证视锥零越界。
     */
    fun projectContinuous(distance: Float, height: Float): Projection {
        val dFloat = distance.coerceIn(MIN_LEVEL.toFloat(), MAX_LEVEL.toFloat())
        val hFloat = height.coerceIn(MIN_LEVEL.toFloat(), MAX_LEVEL.toFloat())
        val d = dFloat.roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL)
        val h = hFloat.roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL)
        val tD = dFloat / 10f
        val tH = hFloat / 10f

        val tx = DIST_X0 + tD * (DIST_X1 - DIST_X0)
        val ty = HGT_Y0 - tH * (HGT_Y0 - HGT_Y1)

        val r2 = tx - EX
        val r1 = r2 * K_BACK
        val x2 = EX + r2
        val x1 = EX + r1

        val m2Bot = -(abs(M_TOP_FRONT) - DM_FRONT) * tH
        val m2Top = m2Bot - DM_FRONT
        val m1Bot = M_BOT_BACK - (abs(M_TOP_BACK) - abs(M_BOT_BACK) - DM_BACK) * tH
        val m1Top = m1Bot - DM_BACK

        val y2b = EY + r2 * m2Bot
        val y2t = EY + r2 * m2Top
        val y1b = EY + r1 * m1Bot
        val y1t = EY + r1 * m1Top

        val topLeft = Point(x1, y1t)
        val topRight = Point(x2, y2t)
        val bottomRight = Point(x2, y2b)
        val bottomLeft = Point(x1, y1b)

        fun quad(u: Float, v: Float): Point {
            val x = x1 + (x2 - x1) * u
            val topY = y1t + (y2t - y1t) * u
            val botY = y1b + (y2b - y1b) * u
            return Point(x, topY + (botY - topY) * v)
        }

        return Projection(
            distance = d,
            height = h,
            topLeft = topLeft,
            topRight = topRight,
            bottomRight = bottomRight,
            bottomLeft = bottomLeft,
            thumbDist = Point(tx, DIST_Y),
            thumbHgt = Point(HGT_X, ty),
            guideVStart = bottomRight,
            guideVEnd = Point(tx, DIST_Y - 10f),
            guideHStart = Point(x2, (y2t + y2b) * 0.5f),
            guideHEnd = Point(HGT_X - 10f, ty),
            glowLine1Start = quad(0.20f, 0.36f),
            glowLine1End = quad(0.80f, 0.36f),
            glowLine2Start = quad(0.20f, 0.64f),
            glowLine2End = quad(0.62f, 0.64f),
        )
    }

    /** 底部视距轨 X 坐标连续反解为 `0f..10f`。 */
    fun continuousDistanceFromRailX(x: Float): Float =
        (((x - DIST_X0) / (DIST_X1 - DIST_X0)) * 10f)
            .coerceIn(MIN_LEVEL.toFloat(), MAX_LEVEL.toFloat())

    /** 右侧高度轨 Y 坐标连续反解为 `0f..10f`。 */
    fun continuousHeightFromRailY(y: Float): Float =
        (((HGT_Y0 - y) / (HGT_Y0 - HGT_Y1)) * 10f)
            .coerceIn(MIN_LEVEL.toFloat(), MAX_LEVEL.toFloat())

    /** 直接拖拽虚像屏时，由画布逻辑坐标 `(x, y)` 连续反解浮点 `(distance, height)`。 */
    fun continuousLevelsFromPlanePoint(x: Float, y: Float): ContinuousLevels {
        val targetX = EX + (x - EX) / CENTER_X_FACTOR
        val dist = continuousDistanceFromRailX(targetX)
        val dxEye = (x - EX).coerceAtLeast(40f)
        val slope = (EY - y) / dxEye
        val tH = ((slope - CENTER_SLOPE_MIN) / (CENTER_SLOPE_MAX - CENTER_SLOPE_MIN)).coerceIn(0f, 1f)
        val hgt = (tH * 10f).coerceIn(MIN_LEVEL.toFloat(), MAX_LEVEL.toFloat())
        return ContinuousLevels(distance = dist, height = hgt)
    }

    /** 底部视距轨 X 坐标反解为距离档位 0..10。 */
    fun distanceFromRailX(x: Float): Int =
        continuousDistanceFromRailX(x).roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL)

    /** 右侧高度轨 Y 坐标反解为高度档位 0..10。 */
    fun heightFromRailY(y: Float): Int =
        continuousHeightFromRailY(y).roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL)

    /** 直接拖拽虚像屏时，由画布逻辑坐标 `(x, y)` 同步反解 `(distance, height)` 档位 0..10。 */
    fun levelsFromPlanePoint(x: Float, y: Float): Levels {
        val cont = continuousLevelsFromPlanePoint(x, y)
        return Levels(
            distance = cont.distance.roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL),
            height = cont.height.roundToInt().coerceIn(MIN_LEVEL, MAX_LEVEL),
        )
    }

    /** 根据当前投影判定逻辑坐标 `(x, y)` 命中的交互目标（优先拇指/轨道，其次虚像屏）。 */
    fun hitTest(x: Float, y: Float, projection: Projection): DragTarget {
        if (distanceSq(x, y, projection.thumbDist.x, projection.thumbDist.y) <= 18f * 18f) {
            return DragTarget.DISTANCE_RAIL
        }
        if (distanceSq(x, y, projection.thumbHgt.x, projection.thumbHgt.y) <= 18f * 18f) {
            return DragTarget.HEIGHT_RAIL
        }
        if (x in (DIST_X0 - 14f)..(DIST_X1 + 14f) && y in (DIST_Y - 17f)..(DIST_Y + 17f)) {
            return DragTarget.DISTANCE_RAIL
        }
        if (x in (HGT_X - 18f)..(HGT_X + 18f) && y in (HGT_Y1 - 14f)..(HGT_Y0 + 14f)) {
            return DragTarget.HEIGHT_RAIL
        }
        if (isPointInVirtualPlane(x, y, projection, padding = 10f)) {
            return DragTarget.VIRTUAL_PLANE
        }
        return DragTarget.NONE
    }

    /** 判断点是否位于虚像屏梯形区域（含可选触摸扩展容差）内。 */
    fun isPointInVirtualPlane(
        x: Float,
        y: Float,
        projection: Projection,
        padding: Float = 0f,
    ): Boolean {
        val minX = projection.topLeft.x - padding
        val maxX = projection.topRight.x + padding
        if (x < minX || x > maxX) return false
        val span = (projection.topRight.x - projection.topLeft.x).coerceAtLeast(1e-3f)
        val u = ((x - projection.topLeft.x) / span).coerceIn(0f, 1f)
        val topY = projection.topLeft.y + (projection.topRight.y - projection.topLeft.y) * u - padding
        val botY = projection.bottomLeft.y + (projection.bottomRight.y - projection.bottomLeft.y) * u + padding
        return y in topY..botY
    }

    private fun distanceSq(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return dx * dx + dy * dy
    }
}

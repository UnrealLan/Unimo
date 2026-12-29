package io.github.yingdu.ui.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.ui.state.OpticsUi
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.TactileMotion
import io.github.yingdu.ui.widgets.OpticalFrustumMath.DragTarget
import kotlin.math.abs
import kotlin.math.roundToInt

/** 松手提交结果：包含最终预览档位及仍需下发到眼镜的轴命令列表（避免重复发包）。 */
internal data class OpticsReleaseCommit(
    val distance: Int?,
    val height: Int?,
    val writes: List<Pair<DisplayAxis, Int>>,
)

/**
 * 纯 Kotlin 2D 光路视场拖拽与 120ms 节流控制器（支持 JVM 单元测试）：
 * - 拖动底部视距轨仅变更/下发 [DisplayAxis.DISTANCE]；
 * - 拖动右侧高度轨仅变更/下发 [DisplayAxis.HEIGHT]；
 * - 直接拖拽倾斜虚像屏同时跟手更新并按节流窗口下发两轴变化；
 * - 单次轻点仅在松手时下发一次写命令；断线或取消立即停止且不下发。
 */
internal class OpticsDragController(
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
) {
    var activeTarget: DragTarget = DragTarget.NONE
        private set

    var draggingDistance: Int? = null
        private set

    var draggingHeight: Int? = null
        private set

    private var lastDispatchedDistance: Int? = null
    private var lastDispatchedHeight: Int? = null
    private var nextThrottleAtMs: Long = 0L

    val isDragging: Boolean get() = activeTarget != DragTarget.NONE

    fun onDown(
        target: DragTarget,
        logicalX: Float,
        logicalY: Float,
        nowMs: Long,
    ): Long? {
        if (target == DragTarget.NONE) return null
        activeTarget = target
        draggingDistance = null
        draggingHeight = null
        lastDispatchedDistance = null
        lastDispatchedHeight = null
        nextThrottleAtMs = nowMs + throttleMs
        applyPoint(logicalX, logicalY)
        return throttleMs
    }

    fun onMove(logicalX: Float, logicalY: Float, nowMs: Long): List<Pair<DisplayAxis, Int>> {
        if (!isDragging) return emptyList()
        applyPoint(logicalX, logicalY)
        return pollThrottled(nowMs)
    }

    fun pollThrottled(nowMs: Long): List<Pair<DisplayAxis, Int>> {
        if (!isDragging || nowMs < nextThrottleAtMs) return emptyList()
        val writes = collectUnsentWrites()
        if (writes.isNotEmpty()) {
            recordDispatched(writes)
            nextThrottleAtMs = nowMs + throttleMs
        }
        return writes
    }

    fun remainingThrottleMs(nowMs: Long): Long {
        if (!isDragging) return 0L
        return (nextThrottleAtMs - nowMs).coerceAtLeast(0L)
    }

    fun onUp(): OpticsReleaseCommit? {
        if (!isDragging) return null
        val commit = OpticsReleaseCommit(
            distance = draggingDistance,
            height = draggingHeight,
            writes = collectUnsentWrites(),
        )
        cancel()
        return commit
    }

    fun cancel() {
        activeTarget = DragTarget.NONE
        draggingDistance = null
        draggingHeight = null
        lastDispatchedDistance = null
        lastDispatchedHeight = null
        nextThrottleAtMs = 0L
    }

    private fun applyPoint(logicalX: Float, logicalY: Float) {
        when (activeTarget) {
            DragTarget.DISTANCE_RAIL -> {
                draggingDistance = OpticalFrustumMath.distanceFromRailX(logicalX)
            }

            DragTarget.HEIGHT_RAIL -> {
                draggingHeight = OpticalFrustumMath.heightFromRailY(logicalY)
            }

            DragTarget.VIRTUAL_PLANE -> {
                val levels = OpticalFrustumMath.levelsFromPlanePoint(logicalX, logicalY)
                draggingDistance = levels.distance
                draggingHeight = levels.height
            }

            DragTarget.NONE -> Unit
        }
    }

    private fun collectUnsentWrites(): List<Pair<DisplayAxis, Int>> {
        val writes = mutableListOf<Pair<DisplayAxis, Int>>()
        val d = draggingDistance
        if (d != null && d != lastDispatchedDistance) {
            writes.add(DisplayAxis.DISTANCE to d)
        }
        val h = draggingHeight
        if (h != null && h != lastDispatchedHeight) {
            writes.add(DisplayAxis.HEIGHT to h)
        }
        return writes
    }

    private fun recordDispatched(writes: List<Pair<DisplayAxis, Int>>) {
        for ((axis, level) in writes) {
            when (axis) {
                DisplayAxis.DISTANCE -> lastDispatchedDistance = level
                DisplayAxis.HEIGHT -> lastDispatchedHeight = level
            }
        }
    }

    companion object {
        const val DEFAULT_THROTTLE_MS = 120L
    }
}

/**
 * V12 2D 真透视视锥光路 Canvas 控件（固定逻辑视口 326×264）：
 * - 基于 [OpticalFrustumMath] 精确绘制眼球、上下透视虚线视锥、倾斜虚像屏与底部 `近—远` / 右侧 `高—低` 11 档轨；
 * - 支持拖底部视距轨、拖右侧高度轨以及直接拖拽虚像屏；
 * - 拖动期间 60fps 本地跟手并实时通知读数胶囊更新，120ms 节流与松手最终提交下发 `setDisplayLevel`；
 * - 未连接时灰显禁用，点按仅触发提示回调不下发命令。
 */
class OpticalFrustumView(context: Context) : View(context) {

    /** 60fps 本地拖动预览变化回调（供外层读数胶囊同步刷新）。 */
    var onPreviewChanged: ((distance: Int?, height: Int?) -> Unit)? = null

    /** 节流或松手时回调需要写入的轴档位列表；isFinal == true 表示松手最终确认。 */
    var onDisplayCommit: ((writes: List<Pair<DisplayAxis, Int>>, distance: Int?, height: Int?, isFinal: Boolean) -> Unit)? =
        null

    var onDisabledInteraction: (() -> Unit)? = null

    private val dragController = OpticsDragController()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentUi = OpticsUi(
        enabled = false,
        distance = null,
        height = null,
        distanceText = "--",
        heightText = "--",
        summaryText = "—",
        distancePending = false,
        heightPending = false,
    )
    private var lastKnownDistance = DEFAULT_PREVIEW_DISTANCE
    private var lastKnownHeight = DEFAULT_PREVIEW_HEIGHT

    // 连续浮点渲染坐标，实现 60/120fps 丝滑无跳档拖拽与松手柔和回正刻度
    private var visualDistance = DEFAULT_PREVIEW_DISTANCE.toFloat()
    private var visualHeight = DEFAULT_PREVIEW_HEIGHT.toFloat()
    private var glideTargetDistance = DEFAULT_PREVIEW_DISTANCE.toFloat()
    private var glideTargetHeight = DEFAULT_PREVIEW_HEIGHT.toFloat()
    private var hasRenderedOnce = false
    private var grabProgress = 0f
    private var lastGrabbedTarget = DragTarget.NONE
    private var lastHapticDist: Int? = null
    private var lastHapticHgt: Int? = null
    private var glideAnimator: ValueAnimator? = null
    private var grabAnimator: ValueAnimator? = null

    private val clipPath = Path()
    private val stageRect = RectF()
    private val borderRect = RectF()
    private val eyePath = Path()
    private val planePath = Path()

    private val stageFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Colors.SURFACE_TROUGH
    }
    private val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Colors.STAGE_BORDER
    }
    private val dotGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Colors.FRUSTUM_DOT_GRID
    }
    private val rayMajorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
        color = Colors.FRUSTUM_RAY
        pathEffect = DashPathEffect(floatArrayOf(3.5f, 3.5f), 0f)
    }
    private val rayMinorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
        color = Colors.FRUSTUM_RAY_SOFT
        pathEffect = DashPathEffect(floatArrayOf(2.5f, 3.0f), 0f)
    }
    private val activeRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
        pathEffect = DashPathEffect(floatArrayOf(2.0f, 2.0f), 0f)
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f
        color = Colors.SIGNAL_ORANGE
        pathEffect = DashPathEffect(floatArrayOf(2.5f, 2.5f), 0f)
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        strokeCap = Paint.Cap.ROUND
        color = Colors.FRUSTUM_RAIL
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        strokeCap = Paint.Cap.ROUND
    }
    private val axisLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Colors.FRUSTUM_LABEL
        textSize = 10.5f
        typeface = Type.SANS_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val eyeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Colors.CARD_BG
    }
    private val eyeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeJoin = Paint.Join.ROUND
        color = Colors.CHARCOAL
    }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val planeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val planeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.1f
        strokeJoin = Paint.Join.ROUND
    }
    private val glowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        strokeCap = Paint.Cap.ROUND
    }

    private val throttleRunnable = object : Runnable {
        override fun run() {
            if (!currentUi.enabled || !dragController.isDragging) return
            val now = SystemClock.uptimeMillis()
            val writes = dragController.pollThrottled(now)
            if (writes.isNotEmpty()) {
                onDisplayCommit?.invoke(
                    writes,
                    effectiveDistanceOrNull(),
                    effectiveHeightOrNull(),
                    false,
                )
            }
            if (dragController.isDragging) {
                val delay = dragController.remainingThrottleMs(now)
                    .coerceAtLeast(OpticsDragController.DEFAULT_THROTTLE_MS)
                mainHandler.postDelayed(this, delay)
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        buildEyePath()
    }

    val previewDistance: Int? get() = effectiveDistanceOrNull()
    val previewHeight: Int? get() = effectiveHeightOrNull()

    fun render(ui: OpticsUi) {
        currentUi = ui
        ui.distance?.let { lastKnownDistance = it.coerceIn(OpticalFrustumMath.MIN_LEVEL, OpticalFrustumMath.MAX_LEVEL) }
        ui.height?.let { lastKnownHeight = it.coerceIn(OpticalFrustumMath.MIN_LEVEL, OpticalFrustumMath.MAX_LEVEL) }
        if (!ui.enabled && dragController.isDragging) {
            cancelDrag()
        }
        if (!dragController.isDragging) {
            val targetDist = (if (ui.enabled) ui.distance ?: lastKnownDistance else lastKnownDistance).toFloat()
            val targetHgt = (if (ui.enabled) ui.height ?: lastKnownHeight else lastKnownHeight).toFloat()
            if (!hasRenderedOnce) {
                hasRenderedOnce = true
                visualDistance = targetDist
                visualHeight = targetHgt
            } else {
                glideVisualTo(targetDist, targetHgt, durationMs = 220L)
            }
        }
        updateAccessibilityDescription()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val h = ((w.toLong() * OpticalFrustumMath.VIEW_HEIGHT.toLong()) /
            OpticalFrustumMath.VIEW_WIDTH.toLong())
            .toInt()
            .coerceAtLeast(1)
        setMeasuredDimension(w, h)
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        glideAnimator?.cancel()
        grabAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!currentUi.enabled) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                onDisabledInteraction?.invoke()
                performClick()
            }
            return true
        }
        if (width <= 0 || height <= 0) return false

        val logicalX = (event.x / width.toFloat()) * OpticalFrustumMath.VIEW_WIDTH
        val logicalY = (event.y / height.toFloat()) * OpticalFrustumMath.VIEW_HEIGHT
        val now = SystemClock.uptimeMillis()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val proj = currentProjection()
                val target = OpticalFrustumMath.hitTest(logicalX, logicalY, proj)
                if (target == DragTarget.NONE) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                mainHandler.removeCallbacks(throttleRunnable)
                glideAnimator?.cancel()
                val delay = dragController.onDown(target, logicalX, logicalY, now)
                if (delay != null) {
                    mainHandler.postDelayed(throttleRunnable, delay)
                }
                lastGrabbedTarget = target
                updateContinuousVisual(target, logicalX, logicalY)
                lastHapticDist = dragController.draggingDistance
                lastHapticHgt = dragController.draggingHeight
                TactileMotion.performDetentTick(this)
                animateGrab(true)
                notifyPreview()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragController.isDragging) return false
                val writes = dragController.onMove(logicalX, logicalY, now)
                updateContinuousVisual(dragController.activeTarget, logicalX, logicalY)
                val nextD = dragController.draggingDistance
                val nextH = dragController.draggingHeight
                if (nextD != lastHapticDist || nextH != lastHapticHgt) {
                    lastHapticDist = nextD
                    lastHapticHgt = nextH
                    TactileMotion.performDetentTick(this)
                }
                notifyPreview()
                invalidate()
                if (writes.isNotEmpty()) {
                    onDisplayCommit?.invoke(
                        writes,
                        effectiveDistanceOrNull(),
                        effectiveHeightOrNull(),
                        false,
                    )
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dragController.isDragging) return false
                parent?.requestDisallowInterceptTouchEvent(false)
                mainHandler.removeCallbacks(throttleRunnable)
                val commit = dragController.onUp()
                lastHapticDist = null
                lastHapticHgt = null
                animateGrab(false)
                if (commit != null) {
                    val finalDist = commit.distance ?: currentUi.distance
                    val finalHgt = commit.height ?: currentUi.height
                    finalDist?.let { lastKnownDistance = it }
                    finalHgt?.let { lastKnownHeight = it }
                    currentUi = currentUi.copy(
                        distance = finalDist,
                        height = finalHgt,
                        distanceText = finalDist?.toString()?.padStart(2, '0') ?: "--",
                        heightText = finalHgt?.toString()?.padStart(2, '0') ?: "--",
                    )
                    glideVisualTo(
                        targetDist = (finalDist ?: lastKnownDistance).toFloat(),
                        targetHgt = (finalHgt ?: lastKnownHeight).toFloat(),
                        durationMs = 175L,
                    )
                    notifyPreview()
                    invalidate()
                    onDisplayCommit?.invoke(commit.writes, finalDist, finalHgt, true)
                }
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (dragController.isDragging) {
                    cancelDrag()
                    glideVisualTo(
                        targetDist = (currentUi.distance ?: lastKnownDistance).toFloat(),
                        targetHgt = (currentUi.height ?: lastKnownHeight).toFloat(),
                        durationMs = 180L,
                    )
                    notifyPreview()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val ready = currentUi.enabled
        val proj = currentProjection()

        val save = canvas.save()
        canvas.scale(w / OpticalFrustumMath.VIEW_WIDTH, h / OpticalFrustumMath.VIEW_HEIGHT)

        // 1. 浅槽圆角舞台 + 点阵底纹
        stageRect.set(0f, 0f, OpticalFrustumMath.VIEW_WIDTH, OpticalFrustumMath.VIEW_HEIGHT)
        clipPath.reset()
        clipPath.addRoundRect(stageRect, STAGE_CORNER_RADIUS, STAGE_CORNER_RADIUS, Path.Direction.CW)

        val clipSave = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(stageRect, stageFillPaint)
        drawDotGrid(canvas)

        // 2. 四条视锥透视边界射线
        val ex = OpticalFrustumMath.EX
        val ey = OpticalFrustumMath.EY
        canvas.drawLine(ex, ey, OpticalFrustumMath.topBackRayEnd.x, OpticalFrustumMath.topBackRayEnd.y, rayMajorPaint)
        canvas.drawLine(ex, ey, OpticalFrustumMath.topFrontRayEnd.x, OpticalFrustumMath.topFrontRayEnd.y, rayMajorPaint)
        canvas.drawLine(ex, ey, OpticalFrustumMath.botBackRayEnd.x, OpticalFrustumMath.botBackRayEnd.y, rayMinorPaint)
        canvas.drawLine(ex, ey, OpticalFrustumMath.botFrontRayEnd.x, OpticalFrustumMath.botFrontRayEnd.y, rayMajorPaint)

        // 3. 当前虚像屏连接射线与信号橙辅助投影线
        activeRayPaint.color = if (ready) 0x381A1E22 else 0x1A1A1E22
        canvas.drawLine(ex, ey, proj.topRight.x, proj.topRight.y, activeRayPaint)
        activeRayPaint.color = if (ready) 0x291A1E22 else 0x141A1E22
        canvas.drawLine(ex, ey, proj.bottomRight.x, proj.bottomRight.y, activeRayPaint)

        guidePaint.alpha = if (ready) 153 else 51
        canvas.drawLine(proj.guideVStart.x, proj.guideVStart.y, proj.guideVEnd.x, proj.guideVEnd.y, guidePaint)
        guidePaint.alpha = if (ready) 133 else 51
        canvas.drawLine(proj.guideHStart.x, proj.guideHStart.y, proj.guideHEnd.x, proj.guideHEnd.y, guidePaint)

        // 4. 左侧眼球图标
        drawEye(canvas, ready)

        // 5. 底部视距轨（近—远，11 档刻度）
        drawDistanceRail(canvas)

        // 6. 右侧高度轨（高—低，11 档刻度）
        drawHeightRail(canvas)

        // 7. 倾斜透视虚像屏
        drawVirtualPlane(canvas, proj, ready)

        // 8. 双轨实体滑块拇指（拖动对应轴时柔和放大并浮现橙色光环）
        val distActive = grabProgress * if (lastGrabbedTarget == DragTarget.DISTANCE_RAIL ||
            lastGrabbedTarget == DragTarget.VIRTUAL_PLANE
        ) 1f else 0f
        val hgtActive = grabProgress * if (lastGrabbedTarget == DragTarget.HEIGHT_RAIL ||
            lastGrabbedTarget == DragTarget.VIRTUAL_PLANE
        ) 1f else 0f
        drawThumb(canvas, proj.thumbDist.x, proj.thumbDist.y, ready, distActive)
        drawThumb(canvas, proj.thumbHgt.x, proj.thumbHgt.y, ready, hgtActive)

        canvas.restoreToCount(clipSave)

        // 9. 舞台外描边
        borderRect.set(0.5f, 0.5f, OpticalFrustumMath.VIEW_WIDTH - 0.5f, OpticalFrustumMath.VIEW_HEIGHT - 0.5f)
        canvas.drawRoundRect(borderRect, STAGE_CORNER_RADIUS, STAGE_CORNER_RADIUS, stageBorderPaint)

        canvas.restoreToCount(save)
    }

    private fun buildEyePath() {
        eyePath.reset()
        eyePath.moveTo(-12f, 0f)
        eyePath.cubicTo(-7.5f, -7f, 7.5f, -7f, 12f, 0f)
        eyePath.cubicTo(7.5f, 7f, -7.5f, 7f, -12f, 0f)
        eyePath.close()
    }

    private fun drawDotGrid(canvas: Canvas) {
        var y = 8f
        while (y < OpticalFrustumMath.VIEW_HEIGHT) {
            var x = 8f
            while (x < OpticalFrustumMath.VIEW_WIDTH) {
                canvas.drawCircle(x, y, 1.0f, dotGridPaint)
                x += 15f
            }
            y += 15f
        }
    }

    private fun drawEye(canvas: Canvas, ready: Boolean) {
        canvas.save()
        canvas.translate(OpticalFrustumMath.EX, OpticalFrustumMath.EY)
        eyeStrokePaint.color = if (ready) Colors.CHARCOAL else Colors.FRUSTUM_DISABLED_STROKE
        canvas.drawPath(eyePath, eyeFillPaint)
        canvas.drawPath(eyePath, eyeStrokePaint)
        solidPaint.color = if (ready) Colors.CHARCOAL else Colors.FRUSTUM_DISABLED_STROKE
        canvas.drawCircle(0f, 0f, 3.6f, solidPaint)
        solidPaint.color = if (ready) Colors.WAVEGUIDE_GREEN else Colors.FRUSTUM_DISABLED_DOT
        canvas.drawCircle(1f, -1f, 1.1f, solidPaint)
        canvas.restore()
    }

    private fun drawDistanceRail(canvas: Canvas) {
        val y = OpticalFrustumMath.DIST_Y
        canvas.drawLine(OpticalFrustumMath.DIST_X0, y, OpticalFrustumMath.DIST_X1, y, railPaint)
        for (i in OpticalFrustumMath.MIN_LEVEL..OpticalFrustumMath.MAX_LEVEL) {
            val tx = OpticalFrustumMath.DIST_X0 +
                (i / 10f) * (OpticalFrustumMath.DIST_X1 - OpticalFrustumMath.DIST_X0)
            val major = i % 5 == 0
            val half = if (major) 5.5f else 3.5f
            tickPaint.color = if (major) Colors.FRUSTUM_TICK_MAJOR else Colors.FRUSTUM_TICK_MINOR
            canvas.drawLine(tx, y - half, tx, y + half, tickPaint)
        }
        canvas.drawText("近", OpticalFrustumMath.DIST_X0 - 16f, y + 4f, axisLabelPaint)
        canvas.drawText("远", OpticalFrustumMath.DIST_X1 + 16f, y + 4f, axisLabelPaint)
    }

    private fun drawHeightRail(canvas: Canvas) {
        val x = OpticalFrustumMath.HGT_X
        canvas.drawLine(x, OpticalFrustumMath.HGT_Y0, x, OpticalFrustumMath.HGT_Y1, railPaint)
        for (i in OpticalFrustumMath.MIN_LEVEL..OpticalFrustumMath.MAX_LEVEL) {
            val ty = OpticalFrustumMath.HGT_Y0 -
                (i / 10f) * (OpticalFrustumMath.HGT_Y0 - OpticalFrustumMath.HGT_Y1)
            val major = i % 5 == 0
            val half = if (major) 5.5f else 3.5f
            tickPaint.color = if (major) Colors.FRUSTUM_TICK_MAJOR else Colors.FRUSTUM_TICK_MINOR
            canvas.drawLine(x - half, ty, x + half, ty, tickPaint)
        }
        canvas.drawText("高", x, OpticalFrustumMath.HGT_Y1 - 11f, axisLabelPaint)
        canvas.drawText("低", x, OpticalFrustumMath.HGT_Y0 + 21f, axisLabelPaint)
    }

    private fun drawVirtualPlane(canvas: Canvas, proj: OpticalFrustumMath.Projection, ready: Boolean) {
        planePath.reset()
        planePath.moveTo(proj.topLeft.x, proj.topLeft.y)
        planePath.lineTo(proj.topRight.x, proj.topRight.y)
        planePath.lineTo(proj.bottomRight.x, proj.bottomRight.y)
        planePath.lineTo(proj.bottomLeft.x, proj.bottomLeft.y)
        planePath.close()

        planeFillPaint.color = if (ready) {
            TactileMotion.lerpColor(Colors.OCHRE_FILL_TRANSLUCENT, 0x78E8A828, grabProgress)
        } else {
            Colors.FRUSTUM_DISABLED_FILL
        }
        planeStrokePaint.color = if (ready) {
            TactileMotion.lerpColor(Colors.CHARCOAL, Colors.SIGNAL_ORANGE, grabProgress * 0.45f)
        } else {
            Colors.FRUSTUM_DISABLED_STROKE
        }
        planeStrokePaint.strokeWidth = 2.1f + 0.5f * grabProgress
        canvas.drawPath(planePath, planeFillPaint)
        canvas.drawPath(planePath, planeStrokePaint)

        glowLinePaint.color = if (ready) 0x8C1A1E22.toInt() else 0x669C968C
        canvas.drawLine(
            proj.glowLine1Start.x,
            proj.glowLine1Start.y,
            proj.glowLine1End.x,
            proj.glowLine1End.y,
            glowLinePaint,
        )
        canvas.drawLine(
            proj.glowLine2Start.x,
            proj.glowLine2Start.y,
            proj.glowLine2End.x,
            proj.glowLine2End.y,
            glowLinePaint,
        )
    }

    private fun drawThumb(canvas: Canvas, cx: Float, cy: Float, ready: Boolean, activeWeight: Float) {
        if (ready && activeWeight > 0.02f) {
            val haloAlpha = (0x3D * activeWeight).roundToInt().coerceIn(0, 96)
            solidPaint.color = (haloAlpha shl 24) or (Colors.SIGNAL_ORANGE and 0x00FFFFFF)
            canvas.drawCircle(cx, cy, 11.5f + 3.0f * activeWeight, solidPaint)
        }
        val outerR = 9f + 1.8f * activeWeight
        val innerR = 4.2f + 0.8f * activeWeight
        solidPaint.color = if (ready) Colors.CHARCOAL else 0xFF7C776E.toInt()
        canvas.drawCircle(cx, cy, outerR, solidPaint)
        solidPaint.color = if (ready) Colors.SIGNAL_ORANGE else Colors.FRUSTUM_DISABLED_DOT
        canvas.drawCircle(cx, cy, innerR, solidPaint)
    }

    private fun currentProjection(): OpticalFrustumMath.Projection {
        return OpticalFrustumMath.projectContinuous(visualDistance, visualHeight)
    }

    private fun updateContinuousVisual(target: DragTarget, logicalX: Float, logicalY: Float) {
        when (target) {
            DragTarget.DISTANCE_RAIL -> {
                visualDistance = OpticalFrustumMath.continuousDistanceFromRailX(logicalX)
            }

            DragTarget.HEIGHT_RAIL -> {
                visualHeight = OpticalFrustumMath.continuousHeightFromRailY(logicalY)
            }

            DragTarget.VIRTUAL_PLANE -> {
                val cont = OpticalFrustumMath.continuousLevelsFromPlanePoint(logicalX, logicalY)
                visualDistance = cont.distance
                visualHeight = cont.height
            }

            DragTarget.NONE -> Unit
        }
    }

    private fun glideVisualTo(targetDist: Float, targetHgt: Float, durationMs: Long) {
        if (glideAnimator?.isRunning == true &&
            abs(glideTargetDistance - targetDist) < 0.005f &&
            abs(glideTargetHeight - targetHgt) < 0.005f
        ) {
            return
        }
        val startD = visualDistance
        val startH = visualHeight
        glideTargetDistance = targetDist
        glideTargetHeight = targetHgt
        if (abs(startD - targetDist) < 0.005f && abs(startH - targetHgt) < 0.005f) {
            visualDistance = targetDist
            visualHeight = targetHgt
            return
        }
        glideAnimator?.cancel()
        if (!TactileMotion.animationsEnabled()) {
            visualDistance = targetDist
            visualHeight = targetHgt
            invalidate()
            return
        }
        glideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = TactileMotion.EASE_OUT_EXPO
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                visualDistance = TactileMotion.lerpFloat(startD, targetDist, t)
                visualHeight = TactileMotion.lerpFloat(startH, targetHgt, t)
                invalidate()
            }
            start()
        }
    }

    private fun animateGrab(active: Boolean) {
        val target = if (active) 1f else 0f
        grabAnimator?.cancel()
        if (!TactileMotion.animationsEnabled()) {
            grabProgress = target
            invalidate()
            return
        }
        grabAnimator = ValueAnimator.ofFloat(grabProgress, target).apply {
            duration = if (active) 120L else 190L
            interpolator = TactileMotion.EASE_OUT_EXPO
            addUpdateListener { anim ->
                grabProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun effectiveDistanceOrNull(): Int? =
        if (!currentUi.enabled) null else dragController.draggingDistance ?: currentUi.distance

    private fun effectiveHeightOrNull(): Int? =
        if (!currentUi.enabled) null else dragController.draggingHeight ?: currentUi.height

    private fun notifyPreview() {
        updateAccessibilityDescription()
        onPreviewChanged?.invoke(effectiveDistanceOrNull(), effectiveHeightOrNull())
    }

    private fun updateAccessibilityDescription() {
        val d = effectiveDistanceOrNull()?.toString()?.padStart(2, '0') ?: "--"
        val h = effectiveHeightOrNull()?.toString()?.padStart(2, '0') ?: "--"
        contentDescription = if (currentUi.enabled) {
            "2D 光路视场位置调节仪，视距 $d，高度 $h，可拖动滑轨或直接拖动虚像屏"
        } else {
            "2D 光路视场位置调节仪，未连接"
        }
    }

    private fun cancelDrag() {
        mainHandler.removeCallbacks(throttleRunnable)
        dragController.cancel()
        lastHapticDist = null
        lastHapticHgt = null
        animateGrab(false)
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private companion object {
        const val STAGE_CORNER_RADIUS = 13f
        const val DEFAULT_PREVIEW_DISTANCE = 4
        const val DEFAULT_PREVIEW_HEIGHT = 3
    }
}

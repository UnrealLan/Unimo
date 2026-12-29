package io.github.yingdu.ui.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import io.github.yingdu.appcore.Hud2bppDecoder
import io.github.yingdu.appcore.HudPreview
import io.github.yingdu.ui.state.LinkVisualState
import io.github.yingdu.ui.state.UnimoUiState
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import kotlin.math.roundToInt

/**
 * 严格锁定 452:170 比例的波导绿光 HUD 镜像视窗：
 * - 支持 2bpp 像素镜像（452×170 ARGB 位图复用零抖动）与文字三段式波导渲染双模切换；
 * - 叠加 3dp 微像素波导网纹与圆角发光边框；
 * - 仅在投屏中或重连中右上角浮现极简 `× 退出` / `× 取消重发` 微胶囊。
 */
class HudWaveguideView(context: Context) : FrameLayout(context) {

    var onQuitClick: (() -> Unit)? = null

    private val surface = WaveguideSurfaceView(context)
    private val quitPill = TextView(context)

    init {
        addView(surface, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        quitPill.apply {
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_MICRO_SP)
            setTextColor(Colors.HUD_QUIT_TEXT)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(context, 8f), dp(context, 2f), dp(context, 8f), dp(context, 2f))
            minHeight = dp(context, 22f)
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.HUD_QUIT_BG,
                radiusDp = Dimens.PILL_RADIUS_DP,
                strokeColor = Colors.HUD_QUIT_BORDER,
                strokeDp = 1f,
            )
            visibility = GONE
            setOnClickListener { onQuitClick?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.94f)
        }
        addView(
            quitPill,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(context, 7f)
                marginEnd = dp(context, 7f)
            },
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val height = ((width.toLong() * Hud2bppDecoder.HEIGHT) / Hud2bppDecoder.WIDTH)
            .toInt()
            .coerceAtLeast(1)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }

    fun render(ui: UnimoUiState, preview: HudPreview, activeTitle: String?) {
        quitPill.text = ui.hudQuit.label
        quitPill.contentDescription = if (ui.hudQuit.isCancelResend) "取消重发" else "退出眼镜显示"
        TactileMotion.animatePillVisibility(quitPill, ui.hudQuit.visible)
        surface.update(ui, preview, activeTitle)
    }

    override fun onDetachedFromWindow() {
        surface.stopAnimators()
        super.onDetachedFromWindow()
    }

    private class WaveguideSurfaceView(context: Context) : View(context) {
        private var uiState: UnimoUiState? = null
        private var currentPreview: HudPreview = HudPreview.Idle
        private var activeTitle: String? = null

        private var mirrorBitmap: Bitmap? = null
        private var decodedPixels: IntArray? = null
        private var lastDecodedBytes: ByteArray? = null

        private var litInitialized = false
        private var targetLit = false
        private var litProgress = 0f
        private var contentAlpha = 1f
        private var lastContentKey: String? = null
        private var litAnimator: ValueAnimator? = null
        private var contentAnimator: ValueAnimator? = null

        private val clipPath = Path()
        private val boundsRect = RectF()
        private val borderRect = RectF()
        private val bitmapSrc = Rect(0, 0, Hud2bppDecoder.WIDTH, Hud2bppDecoder.HEIGHT)
        private val bitmapDst = RectF()

        private var litLinearShader: LinearGradient? = null
        private var litRadialShader: RadialGradient? = null

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = false
            isDither = false
        }
        private val meshPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(context, 1f)
            pathEffect = DashPathEffect(floatArrayOf(dpF(context, 3f), dpF(context, 3f)), 0f)
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(context, 1f)
        }
        private val topPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Type.MONO_BOLD
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                Type.MONO_TINY_SP,
                resources.displayMetrics,
            )
        }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Type.MONO_BOLD
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                Type.HUD_TITLE_SP,
                resources.displayMetrics,
            )
        }
        private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Type.MONO_REGULAR
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                Type.MONO_BADGE_SP,
                resources.displayMetrics,
            )
        }
        private val footPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Type.MONO_REGULAR
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                Type.MONO_MICRO_SP,
                resources.displayMetrics,
            )
        }

        fun update(ui: UnimoUiState, preview: HudPreview, title: String?) {
            uiState = ui
            activeTitle = title
            if (preview is HudPreview.Image2bpp && ui.top.linkState == LinkVisualState.READY && !ui.keys.isScreenOff) {
                decodeBitmapIfNeeded(preview.packed2bpp)
            }
            currentPreview = preview

            val ready = ui.top.linkState == LinkVisualState.READY
            val screenOff = ui.keys.isScreenOff
            val hasActive = preview !is HudPreview.Idle || title != null
            val isLit = ready && !screenOff && hasActive
            val nextContentKey = "${ui.top.linkState}|$screenOff|${preview::class.simpleName}|$title"

            if (!litInitialized) {
                litInitialized = true
                targetLit = isLit
                litProgress = if (isLit) 1f else 0f
                lastContentKey = nextContentKey
                invalidate()
                return
            }

            if (targetLit != isLit) {
                targetLit = isLit
                litAnimator?.cancel()
                val dest = if (isLit) 1f else 0f
                if (!TactileMotion.animationsEnabled()) {
                    litProgress = dest
                } else {
                    litAnimator = ValueAnimator.ofFloat(litProgress, dest).apply {
                        duration = 240L
                        interpolator = TactileMotion.EASE_OUT_EXPO
                        addUpdateListener { anim ->
                            litProgress = anim.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }

            if (lastContentKey != nextContentKey) {
                lastContentKey = nextContentKey
                contentAnimator?.cancel()
                if (!TactileMotion.animationsEnabled()) {
                    contentAlpha = 1f
                } else {
                    contentAlpha = 0.25f
                    contentAnimator = ValueAnimator.ofFloat(0.25f, 1f).apply {
                        duration = 190L
                        interpolator = TactileMotion.EASE_OUT_EXPO
                        addUpdateListener { anim ->
                            contentAlpha = anim.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }
            invalidate()
        }

        fun stopAnimators() {
            litAnimator?.cancel()
            contentAnimator?.cancel()
        }

        private fun decodeBitmapIfNeeded(bytes: ByteArray) {
            if (bytes.size != Hud2bppDecoder.EXPECTED_BYTES) return
            val existing = lastDecodedBytes
            if (existing != null && existing.contentEquals(bytes) && mirrorBitmap != null) return
            val pixels = decodedPixels ?: IntArray(Hud2bppDecoder.PIXEL_COUNT).also { decodedPixels = it }
            val bmp = mirrorBitmap ?: Bitmap.createBitmap(
                Hud2bppDecoder.WIDTH,
                Hud2bppDecoder.HEIGHT,
                Bitmap.Config.ARGB_8888,
            ).also { mirrorBitmap = it }
            Hud2bppDecoder.decodeInto(bytes, pixels)
            bmp.setPixels(pixels, 0, Hud2bppDecoder.WIDTH, 0, 0, Hud2bppDecoder.WIDTH, Hud2bppDecoder.HEIGHT)
            lastDecodedBytes = bytes.copyOf()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val radius = dpF(context, Dimens.HUD_RADIUS_DP)
            boundsRect.set(0f, 0f, w.toFloat(), h.toFloat())
            val halfStroke = borderPaint.strokeWidth / 2f
            borderRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
            bitmapDst.set(0f, 0f, w.toFloat(), h.toFloat())
            clipPath.reset()
            clipPath.addRoundRect(boundsRect, radius, radius, Path.Direction.CW)

            if (w > 0 && h > 0) {
                litLinearShader = LinearGradient(
                    0f,
                    0f,
                    0f,
                    h.toFloat(),
                    Colors.HUD_BG_TOP,
                    Colors.HUD_BG_BOTTOM,
                    Shader.TileMode.CLAMP,
                )
                litRadialShader = RadialGradient(
                    w * 0.5f,
                    h * 0.45f,
                    maxOf(w, h) * 0.62f,
                    0x1A2DFF91,
                    0x00000000,
                    Shader.TileMode.CLAMP,
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val ui = uiState ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val ready = ui.top.linkState == LinkVisualState.READY
            val screenOff = ui.keys.isScreenOff
            val hasActive = currentPreview !is HudPreview.Idle || activeTitle != null
            val isLit = ready && !screenOff && hasActive
            val preview = currentPreview
            val showBitmap = isLit &&
                preview is HudPreview.Image2bpp &&
                preview.packed2bpp.size == Hud2bppDecoder.EXPECTED_BYTES &&
                mirrorBitmap != null

            val save = canvas.save()
            canvas.clipPath(clipPath)

            // 1. 背景层（支持微光机平缓点亮/熄灭渐变）
            bgPaint.shader = null
            bgPaint.color = Colors.HUD_BG_OFF
            canvas.drawRect(boundsRect, bgPaint)
            if (litProgress > 0.01f) {
                val litAlpha = (litProgress * 255f).roundToInt().coerceIn(0, 255)
                bgPaint.shader = litLinearShader
                bgPaint.alpha = litAlpha
                canvas.drawRect(boundsRect, bgPaint)
                bgPaint.shader = null
                bgPaint.alpha = 255
                glowBgPaint.shader = litRadialShader
                glowBgPaint.alpha = litAlpha
                canvas.drawRect(boundsRect, glowBgPaint)
                glowBgPaint.shader = null
                glowBgPaint.alpha = 255
            }

            // 2. 内容层：2bpp 真实像素镜像 或 文字/状态三段式布局
            if (showBitmap) {
                val bmp = mirrorBitmap
                if (bmp != null && !bmp.isRecycled) {
                    bitmapPaint.alpha = (contentAlpha * 255f).roundToInt().coerceIn(0, 255)
                    canvas.drawBitmap(bmp, bitmapSrc, bitmapDst, bitmapPaint)
                    bitmapPaint.alpha = 255
                }
            } else {
                val textSave = if (contentAlpha < 0.99f) {
                    canvas.saveLayerAlpha(boundsRect, (contentAlpha * 255f).roundToInt().coerceIn(0, 255))
                } else {
                    canvas.save()
                }
                drawTextMode(canvas, w, h, ui, isLit)
                canvas.restoreToCount(textSave)
            }

            // 3. 微像素波导网纹
            drawWaveguideMesh(canvas, w, h, isLit)

            canvas.restoreToCount(save)

            // 4. 外描边（随光机点亮进度丝滑过渡）
            val radius = dpF(context, Dimens.HUD_RADIUS_DP)
            borderPaint.color = TactileMotion.lerpColor(Colors.HUD_BORDER_OFF, Colors.HUD_BORDER_ON, litProgress)
            canvas.drawRoundRect(borderRect, radius, radius, borderPaint)
        }

        private fun drawTextMode(canvas: Canvas, w: Float, h: Float, ui: UnimoUiState, isLit: Boolean) {
            val padH = dpF(context, 12f)
            val padV = dpF(context, 9f)
            val ready = ui.top.linkState == LinkVisualState.READY
            val screenOff = ui.keys.isScreenOff

            val topLeft: String
            val topRight: String
            val centerTitle: String
            val centerSub: String?
            val footLeft: String
            val footRight: String

            if (!ready) {
                topLeft = when (ui.top.linkState) {
                    LinkVisualState.RETRYING -> ui.top.statusLabel.replace("R#", "RETRY #")
                    LinkVisualState.CONNECTING -> "LINKING"
                    LinkVisualState.DISCONNECTING -> "CLOSING"
                    else -> "OFFLINE"
                }
                topRight = ""
                centerTitle = when (ui.top.linkState) {
                    LinkVisualState.RETRYING -> "重连中…"
                    LinkVisualState.CONNECTING -> "${ui.top.stageLabel}…"
                    LinkVisualState.DISCONNECTING -> "正在断开…"
                    else -> "未连接"
                }
                centerSub = null
                footLeft = when (ui.top.linkState) {
                    LinkVisualState.RETRYING -> "等待链路恢复"
                    LinkVisualState.CONNECTING -> "请保持眼镜靠近手机"
                    else -> "点胶囊选经典蓝牙"
                }
                footRight = "—"
            } else if (screenOff) {
                topLeft = "SLEEP"
                topRight = "BT ON"
                centerTitle = "已息屏"
                centerSub = null
                footLeft = "DISPLAY_OFF"
                footRight = "BRI ${ui.brightness.detailText}"
            } else {
                val preview = currentPreview
                if (preview is HudPreview.Text) {
                    topLeft = preview.title
                    topRight = "" // 预留右上角给 `× 退出` 胶囊
                    centerTitle = preview.body
                    centerSub = preview.status
                    footLeft = preview.page.name
                    footRight = buildReadyFootRight(ui)
                } else {
                    topLeft = activeTitle ?: "HOME"
                    topRight = if (ui.hudQuit.visible) "" else if (ui.keys.mic.lit) "● MIC" else ""
                    centerTitle = if (activeTitle != null) "加载中…" else "待机"
                    centerSub = null
                    footLeft = when (ui.keys.autoBrightness.rawValue) {
                        true -> "AUTO BRI"
                        false -> "MANUAL BRI"
                        null -> "BRI —"
                    }
                    footRight = buildReadyFootRight(ui)
                }
            }

            // 顶部栏文字与虚线
            topPaint.color = if (isLit) Colors.HUD_TOP_GREEN else 0xFF556470.toInt()
            val topFm = topPaint.fontMetrics
            val topBaseline = padV - topFm.top
            canvas.drawText(topLeft, padH, topBaseline, topPaint)
            if (topRight.isNotEmpty()) {
                val rw = topPaint.measureText(topRight)
                canvas.drawText(topRight, w - padH - rw, topBaseline, topPaint)
            }
            val dividerY = topBaseline + topFm.bottom + dpF(context, 3f)
            dashPaint.color = if (isLit) 0x594DFF9E else 0x1FFFFFFF
            canvas.drawLine(padH, dividerY, w - padH, dividerY, dashPaint)

            // 底部栏文字
            footPaint.color = if (isLit) Colors.HUD_FOOT_GREEN else 0xFF43535E.toInt()
            val footFm = footPaint.fontMetrics
            val footBaseline = h - padV - footFm.bottom
            canvas.drawText(footLeft, padH, footBaseline, footPaint)
            val frWidth = footPaint.measureText(footRight)
            canvas.drawText(footRight, w - padH - frWidth, footBaseline, footPaint)

            // 中央正文（垂直居中于顶线与底线之间）
            val centerTop = dividerY + dpF(context, 4f)
            val centerBottom = footBaseline + footFm.top - dpF(context, 4f)
            val availW = (w - padH * 2f).toInt().coerceAtLeast(1)

            titlePaint.color = if (isLit) Colors.WAVEGUIDE_GREEN_BRIGHT else Colors.HUD_TEXT_OFF
            if (isLit) {
                titlePaint.setShadowLayer(dpF(context, 5f), 0f, 0f, 0x594DFF9E)
            } else {
                titlePaint.clearShadowLayer()
            }

            val titleLayout = StaticLayout.Builder.obtain(centerTitle, 0, centerTitle.length, titlePaint, availW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .build()

            val subLayout = if (!centerSub.isNullOrBlank()) {
                subPaint.color = if (isLit) 0xFF2DD17C.toInt() else 0xFF4D5E6A.toInt()
                StaticLayout.Builder.obtain(centerSub, 0, centerSub.length, subPaint, availW)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(1)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .build()
            } else {
                null
            }

            val subGap = if (subLayout != null) dpF(context, 3f) else 0f
            val totalCenterH = titleLayout.height + subGap + (subLayout?.height ?: 0)
            val startY = centerTop + ((centerBottom - centerTop) - totalCenterH) / 2f

            canvas.save()
            canvas.translate(padH, startY)
            titleLayout.draw(canvas)
            if (subLayout != null) {
                canvas.translate(0f, titleLayout.height + subGap)
                subLayout.draw(canvas)
            }
            canvas.restore()
            titlePaint.clearShadowLayer()
        }

        private fun buildReadyFootRight(ui: UnimoUiState): String {
            val parts = mutableListOf<String>()
            if (ui.keys.mic.lit) parts.add("● MIC")
            parts.add("BRI ${ui.brightness.detailText}")
            if (ui.optics.height != null || ui.optics.distance != null) {
                val hStr = ui.optics.height?.toString() ?: "—"
                val dStr = ui.optics.distance?.toString() ?: "—"
                parts.add("H$hStr D$dStr")
            }
            return parts.joinToString(" · ")
        }

        private fun drawWaveguideMesh(canvas: Canvas, w: Float, h: Float, isLit: Boolean) {
            val step = dpF(context, 3f).coerceAtLeast(2f)
            meshPaint.color = if (isLit) 0x0B4DFF9E else 0x044DFF9E
            var y = step
            while (y < h) {
                canvas.drawLine(0f, y, w, y, meshPaint)
                y += step
            }
            meshPaint.color = if (isLit) 0x084DFF9E else 0x034DFF9E
            var x = step
            while (x < w) {
                canvas.drawLine(x, 0f, x, h, meshPaint)
                x += step
            }
        }
    }
}

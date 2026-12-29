package io.github.yingdu.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.ui.state.LinkVisualState
import io.github.yingdu.ui.state.TopStatusUi
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion

/**
 * V12 独立「眼镜设置 › 关于眼镜」全屏子页（严格无 HUD 预览）：
 * - 设备名称（已脱敏剔除 MAC 地址）、固件版本、电量与充电态、链路/TWS 状态；
 * - 蓝牙权限与保活通知双列状态切换卡；
 * - 底部「忘记本地记忆设备」操作键。
 */
class AboutGlassesScreen(context: Context) : LinearLayout(context) {

    var onBack: (() -> Unit)? = null
    var onBluetoothPermissionClick: (() -> Unit)? = null
    var onNotificationPermissionClick: (() -> Unit)? = null
    var onForgetDevice: (() -> Unit)? = null

    private val deviceValue: TextView
    private val firmwareValue: TextView
    private val batteryValue: TextView
    private val linkValue: TextView
    private val btPermCard: PermissionSwitchCard
    private val notifyPermCard: PermissionSwitchCard

    init {
        orientation = VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)

        addView(
            buildSubPageHeader(
                context = context,
                title = "关于眼镜",
                onBack = { onBack?.invoke() },
            ),
            LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(context, 14f), dp(context, 14f), dp(context, 14f), dp(context, 24f))
        }

        val gap = dp(context, 8f)
        val (devRow, devVal) = buildSpecItemRow(context, "设备名称", "未连接")
        val (fwRow, fwVal) = buildSpecItemRow(context, "固件版本", "—")
        val (batRow, batVal) = buildSpecItemRow(context, "电量与充电", "—")
        val (linkRow, lnkVal) = buildSpecItemRow(context, "链路状态", "已断开")
        deviceValue = devVal
        firmwareValue = fwVal
        batteryValue = batVal
        linkValue = lnkVal

        body.addView(devRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = gap })
        body.addView(fwRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = gap })
        body.addView(batRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = gap })
        body.addView(linkRow, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(context, 14f) })

        // 双列权限状态卡
        val permGrid = LinearLayout(context).apply {
            orientation = HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        btPermCard = PermissionSwitchCard(context, "蓝牙权限").apply {
            setOnClickListener { onBluetoothPermissionClick?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.6f, pressScale = 0.972f)
        }
        notifyPermCard = PermissionSwitchCard(context, "保活通知").apply {
            setOnClickListener { onNotificationPermissionClick?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.6f, pressScale = 0.972f)
        }
        val permGap = dp(context, 9f)
        permGrid.addView(
            btPermCard,
            LayoutParams(0, dp(context, 48f), 1f).apply { marginEnd = permGap / 2 },
        )
        permGrid.addView(
            notifyPermCard,
            LayoutParams(0, dp(context, 48f), 1f).apply { marginStart = permGap / 2 },
        )
        body.addView(
            permGrid,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 14f)
            },
        )

        // 忘记本地记忆设备按钮
        val forgetBtn = TextView(context).apply {
            text = "忘记本地记忆设备"
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Colors.INK_BODY)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            background = IndustrialTheme.tactileButtonDrawable(
                context = context,
                fillColor = Colors.CARD_BG,
                shadowColor = Colors.CARD_SHADOW,
                radiusDp = Dimens.STAGE_RADIUS_DP,
                shadowOffsetDp = Dimens.SHADOW_CARD_DP,
                strokeColor = Colors.CARD_BORDER,
                strokeDp = Dimens.BORDER_DP,
                pressOffsetDp = 2f,
            )
            setPadding(0, 0, 0, dp(context, Dimens.SHADOW_CARD_DP))
            setOnClickListener { onForgetDevice?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.6f, pressScale = 0.982f)
        }
        body.addView(forgetBtn, LayoutParams(MATCH_PARENT, dp(context, 48f)))

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun render(
        top: TopStatusUi,
        bluetoothGranted: Boolean,
        notificationsEnabled: Boolean,
    ) {
        deviceValue.text = top.deviceDisplayName
        firmwareValue.text = top.firmwareText
        batteryValue.text = top.batteryDetailText
        linkValue.text = if (top.linkState == LinkVisualState.READY) {
            "BR/EDR · TWS 已互联"
        } else {
            top.linkDetailText
        }
        btPermCard.setGranted(bluetoothGranted)
        notifyPermCard.setGranted(notificationsEnabled)
    }

    private class PermissionSwitchCard(
        context: Context,
        private val label: String,
    ) : LinearLayout(context) {
        private val labelView = TextView(context)
        private val dotView = IndicatorDotView(context)
        private var lastGranted: Boolean? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true

            labelView.apply {
                text = label
                typeface = Type.SANS_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
                maxLines = 1
                includeFontPadding = false
            }
            addView(labelView, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(dotView, LayoutParams(dp(context, 14f), dp(context, 14f)))

            setGranted(false)
        }

        fun setGranted(granted: Boolean) {
            if (lastGranted == granted) return
            lastGranted = granted
            val shadowDp = Dimens.SHADOW_CARD_DP
            background = if (granted) {
                IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = Colors.CHARCOAL,
                    shadowColor = Colors.SIGNAL_ORANGE,
                    radiusDp = Dimens.STAGE_RADIUS_DP,
                    shadowOffsetDp = shadowDp,
                    strokeColor = Colors.CHARCOAL,
                    strokeDp = Dimens.BORDER_DP,
                    pressOffsetDp = 2f,
                )
            } else {
                IndustrialTheme.tactileButtonDrawable(
                    context = context,
                    fillColor = Colors.CARD_BG,
                    shadowColor = Colors.CARD_SHADOW,
                    radiusDp = Dimens.STAGE_RADIUS_DP,
                    shadowOffsetDp = shadowDp,
                    strokeColor = Colors.CARD_BORDER,
                    strokeDp = Dimens.BORDER_DP,
                    pressOffsetDp = 2f,
                )
            }
            setPadding(dp(context, 13f), 0, dp(context, 13f), dp(context, shadowDp))
            labelView.setTextColor(if (granted) Colors.INK_ON_DARK else Colors.INK_BODY)
            dotView.setActive(granted)
            contentDescription = "$label，${if (granted) "已开启" else "未开启，点按设置"}"
        }
    }

    private class IndicatorDotView(context: Context) : View(context) {
        private var active = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = dpF(context, 4f)
            if (active) {
                glowPaint.color = 0x5544FF97
                canvas.drawCircle(cx, cy, dpF(context, 6.2f), glowPaint)
                paint.color = Colors.WAVEGUIDE_GREEN
            } else {
                paint.color = Colors.SWITCH_DOT_OFF
            }
            canvas.drawCircle(cx, cy, r, paint)
        }
    }
}

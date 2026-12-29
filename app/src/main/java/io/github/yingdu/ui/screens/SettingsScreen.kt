package io.github.yingdu.ui.screens

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.SymbolIcon
import io.github.yingdu.ui.state.UnimoUiState
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.SystemIcon
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion

/**
 * V12 独立系统设置页（全屏无 HUD 预览）：
 * 三大分组：
 * 1. `应用设置`：由 `AppRegistry.configurableModules()` 动态驱动（首批自动出现 `清单`）
 * 2. `眼镜设置`：`视场位置`（实时摘要 `距 xx · 高 xx` 或 `—`）、`关于眼镜`（固件版本或 `—`）
 * 3. `关于应用`：`开源许可`（调 `Legal.show`）、`版本号`、`检查更新`（离线本地提示）、`日志`（条目数）
 * 底部：`停止服务并退出`（`shutdown()`）。
 */
class SettingsScreen(
    context: Context,
    private val versionName: String,
) : LinearLayout(context) {

    var onBack: (() -> Unit)? = null
    var onOpenAppConfig: ((AppModule) -> Unit)? = null
    var onOpenOptics: (() -> Unit)? = null
    var onOpenAboutGlasses: (() -> Unit)? = null
    var onOpenLegal: (() -> Unit)? = null
    var onCheckUpdate: (() -> Unit)? = null
    var onOpenLogs: (() -> Unit)? = null
    var onShutdownAndExit: (() -> Unit)? = null

    private val appSettingsGroup: LinearLayout
    private val opticsValueLabel: TextView
    private val firmwareValueLabel: TextView
    private val logCountLabel: TextView

    init {
        orientation = VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)

        addView(
            buildSubPageHeader(
                context = context,
                title = "系统设置",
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

        // 分组 1：应用设置（由 AppRegistry 动态填充）
        body.addView(buildSectionLabel(context, "应用设置"), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val (appCardFrame, appContent) = buildCardGroup(context)
        appSettingsGroup = appContent
        body.addView(
            appCardFrame,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 16f)
            },
        )

        // 分组 2：眼镜设置
        body.addView(buildSectionLabel(context, "眼镜设置"), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val (glassesCardFrame, glassesGroup) = buildCardGroup(context)
        val opticsRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.EYE),
            title = "视场位置",
            valueText = "—",
            showChevron = true,
            onClick = { onOpenOptics?.invoke() },
        )
        opticsValueLabel = opticsRow.valueView
        glassesGroup.addView(opticsRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        glassesGroup.addView(buildSoftDivider(context), LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)))
        val aboutRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.GLASSES),
            title = "关于眼镜",
            valueText = "—",
            showChevron = true,
            onClick = { onOpenAboutGlasses?.invoke() },
        )
        firmwareValueLabel = aboutRow.valueView
        glassesGroup.addView(aboutRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.addView(
            glassesCardFrame,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 16f)
            },
        )

        // 分组 3：关于应用
        body.addView(buildSectionLabel(context, "关于应用"), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val (appAboutCardFrame, appGroup) = buildCardGroup(context)
        val legalRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.DOCUMENT),
            title = "开源许可",
            valueText = "Apache 2.0",
            showChevron = true,
            onClick = { onOpenLegal?.invoke() },
        )
        appGroup.addView(legalRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        appGroup.addView(buildSoftDivider(context), LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)))

        val versionRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.INFO),
            title = "版本号",
            valueText = "v$versionName",
            showChevron = false,
            onClick = null,
        )
        appGroup.addView(versionRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        appGroup.addView(buildSoftDivider(context), LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)))

        val updateRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.REFRESH),
            title = "检查更新",
            valueText = "已是最新",
            showChevron = true,
            onClick = { onCheckUpdate?.invoke() },
        )
        appGroup.addView(updateRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        appGroup.addView(buildSoftDivider(context), LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)))

        val logsRow = buildMenuRow(
            context = context,
            iconView = SystemMenuIconView(context, SystemIcon.TERMINAL),
            title = "日志",
            valueText = "0 条",
            showChevron = true,
            onClick = { onOpenLogs?.invoke() },
        )
        logCountLabel = logsRow.valueView
        appGroup.addView(logsRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.addView(
            appAboutCardFrame,
            LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 18f)
            },
        )

        // 底部信号橙停止退出键
        val exitButton = TextView(context).apply {
            text = "停止服务并退出"
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Colors.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            background = IndustrialTheme.tactileButtonDrawable(
                context = context,
                fillColor = Colors.SIGNAL_ORANGE,
                shadowColor = Colors.SIGNAL_ORANGE_SHADOW,
                radiusDp = Dimens.STAGE_RADIUS_DP,
                shadowOffsetDp = Dimens.SHADOW_CAP_DP,
                pressOffsetDp = 1f,
            )
            setPadding(0, 0, 0, dp(context, Dimens.SHADOW_CAP_DP))
            contentDescription = "停止后台连接服务并退出应用"
            setOnClickListener { onShutdownAndExit?.invoke() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.4f, pressScale = 0.982f)
        }
        body.addView(exitButton, LayoutParams(MATCH_PARENT, dp(context, 48f)))

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    /** 根据 `AppRegistry.configurableModules()` 动态重建「应用设置」入口行。 */
    fun setConfigurableModules(modules: List<AppModule>) {
        appSettingsGroup.removeAllViews()
        if (modules.isEmpty()) {
            val emptyRow = buildMenuRow(
                context = context,
                iconView = SystemMenuIconView(context, SystemIcon.INFO),
                title = "暂无可配置应用",
                valueText = "—",
                showChevron = false,
                onClick = null,
            )
            appSettingsGroup.addView(emptyRow.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return
        }
        modules.forEachIndexed { index, module ->
            if (index > 0) {
                appSettingsGroup.addView(
                    buildSoftDivider(context),
                    LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)),
                )
            }
            val row = buildMenuRow(
                context = context,
                iconView = SymbolMenuIconView(context, module.icon),
                title = module.shortTitle,
                valueText = "配置",
                showChevron = true,
                onClick = { onOpenAppConfig?.invoke(module) },
            )
            appSettingsGroup.addView(row.row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    fun render(ui: UnimoUiState, logCount: Int) {
        opticsValueLabel.text = formatOpticsSummary(ui)
        firmwareValueLabel.text = ui.top.firmwareText
        logCountLabel.text = "$logCount 条"
    }

    private fun formatOpticsSummary(ui: UnimoUiState): CharSequence {
        val optics = ui.optics
        if (!optics.enabled || (optics.distance == null && optics.height == null)) {
            return optics.summaryText
        }
        val dPart = optics.distance?.toString()?.padStart(2, '0') ?: "—"
        val hPart = optics.height?.toString()?.padStart(2, '0') ?: "—"
        return SpannableStringBuilder().apply {
            append("距 ")
            val dStart = length
            append(dPart)
            if (optics.distance != null) {
                setSpan(
                    ForegroundColorSpan(Colors.SIGNAL_ORANGE),
                    dStart,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            append(" · 高 ")
            val hStart = length
            append(hPart)
            if (optics.height != null) {
                setSpan(
                    ForegroundColorSpan(Colors.SIGNAL_ORANGE),
                    hStart,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
    }

    private data class MenuRowRefs(
        val row: LinearLayout,
        val valueView: TextView,
    )

    private fun buildMenuRow(
        context: Context,
        iconView: View,
        title: String,
        valueText: String,
        showChevron: Boolean,
        onClick: (() -> Unit)?,
    ): MenuRowRefs {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 52f)
            setPadding(dp(context, 14f), dp(context, 10f), dp(context, 14f), dp(context, 10f))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                background = TactileMotion.rippleRowDrawable(rippleColor = 0x16181C20)
                setOnClickListener {
                    TactileMotion.performKeyTap(it)
                    onClick()
                }
            }
        }

        val iconBox = FrameLayout(context).apply {
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.SANDSTONE_BG,
                radiusDp = Dimens.ICON_BOX_RADIUS_DP,
            )
            addView(
                iconView,
                FrameLayout.LayoutParams(dp(context, 16f), dp(context, 16f), Gravity.CENTER),
            )
        }
        row.addView(
            iconBox,
            LayoutParams(dp(context, 28f), dp(context, 28f)).apply {
                marginEnd = dp(context, 10f)
            },
        )

        val titleView = TextView(context).apply {
            text = title
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MENU_TITLE_SP)
            setTextColor(Colors.INK_BODY)
            maxLines = 1
            includeFontPadding = false
        }
        row.addView(titleView, LayoutParams(0, WRAP_CONTENT, 1f))

        val valueView = TextView(context).apply {
            text = valueText
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_LABEL_SP)
            setTextColor(Colors.INK_MUTED)
            maxLines = 1
            includeFontPadding = false
        }
        row.addView(valueView, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        if (showChevron) {
            row.addView(
                SystemMenuIconView(context, SystemIcon.CHEVRON_RIGHT, Colors.INK_MUTED),
                LayoutParams(dp(context, 14f), dp(context, 14f)).apply {
                    marginStart = dp(context, 6f)
                },
            )
        }

        return MenuRowRefs(row = row, valueView = valueView)
    }
}

/** 复用 V12 子页顶部导航头（暖沙底 + 实体返回键 + 居中标题 + 右侧占位或操作键，严格无 HUD）。 */
internal fun buildSubPageHeader(
    context: Context,
    title: String,
    onBack: () -> Unit,
    rightActionLabel: String? = null,
    onRightAction: (() -> Unit)? = null,
): LinearLayout {
    val wrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)
    }

    val bar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        minimumHeight = dp(context, 52f)
        setPadding(dp(context, 14f), dp(context, 8f), dp(context, 14f), dp(context, 8f))
    }

    val backBtn = SubBackButton(context).apply {
        contentDescription = "返回"
        setOnClickListener { onBack() }
        TactileMotion.attachTactilePress(this, pressTranslationDp = 1.2f, pressScale = 0.94f)
    }
    bar.addView(backBtn, LinearLayout.LayoutParams(dp(context, 34f), dp(context, 36f)))

    val titleView = TextView(context).apply {
        text = title
        typeface = Type.SANS_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.SUB_TITLE_SP)
        letterSpacing = 0.02f
        setTextColor(Colors.INK_PRIMARY)
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
    }
    bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

    if (rightActionLabel != null && onRightAction != null) {
        val actionBtn = TextView(context).apply {
            text = rightActionLabel
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Colors.INK_PRIMARY)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            minWidth = dp(context, 42f)
            setPadding(dp(context, 10f), 0, dp(context, 10f), dp(context, Dimens.SHADOW_CAP_DP))
            background = IndustrialTheme.tactileButtonDrawable(
                context = context,
                fillColor = Colors.CARD_BG,
                shadowColor = Colors.CARD_SHADOW,
                radiusDp = Dimens.BACK_RADIUS_DP,
                shadowOffsetDp = Dimens.SHADOW_CAP_DP,
                strokeColor = Colors.CARD_BORDER,
                strokeDp = Dimens.BORDER_DP,
                pressOffsetDp = 1f,
            )
            setOnClickListener { onRightAction() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.2f, pressScale = 0.95f)
        }
        bar.addView(actionBtn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(context, 36f)))
    } else {
        bar.addView(View(context), LinearLayout.LayoutParams(dp(context, 34f), dp(context, 34f)))
    }

    wrapper.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    wrapper.addView(
        View(context).apply { setBackgroundColor(Colors.DIVIDER) },
        LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)),
    )
    return wrapper
}

internal fun buildSectionLabel(context: Context, text: String): TextView = TextView(context).apply {
    this.text = text
    typeface = Type.MONO_BOLD
    setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
    letterSpacing = 0.04f
    setTextColor(Colors.INK_MUTED)
    setPadding(dp(context, 4f), 0, dp(context, 4f), dp(context, 6f))
    includeFontPadding = false
}

/**
 * 带实体机械底影且内部严格圆角裁剪的分组卡片容器，
 * 返回 `(外层卡片容器, 内层可添加子行的 LinearLayout)`，确保按压涟漪不溢出圆角边界。
 */
internal fun buildCardGroup(context: Context): Pair<FrameLayout, LinearLayout> {
    val borderPx = dp(context, Dimens.BORDER_DP).coerceAtLeast(1)
    val shadowPx = dp(context, Dimens.SHADOW_CARD_DP)
    val outer = FrameLayout(context).apply {
        background = IndustrialTheme.tactilePanelDrawable(
            context = context,
            fillColor = Colors.CARD_BG,
            shadowColor = Colors.CARD_SHADOW,
            radiusDp = Dimens.CARD_RADIUS_DP,
            shadowOffsetDp = Dimens.SHADOW_CARD_DP,
            strokeColor = Colors.CARD_BORDER,
            strokeDp = Dimens.BORDER_DP,
        )
        setPadding(borderPx, borderPx, borderPx, borderPx + shadowPx)
    }
    val inner = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        TactileMotion.applyRoundedClip(this, (Dimens.CARD_RADIUS_DP - Dimens.BORDER_DP).coerceAtLeast(4f))
    }
    outer.addView(inner, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    return outer to inner
}

internal fun buildSoftDivider(context: Context): View = View(context).apply {
    setBackgroundColor(Colors.DIVIDER_SOFT)
}

internal fun buildSpecItemRow(
    context: Context,
    label: String,
    initialValue: String,
): Pair<LinearLayout, TextView> {
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = Colors.CARD_BG,
            radiusDp = Dimens.STAGE_RADIUS_DP,
            strokeColor = Colors.CARD_BORDER,
            strokeDp = Dimens.BORDER_DP,
        )
        setPadding(dp(context, 14f), dp(context, 12f), dp(context, 14f), dp(context, 12f))
    }
    val lbl = TextView(context).apply {
        text = label
        typeface = Type.SANS_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(0xFF6B665D.toInt())
        includeFontPadding = false
    }
    val valueView = TextView(context).apply {
        text = initialValue
        typeface = Type.MONO_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(Colors.INK_PRIMARY)
        gravity = Gravity.END
        includeFontPadding = false
    }
    row.addView(lbl, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    row.addView(
        valueView,
        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = dp(context, 12f)
        },
    )
    return row to valueView
}

private class SubBackButton(context: Context) : FrameLayout(context) {
    private val iconBounds = RectF()

    init {
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        background = IndustrialTheme.tactileButtonDrawable(
            context = context,
            fillColor = Colors.CARD_BG,
            shadowColor = Colors.CARD_SHADOW,
            radiusDp = Dimens.BACK_RADIUS_DP,
            shadowOffsetDp = Dimens.SHADOW_CAP_DP,
            strokeColor = Colors.CARD_BORDER,
            strokeDp = Dimens.BORDER_DP,
            pressOffsetDp = 1f,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val iconSize = dpF(context, 16f)
        val shadowPx = dpF(context, Dimens.SHADOW_CAP_DP)
        val pressShift = if (isPressed) dpF(context, 1f) else 0f
        val cx = width / 2f
        val cy = (height - shadowPx) / 2f + pressShift
        iconBounds.set(cx - iconSize / 2f, cy - iconSize / 2f, cx + iconSize / 2f, cy + iconSize / 2f)
        IndustrialTheme.drawSystemIcon(canvas, iconBounds, SystemIcon.BACK, Colors.CHARCOAL)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}

private class SystemMenuIconView(
    context: Context,
    private val icon: SystemIcon,
    private val tintColor: Int = Colors.CHARCOAL,
) : View(context) {
    private val bounds = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        IndustrialTheme.drawSystemIcon(canvas, bounds, icon, tintColor)
    }
}

private class SymbolMenuIconView(
    context: Context,
    private val icon: SymbolIcon,
) : View(context) {
    private val bounds = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        IndustrialTheme.drawSymbolIcon(canvas, bounds, icon, Colors.CHARCOAL)
    }
}

package io.github.yingdu.ui.screens

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.CoordinatorState
import io.github.yingdu.ui.state.UnimoUiState
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion
import io.github.yingdu.ui.widgets.HardwareKeyBar
import io.github.yingdu.ui.widgets.HudWaveguideView
import io.github.yingdu.ui.widgets.LedBrightnessBar
import io.github.yingdu.ui.widgets.SymbolCartridgeView
import io.github.yingdu.ui.widgets.TopDeviceBar

/**
 * V12 主屏（严格无底部导航栏）：
 * 1. 顶部 `TopDeviceBar`（格栅 + UNIMO• + 在线 5 格电量胶囊 + 系统齿轮圆键）
 * 2. 炭黑沉浸 HUD 控台（452:170 波导视窗 + 16 格可点拖 LED 亮度条 + 4 枚纯图标硬件键）
 * 3. 条件错误提示条（正常态完全隐藏）
 * 4. 可滚动双列 Braun 符号卡带（由 `AppRegistry` 动态驱动）+ 底部单行 `POP ↗` 原生弹窗输入条
 * 5. 顶部浮现炭黑反馈胶囊（自动消隐）
 */
class HomeScreen(context: Context) : FrameLayout(context) {

    var onCapsuleClick: (() -> Unit)? = null
    var onSettingsClick: (() -> Unit)? = null
    var onHudQuitClick: (() -> Unit)? = null
    var onBrightnessCommit: ((level: Int, isFinal: Boolean, shouldWrite: Boolean) -> Unit)? = null
    var onAutoBrightnessClick: (() -> Unit)? = null
    var onMicClick: (() -> Unit)? = null
    var onHeadUpClick: (() -> Unit)? = null
    var onDisplayPowerClick: (() -> Unit)? = null
    var onModuleClick: ((AppModule) -> Unit)? = null
    var onSendPopup: ((String) -> Unit)? = null
    var onToastRequest: ((String) -> Unit)? = null

    val isBrightnessDragging: Boolean get() = brightnessBar.isDragging

    private val topBar = TopDeviceBar(context)
    private val hudView = HudWaveguideView(context)
    private val brightnessBar = LedBrightnessBar(context)
    private val hardwareKeyBar = HardwareKeyBar(context)
    private val errorBanner = TextView(context)
    private val cartridgeGrid = LinearLayout(context)
    private val popupInput = EditText(context)
    private val popupButton = TextView(context)
    private val toastPill = TextView(context)

    private val cartridgeViews = linkedMapOf<String, SymbolCartridgeView>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideToastRunnable = Runnable {
        TactileMotion.animateToastHide(toastPill)
    }

    private var lastUiState: UnimoUiState? = null
    private var lastCoordinatorState: CoordinatorState = CoordinatorState()

    init {
        setBackgroundColor(Colors.SANDSTONE_BG)
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS

        val mainColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 1. 顶部栏
        topBar.onCapsuleClick = { onCapsuleClick?.invoke() }
        topBar.onSettingsClick = { onSettingsClick?.invoke() }
        mainColumn.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 2. 炭黑沉浸 HUD 控台
        val deckShadowDp = Dimens.SHADOW_DECK_DP
        val deck = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = IndustrialTheme.tactilePanelDrawable(
                context = context,
                fillColor = Colors.CHARCOAL,
                shadowColor = Colors.DECK_SHADOW,
                radiusDp = Dimens.DECK_RADIUS_DP,
                shadowOffsetDp = deckShadowDp,
            )
            setPadding(
                dp(context, 11f),
                dp(context, 10f),
                dp(context, 11f),
                dp(context, 11f + deckShadowDp),
            )
        }

        hudView.onQuitClick = { onHudQuitClick?.invoke() }
        deck.addView(hudView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        brightnessBar.onBrightnessCommit = { level, isFinal, shouldWrite ->
            onBrightnessCommit?.invoke(level, isFinal, shouldWrite)
        }
        brightnessBar.onDisabledInteraction = {
            showToast("请先连接眼镜")
        }
        deck.addView(
            brightnessBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(context, 9f)
            },
        )

        hardwareKeyBar.onAutoBrightnessClick = { onAutoBrightnessClick?.invoke() }
        hardwareKeyBar.onMicClick = { onMicClick?.invoke() }
        hardwareKeyBar.onHeadUpClick = { onHeadUpClick?.invoke() }
        hardwareKeyBar.onDisplayPowerClick = { onDisplayPowerClick?.invoke() }
        deck.addView(
            hardwareKeyBar,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(context, 9f)
            },
        )

        mainColumn.addView(
            deck,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                leftMargin = dp(context, 14f)
                rightMargin = dp(context, 14f)
                bottomMargin = dp(context, 12f)
            },
        )

        // 3. 条件错误提示条（平时 GONE）
        errorBanner.apply {
            visibility = GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Type.SANS_BOLD
            setTextColor(0xFFB43822.toInt())
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = 0xFFFFF3ED.toInt(),
                radiusDp = 12f,
                strokeColor = 0xFFF2C5AE.toInt(),
                strokeDp = 1f,
            )
            setPadding(dp(context, 12f), dp(context, 8f), dp(context, 12f), dp(context, 8f))
        }
        mainColumn.addView(
            errorBanner,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                leftMargin = dp(context, 14f)
                rightMargin = dp(context, 14f)
                bottomMargin = dp(context, 10f)
            },
        )

        // 4. 可滚动主体：双列符号卡带 + 底部单行 POP ↗ 输入条（无底栏）
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(context, 14f), 0, dp(context, 14f), dp(context, 18f))
        }

        cartridgeGrid.apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        body.addView(cartridgeGrid, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val popBarBg = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = Colors.CARD_BG,
            radiusDp = Dimens.POP_RADIUS_DP,
            strokeColor = Colors.CARD_BORDER,
            strokeDp = Dimens.BORDER_DP,
        )
        val popBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = popBarBg
            setPadding(dp(context, 12f), 0, dp(context, 6f), 0)
        }

        popupInput.apply {
            hint = "快速弹窗..."
            setHintTextColor(Colors.INK_FAINT)
            setTextColor(Colors.CHARCOAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(0, 0, dp(context, 8f), 0)
            setOnFocusChangeListener { _, hasFocus ->
                popBarBg.setStroke(
                    dp(context, if (hasFocus) 1.8f else Dimens.BORDER_DP).coerceAtLeast(1),
                    if (hasFocus) Colors.CHARCOAL else Colors.CARD_BORDER,
                )
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    dispatchPopup()
                    true
                } else {
                    false
                }
            }
        }
        popBar.addView(popupInput, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))

        popupButton.apply {
            text = "POP ↗"
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            setTextColor(Colors.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(context, 12f), 0, dp(context, 12f), 0)
            background = TactileMotion.roundedRippleDrawable(
                content = IndustrialTheme.roundedRectDrawable(
                    context = context,
                    fillColor = Colors.SIGNAL_ORANGE,
                    radiusDp = Dimens.PILL_RADIUS_DP,
                ),
                radiusPx = dpF(context, 16f),
                rippleColor = 0x33FFFFFF,
            )
            isClickable = true
            isFocusable = true
            contentDescription = "发送眼镜原生弹窗"
            setOnClickListener { dispatchPopup() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.94f)
        }
        popBar.addView(popupButton, LinearLayout.LayoutParams(WRAP_CONTENT, dp(context, 32f)))

        body.addView(
            popBar,
            LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 46f)).apply {
                topMargin = dp(context, 12f)
            },
        )

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        mainColumn.addView(scrollView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        addView(mainColumn, LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 5. 炭黑浮窗反馈胶囊
        toastPill.apply {
            visibility = GONE
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Colors.INK_ON_DARK)
            gravity = Gravity.CENTER
            setPadding(dp(context, 14f), dp(context, 7f), dp(context, 14f), dp(context, 7f))
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.CHARCOAL,
                radiusDp = Dimens.PILL_RADIUS_DP,
            )
            elevation = dpF(context, 8f)
        }
        addView(
            toastPill,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(context, 48f)
            },
        )
    }

    /** 根据注册表模块列表动态渲染双列卡带网格（仅展示已注册的真实模块，不放置灰色占位）。 */
    fun setModules(modules: List<AppModule>) {
        cartridgeGrid.removeAllViews()
        cartridgeViews.clear()

        val gap = dp(context, 10f)
        val rows = modules.chunked(2)
        rows.forEachIndexed { rowIndex, pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            val first = createCartridge(pair[0])
            row.addView(
                first,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginEnd = gap / 2
                },
            )
            if (pair.size > 1) {
                val second = createCartridge(pair[1])
                row.addView(
                    second,
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginStart = gap / 2
                    },
                )
            } else {
                // 奇数模块时右侧占位保持精确双列 50% 宽度
                row.addView(
                    Space(context),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginStart = gap / 2
                    },
                )
            }
            cartridgeGrid.addView(
                row,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (rowIndex > 0) topMargin = gap
                },
            )
        }

        lastUiState?.let { render(it, lastCoordinatorState) }
    }

    fun render(ui: UnimoUiState, coordinatorState: CoordinatorState) {
        lastUiState = ui
        lastCoordinatorState = coordinatorState

        topBar.render(ui.top)
        hudView.render(ui, coordinatorState.hudPreview, coordinatorState.activeModuleTitle)
        brightnessBar.render(ui.brightness)
        hardwareKeyBar.render(ui.keys)

        val activeId = coordinatorState.activeModuleId
        for ((moduleId, view) in cartridgeViews) {
            view.render(
                running = activeId == moduleId && !ui.keys.isScreenOff,
                enabled = ui.canLaunchApps,
            )
        }

        popupButton.isEnabled = ui.canSendPopup
        popupButton.alpha = if (ui.canSendPopup) 1f else 0.35f
        popupInput.isEnabled = ui.canSendPopup
        popupInput.setTextColor(if (ui.canSendPopup) Colors.CHARCOAL else Colors.INK_MUTED)
    }

    fun setErrorBanner(message: String?) {
        if (message.isNullOrBlank()) {
            if (errorBanner.visibility == VISIBLE) {
                errorBanner.animate().cancel()
                if (TactileMotion.animationsEnabled()) {
                    errorBanner.animate()
                        .alpha(0f)
                        .setDuration(140L)
                        .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                        .withEndAction {
                            errorBanner.text = ""
                            errorBanner.visibility = GONE
                            errorBanner.alpha = 1f
                        }
                        .start()
                } else {
                    errorBanner.text = ""
                    errorBanner.visibility = GONE
                }
            }
        } else {
            val wasGone = errorBanner.visibility != VISIBLE
            errorBanner.text = message
            if (wasGone) {
                errorBanner.animate().cancel()
                errorBanner.visibility = VISIBLE
                if (TactileMotion.animationsEnabled()) {
                    errorBanner.alpha = 0f
                    errorBanner.translationY = -dpF(context, 6f)
                    errorBanner.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(190L)
                        .setInterpolator(TactileMotion.EASE_OUT_EXPO)
                        .start()
                }
            }
        }
    }

    fun showToast(message: String) {
        if (message.isBlank()) return
        val delegated = onToastRequest
        if (delegated != null) {
            delegated(message)
            return
        }
        mainHandler.removeCallbacks(hideToastRunnable)
        TactileMotion.animateToastShow(toastPill, message)
        mainHandler.postDelayed(hideToastRunnable, TOAST_DURATION_MS)
    }

    fun clearPopupInput() {
        popupInput.text?.clear()
        popupInput.clearFocus()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(popupInput.windowToken, 0)
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(hideToastRunnable)
        super.onDetachedFromWindow()
    }

    private fun createCartridge(module: AppModule): SymbolCartridgeView =
        SymbolCartridgeView(context, module).also { view ->
            view.setOnClickListener { onModuleClick?.invoke(module) }
            cartridgeViews[module.id] = view
        }

    private fun dispatchPopup() {
        val text = popupInput.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            showToast("请输入弹窗内容")
            return
        }
        onSendPopup?.invoke(text)
    }

    private companion object {
        const val TOAST_DURATION_MS = 1_600L
    }
}

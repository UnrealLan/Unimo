package io.github.yingdu.features

import android.animation.LayoutTransition
import android.content.Context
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
import android.widget.TextView
import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.HudPreview
import io.github.yingdu.appcore.SymbolIcon
import io.github.yingdu.ui.screens.buildCardGroup
import io.github.yingdu.ui.screens.buildSectionLabel
import io.github.yingdu.ui.screens.buildSoftDivider
import io.github.yingdu.ui.screens.buildSubPageHeader
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion

/** 离线清单持久化接口（便于 JVM 单元测试与 Android SharedPreferences 替换）。 */
interface ChecklistRepository {
    fun loadItems(): List<String>
    fun saveItems(items: List<String>)
    fun resetDefaults(): List<String> {
        saveItems(ChecklistStore.DEFAULT_ITEMS)
        return ChecklistStore.DEFAULT_ITEMS
    }
}

/** 纯 Kotlin 离线清单编解码与条目增删排序操作（零 Android 依赖）。 */
object ChecklistStore {
    val DEFAULT_ITEMS: List<String> = listOf("带钥匙", "查电量", "关电源")
    const val MAX_ITEMS = 30
    const val MAX_ITEM_LENGTH = 60

    private val CONTROL_AND_WHITESPACE = Regex("[\\p{Cntrl}\\s]+")

    fun sanitizeItem(raw: String): String? {
        val cleaned = raw.replace(CONTROL_AND_WHITESPACE, " ").trim()
        if (cleaned.isEmpty()) return null
        return if (cleaned.length > MAX_ITEM_LENGTH) cleaned.take(MAX_ITEM_LENGTH) else cleaned
    }

    fun encode(items: List<String>): String =
        items.mapNotNull(::sanitizeItem).take(MAX_ITEMS).joinToString("\n")

    fun decode(raw: String): List<String> =
        if (raw.isEmpty()) emptyList()
        else raw.split('\n').mapNotNull(::sanitizeItem).take(MAX_ITEMS)

    fun addItem(items: List<String>, raw: String): List<String>? {
        if (items.size >= MAX_ITEMS) return null
        val clean = sanitizeItem(raw) ?: return null
        return items + clean
    }

    fun removeAt(items: List<String>, index: Int): List<String> {
        if (index !in items.indices) return items
        return items.toMutableList().apply { removeAt(index) }
    }

    fun moveUp(items: List<String>, index: Int): List<String> {
        if (index !in 1..items.lastIndex) return items
        return items.toMutableList().apply {
            val item = removeAt(index)
            add(index - 1, item)
        }
    }

    fun moveDown(items: List<String>, index: Int): List<String> {
        if (index !in 0 until items.lastIndex) return items
        return items.toMutableList().apply {
            val item = removeAt(index)
            add(index + 1, item)
        }
    }
}

/** 内存清单仓库，供单测或无上下文环境使用。 */
class InMemoryChecklistRepository(
    initialItems: List<String> = ChecklistStore.DEFAULT_ITEMS,
) : ChecklistRepository {
    private var items: List<String> = initialItems.mapNotNull(ChecklistStore::sanitizeItem)

    override fun loadItems(): List<String> = items.toList()

    override fun saveItems(items: List<String>) {
        this.items = items.mapNotNull(ChecklistStore::sanitizeItem).take(ChecklistStore.MAX_ITEMS)
    }
}

/** Android 本地离线 SharedPreferences 清单仓库（不涉及任何网络同步）。 */
class SharedPreferencesChecklistRepository(
    context: Context,
) : ChecklistRepository {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadItems(): List<String> {
        if (!prefs.contains(KEY_ITEMS)) {
            return ChecklistStore.DEFAULT_ITEMS
        }
        return ChecklistStore.decode(prefs.getString(KEY_ITEMS, "").orEmpty())
    }

    override fun saveItems(items: List<String>) {
        prefs.edit().putString(KEY_ITEMS, ChecklistStore.encode(items)).apply()
    }

    private companion object {
        const val PREFS_NAME = "unimo_checklist"
        const val KEY_ITEMS = "items_v1"
    }
}

/**
 * 03 清单眼镜应用：
 * - 打开时从本地仓库读取清单并展示首项；
 * - 镜腿左侧单击上一项、右侧单击下一项；到达首/尾边界严格限幅不再重复下发；
 * - 忽略无关输入（双击、长按、抬头/低头、唤醒主页等）；
 * - 退页（`onClose`）后彻底停止响应输入。
 */
class ChecklistApp(
    private val session: GlassesSession,
    private val itemsProvider: () -> List<String>,
    private val onSend: (Result<Unit>) -> Unit,
    private val mirror: (HudPreview) -> Unit = {},
) : GlassesApp {

    constructor(
        session: GlassesSession,
        items: List<String> = ChecklistStore.DEFAULT_ITEMS,
        onSend: (Result<Unit>) -> Unit,
        mirror: (HudPreview) -> Unit = {},
    ) : this(
        session = session,
        itemsProvider = { items },
        onSend = onSend,
        mirror = mirror,
    )

    private var items: List<String> = emptyList()
    private var index: Int = 0
    private var active: Boolean = false

    val currentIndex: Int get() = index

    override fun onOpen() {
        items = itemsProvider().mapNotNull(ChecklistStore::sanitizeItem)
        index = 0
        active = true
        showCurrent()
    }

    override fun onInput(input: GlassesInput) {
        if (!active || items.isEmpty()) return
        when (input) {
            GlassesInput.CLICK_RIGHT -> {
                if (index < items.lastIndex) {
                    index++
                    showCurrent()
                }
            }

            GlassesInput.CLICK_LEFT -> {
                if (index > 0) {
                    index--
                    showCurrent()
                }
            }

            else -> Unit
        }
    }

    override fun onClose() {
        active = false
    }

    private fun showCurrent() {
        val body: String
        val status: String
        if (items.isEmpty()) {
            body = EMPTY_TEXT
            status = EMPTY_STATUS
        } else {
            body = "□ ${items[index]}"
            status = "${index + 1}/${items.size} · 左/右单击翻项"
        }
        val result = session.showText(text = body, status = status, page = DisplayPage.PROMPTER)
        if (result.isSuccess) {
            mirror(
                HudPreview.Text(
                    title = "${ChecklistModule.SLOT_LABEL} ${ChecklistModule.SHORT_TITLE}",
                    body = body,
                    status = status,
                    page = DisplayPage.PROMPTER,
                ),
            )
        }
        onSend(result)
    }

    companion object {
        const val EMPTY_TEXT = "清单为空"
        const val EMPTY_STATUS = "请在应用设置添加"
    }
}

/**
 * 03 清单插件模块：
 * 注册到 [io.github.yingdu.appcore.AppRegistry] 后，同时自动出现在：
 * 1. 主屏双列 Braun 符号卡带（`03 清单`）；
 * 2. 「系统设置 › 应用设置」列表，点按进入无 HUD 的独立离线清单配置子页。
 */
class ChecklistModule(
    private val repository: ChecklistRepository,
    private val onToast: (String) -> Unit = {},
    private val onItemsChanged: () -> Unit = {},
) : AppModule {

    override val id: String = MODULE_ID
    override val slotLabel: String = SLOT_LABEL
    override val shortTitle: String = SHORT_TITLE
    override val glyphHint: String = "LIST"
    override val icon: SymbolIcon = SymbolIcon.CHECKLIST
    override val hasConfigScreen: Boolean = true

    override fun createGlassesApp(
        session: GlassesSession,
        mirror: (HudPreview) -> Unit,
        onResult: (Result<Unit>) -> Unit,
    ): GlassesApp = ChecklistApp(
        session = session,
        itemsProvider = repository::loadItems,
        onSend = onResult,
        mirror = mirror,
    )

    override fun createConfigScreen(
        context: Context,
        session: GlassesSession,
        onBack: () -> Unit,
    ): View = ChecklistConfigScreen(
        context = context,
        repository = repository,
        onBack = onBack,
        onToast = onToast,
        onItemsChanged = onItemsChanged,
    )

    companion object {
        const val MODULE_ID = "checklist"
        const val SLOT_LABEL = "03"
        const val SHORT_TITLE = "清单"
    }
}

/**
 * 独立「应用设置 › 清单设置」全屏配置子页（严格无 HUD 预览）：
 * 支持离线新增、删除、上下排序与恢复默认，实时写入本地 SharedPreferences。
 */
private class ChecklistConfigScreen(
    context: Context,
    private val repository: ChecklistRepository,
    private val onBack: () -> Unit,
    private val onToast: (String) -> Unit,
    private val onItemsChanged: () -> Unit,
) : LinearLayout(context) {

    private val inputField = EditText(context)
    private val countLabel: TextView
    private val listCard: LinearLayout

    private var items: List<String> = repository.loadItems()

    init {
        orientation = VERTICAL
        setBackgroundColor(Colors.SANDSTONE_BG)
        isFocusable = true
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS

        addView(
            buildSubPageHeader(
                context = context,
                title = "清单设置",
                onBack = {
                    hideKeyboard()
                    onBack()
                },
                rightActionLabel = "恢复默认",
                onRightAction = {
                    items = repository.resetDefaults()
                    renderItems()
                    onItemsChanged()
                    onToast("已恢复默认清单")
                },
            ),
            LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val body = LinearLayout(context).apply {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(context, 14f), dp(context, 14f), dp(context, 14f), dp(context, 24f))
        }

        // 新增条目输入条（对齐 V12 实体圆角框 + 信号橙添加胶囊）
        val addBarBg = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = Colors.CARD_BG,
            radiusDp = Dimens.POP_RADIUS_DP,
            strokeColor = Colors.CARD_BORDER,
            strokeDp = Dimens.BORDER_DP,
        )
        val addBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = addBarBg
            setPadding(dp(context, 12f), 0, dp(context, 6f), 0)
        }
        inputField.apply {
            hint = "新增离线清单条目..."
            setHintTextColor(Colors.INK_FAINT)
            setTextColor(Colors.CHARCOAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(0, 0, dp(context, 8f), 0)
            setOnFocusChangeListener { _, hasFocus ->
                addBarBg.setStroke(
                    dp(context, if (hasFocus) 1.8f else Dimens.BORDER_DP).coerceAtLeast(1),
                    if (hasFocus) Colors.CHARCOAL else Colors.CARD_BORDER,
                )
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    addCurrentInput()
                    true
                } else {
                    false
                }
            }
        }
        addBar.addView(inputField, LayoutParams(0, MATCH_PARENT, 1f))

        val addButton = TextView(context).apply {
            text = "+ 添加"
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            setTextColor(Colors.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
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
            setOnClickListener { addCurrentInput() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.94f)
        }
        addBar.addView(addButton, LayoutParams(WRAP_CONTENT, dp(context, 32f)))
        body.addView(
            addBar,
            LayoutParams(MATCH_PARENT, dp(context, 46f)).apply {
                bottomMargin = dp(context, 16f)
            },
        )

        countLabel = buildSectionLabel(context, "")
        body.addView(countLabel, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val (listCardFrame, listCardContent) = buildCardGroup(context)
        listCard = listCardContent.apply {
            if (TactileMotion.animationsEnabled()) {
                layoutTransition = LayoutTransition().apply {
                    setDuration(180L)
                }
            }
        }
        body.addView(listCardFrame, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val scrollView = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipToPadding = false
            clipChildren = false
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        addView(scrollView, LayoutParams(MATCH_PARENT, 0, 1f))

        renderItems()
    }

    private fun addCurrentInput() {
        val raw = inputField.text?.toString().orEmpty()
        if (items.size >= ChecklistStore.MAX_ITEMS) {
            onToast("最多支持 ${ChecklistStore.MAX_ITEMS} 条清单项")
            return
        }
        val next = ChecklistStore.addItem(items, raw)
        if (next == null) {
            onToast("请输入清单内容")
            return
        }
        items = next
        repository.saveItems(items)
        inputField.text?.clear()
        hideKeyboard()
        renderItems()
        onItemsChanged()
        onToast("已添加清单项")
    }

    private fun renderItems() {
        countLabel.text = "离线清单条目 · 共 ${items.size} 项（镜腿左/右单击翻项）"
        listCard.removeAllViews()

        if (items.isEmpty()) {
            val emptyView = TextView(context).apply {
                text = "暂无清单条目，请在上方输入添加或点击右上角「恢复默认」。"
                typeface = Type.SANS_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
                setTextColor(Colors.INK_MUTED)
                setPadding(dp(context, 14f), dp(context, 20f), dp(context, 14f), dp(context, 20f))
            }
            listCard.addView(emptyView, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            return
        }

        items.forEachIndexed { index, text ->
            if (index > 0) {
                listCard.addView(
                    buildSoftDivider(context),
                    LayoutParams(MATCH_PARENT, dp(context, 1f).coerceAtLeast(1)),
                )
            }
            listCard.addView(createItemRow(index, text), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun createItemRow(index: Int, text: String): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 52f)
            setPadding(dp(context, 14f), dp(context, 8f), dp(context, 10f), dp(context, 8f))
        }

        val numView = TextView(context).apply {
            this.text = (index + 1).toString().padStart(2, '0')
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MONO_BADGE_SP)
            setTextColor(Colors.INK_FAINT)
            includeFontPadding = false
        }
        row.addView(
            numView,
            LayoutParams(dp(context, 26f), WRAP_CONTENT),
        )

        val textView = TextView(context).apply {
            this.text = text
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MENU_TITLE_SP)
            setTextColor(Colors.INK_BODY)
            includeFontPadding = false
        }
        row.addView(
            textView,
            LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 8f)
            },
        )

        val upBtn = createMicroActionButton(
            symbol = "↑",
            contentDesc = "上移第 ${index + 1} 项",
            enabled = index > 0,
            danger = false,
        ) {
            items = ChecklistStore.moveUp(items, index)
            repository.saveItems(items)
            renderItems()
            onItemsChanged()
        }
        val downBtn = createMicroActionButton(
            symbol = "↓",
            contentDesc = "下移第 ${index + 1} 项",
            enabled = index < items.lastIndex,
            danger = false,
        ) {
            items = ChecklistStore.moveDown(items, index)
            repository.saveItems(items)
            renderItems()
            onItemsChanged()
        }
        val delBtn = createMicroActionButton(
            symbol = "×",
            contentDesc = "删除第 ${index + 1} 项",
            enabled = true,
            danger = true,
        ) {
            items = ChecklistStore.removeAt(items, index)
            repository.saveItems(items)
            renderItems()
            onItemsChanged()
        }

        val btnSize = dp(context, 30f)
        val btnGap = dp(context, 5f)
        row.addView(upBtn, LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap })
        row.addView(downBtn, LayoutParams(btnSize, btnSize).apply { marginEnd = btnGap })
        row.addView(delBtn, LayoutParams(btnSize, btnSize))
        return row
    }

    private fun createMicroActionButton(
        symbol: String,
        contentDesc: String,
        enabled: Boolean,
        danger: Boolean,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = symbol
        typeface = Type.MONO_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(if (danger) Colors.ALERT_RED else Colors.INK_PRIMARY)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isEnabled = enabled
        isClickable = enabled
        isFocusable = enabled
        alpha = if (enabled) 1f else 0.30f
        contentDescription = contentDesc
        background = TactileMotion.roundedRippleDrawable(
            content = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = if (danger) 0xFFFFEFEA.toInt() else Colors.SANDSTONE_BG,
                radiusDp = Dimens.ICON_BOX_RADIUS_DP,
                strokeColor = if (danger) 0xFFF2C5AE.toInt() else Colors.DIVIDER,
                strokeDp = 1f,
            ),
            radiusPx = dpF(context, Dimens.ICON_BOX_RADIUS_DP),
            rippleColor = if (danger) 0x24DF3226 else 0x1A181C20,
        )
        if (enabled) {
            setOnClickListener { onClick() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.90f)
        }
    }

    private fun hideKeyboard() {
        inputField.clearFocus()
        context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(inputField.windowToken, 0)
    }
}

package io.github.yingdu.ui.widgets

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.api.PairedDevice
import io.github.yingdu.ui.state.LinkVisualState
import io.github.yingdu.ui.state.TopStatusUi
import io.github.yingdu.ui.state.UiStateMapper
import io.github.yingdu.ui.theme.IndustrialTheme
import io.github.yingdu.ui.theme.IndustrialTheme.Colors
import io.github.yingdu.ui.theme.IndustrialTheme.Dimens
import io.github.yingdu.ui.theme.IndustrialTheme.Type
import io.github.yingdu.ui.theme.IndustrialTheme.dp
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion

enum class DeviceCategory {
    RECOMMENDED_CLASSIC,
    OTHER_CLASSIC,
    AVOID_BLE,
}

/** 经脱敏与分类后的已配对蓝牙设备展示模型（纯 Kotlin，便于单测验证置顶与避开 _BLE 规则）。 */
data class DevicePickerEntry(
    val device: PairedDevice,
    val displayName: String,
    val metaText: String,
    val tagText: String,
    val category: DeviceCategory,
)

object DevicePickerModel {
    fun classify(devices: List<PairedDevice>): List<DevicePickerEntry> =
        devices.map { device ->
            val isBle = UiStateMapper.isBleBypassName(device.name)
            val displayName = UiStateMapper.sanitizeDeviceLabel(device.name)
            val category = when {
                isBle -> DeviceCategory.AVOID_BLE
                device.likelyNimo -> DeviceCategory.RECOMMENDED_CLASSIC
                else -> DeviceCategory.OTHER_CLASSIC
            }
            val metaText = when (category) {
                DeviceCategory.RECOMMENDED_CLASSIC ->
                    if (device.remembered) "上次使用 · 推荐经典蓝牙" else "推荐眼镜 · 经典蓝牙通道"
                DeviceCategory.OTHER_CLASSIC ->
                    if (device.remembered) "上次使用 · 请确认型号" else "已配对 · 请确认型号"
                DeviceCategory.AVOID_BLE ->
                    "低功耗旁路通道 · 请避开此条目"
            }
            val tagText = when (category) {
                DeviceCategory.RECOMMENDED_CLASSIC -> "经典蓝牙"
                DeviceCategory.OTHER_CLASSIC -> "请确认"
                DeviceCategory.AVOID_BLE -> "避开"
            }
            DevicePickerEntry(
                device = device,
                displayName = displayName,
                metaText = metaText,
                tagText = tagText,
                category = category,
            )
        }.sortedWith(
            compareBy<DevicePickerEntry> { it.category.ordinal }
                .thenByDescending { it.device.remembered }
                .thenBy { it.displayName.lowercase() },
        )
}

/**
 * 经典蓝牙眼镜底部抽屉（纯 Android Platform Dialog，零第三方库依赖）：
 * - 未连接态：置顶推荐眼镜，严格剥离 MAC 地址，高亮警示并拦截误选 `_BLE` 旁路条目；
 * - 已连接/重连态：展示当前脱敏链路状态与信号橙「断开连接」操作。
 */
class DevicePickerSheet(
    private val context: Context,
) {
    private var dialog: Dialog? = null
    private var sheetView: View? = null
    private var dismissing = false

    fun showDeviceList(
        devices: List<PairedDevice>,
        onSelectDevice: (PairedDevice) -> Unit,
        onBleBlocked: () -> Unit,
        onOpenBluetoothSettings: () -> Unit,
    ) {
        dismiss()
        val entries = DevicePickerModel.classify(devices)
        val sheet = createSheetContainer()

        sheet.addView(sheetTitle("选择经典蓝牙眼镜"))
        sheet.addView(warningNotice("请选经典蓝牙眼镜，务必避开名称以 _BLE 结尾的低功耗条目。"))

        if (entries.isEmpty()) {
            val emptyBox = TextView(context).apply {
                text = "没有已配对设备，请先在系统蓝牙设置中配对眼镜。"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
                setTextColor(Colors.INK_SECONDARY)
                setPadding(dp(context, 14f), dp(context, 18f), dp(context, 14f), dp(context, 18f))
                background = IndustrialTheme.roundedRectDrawable(
                    context = context,
                    fillColor = Colors.SURFACE_TROUGH,
                    radiusDp = 12f,
                    strokeColor = Colors.DIVIDER,
                    strokeDp = 1f,
                )
            }
            sheet.addView(
                emptyBox,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(context, 12f)
                },
            )
        } else {
            val maxListHeight = (context.resources.displayMetrics.heightPixels * 0.48f).toInt()
            val listColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            for (entry in entries) {
                listColumn.addView(
                    buildDeviceRow(
                        entry = entry,
                        onClick = {
                            if (entry.category == DeviceCategory.AVOID_BLE) {
                                onBleBlocked()
                            } else {
                                dismissAnimated { onSelectDevice(entry.device) }
                            }
                        },
                    ),
                )
            }
            val scroller = object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val capped = MeasureSpec.makeMeasureSpec(maxListHeight, MeasureSpec.AT_MOST)
                    super.onMeasure(widthMeasureSpec, capped)
                }
            }.apply {
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                addView(listColumn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            sheet.addView(
                scroller,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(context, 8f)
                },
            )
        }

        sheet.addView(
            secondaryButton("打开系统蓝牙设置") {
                dismissAnimated { onOpenBluetoothSettings() }
            },
        )
        presentDialog(sheet)
    }

    fun showConnectedActions(
        top: TopStatusUi,
        onDisconnect: () -> Unit,
        onOpenBluetoothSettings: () -> Unit,
        onForgetDevice: () -> Unit,
    ) {
        dismiss()
        val sheet = createSheetContainer()
        sheet.addView(sheetTitle("眼镜连接管理"))

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.SURFACE_TROUGH,
                radiusDp = 14f,
                strokeColor = Colors.CARD_BORDER,
                strokeDp = 1f,
            )
            setPadding(dp(context, 14f), dp(context, 12f), dp(context, 14f), dp(context, 12f))
        }
        card.addView(specRow("设备", top.deviceDisplayName))
        card.addView(specRow("状态", top.stageLabel))
        card.addView(specRow("电量", top.batteryDetailText))
        card.addView(specRow("固件", top.firmwareText, isLast = true))
        sheet.addView(
            card,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(context, 6f)
                bottomMargin = dp(context, 12f)
            },
        )

        val disconnecting = top.linkState == LinkVisualState.DISCONNECTING
        val disconnectBtn = TextView(context).apply {
            text = if (disconnecting) "正在断开…" else "断开连接"
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MENU_TITLE_SP)
            setTextColor(Colors.WHITE)
            gravity = Gravity.CENTER
            isEnabled = !disconnecting
            alpha = if (disconnecting) 0.5f else 1f
            background = IndustrialTheme.tactileButtonDrawable(
                context = context,
                fillColor = Colors.SIGNAL_ORANGE,
                shadowColor = Colors.SIGNAL_ORANGE_SHADOW,
                radiusDp = Dimens.PILL_RADIUS_DP,
                shadowOffsetDp = 3f,
                pressOffsetDp = 1f,
            )
            setPadding(0, 0, 0, dp(context, 3f))
            setOnClickListener {
                dismissAnimated { onDisconnect() }
            }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1.4f, pressScale = 0.982f)
        }
        sheet.addView(
            disconnectBtn,
            LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 44f)).apply {
                bottomMargin = dp(context, 8f)
            },
        )

        val subRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        subRow.addView(
            secondaryButton("蓝牙设置") {
                dismissAnimated { onOpenBluetoothSettings() }
            },
            LinearLayout.LayoutParams(0, dp(context, 42f), 1f).apply { marginEnd = dp(context, 8f) },
        )
        subRow.addView(
            secondaryButton("忘记设备") {
                dismissAnimated { onForgetDevice() }
            },
            LinearLayout.LayoutParams(0, dp(context, 42f), 1f),
        )
        sheet.addView(subRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        presentDialog(sheet)
    }

    fun dismiss() {
        dismissing = false
        sheetView?.animate()?.cancel()
        sheetView = null
        dialog?.dismiss()
        dialog = null
    }

    private fun dismissAnimated(afterDismiss: () -> Unit = {}) {
        val currentDialog = dialog
        val currentSheet = sheetView
        if (currentDialog == null || currentSheet == null || dismissing) {
            dismiss()
            afterDismiss()
            return
        }
        if (!TactileMotion.animationsEnabled()) {
            dismiss()
            afterDismiss()
            return
        }
        dismissing = true
        val slideOut = currentSheet.height.takeIf { it > 0 }?.toFloat() ?: dpF(context, 320f)
        currentSheet.animate().cancel()
        currentSheet.animate()
            .translationY(slideOut)
            .alpha(0.6f)
            .setDuration(TactileMotion.SHEET_EXIT_MS)
            .setInterpolator(TactileMotion.EASE_OUT_QUINT)
            .withEndAction {
                dismiss()
                afterDismiss()
            }
            .start()
    }

    private fun createSheetContainer(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val r = dpF(context, 24f)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Colors.CARD_BG)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        val baseBottom = dp(context, 20f)
        setPadding(dp(context, 18f), dp(context, 12f), dp(context, 18f), baseBottom)
        setOnApplyWindowInsetsListener { v, insets ->
            val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            v.setPadding(dp(context, 18f), dp(context, 12f), dp(context, 18f), baseBottom + bottomInset)
            insets
        }

        // 顶部拉手
        val handle = View(context).apply {
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = 0xFFD2CCC0.toInt(),
                radiusDp = Dimens.PILL_RADIUS_DP,
            )
        }
        addView(
            handle,
            LinearLayout.LayoutParams(dp(context, 36f), dp(context, 4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 12f)
            },
        )
    }

    private fun sheetTitle(textValue: String): TextView = TextView(context).apply {
        text = textValue
        typeface = Type.SANS_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(Colors.INK_PRIMARY)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(context, 6f)
        }
    }

    private fun warningNotice(message: String): TextView = TextView(context).apply {
        text = message
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(0xFF9E3414.toInt())
        background = IndustrialTheme.roundedRectDrawable(
            context = context,
            fillColor = 0xFFFFF4EE.toInt(),
            radiusDp = 10f,
            strokeColor = 0xFFF2C8B3.toInt(),
            strokeDp = 1f,
        )
        setPadding(dp(context, 10f), dp(context, 7f), dp(context, 10f), dp(context, 7f))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(context, 12f)
        }
    }

    private fun buildDeviceRow(entry: DevicePickerEntry, onClick: () -> Unit): LinearLayout {
        val isBle = entry.category == DeviceCategory.AVOID_BLE
        val isRec = entry.category == DeviceCategory.RECOMMENDED_CLASSIC

        val rowBg = when {
            isBle -> 0xFFFFF8F4.toInt()
            isRec -> 0xFFFFFFFF.toInt()
            else -> Colors.SURFACE_TROUGH
        }
        val rowStroke = when {
            isBle -> 0xFFF2C5AE.toInt()
            isRec -> Colors.CARD_BORDER
            else -> Colors.DIVIDER
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = TactileMotion.roundedRippleDrawable(
                content = IndustrialTheme.roundedRectDrawable(
                    context = context,
                    fillColor = rowBg,
                    radiusDp = 13f,
                    strokeColor = rowStroke,
                    strokeDp = 1.2f,
                ),
                radiusPx = dpF(context, 13f),
                rippleColor = if (isBle) 0x1AB43822 else 0x16181C20,
            )
            setPadding(dp(context, 13f), dp(context, 11f), dp(context, 12f), dp(context, 11f))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(context, 8f)
            }
            setOnClickListener { onClick() }
            TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.986f)
        }

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val nameView = TextView(context).apply {
            text = entry.displayName
            typeface = Type.SANS_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.MENU_TITLE_SP)
            setTextColor(if (isBle) 0xFF8C361C.toInt() else Colors.INK_PRIMARY)
            maxLines = 1
        }
        val metaView = TextView(context).apply {
            text = entry.metaText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (isBle) 0xFFB43822.toInt() else Colors.INK_MUTED)
            maxLines = 1
        }
        textCol.addView(nameView)
        textCol.addView(
            metaView,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(context, 2f)
            },
        )
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 8f)
        })

        val tagBg = when (entry.category) {
            DeviceCategory.RECOMMENDED_CLASSIC -> 0xFFE3F6F1.toInt()
            DeviceCategory.OTHER_CLASSIC -> Colors.SANDSTONE_BG
            DeviceCategory.AVOID_BLE -> 0xFFFDECE8.toInt()
        }
        val tagColor = when (entry.category) {
            DeviceCategory.RECOMMENDED_CLASSIC -> 0xFF006E5C.toInt()
            DeviceCategory.OTHER_CLASSIC -> Colors.INK_SECONDARY
            DeviceCategory.AVOID_BLE -> 0xFFB43822.toInt()
        }
        val tag = TextView(context).apply {
            text = entry.tagText
            typeface = Type.MONO_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(tagColor)
            setPadding(dp(context, 8f), dp(context, 3f), dp(context, 8f), dp(context, 3f))
            background = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = tagBg,
                radiusDp = Dimens.PILL_RADIUS_DP,
            )
        }
        row.addView(tag, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        return row
    }

    private fun specRow(label: String, value: String, isLast: Boolean = false): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = if (isLast) 0 else dp(context, 6f)
            }
            addView(
                TextView(context).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
                    setTextColor(Colors.INK_MUTED)
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            addView(
                TextView(context).apply {
                    text = value
                    typeface = Type.MONO_BOLD
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
                    setTextColor(Colors.INK_PRIMARY)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
        }

    private fun secondaryButton(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        typeface = Type.SANS_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Type.BODY_SP)
        setTextColor(Colors.INK_PRIMARY)
        gravity = Gravity.CENTER
        background = TactileMotion.roundedRippleDrawable(
            content = IndustrialTheme.roundedRectDrawable(
                context = context,
                fillColor = Colors.SANDSTONE_BG,
                radiusDp = 12f,
                strokeColor = Colors.CARD_BORDER,
                strokeDp = 1.2f,
            ),
            radiusPx = dpF(context, 12f),
        )
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 42f))
        setOnClickListener { onClick() }
        TactileMotion.attachTactilePress(this, pressTranslationDp = 1f, pressScale = 0.982f)
    }

    private fun presentDialog(content: View) {
        dismissing = false
        val d = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(content)
            setCancelable(true)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setWindowAnimations(0)
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setGravity(Gravity.BOTTOM)
                setLayout(MATCH_PARENT, WRAP_CONTENT)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.46f)
            }
            setOnCancelListener {
                sheetView = null
                dialog = null
                dismissing = false
            }
        }
        dialog = d
        sheetView = content
        d.show()
        if (TactileMotion.animationsEnabled()) {
            content.alpha = 0.85f
            content.translationY = dpF(context, 340f)
            content.post {
                val slideIn = content.height.takeIf { it > 0 }?.toFloat() ?: dpF(context, 340f)
                content.translationY = slideIn
                content.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(TactileMotion.SHEET_ENTER_MS)
                    .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                    .withLayer()
                    .start()
            }
        }
    }
}

package io.github.yingdu.sample

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yingdu.api.GlassesSnapshot
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** 仅负责绘制与显示。替换此页面无需修改服务、驱动或协议。 */
internal class DebugPage(context: Context) : ScrollView(context) {
    private val navy = Color.rgb(16, 50, 68)
    private val teal = Color.rgb(0, 103, 89)
    private val muted = Color.rgb(74, 96, 107)
    private val body = column().also { addView(it) }
    private val header = column().apply {
        setBackgroundColor(navy)
        label("Nimo Scaffold", 16, Color.rgb(91, 229, 199))
    }
    private val status = header.label("", 24, Color.WHITE)
    private val info = header.label("", 15, Color.WHITE)
    private val connection = column()
    private val error = connection.label("", 15, Color.rgb(168, 42, 25)).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val connect = Button(context).apply {
        backgroundTintList = ColorStateList.valueOf(teal)
        setTextColor(Color.WHITE)
        connection.addView(this, MATCH_PARENT, WRAP_CONTENT)
    }
    val forget = button("忘记设备")
    val bluetooth = button("蓝牙设置")
    private val permissions = connection.apply { row(forget, bluetooth) }.label("")
    val notifications = button("允许通知")
    val settings = button("应用设置")

    private val output = column().apply {
        label("眼镜显示", 18, navy)
        label("就绪后发文字，单击右镜腿可更新问候。")
    }
    val text = button("发文字")
    val image = button("发测试图")
    val quit = button("退出显示")
    private val events = column()
    private val log = events.label("", 14).apply { typeface = Typeface.MONOSPACE }
    private val records = ArrayDeque<String>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")
    val legal = button("开源与隐私")
    val stop = button("停止并退出")

    init {
        setBackgroundColor(Color.rgb(239, 244, 246))
        body.setPadding(0, 0, 0, 0)
        body.addView(header)
        body.addView(connection)
        connection.row(notifications, settings)
        body.addView(output)
        output.row(text, image, quit)
        body.addView(events)
        events.row(TextView(context).apply {
            text = "事件记录"
            textSize = 18f
            setTextColor(navy)
        }, button("清空记录").apply {
            setOnClickListener {
                records.clear()
                log.text = "暂无事件"
            }
        }, index = 0)
        log.text = "暂无事件"
        events.row(legal, stop)
        message(null)
        render(null, false, false)
    }

    fun render(value: GlassesSnapshot?, granted: Boolean, notify: Boolean) {
        status.text = when {
            value == null -> "等待连接服务"
            value.idle -> "未连接"
            else -> "${deviceLabel(value.deviceName)} · ${value.stage()}"
        }
        info.text = if (value == null || value.idle) "请先在系统蓝牙设置中配对眼镜。" else value.details()
        permissions.text = "蓝牙连接 ${if (granted) "已授权" else "未授权"}  ·  通知 ${if (notify) "已开启" else "未开启（可选）"}"
        notifications.visibility = if (notify) GONE else VISIBLE
        connect.text = when {
            value == null -> "正在绑定服务"
            value.disconnecting -> "正在断开"
            !value.idle -> "断开连接"
            !granted -> "允许蓝牙连接"
            else -> "选择已配对设备并连接"
        }
        connect.isEnabled = value != null && !value.disconnecting
        forget.isEnabled = value != null
        stop.isEnabled = value != null
        text.isEnabled = granted && value?.ready == true
        image.isEnabled = text.isEnabled
        quit.isEnabled = value != null && !value.idle && !value.disconnecting
        quit.text = if ((value?.retry ?: 0) > 0) "取消重发" else "退出显示"
    }

    fun message(reason: String?) {
        error.text = reason
        error.visibility = if (reason == null) GONE else VISIBLE
    }

    fun record(event: String) {
        if (records.size == 16) records.removeLast()
        records.addFirst("${LocalTime.now().format(clock)}  $event")
        log.text = records.joinToString("\n")
    }

    private fun dp(px: Int) = (px * resources.displayMetrics.density).roundToInt()

    private fun column() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(12))
        setBackgroundColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            .apply { bottomMargin = dp(6) }
    }

    private fun LinearLayout.label(title: String, size: Int = 14, color: Int = muted) =
        TextView(context).also {
            it.text = title
            it.textSize = size.toFloat()
            it.setTextColor(color)
            it.setPadding(0, dp(4), 0, dp(4))
            addView(it)
        }

    private fun button(title: String) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        text = title
        textSize = 15f
        minimumHeight = dp(48)
        setPadding(dp(3), 0, dp(3), 0)
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(teal, Color.GRAY)
        ))
    }

    private fun LinearLayout.row(vararg items: View, index: Int = -1) {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (item in items) addView(item, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }, index)
    }
}

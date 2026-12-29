// Nimo Scaffold 修改：仅展示随附的本地许可和设备数据说明。
package io.github.yingdu

import android.app.Activity
import android.app.AlertDialog

internal object Legal {
    private val notices = linkedMapOf(
        "来源与版权" to "licenses/NOTICE.txt",
        "Apache License 2.0" to "licenses/Apache-2.0.txt",
        "Fusion Pixel Font" to "fonts/OFL-Fusion-Pixel.txt",
        "GNU Unifont" to "fonts/OFL-Unifont.txt",
    )

    fun show(activity: Activity) {
        val titles = notices.keys.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("开源声明与隐私说明")
            .setMessage("连接成功后仅在本机记住最后一台眼镜的蓝牙地址，可在应用中忘记。应用不联网，眼镜麦克风默认关闭。")
            .setPositiveButton("查看许可") { _, _ ->
                AlertDialog.Builder(activity)
                    .setItems(titles) { _, index ->
                        val title = titles[index]
                        val path = notices.getValue(title)
                        val body = activity.assets.open(path).bufferedReader().use { it.readText() }
                        AlertDialog.Builder(activity).setTitle(title).setMessage(body)
                            .setPositiveButton(android.R.string.ok, null).show()
                    }.show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}

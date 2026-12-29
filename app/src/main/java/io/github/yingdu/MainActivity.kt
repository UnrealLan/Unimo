// Nimo Scaffold 修改：单页示例，启动只绑定服务，用户手选设备后才连接。
package io.github.yingdu

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import io.github.yingdu.api.*
import io.github.yingdu.features.HelloGlasses
import io.github.yingdu.features.TestPattern
import io.github.yingdu.sample.*

class MainActivity : Activity(), ServiceConnection, GlassesListener {
    private lateinit var page: DebugPage
    private var bound = false
    private var session: GlassesSession? = null
    private var host: AppHost? = null
    private var picker: AlertDialog? = null
    private var previous: GlassesSnapshot? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = DebugPage(this)
        setContentView(page)
        page.connect.setOnClickListener {
            val current = session ?: return@setOnClickListener
            when {
                !current.snapshot.idle -> current.disconnect()
                Build.VERSION.SDK_INT >= 31 && !allowed(BLUETOOTH_CONNECT) ->
                    requestPermissions(arrayOf(BLUETOOTH_CONNECT), REQUEST_BT)
                else -> chooseDevice(current)
            }
        }
        page.bluetooth.setOnClickListener { openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        page.settings.setOnClickListener {
            openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        page.notifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33 && !allowed(POST_NOTIFICATIONS)) {
                requestPermissions(arrayOf(POST_NOTIFICATIONS), REQUEST_NOTIFY)
            } else {
                openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        page.forget.setOnClickListener {
            session?.forgetDevice()
            page.record("已忘记设备，系统配对不变")
        }
        page.text.setOnClickListener {
            val current = session ?: return@setOnClickListener
            host?.open(HelloGlasses(current) { result ->
                result.onSuccess { accepted("文字") }.onFailure(::failed)
            })?.onFailure(::failed)
        }
        page.image.setOnClickListener {
            host?.open(TestPattern)?.onSuccess { accepted("测试图") }?.onFailure(::failed)
        }
        page.quit.setOnClickListener { host?.quit() }
        page.stop.setOnClickListener {
            detach(shutdown = true)
            finish()
        }
        page.legal.setOnClickListener { Legal.show(this) }
    }

    override fun onStart() {
        super.onStart()
        bound = bindService(Intent(this, GlassesService::class.java), this, BIND_AUTO_CREATE)
        if (!bound) warn("无法绑定连接服务，请重新打开应用。")
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (!bound) return
        val current = (service as GlassesService.LocalBinder).session
        session = current
        current.setVisible(true)
        current.addListener(this)
        host = AppHost(current)
    }

    override fun onServiceDisconnected(name: ComponentName) {
        detach()
        warn("连接服务已中断。")
    }

    override fun onStop() {
        // 示例只在手机页面可见时显示，手动建立的连接由前台服务继续维持。
        detach()
        if (bound) unbindService(this)
        bound = false
        super.onStop()
    }

    private fun detach(shutdown: Boolean = false) {
        picker?.dismiss()
        picker = null
        val current = session
        current?.removeListener(this)
        current?.setVisible(false)
        if (shutdown) current?.shutdown()
        host?.close()
        host = null
        session = null
        previous = null
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun allowed(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val granted = Build.VERSION.SDK_INT < 31 || allowed(BLUETOOTH_CONNECT)
        val notify = getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        page.render(session?.snapshot, granted, notify)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        refresh()
        val granted = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (code) {
            REQUEST_BT -> if (granted) {
                page.message(null)
                page.record("蓝牙已授权，请选择设备")
            } else onError(GlassesError.PERMISSION)
            REQUEST_NOTIFY -> if (granted) page.record("已允许连接通知")
                else warn("通知未授权，仍可连接。可在应用设置中开启。")
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            warn("无法打开设置，请从系统设置进入。")
        }
    }

    private fun chooseDevice(current: GlassesSession) {
        val paired = current.pairedDevices().getOrElse { failed(it); return }
        if (paired.isEmpty()) {
            warn("没有已配对设备，请先在蓝牙设置中配对眼镜。")
            return
        }
        val names = paired.map {
            deviceLabel(it.name) + (if (it.remembered) " · 上次使用" else "") +
                (if (!it.likelyNimo) " · 请确认型号" else "")
        }
        page.message(null)
        picker = AlertDialog.Builder(this)
            .setTitle("点选眼镜连接，请避开 _BLE")
            .setItems(names.toTypedArray()) { _, index ->
                current.connect(paired[index]).onFailure(::failed)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onSnapshot(value: GlassesSnapshot) {
        val last = previous
        if (last?.stage() != value.stage()) page.record(value.stage())
        if (last == null || last.lastError != value.lastError || value.ready && !last.ready) {
            page.message(value.lastError?.hint())
        }
        previous = value
        refresh()
    }

    override fun onInput(input: GlassesInput) = page.record("眼镜 · ${input.label()}")
    override fun onPageLost(appId: Int) = page.record("眼镜已离开示例页")
    override fun onTwsReconnected() = page.record("左右镜腿已重新互联")
    override fun onError(error: GlassesError) = warn(error.hint())

    private fun accepted(type: String) {
        page.message(null)
        page.record("$type · 请求已受理")
    }

    private fun failed(cause: Throwable) {
        warn((cause as? GlassesException)?.error?.hint() ?: "操作失败，请重试。")
        refresh()
    }

    private fun warn(reason: String) {
        page.message(reason)
        page.record(reason)
    }

    private companion object {
        const val REQUEST_BT = 1
        const val REQUEST_NOTIFY = 2
    }
}

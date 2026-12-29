// Nimo Scaffold 修改：从 Apps.kt 提取可选的应用生命周期，允许纯文字功能。
package io.github.yingdu.api

import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState

interface GlassesApp {
    fun onOpen() {}
    fun onInput(input: GlassesInput) {}
    /** 可选的 2bpp 图片，纯文字应用直接调用 session.showText。 */
    fun render(): ByteArray? = null
    /** 在这里取消功能自己的异步任务。宿主负责退出显示。 */
    fun onClose() {}
}

/** 每个会话使用一个宿主，随其所有者 close。只向当前功能分发输入。 */
class AppHost(private val session: GlassesSession) : GlassesListener, AutoCloseable {
    private var current: GlassesApp? = null
    private var closed = false

    init { session.addListener(this) }

    fun open(app: GlassesApp): Result<Unit> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        if (!session.snapshot.ready) return Result.failure(GlassesException(GlassesError.NOT_READY))
        quit()
        current = app
        app.onOpen()
        return redraw(app).onFailure { quit() }
    }

    fun redraw(app: GlassesApp): Result<Unit> {
        if (current !== app) return Result.failure(GlassesException(GlassesError.NOT_READY))
        return app.render()?.let(session::showImage) ?: Result.success(Unit)
    }

    fun quit() {
        val app = current ?: return
        current = null
        try { app.onClose() } finally { session.quitCurrent() }
    }

    override fun onInput(input: GlassesInput) {
        if (input == GlassesInput.EXITED) quit() else current?.onInput(input)
    }

    override fun onPageLost(appId: Int) = quit()
    override fun onError(error: GlassesError) {
        if (error == GlassesError.BUSY) quit()
    }

    override fun onSnapshot(value: GlassesSnapshot) {
        if (value.disconnecting || value.state == LinkState.DISCONNECTED && value.retry == 0) quit()
    }

    override fun close() {
        closed = true
        session.removeListener(this)
        quit()
    }
}

package io.github.yingdu.appcore

import io.github.yingdu.GlassesInput
import io.github.yingdu.api.AppHost
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesException
import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSnapshot

enum class ToggleOutcome {
    OPENED,
    QUIT,
}

/** 协调器对外暴露的不可变活跃应用与 HUD 镜像状态。 */
data class CoordinatorState(
    val activeModuleId: String? = null,
    val activeModuleTitle: String? = null,
    val hudPreview: HudPreview = HudPreview.Idle,
) {
    val hasActiveApp: Boolean get() = activeModuleId != null
}

/**
 * 包装现有 [AppHost]（不修改底层驱动与公开会话接口），集中管理：
 * - 当前活跃 [AppModule] 追踪与卡带二次点按退出；
 * - 图像类应用 2bpp 帧自动截获与文本类应用 HUD 镜像分发；
 * - 断线重试排队期间取消重发（`quitDisplay()` 兜底调用 `session.quitCurrent()`）；
 * - 退页与断线时自动停麦。
 */
class AppCoordinator(
    private val session: GlassesSession,
    private val onStateChanged: (CoordinatorState) -> Unit = {},
    private val onAppResult: (AppModule, Result<Unit>) -> Unit = { _, _ -> },
    private val onMicAutoStopped: () -> Unit = {},
) : GlassesListener, AutoCloseable {

    private val host = AppHost(session)
    private var activeApp: CoordinatedApp? = null
    private var activeModule: AppModule? = null
    private var preview: HudPreview = HudPreview.Idle
    private var lastMicRequested: Boolean = session.snapshot.micRequested
    private var closed: Boolean = false

    val state: CoordinatorState
        get() = CoordinatorState(
            activeModuleId = activeModule?.id,
            activeModuleTitle = activeModule?.let { "${it.slotLabel} ${it.shortTitle}" },
            hudPreview = preview,
        )

    init {
        session.addListener(this)
    }

    /** 点击卡带：若已激活同一模块则退出显示；否则启动该模块。 */
    fun toggle(module: AppModule): Result<ToggleOutcome> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        if (!session.snapshot.ready) return Result.failure(GlassesException(GlassesError.NOT_READY))
        if (activeModule?.id == module.id) {
            return quitDisplay().map { ToggleOutcome.QUIT }
        }
        return open(module).map { ToggleOutcome.OPENED }
    }

    /** 显式打开指定模块并绑定 HUD 镜像通道。 */
    fun open(module: AppModule): Result<Unit> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        if (!session.snapshot.ready) return Result.failure(GlassesException(GlassesError.NOT_READY))

        // 先干净关闭旧应用并停麦，避免旧应用 onClose 影响新应用状态。
        if (activeApp != null) {
            host.quit()
            stopMicIfNeeded(autoTriggered = true)
        }

        lateinit var wrapper: CoordinatedApp
        val delegate = module.createGlassesApp(
            session = session,
            mirror = { nextPreview ->
                if (!closed && activeApp === wrapper) {
                    updatePreview(nextPreview)
                }
            },
            onResult = { result ->
                if (!closed) onAppResult(module, result)
            },
        )
        wrapper = CoordinatedApp(module, delegate)
        activeApp = wrapper
        activeModule = module
        preview = HudPreview.Idle
        emitState()

        val openResult = host.open(wrapper)
        if (openResult.isFailure) {
            if (activeApp === wrapper) {
                clearActiveState()
            }
            return openResult
        }

        if (module.requiresMic && session.snapshot.micAvailable && !session.snapshot.micRequested) {
            session.micStart()
        }
        return Result.success(Unit)
    }

    /** 触发当前图像应用重绘并同步更新手机端 2bpp HUD 镜像。 */
    fun redrawCurrent(): Result<Unit> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        val current = activeApp ?: return Result.failure(GlassesException(GlassesError.NOT_READY))
        return host.redraw(current)
    }

    /**
     * 退出当前显示或取消重连期间的待重发内容，同时确保麦克风关闭。
     * 即使当前协调器没有本地活跃实例（例如重连排队中重绑 Activity），仍会直接调用 `session.quitCurrent()`。
     */
    fun quitDisplay(): Result<Unit> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        val hadApp = activeApp != null
        val result = if (hadApp) {
            host.quit()
            Result.success(Unit)
        } else {
            session.quitCurrent()
        }
        if (activeApp != null || activeModule != null || preview != HudPreview.Idle) {
            clearActiveState()
        }
        stopMicIfNeeded(autoTriggered = true)
        return result
    }

    /** 显式开关麦克风（仅在眼镜就绪且支持麦克风时生效）。 */
    fun setMicEnabled(enable: Boolean): Result<Unit> {
        if (closed) return Result.failure(GlassesException(GlassesError.CLOSED))
        return if (enable) session.micStart() else session.micStop()
    }

    override fun onSnapshot(value: GlassesSnapshot) {
        if (closed) return
        val wasMic = lastMicRequested
        lastMicRequested = value.micRequested
        if (!value.ready) {
            if (value.micRequested) {
                lastMicRequested = false
                session.micStop()
                onMicAutoStopped()
            } else if (wasMic) {
                lastMicRequested = false
                onMicAutoStopped()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        session.removeListener(this)
        val shouldStopMic = session.snapshot.ready && session.snapshot.micRequested
        host.close()
        if (activeApp != null || activeModule != null || preview != HudPreview.Idle) {
            activeApp = null
            activeModule = null
            preview = HudPreview.Idle
        }
        if (shouldStopMic && session.snapshot.ready && session.snapshot.micRequested) {
            session.micStop()
            onMicAutoStopped()
        }
    }

    private fun updatePreview(next: HudPreview) {
        if (preview == next) return
        preview = next
        emitState()
    }

    private fun clearActiveState() {
        val changed = activeApp != null || activeModule != null || preview != HudPreview.Idle
        activeApp = null
        activeModule = null
        preview = HudPreview.Idle
        if (changed) emitState()
    }

    private fun stopMicIfNeeded(autoTriggered: Boolean) {
        if (session.snapshot.ready && session.snapshot.micRequested) {
            session.micStop()
            lastMicRequested = false
            if (autoTriggered) onMicAutoStopped()
        }
    }

    private fun emitState() {
        if (!closed) onStateChanged(state)
    }

    private inner class CoordinatedApp(
        val module: AppModule,
        private val delegate: GlassesApp,
    ) : GlassesApp {
        override fun onOpen() {
            delegate.onOpen()
        }

        override fun onInput(input: GlassesInput) {
            delegate.onInput(input)
        }

        override fun render(): ByteArray? {
            val frame = delegate.render() ?: return null
            if (!closed && activeApp === this) {
                updatePreview(
                    HudPreview.Image2bpp(
                        title = "${module.slotLabel} ${module.shortTitle}",
                        packed2bpp = frame.copyOf(),
                    ),
                )
            }
            return frame
        }

        override fun onClose() {
            try {
                delegate.onClose()
            } finally {
                if (activeApp === this) {
                    clearActiveState()
                }
                if (!closed) {
                    stopMicIfNeeded(autoTriggered = true)
                }
            }
        }
    }
}

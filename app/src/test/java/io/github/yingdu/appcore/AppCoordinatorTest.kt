package io.github.yingdu.appcore

import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesException
import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import io.github.yingdu.api.PairedDevice
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCoordinatorTest {

    @Test
    fun registryPreservesOrderFiltersConfigurableModulesAndRejectsDuplicates() {
        val m1 = textModule(id = "hello", slot = "01", title = "问候", configurable = false)
        val m2 = imageModule(id = "pattern", slot = "02", title = "测试图")
        val m3 = textModule(id = "checklist", slot = "03", title = "清单", configurable = true)

        val registry = AppRegistry(listOf(m1, m2)).register(m3)
        assertEquals(listOf("hello", "pattern", "checklist"), registry.modules.map { it.id })
        assertEquals(m2, registry.findById("pattern"))
        assertNull(registry.findById("missing"))
        assertEquals(listOf("checklist"), registry.configurableModules().map { it.id })

        assertThrows(IllegalArgumentException::class.java) {
            registry.register(m1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(textModule(id = "  ", slot = "04", title = "空"))
        }
    }

    @Test
    fun refusesOpeningWhenNotReady() {
        val session = FakeSession(GlassesSnapshot(LinkState.DISCONNECTED))
        val coordinator = AppCoordinator(session)
        val module = textModule(id = "hello", slot = "01", title = "问候")

        for (state in listOf(
            GlassesSnapshot(LinkState.DISCONNECTED),
            GlassesSnapshot(LinkState.CONNECTING),
            GlassesSnapshot(LinkState.HANDSHAKING),
            GlassesSnapshot(LinkState.DISCONNECTED, retry = 1),
            GlassesSnapshot(LinkState.READY, disconnecting = true),
        )) {
            session.pushSnapshot(state)
            val result = coordinator.toggle(module)
            assertTrue(result.isFailure)
            assertEquals(GlassesError.NOT_READY, (result.exceptionOrNull() as GlassesException).error)
            assertNull(coordinator.state.activeModuleId)
        }
        assertTrue(session.texts.isEmpty())
        coordinator.close()
    }

    @Test
    fun toggleActiveCartridgeQuitsDisplayAndMirrorsTextUpdates() {
        val session = FakeSession(GlassesSnapshot(LinkState.READY))
        val states = mutableListOf<CoordinatorState>()
        val coordinator = AppCoordinator(session, onStateChanged = { states.add(it) })
        val hello = textModule(id = "hello", slot = "01", title = "问候")

        // 首次点击开启并镜像文本
        assertEquals(ToggleOutcome.OPENED, coordinator.toggle(hello).getOrThrow())
        assertEquals("hello", coordinator.state.activeModuleId)
        assertEquals("01 问候", coordinator.state.activeModuleTitle)
        assertEquals(
            HudPreview.Text(title = "01 问候", body = "你好，Nimo！"),
            coordinator.state.hudPreview,
        )

        // 右侧单击更新文字与镜像
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(
            HudPreview.Text(title = "01 问候", body = "收到右侧单击"),
            coordinator.state.hudPreview,
        )
        assertEquals(listOf("你好，Nimo！", "收到右侧单击"), session.texts)

        // 再次点击已激活卡带即退出显示
        assertEquals(ToggleOutcome.QUIT, coordinator.toggle(hello).getOrThrow())
        assertNull(coordinator.state.activeModuleId)
        assertEquals(HudPreview.Idle, coordinator.state.hudPreview)
        assertEquals(1, session.quitCalls)

        // 退出后不再响应输入
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(2, session.texts.size)
        assertTrue(states.isNotEmpty())
        coordinator.close()
    }

    @Test
    fun captures2bppImageMirrorSupportsRedrawAndRollsBackOnShowImageFailure() {
        val session = FakeSession(GlassesSnapshot(LinkState.READY))
        val coordinator = AppCoordinator(session)
        var frameByte: Byte = 0x1B
        val pattern = imageModule(id = "pattern", slot = "02", title = "测试图") {
            ByteArray(Hud2bppDecoder.EXPECTED_BYTES) { frameByte }
        }

        coordinator.open(pattern).getOrThrow()
        assertEquals("pattern", coordinator.state.activeModuleId)
        val firstPreview = coordinator.state.hudPreview as HudPreview.Image2bpp
        assertEquals("02 测试图", firstPreview.title)
        assertEquals(Hud2bppDecoder.EXPECTED_BYTES, firstPreview.packed2bpp.size)
        assertEquals(0x1B.toByte(), firstPreview.packed2bpp[0])
        assertEquals(1, session.images.size)

        // 重绘同步更新手机镜像与眼镜图像
        frameByte = 0xE4.toByte()
        coordinator.redrawCurrent().getOrThrow()
        val redrawn = coordinator.state.hudPreview as HudPreview.Image2bpp
        assertArrayEquals(ByteArray(Hud2bppDecoder.EXPECTED_BYTES) { 0xE4.toByte() }, redrawn.packed2bpp)
        assertEquals(2, session.images.size)

        // showImage 失败时自动回滚激活态与镜像
        session.failNextImage = GlassesError.WRITE
        val failResult = coordinator.open(pattern)
        assertTrue(failResult.isFailure)
        assertNull(coordinator.state.activeModuleId)
        assertEquals(HudPreview.Idle, coordinator.state.hudPreview)
        coordinator.close()
    }

    @Test
    fun switchingModulesIgnoresStaleMirrorFromPreviousApp() {
        val session = FakeSession(GlassesSnapshot(LinkState.READY))
        val coordinator = AppCoordinator(session)
        var leakedMirrorA: ((HudPreview) -> Unit)? = null
        val modA = object : AppModule {
            override val id = "a"
            override val slotLabel = "01"
            override val shortTitle = "甲"
            override val glyphHint = "A"
            override val icon = SymbolIcon.HELLO
            override fun createGlassesApp(
                session: GlassesSession,
                mirror: (HudPreview) -> Unit,
                onResult: (Result<Unit>) -> Unit,
            ): GlassesApp {
                leakedMirrorA = mirror
                return object : GlassesApp {
                    override fun onOpen() {
                        mirror(HudPreview.Text("01 甲", "A-OPEN"))
                        onResult(session.showText("A-OPEN"))
                    }
                }
            }
        }
        val modB = textModule(id = "b", slot = "02", title = "乙")

        coordinator.open(modA).getOrThrow()
        coordinator.open(modB).getOrThrow()
        assertEquals("b", coordinator.state.activeModuleId)

        // 旧模块迟到的镜像回调不得覆盖新模块预览
        leakedMirrorA!!.invoke(HudPreview.Text("01 甲", "STALE"))
        assertEquals(HudPreview.Text("02 乙", "你好，Nimo！"), coordinator.state.hudPreview)
        coordinator.close()
    }

    @Test
    fun retryQueueAllowsCancellingResendWithOrWithoutLocalActiveApp() {
        val session = FakeSession(GlassesSnapshot(LinkState.READY))
        val coordinator = AppCoordinator(session)
        val hello = textModule(id = "hello", slot = "01", title = "问候")

        // 1. 投屏中进入重连排队 -> quitDisplay 退出应用并取消重发
        coordinator.open(hello).getOrThrow()
        session.pushSnapshot(GlassesSnapshot(state = LinkState.DISCONNECTED, retry = 2))
        assertEquals("hello", coordinator.state.activeModuleId)

        coordinator.quitDisplay().getOrThrow()
        assertNull(coordinator.state.activeModuleId)
        assertEquals(HudPreview.Idle, coordinator.state.hudPreview)
        assertEquals(1, session.quitCalls)

        // 2. 重绑后无本地活跃实例但仍在重连排队 -> quitDisplay 仍直达 session.quitCurrent()
        coordinator.quitDisplay().getOrThrow()
        assertEquals(2, session.quitCalls)
        coordinator.close()
    }

    @Test
    fun autoStopsMicOnQuitHardwareExitDisconnectAndClose() {
        val session = FakeSession(GlassesSnapshot(LinkState.READY, micAvailable = true))
        var autoStops = 0
        val coordinator = AppCoordinator(session, onMicAutoStopped = { autoStops++ })
        val micModule = textModule(id = "voice", slot = "06", title = "语音", requiresMic = true)

        // 1. 打开需麦模块自动开麦；二次点击退页自动停麦
        coordinator.toggle(micModule).getOrThrow()
        assertEquals(1, session.micStarts)
        assertTrue(session.snapshot.micRequested)

        coordinator.toggle(micModule).getOrThrow()
        assertEquals(1, session.micStops)
        assertFalse(session.snapshot.micRequested)
        assertEquals(1, autoStops)

        // 2. 硬件 EXITED / onPageLost / BUSY 自动停麦并清除激活态
        coordinator.open(micModule).getOrThrow()
        session.emitInput(GlassesInput.EXITED)
        assertNull(coordinator.state.activeModuleId)
        assertFalse(session.snapshot.micRequested)
        assertEquals(2, session.micStops)

        coordinator.open(micModule).getOrThrow()
        session.emitPageLost(1)
        assertNull(coordinator.state.activeModuleId)
        assertFalse(session.snapshot.micRequested)
        assertEquals(3, session.micStops)

        coordinator.open(micModule).getOrThrow()
        session.emitError(GlassesError.BUSY)
        assertNull(coordinator.state.activeModuleId)
        assertFalse(session.snapshot.micRequested)
        assertEquals(4, session.micStops)

        // 3. 断线自动停麦（含同步重入快照不重复触发）
        coordinator.open(micModule).getOrThrow()
        val beforeDisconnectStops = autoStops
        val beforeMicStops = session.micStops
        session.pushSnapshot(GlassesSnapshot(state = LinkState.DISCONNECTED, retry = 1, micRequested = true))
        assertFalse(session.snapshot.micRequested)
        assertEquals(beforeMicStops + 1, session.micStops)
        assertEquals(beforeDisconnectStops + 1, autoStops)

        session.pushSnapshot(GlassesSnapshot(state = LinkState.DISCONNECTED, retry = 0, micRequested = false))
        assertNull(coordinator.state.activeModuleId)

        // 4. 手动开麦后 close() 自动停麦并拒绝后续操作
        session.pushSnapshot(GlassesSnapshot(state = LinkState.READY, micAvailable = true))
        coordinator.setMicEnabled(true).getOrThrow()
        assertTrue(session.snapshot.micRequested)
        coordinator.close()
        assertFalse(session.snapshot.micRequested)
        assertTrue(session.listeners.isEmpty())

        val closedResult = coordinator.open(micModule)
        assertTrue(closedResult.isFailure)
        assertEquals(GlassesError.CLOSED, (closedResult.exceptionOrNull() as GlassesException).error)
    }

    private fun textModule(
        id: String,
        slot: String,
        title: String,
        requiresMic: Boolean = false,
        configurable: Boolean = false,
    ): AppModule = object : AppModule {
        override val id = id
        override val slotLabel = slot
        override val shortTitle = title
        override val glyphHint = "→"
        override val icon = SymbolIcon.HELLO
        override val requiresMic = requiresMic
        override val hasConfigScreen = configurable

        override fun createGlassesApp(
            session: GlassesSession,
            mirror: (HudPreview) -> Unit,
            onResult: (Result<Unit>) -> Unit,
        ): GlassesApp = object : GlassesApp {
            override fun onOpen() {
                mirror(HudPreview.Text("$slot $title", "你好，Nimo！"))
                onResult(session.showText("你好，Nimo！"))
            }

            override fun onInput(input: GlassesInput) {
                if (input == GlassesInput.CLICK_RIGHT) {
                    mirror(HudPreview.Text("$slot $title", "收到右侧单击"))
                    onResult(session.showText("收到右侧单击"))
                }
            }
        }
    }

    private fun imageModule(
        id: String,
        slot: String,
        title: String,
        frameProvider: () -> ByteArray = { ByteArray(Hud2bppDecoder.EXPECTED_BYTES) },
    ): AppModule = object : AppModule {
        override val id = id
        override val slotLabel = slot
        override val shortTitle = title
        override val glyphHint = "2bpp"
        override val icon = SymbolIcon.TEST_PATTERN

        override fun createGlassesApp(
            session: GlassesSession,
            mirror: (HudPreview) -> Unit,
            onResult: (Result<Unit>) -> Unit,
        ): GlassesApp = object : GlassesApp {
            override fun render(): ByteArray = frameProvider()
        }
    }

    /** 最小可控会话替身，刻意不在 quitCurrent() 隐式停麦，以验证 AppCoordinator 显式停麦保障。 */
    private class FakeSession(initial: GlassesSnapshot) : GlassesSession {
        override var snapshot: GlassesSnapshot = initial
        val listeners = mutableListOf<GlassesListener>()
        val texts = mutableListOf<String>()
        val images = mutableListOf<ByteArray>()
        var quitCalls = 0
        var micStarts = 0
        var micStops = 0
        var failNextImage: GlassesError? = null

        override fun addListener(listener: GlassesListener) {
            if (listeners.none { it === listener }) {
                listeners.add(listener)
                listener.onSnapshot(snapshot)
            }
        }

        override fun removeListener(listener: GlassesListener) {
            listeners.removeAll { it === listener }
        }

        fun pushSnapshot(next: GlassesSnapshot) {
            snapshot = next
            listeners.toList().forEach { it.onSnapshot(next) }
        }

        fun emitInput(input: GlassesInput) {
            listeners.toList().forEach { it.onInput(input) }
        }

        fun emitPageLost(appId: Int) {
            listeners.toList().forEach { it.onPageLost(appId) }
        }

        fun emitError(error: GlassesError) {
            listeners.toList().forEach { it.onError(error) }
        }

        override fun showText(text: String, status: String?, page: DisplayPage): Result<Unit> {
            texts.add(text)
            return Result.success(Unit)
        }

        override fun showImage(packed2bpp: ByteArray): Result<Unit> {
            val err = failNextImage
            if (err != null) {
                failNextImage = null
                return Result.failure(GlassesException(err))
            }
            images.add(packed2bpp.copyOf())
            return Result.success(Unit)
        }

        override fun quitCurrent(): Result<Unit> {
            quitCalls++
            return Result.success(Unit)
        }

        override fun micStart(): Result<Unit> {
            if (!snapshot.ready) return Result.failure(GlassesException(GlassesError.NOT_READY))
            if (!snapshot.micAvailable) return Result.failure(GlassesException(GlassesError.MIC_UNAVAILABLE))
            micStarts++
            pushSnapshot(snapshot.copy(micRequested = true))
            return Result.success(Unit)
        }

        override fun micStop(): Result<Unit> {
            micStops++
            pushSnapshot(snapshot.copy(micRequested = false))
            return Result.success(Unit)
        }

        private fun unexpected(): Nothing = error("测试替身未预期调用")
        override fun setVisible(visible: Boolean) = unexpected()
        override fun pairedDevices(): Result<List<PairedDevice>> = unexpected()
        override fun connect(device: PairedDevice): Result<Unit> = unexpected()
        override fun forgetDevice() = unexpected()
        override fun disconnect() = unexpected()
        override fun shutdown() = unexpected()
        override fun setBrightnessLevel(level: Int): Result<Unit> = unexpected()
        override fun setDisplayLevel(axis: DisplayAxis, level: Int): Result<Unit> = unexpected()
        override fun setGlassesSetting(key: GlassesSetting, on: Boolean): Result<Unit> = unexpected()
        override fun popup(title: String, text: String): Result<Unit> = unexpected()
    }
}

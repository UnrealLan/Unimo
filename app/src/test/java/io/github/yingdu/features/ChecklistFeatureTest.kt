package io.github.yingdu.features

import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
import io.github.yingdu.api.AppHost
import io.github.yingdu.api.DisplayAxis
import io.github.yingdu.api.GlassesError
import io.github.yingdu.api.GlassesException
import io.github.yingdu.api.GlassesListener
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.api.GlassesSetting
import io.github.yingdu.api.GlassesSnapshot
import io.github.yingdu.api.PairedDevice
import io.github.yingdu.appcore.AppCoordinator
import io.github.yingdu.appcore.AppRegistry
import io.github.yingdu.appcore.HudPreview
import io.github.yingdu.appcore.SymbolIcon
import io.github.yingdu.appcore.ToggleOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistFeatureTest {

    @Test
    fun phase3RegistryRegistersOnlyImplementedThreeCartridgesAndOneConfigApp() {
        val repo = InMemoryChecklistRepository()
        val checklistModule = ChecklistModule(repo)
        val registry = AppRegistry(listOf(HelloGlassesModule, TestPatternModule, checklistModule))

        assertEquals(listOf("hello", "pattern", "checklist"), registry.modules.map { it.id })
        assertEquals(listOf("01", "02", "03"), registry.modules.map { it.slotLabel })
        assertEquals(listOf("问候", "测试图", "清单"), registry.modules.map { it.shortTitle })

        assertEquals(SymbolIcon.CHECKLIST, checklistModule.icon)
        assertEquals("LIST", checklistModule.glyphHint)
        assertTrue(checklistModule.hasConfigScreen)
        assertEquals(listOf("checklist"), registry.configurableModules().map { it.id })
    }

    @Test
    fun refusesOpeningWhenSessionIsNotReady() {
        val session = ChecklistFakeSession(GlassesSnapshot(LinkState.DISCONNECTED))
        val module = ChecklistModule(InMemoryChecklistRepository())
        val coordinator = AppCoordinator(session)

        for (state in listOf(
            GlassesSnapshot(LinkState.DISCONNECTED),
            GlassesSnapshot(LinkState.CONNECTING),
            GlassesSnapshot(LinkState.HANDSHAKING),
            GlassesSnapshot(LinkState.DISCONNECTED, retry = 2),
            GlassesSnapshot(LinkState.READY, disconnecting = true),
        )) {
            session.pushSnapshot(state)
            val result = coordinator.toggle(module)
            assertTrue(result.isFailure)
            assertEquals(GlassesError.NOT_READY, (result.exceptionOrNull() as GlassesException).error)
            assertNull(coordinator.state.activeModuleId)
        }
        assertTrue(session.sentTexts.isEmpty())
        coordinator.close()
    }

    @Test
    fun stepsAcrossItemsClampsAtBoundariesAndIgnoresUnrelatedInputs() {
        val session = ChecklistFakeSession(GlassesSnapshot(LinkState.READY))
        val repo = InMemoryChecklistRepository(listOf("带钥匙", "查电量", "关电源"))
        val module = ChecklistModule(repo)
        val coordinator = AppCoordinator(session)

        // 打开时展示首项
        assertEquals(ToggleOutcome.OPENED, coordinator.toggle(module).getOrThrow())
        assertEquals(1, session.sentTexts.size)
        assertEquals(
            SentText("□ 带钥匙", "1/3 · 左/右单击翻项", DisplayPage.PROMPTER),
            session.sentTexts.last(),
        )
        assertEquals(
            HudPreview.Text("03 清单", "□ 带钥匙", "1/3 · 左/右单击翻项", DisplayPage.PROMPTER),
            coordinator.state.hudPreview,
        )

        // 首项边界：左键不越界且不重复下发
        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals(1, session.sentTexts.size)

        // 无关输入全部忽略
        for (ignored in listOf(
            GlassesInput.DOUBLE_LEFT,
            GlassesInput.DOUBLE_RIGHT,
            GlassesInput.LONG_PRESS,
            GlassesInput.HEAD_UP,
            GlassesInput.HEAD_DOWN,
            GlassesInput.HOME_WAKE,
        )) {
            session.emitInput(ignored)
        }
        assertEquals(1, session.sentTexts.size)

        // 右键顺序翻到第 2、第 3 项
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(
            SentText("□ 查电量", "2/3 · 左/右单击翻项", DisplayPage.PROMPTER),
            session.sentTexts.last(),
        )
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(
            SentText("□ 关电源", "3/3 · 左/右单击翻项", DisplayPage.PROMPTER),
            session.sentTexts.last(),
        )
        assertEquals(3, session.sentTexts.size)

        // 尾项边界：继续右键不越界且不重复下发
        session.emitInput(GlassesInput.CLICK_RIGHT)
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(3, session.sentTexts.size)

        // 左键逐项返回首项
        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals("□ 查电量", session.sentTexts.last().text)
        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals("□ 带钥匙", session.sentTexts.last().text)
        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals(5, session.sentTexts.size)

        coordinator.close()
    }

    @Test
    fun stopsRespondingAfterQuitHardwareExitPageLostBusyOrClose() {
        val session = ChecklistFakeSession(GlassesSnapshot(LinkState.READY))
        val module = ChecklistModule(InMemoryChecklistRepository(listOf("甲", "乙")))
        val coordinator = AppCoordinator(session)

        // 1. 二次点击卡带退页后停止响应
        assertEquals(ToggleOutcome.OPENED, coordinator.toggle(module).getOrThrow())
        assertEquals(ToggleOutcome.QUIT, coordinator.toggle(module).getOrThrow())
        val countAfterQuit = session.sentTexts.size
        session.emitInput(GlassesInput.CLICK_RIGHT)
        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals(countAfterQuit, session.sentTexts.size)

        // 2. 硬件 EXITED 退页后停止响应
        coordinator.open(module).getOrThrow()
        session.emitInput(GlassesInput.EXITED)
        val countAfterExited = session.sentTexts.size
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(countAfterExited, session.sentTexts.size)

        // 3. onPageLost 与 BUSY 退页后停止响应
        coordinator.open(module).getOrThrow()
        session.emitPageLost(1)
        val countAfterLost = session.sentTexts.size
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(countAfterLost, session.sentTexts.size)

        coordinator.open(module).getOrThrow()
        session.emitError(GlassesError.BUSY)
        val countAfterBusy = session.sentTexts.size
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(countAfterBusy, session.sentTexts.size)

        // 4. 直接调用 App.onClose 后即便再次收到输入也不再响应
        val host = AppHost(session)
        val app = ChecklistApp(session, listOf("一", "二"), onSend = { it.getOrThrow() })
        host.open(app).getOrThrow()
        val beforeDirectClose = session.sentTexts.size
        app.onClose()
        app.onInput(GlassesInput.CLICK_RIGHT)
        assertEquals(beforeDirectClose, session.sentTexts.size)

        host.close()
        coordinator.close()
    }

    @Test
    fun handlesEmptyChecklistAndWriteFailureCleanly() {
        val session = ChecklistFakeSession(GlassesSnapshot(LinkState.READY))
        val emptyModule = ChecklistModule(InMemoryChecklistRepository(emptyList()))
        val coordinator = AppCoordinator(session)

        coordinator.open(emptyModule).getOrThrow()
        assertEquals(
            SentText(ChecklistApp.EMPTY_TEXT, ChecklistApp.EMPTY_STATUS, DisplayPage.PROMPTER),
            session.sentTexts.last(),
        )
        // 空列表左右点击不崩溃、不重发
        session.emitInput(GlassesInput.CLICK_LEFT)
        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(1, session.sentTexts.size)
        coordinator.close()

        // 发送失败时不写入镜像预览
        val failingSession = ChecklistFakeSession(
            initial = GlassesSnapshot(LinkState.READY),
            failNextText = GlassesError.WRITE,
        )
        var failures = 0
        val failCoord = AppCoordinator(
            session = failingSession,
            onAppResult = { _, result -> if (result.isFailure) failures++ },
        )
        failCoord.open(ChecklistModule(InMemoryChecklistRepository())).getOrThrow()
        assertEquals(1, failures)
        assertEquals(HudPreview.Idle, failCoord.state.hudPreview)
        failCoord.close()
    }

    @Test
    fun checklistStoreSupportsAddRemoveReorderSanitizeAndPersistenceCodec() {
        val base = ChecklistStore.DEFAULT_ITEMS
        assertEquals(listOf("带钥匙", "查电量", "关电源"), base)

        // 清洗空白与控制字符，拒绝纯空白
        assertNull(ChecklistStore.addItem(base, "   \n\t "))
        val added = ChecklistStore.addItem(base, "  收伞\n检查门窗  ")!!
        assertEquals(listOf("带钥匙", "查电量", "关电源", "收伞 检查门窗"), added)

        // 排序边界与上下移动
        assertEquals(added, ChecklistStore.moveUp(added, 0))
        assertEquals(added, ChecklistStore.moveDown(added, added.lastIndex))
        val movedUp = ChecklistStore.moveUp(added, 3)
        assertEquals(listOf("带钥匙", "查电量", "收伞 检查门窗", "关电源"), movedUp)
        val movedDown = ChecklistStore.moveDown(movedUp, 0)
        assertEquals(listOf("查电量", "带钥匙", "收伞 检查门窗", "关电源"), movedDown)

        // 删除越界安全与正常删除
        assertEquals(movedDown, ChecklistStore.removeAt(movedDown, -1))
        assertEquals(movedDown, ChecklistStore.removeAt(movedDown, 99))
        val removed = ChecklistStore.removeAt(movedDown, 1)
        assertEquals(listOf("查电量", "收伞 检查门窗", "关电源"), removed)

        // 编解码往返与空串
        val encoded = ChecklistStore.encode(removed)
        assertFalse(encoded.isEmpty())
        assertEquals(removed, ChecklistStore.decode(encoded))
        assertEquals(emptyList<String>(), ChecklistStore.decode(""))

        // 仓库保存、重新加载与恢复默认
        val repo = InMemoryChecklistRepository()
        repo.saveItems(removed)
        assertEquals(removed, repo.loadItems())
        assertEquals(ChecklistStore.DEFAULT_ITEMS, repo.resetDefaults())
        assertEquals(ChecklistStore.DEFAULT_ITEMS, repo.loadItems())
    }

    private data class SentText(
        val text: String,
        val status: String?,
        val page: DisplayPage,
    )

    private class ChecklistFakeSession(
        initial: GlassesSnapshot,
        private var failNextText: GlassesError? = null,
    ) : GlassesSession {
        override var snapshot: GlassesSnapshot = initial
        private val listeners = mutableListOf<GlassesListener>()
        val sentTexts = mutableListOf<SentText>()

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
            val err = failNextText
            if (err != null) {
                failNextText = null
                return Result.failure(GlassesException(err))
            }
            sentTexts.add(SentText(text, status, page))
            return Result.success(Unit)
        }

        override fun quitCurrent(): Result<Unit> = Result.success(Unit)

        private fun unexpected(): Nothing = error("测试替身未预期调用")
        override fun setVisible(visible: Boolean) = unexpected()
        override fun pairedDevices(): Result<List<PairedDevice>> = unexpected()
        override fun connect(device: PairedDevice): Result<Unit> = unexpected()
        override fun forgetDevice() = unexpected()
        override fun disconnect() = unexpected()
        override fun shutdown() = unexpected()
        override fun showImage(packed2bpp: ByteArray): Result<Unit> = unexpected()
        override fun setBrightnessLevel(level: Int): Result<Unit> = unexpected()
        override fun setDisplayLevel(axis: DisplayAxis, level: Int): Result<Unit> = unexpected()
        override fun setGlassesSetting(key: GlassesSetting, on: Boolean): Result<Unit> = unexpected()
        override fun popup(title: String, text: String): Result<Unit> = unexpected()
        override fun micStart(): Result<Unit> = unexpected()
        override fun micStop(): Result<Unit> = unexpected()
    }
}

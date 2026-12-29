package io.github.yingdu.features

import io.github.yingdu.DisplayPage
import io.github.yingdu.GlassesInput
import io.github.yingdu.LinkState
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
import org.junit.Test

class HelloGlassesModuleTest {

    @Test
    fun phase2RegistryContainsOnlyImplementedHelloAndPatternModules() {
        val registry = AppRegistry(listOf(HelloGlassesModule, TestPatternModule))
        assertEquals(listOf("hello", "pattern"), registry.modules.map { it.id })
        assertEquals("01", HelloGlassesModule.slotLabel)
        assertEquals("问候", HelloGlassesModule.shortTitle)
        assertEquals(SymbolIcon.HELLO, HelloGlassesModule.icon)
        assertEquals("02", TestPatternModule.slotLabel)
        assertEquals("测试图", TestPatternModule.shortTitle)
        assertEquals("2bpp", TestPatternModule.glyphHint)
        assertEquals(SymbolIcon.TEST_PATTERN, TestPatternModule.icon)
        assertFalse(HelloGlassesModule.hasConfigScreen)
        assertFalse(TestPatternModule.hasConfigScreen)
    }

    @Test
    fun helloModuleMirrorsGreetingAndRightClickThroughCoordinator() {
        val session = ModuleFakeSession()
        val results = mutableListOf<Result<Unit>>()
        val coordinator = AppCoordinator(
            session = session,
            onAppResult = { _, result -> results.add(result) },
        )

        assertEquals(ToggleOutcome.OPENED, coordinator.toggle(HelloGlassesModule).getOrThrow())
        assertEquals(
            HudPreview.Text("01 问候", HelloGlasses.INITIAL_TEXT, page = DisplayPage.PROMPTER),
            coordinator.state.hudPreview,
        )

        session.emitInput(GlassesInput.CLICK_LEFT)
        assertEquals(listOf(HelloGlasses.INITIAL_TEXT), session.texts)

        session.emitInput(GlassesInput.CLICK_RIGHT)
        assertEquals(
            HudPreview.Text("01 问候", HelloGlasses.RIGHT_CLICK_TEXT, page = DisplayPage.PROMPTER),
            coordinator.state.hudPreview,
        )
        assertEquals(listOf(HelloGlasses.INITIAL_TEXT, HelloGlasses.RIGHT_CLICK_TEXT), session.texts)
        assertEquals(2, results.size)

        // 二次点击退出显示
        assertEquals(ToggleOutcome.QUIT, coordinator.toggle(HelloGlassesModule).getOrThrow())
        assertNull(coordinator.state.activeModuleId)
        assertEquals(HudPreview.Idle, coordinator.state.hudPreview)
        coordinator.close()
    }

    @Test
    fun helloModuleDoesNotMirrorWhenSendFails() {
        val session = ModuleFakeSession(failNextText = GlassesError.WRITE)
        var failureCount = 0
        val coordinator = AppCoordinator(
            session = session,
            onAppResult = { _, result -> if (result.isFailure) failureCount++ },
        )

        coordinator.open(HelloGlassesModule).getOrThrow()
        assertEquals(1, failureCount)
        assertEquals(HudPreview.Idle, coordinator.state.hudPreview)
        coordinator.close()
    }

    private class ModuleFakeSession(
        private var failNextText: GlassesError? = null,
    ) : GlassesSession {
        override var snapshot: GlassesSnapshot = GlassesSnapshot(LinkState.READY)
        private val listeners = mutableListOf<GlassesListener>()
        val texts = mutableListOf<String>()

        override fun addListener(listener: GlassesListener) {
            if (listeners.none { it === listener }) {
                listeners.add(listener)
                listener.onSnapshot(snapshot)
            }
        }

        override fun removeListener(listener: GlassesListener) {
            listeners.removeAll { it === listener }
        }

        fun emitInput(input: GlassesInput) {
            listeners.toList().forEach { it.onInput(input) }
        }

        override fun showText(text: String, status: String?, page: DisplayPage): Result<Unit> {
            val err = failNextText
            if (err != null) {
                failNextText = null
                return Result.failure(GlassesException(err))
            }
            texts.add(text)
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

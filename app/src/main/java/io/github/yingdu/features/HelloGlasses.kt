package io.github.yingdu.features

import io.github.yingdu.DisplayPage
import io.github.yingdu.Frame
import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession
import io.github.yingdu.appcore.AppModule
import io.github.yingdu.appcore.HudPreview
import io.github.yingdu.appcore.SymbolIcon

/** 由 AppHost.open 显式开启。只有当前功能可以收到输入，退页由宿主负责。 */
class HelloGlasses(
    private val session: GlassesSession,
    private val onSend: (Result<Unit>) -> Unit,
    private val mirror: (HudPreview) -> Unit,
) : GlassesApp {
    constructor(
        session: GlassesSession,
        onSend: (Result<Unit>) -> Unit,
    ) : this(session, onSend, {})

    override fun onOpen() = sendGreeting(INITIAL_TEXT)

    override fun onInput(input: GlassesInput) {
        if (input == GlassesInput.CLICK_RIGHT) {
            sendGreeting(RIGHT_CLICK_TEXT)
        }
    }

    private fun sendGreeting(text: String) {
        val result = session.showText(text)
        if (result.isSuccess) {
            mirror(
                HudPreview.Text(
                    title = "${HelloGlassesModule.slotLabel} ${HelloGlassesModule.shortTitle}",
                    body = text,
                    page = DisplayPage.PROMPTER,
                ),
            )
        }
        onSend(result)
    }

    companion object {
        const val INITIAL_TEXT = "你好，Nimo！"
        const val RIGHT_CLICK_TEXT = "收到右侧单击"
    }
}

/** AppHost 将 render 的结果交给 GlassesSession.showImage。 */
object TestPattern : GlassesApp {
    override fun render(): ByteArray = Frame(fontPx = 24).apply {
        box(4, 4, w - 8, h - 8)
        text("你好，Nimo！", w / 2, 32, align = Frame.CENTER)
        listOf(Frame.FAINT, Frame.DIM, Frame.FULL).forEachIndexed { index, color ->
            rect(w / 2 - 94 + 66 * index, 80, 56, 32, color)
        }
        text("左", 18, 128, f = small)
        text("右", w - 18, 128, f = small, align = Frame.RIGHT)
    }.done()
}

/** 01 问候：纯文字示例模块（支持右镜腿单击更新问候与手机端实时镜像）。 */
object HelloGlassesModule : AppModule {
    override val id: String = "hello"
    override val slotLabel: String = "01"
    override val shortTitle: String = "问候"
    override val glyphHint: String = "→"
    override val icon: SymbolIcon = SymbolIcon.HELLO

    override fun createGlassesApp(
        session: GlassesSession,
        mirror: (HudPreview) -> Unit,
        onResult: (Result<Unit>) -> Unit,
    ): GlassesApp = HelloGlasses(
        session = session,
        onSend = onResult,
        mirror = mirror,
    )
}

/** 02 测试图：452×170 2bpp 点阵与灰阶校准图模块（由协调器自动截获并镜像 2bpp 帧）。 */
object TestPatternModule : AppModule {
    override val id: String = "pattern"
    override val slotLabel: String = "02"
    override val shortTitle: String = "测试图"
    override val glyphHint: String = "2bpp"
    override val icon: SymbolIcon = SymbolIcon.TEST_PATTERN

    override fun createGlassesApp(
        session: GlassesSession,
        mirror: (HudPreview) -> Unit,
        onResult: (Result<Unit>) -> Unit,
    ): GlassesApp = object : GlassesApp {
        override fun render(): ByteArray = TestPattern.render()
    }
}

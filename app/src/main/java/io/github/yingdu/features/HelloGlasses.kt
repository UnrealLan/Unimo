package io.github.yingdu.features

import io.github.yingdu.Frame
import io.github.yingdu.GlassesInput
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession

/** 由 AppHost.open 显式开启。只有当前功能可以收到输入，退页由宿主负责。 */
class HelloGlasses(
    private val session: GlassesSession,
    private val onSend: (Result<Unit>) -> Unit,
) : GlassesApp {
    override fun onOpen() = onSend(session.showText("你好，Nimo！"))

    override fun onInput(input: GlassesInput) {
        if (input == GlassesInput.CLICK_RIGHT) {
            onSend(session.showText("收到右侧单击"))
        }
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

// Nimo Scaffold 修改：分离设备能力与原应用。
package io.github.yingdu

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/** 画一帧眼镜画面的小工具：黑底、点阵字，最后转成眼镜的 2bpp 格式。 */
class Frame(fontPx: Int = GlassesFonts.DEFAULT_PX, val w: Int = NimoProtocol.NAV_LARGE_MAP_WIDTH, val h: Int = NimoProtocol.NAV_LARGE_MAP_HEIGHT) {
    private val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp).apply { drawColor(Color.BLACK) }
    /** 默认 16px，正文限制在 12..24px。 */
    val font = GlassesFonts.text(fontPx.coerceAtMost(24))
    /** 小字：顶部状态行、底部提示。 */
    val small = GlassesFonts.text(16)
    private val paint = Paint()

    fun text(s: String, x: Int, y: Int, color: Int = FULL, f: PixelText = font, align: Int = LEFT): Int {
        val left = when (align) { RIGHT -> x - f.measure(s); CENTER -> x - f.measure(s) / 2; else -> x }
        return f.draw(canvas, s, left, y, color)
    }

    fun rect(x: Int, y: Int, rw: Int, rh: Int, color: Int = FULL) {
        paint.color = color
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + rw).toFloat(), (y + rh).toFloat(), paint)
    }

    /** 1 像素的方框。 */
    fun box(x: Int, y: Int, rw: Int, rh: Int, color: Int = DIM) {
        rect(x, y, rw, 1, color); rect(x, y + rh - 1, rw, 1, color); rect(x, y, 1, rh, color); rect(x + rw - 1, y, 1, rh, color)
    }

    /** 虚线分隔。 */
    fun dotted(y: Int, x0: Int = 6, x1: Int = w - 6) { var x = x0; while (x < x1) { rect(x, y, 2, 1, LINE); x += 5 } }

    /** 顶部一行：左边标题，右边附加信息（都半亮），下面一条虚线。返回正文可以开始的 y。 */
    fun header(left: String, right: String = ""): Int {
        text(small.ellipsize(left, w - 12 - (if (right.isEmpty()) 0 else small.measure(right) + 12)), 6, 6, DIM, small)
        if (right.isNotEmpty()) text(right, w - 6, 6, DIM, small, RIGHT)
        dotted(26)
        return 32
    }

    /** 底部一行提示（半亮）。 */
    fun footer(s: String) = text(small.ellipsize(s, w - 12), 6, h - small.height - 3, DIM, small)

    /** 结束绘制，释放内部位图。每帧只调用一次，不能与 bitmap() 混用。 */
    fun done(): ByteArray = try { toGlasses(bmp) } finally { bmp.recycle() }

    /** 手机上的预览：直接拿画好的图（拿了就别再调 done）。 */
    fun bitmap(): Bitmap = bmp

    companion object {
        /** 外部位图由调用者管理。黑底亮字转成眼镜反相灰阶，四像素一字节。 */
        fun toGlasses(bmp: Bitmap): ByteArray {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            val levels = ByteArray(w * h)
            for (i in px.indices) {
                val p = px[i]
                val l = (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)).toInt()
                // 实测：背景全是 3、曲线是 0。
                levels[i] = (255 - l.coerceIn(0, 255)).toByte()
            }
            return NimoFrameCodec.pack2bpp(levels)
        }

        const val FULL = Color.WHITE
        const val DIM = 0xFFA0A0A0.toInt()
        const val FAINT = 0xFF606060.toInt()
        private const val LINE = 0xFF606060.toInt()
        const val LEFT = 0
        const val CENTER = 1
        const val RIGHT = 2
    }
}

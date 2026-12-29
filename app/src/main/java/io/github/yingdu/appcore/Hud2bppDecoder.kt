package io.github.yingdu.appcore

import io.github.yingdu.NimoProtocol

/**
 * 纯 Kotlin 2bpp 波导画面解码器（无 Android 依赖，可在 JVM 单元测试直接验证）。
 *
 * 协议约定（见 [io.github.yingdu.NimoFrameCodec.pack2bpp] 与 [io.github.yingdu.api.GlassesSession.showImage]）：
 * - 分辨率固定 452×170（共 76,840 像素，每字节 4 像素，共 19,210 字节）。
 * - 高位像素在前：bits 7..6 为第 0 像素，5..4 为第 1 像素，3..2 为第 2 像素，1..0 为第 3 像素。
 * - 反相灰阶：0 最亮（波导磷光绿 #4DFF9E），1 次亮（#2AD07A），2 暗绿（#14633A），3 底色（#050C08）。
 */
object Hud2bppDecoder {
    const val WIDTH: Int = NimoProtocol.NAV_LARGE_MAP_WIDTH
    const val HEIGHT: Int = NimoProtocol.NAV_LARGE_MAP_HEIGHT
    const val PIXEL_COUNT: Int = WIDTH * HEIGHT
    const val EXPECTED_BYTES: Int = PIXEL_COUNT / 4

    const val COLOR_LEVEL_0: Int = 0xFF4DFF9E.toInt()
    const val COLOR_LEVEL_1: Int = 0xFF2AD07A.toInt()
    const val COLOR_LEVEL_2: Int = 0xFF14633A.toInt()
    const val COLOR_LEVEL_3: Int = 0xFF050C08.toInt()

    private val PALETTE = intArrayOf(
        COLOR_LEVEL_0,
        COLOR_LEVEL_1,
        COLOR_LEVEL_2,
        COLOR_LEVEL_3,
    )

    fun colorForLevel(level: Int): Int {
        require(level in 0..3) { "2bpp 灰阶必须在 0..3 范围内: $level" }
        return PALETTE[level]
    }

    /** 将 2bpp 字节流解码为 ARGB_8888 像素数组（默认 452×170，19,210 字节）。 */
    fun decode(
        packed2bpp: ByteArray,
        width: Int = WIDTH,
        height: Int = HEIGHT,
    ): IntArray {
        val pixels = validateDimensions(packed2bpp, width, height)
        return decodeInto(packed2bpp, IntArray(pixels), width, height)
    }

    /** 复用目标像素数组执行解码，供手机端 HUD 视图零额外分配刷新使用。 */
    fun decodeInto(
        packed2bpp: ByteArray,
        destination: IntArray,
        width: Int = WIDTH,
        height: Int = HEIGHT,
    ): IntArray {
        val pixels = validateDimensions(packed2bpp, width, height)
        require(destination.size >= pixels) {
            "目标像素缓冲区不足: 需要 $pixels，实际 ${destination.size}"
        }
        var dst = 0
        for (byte in packed2bpp) {
            val v = byte.toInt() and 0xFF
            destination[dst++] = PALETTE[(v ushr 6) and 0x03]
            destination[dst++] = PALETTE[(v ushr 4) and 0x03]
            destination[dst++] = PALETTE[(v ushr 2) and 0x03]
            destination[dst++] = PALETTE[v and 0x03]
        }
        return destination
    }

    fun decodeOrNull(
        packed2bpp: ByteArray,
        width: Int = WIDTH,
        height: Int = HEIGHT,
    ): IntArray? = runCatching { decode(packed2bpp, width, height) }.getOrNull()

    private fun validateDimensions(packed2bpp: ByteArray, width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "尺寸必须大于 0: ${width}x${height}" }
        val totalPixels = Math.multiplyExact(width, height)
        require(totalPixels % 4 == 0) { "像素总数必须是 4 的倍数: $totalPixels" }
        val expectedBytes = totalPixels / 4
        require(packed2bpp.size == expectedBytes) {
            "2bpp 字节长度不匹配: 期望 $expectedBytes，实际 ${packed2bpp.size}"
        }
        return totalPixels
    }
}

package io.github.yingdu.appcore

import io.github.yingdu.NimoFrameCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class Hud2bppDecoderTest {

    @Test
    fun constantsMatchGlassesLargeMapSpec() {
        assertEquals(452, Hud2bppDecoder.WIDTH)
        assertEquals(170, Hud2bppDecoder.HEIGHT)
        assertEquals(76_840, Hud2bppDecoder.PIXEL_COUNT)
        assertEquals(19_210, Hud2bppDecoder.EXPECTED_BYTES)
    }

    @Test
    fun decodesHighBitsFirstIntoFourGreenLevels() {
        // 0x1B = 0b00_01_10_11 -> 灰阶 0（最亮）, 1, 2, 3（底色）
        val pixels = Hud2bppDecoder.decode(byteArrayOf(0x1B), width = 4, height = 1)
        assertArrayEquals(
            intArrayOf(
                Hud2bppDecoder.COLOR_LEVEL_0,
                Hud2bppDecoder.COLOR_LEVEL_1,
                Hud2bppDecoder.COLOR_LEVEL_2,
                Hud2bppDecoder.COLOR_LEVEL_3,
            ),
            pixels,
        )
    }

    @Test
    fun roundTripsFull452x170FramePackedByNimoFrameCodec() {
        val levels = ByteArray(Hud2bppDecoder.PIXEL_COUNT) { idx ->
            when (idx % 4) {
                0 -> 0x00.toByte() // -> level 0 (#4DFF9E)
                1 -> 0x40.toByte() // -> level 1 (#2AD07A)
                2 -> 0x80.toByte() // -> level 2 (#14633A)
                else -> 0xFF.toByte() // -> level 3 (#050C08)
            }
        }
        val packed = NimoFrameCodec.pack2bpp(levels)
        assertEquals(Hud2bppDecoder.EXPECTED_BYTES, packed.size)

        val decoded = Hud2bppDecoder.decode(packed)
        assertEquals(Hud2bppDecoder.PIXEL_COUNT, decoded.size)
        for (i in decoded.indices) {
            assertEquals("pixel #$i mismatch", Hud2bppDecoder.colorForLevel(i % 4), decoded[i])
        }
    }

    @Test
    fun decodeIntoReusesCallerBufferAndValidatesCapacity() {
        val packed = byteArrayOf(0xE4.toByte()) // 0b11_10_01_00 -> levels 3, 2, 1, 0
        val buffer = IntArray(4)
        val returned = Hud2bppDecoder.decodeInto(packed, buffer, width = 4, height = 1)
        assertSame(buffer, returned)
        assertArrayEquals(
            intArrayOf(
                Hud2bppDecoder.COLOR_LEVEL_3,
                Hud2bppDecoder.COLOR_LEVEL_2,
                Hud2bppDecoder.COLOR_LEVEL_1,
                Hud2bppDecoder.COLOR_LEVEL_0,
            ),
            buffer,
        )

        assertThrows(IllegalArgumentException::class.java) {
            Hud2bppDecoder.decodeInto(packed, IntArray(3), width = 4, height = 1)
        }
    }

    @Test
    fun rejectsMalformedByteSizesAndDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            Hud2bppDecoder.decode(ByteArray(Hud2bppDecoder.EXPECTED_BYTES - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Hud2bppDecoder.decode(ByteArray(Hud2bppDecoder.EXPECTED_BYTES + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Hud2bppDecoder.decode(ByteArray(0), width = 0, height = 170)
        }
        assertNull(Hud2bppDecoder.decodeOrNull(ByteArray(10)))
    }
}

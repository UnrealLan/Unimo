// Nimo Scaffold 修改：将通用设备断言与应用测试分离。
package io.github.yingdu

import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test fun headerBytes() {
        // 不填时和原来一样：a、b、c 都是 0
        val d = NimoFrameCodec.prompterTextContent("ab")
        assertArrayEquals(byteArrayOf(0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 'a'.code.toByte(), 'b'.code.toByte(), 0), d)
        val m = NimoFrameCodec.prompterTextContent("ab", 0x01020304, 0x0A0B0C0D, 0x0506)
        assertArrayEquals(byteArrayOf(4, 3, 2, 1, 2, 0, 0x0D, 0x0C, 0x0B, 0x0A, 6, 5, 0), m.copyOfRange(0, 13))
    }

    @Test fun crcCheckValue() = assertEquals(0x29B1, nimoCrc16("123456789".toByteArray()))

    @Test fun requestFrameLayout() {
        val f = NimoFrameCodec.encodeFrame(0x03, 0x02, byteArrayOf(0x08))
        assertEquals(13, f.size)
        assertEquals(0xBF, f[0].toInt() and 0xFF)
        assertEquals(listOf(3, 2, 1, 0, 8), f.copyOfRange(8, 13).map { it.toInt() })
    }

    @Test fun contentChunkIndices() {
        val frames = NimoFrameCodec.updateContentFrames(0x04, 0, 0, 0, ByteArray(1200))
        assertEquals(listOf(1, 2, 0), frames.map { it[6].toInt() })
        fun len(f: ByteArray) = (f[2].toInt() and 0xFF) or ((f[3].toInt() and 0xFF) shl 8)
        assertEquals(listOf(501, 501, 206), frames.map { len(it) })
    }

    private fun hex(s: String) = s.split(' ').filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    /** 和实机收发的帧逐字节比对（固件 V0.1.1.4）。 */
    @Test fun prompterContentMatchesCapture() {
        val frames = NimoFrameCodec.updateContentFrames(0x06, 0, 0, 0x02, NimoFrameCodec.prompterTextContent("\n\nABC测试1234"))
        assertEquals(1, frames.size)
        val expectedApp = hex("07 04 21 00 06 00 00 02 00 00 00 00 0f 00 00 00 00 00 00 00 00 0a 0a 41 42 43 e6 b5 8b e8 af 95 31 32 33 34 00")
        assertEquals(expectedApp.toList(), frames[0].copyOfRange(8, frames[0].size).toList())
        // 传输头里的 CRC 也要一致（27 2c）
        assertEquals(listOf(0x27, 0x2c), listOf(frames[0][4].toInt() and 0xFF, frames[0][5].toInt() and 0xFF))
    }

    @Test fun prompterEnterMatchesCapture() {
        val token = hex("96 07 bf 6f 6b 87 47 ee ab 15 35 d9 c6 ba 3f 31")
        val f = NimoFrameCodec.encodeFrame(0x07, 0x01, NimoFrameCodec.enterPrompterPayload(9, token))
        val expected = hex("bf 02 21 00 38 ae 00 00 07 01 1d 00 06 00 00 00 00 01 05 02 00 09 00 00 00 96 07 bf 6f 6b 87 47 ee ab 15 35 d9 c6 ba 3f 31")
        assertEquals(expected.toList(), f.toList())
    }

    @Test fun prompterStatusMatchesCapture() {
        val f = NimoFrameCodec.updateContentFrames(0x06, 0, 1, 0x02, "倒计时10s".toByteArray())[0]
        val expected = hex("bf 02 14 00 fa e6 00 00 07 04 10 00 06 00 01 02 e5 80 92 e8 ae a1 e6 97 b6 31 30 73")
        assertEquals(expected.toList(), f.toList())
    }

    @Test fun decodeAndRejectBadCrc() {
        val app = byteArrayOf(0x02, 0x06, 0x04, 0x00, 0x00, 90, 85, 0, 1)
        val frame = NimoFrameCodec.transportHeader(app) + app
        assertNotNull(NimoFrameCodec.decode(frame))
        frame[10] = (frame[10] + 1).toByte()
        assertNull(NimoFrameCodec.decode(frame))
    }
}

class DashPullTest {
    @Test fun parseAndStateFrame() {
        // 版本 1, 标志 0, 要内容(位 0、1), 左侧 1（天气）, 右侧 4（股票）, 0, 请求号 0x00012345
        val p = NimoFrameCodec.parseDashPull(byteArrayOf(1, 0, 3, 1, 4, 0, 0x45, 0x23, 0x01, 0))!!
        assertEquals(4, p.right); assertEquals(1, p.left); assertEquals(0x12345L, p.requestId); assertTrue(p.wantsContent)
        // 萤读 5.4 及以前的回应：01 00 seq 00 00 00 01 04 05 00
        assertArrayEquals(byteArrayOf(1, 0, 0x2A, 0, 0, 0, 1, 4, 5, 0), NimoFrameCodec.dashPullState(0, 0x2A, 1, 4, 5))
        assertArrayEquals(byteArrayOf(1, 0, 0x45, 0x23, 0x01, 0, 1, 0, 15, 0), NimoFrameCodec.dashPullState(0, p.requestId, 1, 0, 15))
        assertNull(NimoFrameCodec.parseDashPull(byteArrayOf(2, 0, 3, 4, 1, 0, 1)))
        // 短包：请求号只有一个字节
        assertEquals(7L, NimoFrameCodec.parseDashPull(byteArrayOf(1, 0, 1, 0, 1, 0, 7))!!.requestId)
        assertFalse(NimoFrameCodec.parseDashPull(byteArrayOf(1, 0, 1, 0, 1, 0, 7))!!.wantsContent)
    }
}

class PixelFontTest {
    @Test fun punctuationNeverStartsALine() {
        val dir = listOf("src/main/assets/fonts/", "app/src/main/assets/fonts/").first { java.io.File(it).isDirectory }
        GlassesFonts.init(PixelFont.parse(java.io.File(dir + "yingdu_pixel16.ydpf").readBytes()), PixelFont.parse(java.io.File(dir + "yingdu_pixel12.ydpf").readBytes()))
        val f = GlassesFonts.text(16)
        val w = f.measure("一".repeat(10))
        val lines = f.wrap("一".repeat(10) + "，二三。", w)
        assertEquals(listOf("一".repeat(9), "一，二三。"), lines)
        assertTrue(lines.none { it.first() in "，。" })
        assertEquals(listOf("一".repeat(10), "二三"), f.wrap("一".repeat(10) + "二三", w))   // 不是标点照常断
    }

    // 两个 3×4 的小字："A" 宽 3，"中" 宽 4
    private val tiny = PixelFont.of(4, 3, mapOf(
        'A' to listOf(".#.", "#.#", "###", "#.#"),
        '中' to listOf("..#.", "####", "####", "..#."),
    ))

    /** 按 .ydpf 格式手工拼一个文件，确认解析和 PixelFont.of 一致。 */
    @Test fun parsesFileFormat() {
        val out = java.io.ByteArrayOutputStream()
        val d = java.io.DataOutputStream(out)
        d.writeBytes("YDPF"); d.writeByte(1); d.writeByte(2); d.writeByte(1); d.writeByte(2); d.writeInt(1)
        d.writeShort('B'.code); d.writeByte(3)
        d.writeShort(0b1010_0000_0000_0000); d.writeShort(0b0110_0000_0000_0000)
        val f = PixelFont.parse(out.toByteArray())
        assertEquals(1, f.glyphCount)
        assertEquals(3, f.advance('B'))
        assertEquals(listOf(true, false, true, false, true, true), listOf(f.pixel('B', 0, 0), f.pixel('B', 1, 0), f.pixel('B', 2, 0),
            f.pixel('B', 0, 1), f.pixel('B', 1, 1), f.pixel('B', 2, 1)))
        assertEquals(-1, f.advance('C'))
    }

    private fun render(t: PixelText, s: String): List<String> {
        val w = t.measure(s)
        val g = Array(t.height) { CharArray(w) { '.' } }
        t.draw(s, 0, 0) { x, y, rw, rh -> for (yy in y until y + rh) for (xx in x until x + rw) g[yy][xx] = '#' }
        return g.map { String(it) }
    }

    @Test fun drawsRunsAtNativeSize() {
        assertEquals(listOf(".#...#.", "#.#####", "#######", "#.#..#."), render(PixelText(tiny, 4), "A中"))
    }

    @Test fun scalesByWholePixels() {
        val big = PixelText(tiny, 8)
        assertEquals(8, big.height)
        assertEquals(6, big.advance('A'))
        assertEquals(listOf("..##..", "..##..", "##..##", "##..##", "######", "######", "##..##", "##..##"), render(big, "A"))
    }

    @Test fun fallsBackAndEllipsizes() {
        val other = PixelFont.of(8, 6, mapOf('Z' to List(8) { "########" }))
        val t = PixelText(tiny, 8, fallback = other)
        assertEquals(8, t.advance('Z'))            // 后备字体按字高缩放：8 点阵画成 8 像素高
        assertEquals(8, t.advance('字'))           // 都没有的全角字：留一个整格
        assertEquals(4, t.advance('x'))            // 都没有的半角字：留半格
        val s = "AAAA"
        assertEquals(s, t.ellipsize(s, t.measure(s)))
        assertTrue(t.measure(t.ellipsize(s, 15)) <= 15)
        assertTrue(t.ellipsize(s, 15).endsWith("…"))
    }

    /** 非整数倍缩放：最近邻，每个源像素变成 1 或 2 个像素，笔画一条不丢。 */
    @Test fun scalesByNearestBetweenWholeSizes() {
        val t = PixelText(tiny, 6)                   // 4 → 6，1.5 倍
        assertEquals(6, t.advance('中'))
        assertEquals(listOf("...##.", "...##.", "######", "######", "######", "...##."), render(t, "中"))
    }

    private fun asset(name: String): ByteArray {
        val f = listOf("src/main/assets/fonts/$name", "app/src/main/assets/fonts/$name").map { java.io.File(it) }.first { it.exists() }
        return f.readBytes()
    }

    /** 常用 6763 个汉字（GB2312）标准字号必须全有，大号加上后备字体后也全有。 */
    @Test fun bundledFontsCoverCommonHanzi() {
        val p16 = PixelFont.parse(asset("yingdu_pixel16.ydpf"))
        val p12 = PixelFont.parse(asset("yingdu_pixel12.ydpf"))
        assertEquals(16, p16.size); assertEquals(12, p12.size)
        val gb = charset("GB2312")
        var n = 0
        for (hi in 0xB0..0xF7) for (lo in 0xA1..0xFE) {
            if (hi == 0xD7 && lo > 0xF9) continue
            val c = String(byteArrayOf(hi.toByte(), lo.toByte()), gb)[0]
            assertTrue("缺字 $c", p16.has(c))
            n++
        }
        assertEquals(6763, n)
        val large = PixelText(p12, 24, fallback = p16)
        for (c in "，。“”‘’！？…—·《》（）▲▽□°%0123456789ABCxyz") assertTrue("缺字 $c", p12.has(c) || p16.has(c))
        assertEquals(24, large.advance('中')); assertEquals(12, large.advance('A'))
    }


}

class BrightnessTest {
    @Test fun levelsLikeTheOfficialApp() {
        // 0..100% → 0..16 档，舍去小数
        org.junit.Assert.assertEquals(0, NimoClient.brightnessLevel(0)); org.junit.Assert.assertEquals(16, NimoClient.brightnessLevel(100))
        org.junit.Assert.assertEquals(9, NimoClient.brightnessLevel(60)); org.junit.Assert.assertEquals(15, NimoClient.brightnessLevel(99))
        org.junit.Assert.assertEquals(0x15, NimoProtocol.SET_BRIGHTNESS_OFFSET)
    }


}

class RawMicTest {
    /** 按眼镜的格式打包：52 03 [长度] [计数] [单元数]，每单元 [字节数] + opus_demo 记录 + 固定的 3 字节小包。 */
    private fun glassesNotification(frames: List<Pair<ByteArray, Int>>, seq: Int): ByteArray {
        val body = java.io.ByteArrayOutputStream()
        for ((pkt, range) in frames) {
            val rec = java.nio.ByteBuffer.allocate(8 + pkt.size + 11)
            rec.putInt(pkt.size).putInt(range).put(pkt)
            rec.put(byteArrayOf(0, 0, 0, 3, 1, 0, 0, 0, 0xB0.toByte(), 0xFF.toByte(), 0xFE.toByte()))
            body.write(rec.capacity()); body.write(rec.array())
        }
        val b = body.toByteArray()
        val h = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put(0x52).put(0x03).putShort((b.size + 4).toShort()).putShort(seq.toShort()).putShort(frames.size.toShort())
        return h.array() + b
    }

    @Test fun ignoresOtherData() {
        assertTrue(NimoMic.parse(byteArrayOf(0x52, 0x01, 0, 0)).isEmpty())
        assertTrue(NimoMic.parse(ByteArray(3)).isEmpty())
        // 截断的包：只取完整的单元，不抛异常
        val n = glassesNotification(List(9) { byteArrayOf(1, 2, 3) to it }, 0)
        val half = NimoMic.parse(n.copyOf(n.size / 2))
        assertTrue(half.size in 1..8)
    }

    @Test fun parsesRawFramesWithoutDecoder() {
        val frames = List(9) { byteArrayOf(0xB0.toByte(), it.toByte()) to (it - 1) }
        val parsed = NimoMic.parse(glassesNotification(frames, 9))
        assertEquals(frames.size, parsed.size)
        frames.forEachIndexed { i, (bytes, range) ->
            assertArrayEquals(bytes, parsed[i].packet)
            assertEquals(range.toLong() and 0xFFFFFFFFL, parsed[i].finalRange)
        }
    }
}

class ReceiveAssemblerTest {
    private val assembler = NimoReceiveAssembler()

    private fun part(index: Int, value: Int, status: Int = 0): ByteArray {
        val app = byteArrayOf(2, 6, 1, 0, status.toByte(), value.toByte())
        return NimoFrameCodec.transportHeader(app, index) + app
    }

    @Test fun orderedPartsAndStandaloneReply() {
        assertTrue(assembler.ingest(part(1, 42)).isEmpty())
        assertTrue(assembler.ingest(part(2, 7)).isEmpty())
        val merged = assembler.ingest(part(0, 9)).single()
        assertArrayEquals(byteArrayOf(42, 7, 9), NimoFrameCodec.decode(merged)!!.data)
        assertArrayEquals(part(0, 4), assembler.ingest(part(0, 4)).single())
    }

    @Test fun brokenSequenceCannotBecomeValidByReframing() {
        for (bad in listOf(part(3, 1), part(2, 1, 1), part(2, 2).also { it[4]++ }, part(2, 2).copyOf(13))) {
            assembler.ingest(part(1, 0))
            assertTrue(assembler.ingest(bad).isEmpty())
            assertTrue(assembler.ingest(part(0, 3)).isEmpty())
        }
    }

    @Test fun missingStartAndTimeoutDiscardTail() {
        assembler.ingest(part(2, 2))
        assertTrue(assembler.ingest(part(0, 3)).isEmpty())
        assembler.ingest(part(1, 2))
        assembler.cleanup(0)
        assertTrue(assembler.ingest(part(0, 3)).isEmpty())
        assembler.ingest(part(1, 2))
        assembler.reset()
        assertArrayEquals(part(0, 3), assembler.ingest(part(0, 3)).single())
    }

    @Test fun highBitsFirstAndFullFrameSize() {
        assertArrayEquals(byteArrayOf(0x1b), NimoFrameCodec.pack2bpp(byteArrayOf(0, 64, -128, -1)))
        assertEquals(19210, NimoFrameCodec.pack2bpp(ByteArray(452 * 170)).size)
    }
}

class GlassesApiTest {
    @Test fun preferClassicNamesOnly() {
        assertTrue(NimoClient.isNimoName("NiMo A"))
        assertFalse(NimoClient.isNimoName("Nimo A_BLE"))
        assertFalse(NimoClient.isNimoName("other"))
        assertFalse(NimoClient.isNimoName(null))
    }

    @Test fun closingSessionDoesNotAcceptCommands() {
        val state = io.github.yingdu.api.GlassesSnapshot()
        assertNull(state.battery)
        assertNull(state.charging)
        assertFalse(state.micRequested)
        assertFalse(state.ready)
        val live = state.copy(state = LinkState.READY)
        assertTrue(live.ready)
        assertFalse(live.copy(disconnecting = true).ready)
    }

    @Test fun publicSettingsUseOnlySupportedKeys() {
        assertEquals(setOf(0x03, 0x17), io.github.yingdu.api.DisplayAxis.entries.map { it.key }.toSet())
        assertEquals(setOf(0x0D, 0x0E, 0x0F), io.github.yingdu.api.GlassesSetting.entries.map { it.key }.toSet())
        assertEquals(31, NimoProtocol.NOTIFICATION_ICON_OTHER)
    }
}

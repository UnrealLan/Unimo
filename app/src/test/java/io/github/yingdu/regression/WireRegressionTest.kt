package io.github.yingdu.regression

import io.github.yingdu.NimoFrameCodec
import io.github.yingdu.NimoReceiveAssembler
import io.github.yingdu.nimoCrc16
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.util.zip.InflaterInputStream
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class WireRegressionTest {
    private val rx = NimoReceiveAssembler()

    private fun reply(key: Int, index: Int, vararg data: Int): ByteArray {
        val app = byteArrayOf(2, key.toByte(), data.size.toByte(), 0, 0) +
            ByteArray(data.size) { data[it].toByte() }
        return NimoFrameCodec.transportHeader(app, index, needsAck = false) + app
    }

    private fun receive(packet: ByteArray) =
        NimoFrameCodec.decode(rx.ingest(packet).single())!!.data

    @Test fun interleavedBatteryAndVersionKeepTheirOwnBytes() {
        assertTrue(rx.ingest(reply(6, 1, 77, 72)).isEmpty())
        assertTrue(rx.ingest(reply(10, 1, 4, 16)).isEmpty())
        assertArrayEquals(byteArrayOf(77, 72, 0, 1), receive(reply(6, 0, 0, 1)))
        assertArrayEquals(byteArrayOf(4, 16, 32, 0), receive(reply(10, 0, 32, 0)))
    }

    @Test fun corruptedGroupDoesNotPoisonItsNeighbourOrNextReply() {
        rx.ingest(reply(6, 1, 81))
        rx.ingest(reply(10, 1, 1))
        assertTrue(rx.ingest(reply(6, 2, 79).also { it[4]++ }).isEmpty())
        assertTrue(rx.ingest(reply(6, 0, 1, 0)).isEmpty())
        assertArrayEquals(byteArrayOf(1, 2), receive(reply(10, 0, 2)))
        assertArrayEquals(byteArrayOf(90, 86, 0, 0), receive(reply(6, 0, 90, 86, 0, 0)))
    }

    @Test fun rejectAllTruncationsAndTransportErrorsThenRecover() {
        val frame = reply(6, 0, 75, 72, 0, 0)
        for (end in frame.indices) assertTrue("length=$end", rx.ingest(frame.copyOf(end)).isEmpty())
        assertTrue(rx.ingest(frame.clone().also { it[1] = 1 }).isEmpty())
        assertArrayEquals(frame, rx.ingest(frame).single())
    }

    @Test fun fullAssemblyTableRejectsOnlyOverflowAndReleasesSlots() {
        for (key in 1..17) assertTrue(rx.ingest(reply(key, 1, key)).isEmpty())
        assertTrue(rx.ingest(reply(17, 0, 0)).isEmpty())
        for (key in 1..16) assertArrayEquals(byteArrayOf(key.toByte(), 0), receive(reply(key, 0, 0)))
        assertTrue(rx.ingest(reply(17, 1, 42)).isEmpty())
        assertArrayEquals(byteArrayOf(42, 9), receive(reply(17, 0, 9)))
    }

    @Test fun contentAtSliceBoundariesPreservesHeaderCrcAndPayload() {
        // First slice includes the four-byte app header and four-byte resource header.
        for (size in listOf(0, 492, 493, 494, 994, 995, 19210, 65531)) {
            val content = Random(size).nextBytes(size)
            val frames = NimoFrameCodec.updateContentFrames(1, 0, 5, 128, content)
            val joined = ByteBuffer.allocate(size + 8).order(LITTLE_ENDIAN)
            assertEquals((size + 8 + 500) / 501, frames.size)
            frames.forEachIndexed { i, frame ->
                val header = ByteBuffer.wrap(frame).order(LITTLE_ENDIAN)
                val part = frame.copyOfRange(8, frame.size)
                assertEquals(0x02bf, header.short.toInt())
                assertEquals(part.size, header.short.toInt())
                assertEquals(nimoCrc16(part), header.short.toInt() and 65535)
                assertEquals(if (i == frames.lastIndex) 0 else i + 1, header.short.toInt())
                joined.put(part)
            }
            joined.flip()
            assertEquals(0x0407, joined.short.toInt())
            assertEquals(size + 4, joined.short.toInt() and 65535)
            assertArrayEquals(byteArrayOf(1, 0, 5, -128), ByteArray(4).also { joined.get(it) })
            assertArrayEquals(content, ByteArray(size).also { joined.get(it) })
        }
    }

    @Test fun navPayloadRoundTripsBothZlibAndRawPixels() {
        for (compress in listOf(true, false)) {
            val pixels = if (compress) ByteArray(19210) else Random(42).nextBytes(19210)
            val image = NimoFrameCodec.imageContent(pixels, 452, 170)
            val header = ByteBuffer.wrap(image).order(LITTLE_ENDIAN)
            assertEquals(0x16, header.get().toInt())
            assertEquals(452, header.short.toInt())
            assertEquals(170, header.short.toInt())
            assertEquals(2, header.get().toInt())
            assertEquals(if (compress) 7 else 0, header.get().toInt())
            assertEquals(pixels.size, header.int)
            assertEquals(if (compress) image.size - 15 else 0, header.int)
            val body = image.copyOfRange(15, image.size)
            val decoded = if (compress) InflaterInputStream(body.inputStream()).use { it.readBytes() } else body
            assertArrayEquals(pixels, decoded)
        }
    }
}

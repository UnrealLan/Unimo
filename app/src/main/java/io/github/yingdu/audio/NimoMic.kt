// Nimo Scaffold 修改：分离设备能力与原应用。
package io.github.yingdu

/**
 * 眼镜麦克风（2026-09-28 实测）：
 * 音频从属性句柄 0x0003 的特征值通知过来，一条通知：
 *   52 03 [长度 u16] [计数 u16，每条 +9] [单元数 u16，=9]，后面若干单元；
 * 每个单元：[后面的字节数 u8]，后面是 opus_demo 格式的记录：[包长 u32 大端][final range u32 大端][Opus 包]，
 * 一个单元里先是真正的一帧（Opus CELT 宽带 16 kHz、10 ms、单声道），再跟一个 3 字节的小包 b0 ff fe（不用）。
 */
object NimoMic {
    const val SAMPLE_RATE = 16_000
    const val FRAME_SAMPLES = 160          // 10 ms
    val START = byteArrayOf(0x52, 0x01, 0x00, 0x00)
    val STOP = byteArrayOf(0x52, 0x00, 0x00, 0x00)

    class Frame(val packet: ByteArray, val finalRange: Long)

    /** 解析一条音频通知；不是音频数据或格式不对时返回空列表（不抛异常）。 */
    fun parse(n: ByteArray): List<Frame> {
        if (n.size < 8 || n[0] != 0x52.toByte() || n[1] != 0x03.toByte()) return emptyList()
        val count = (n[6].toInt() and 0xFF) or ((n[7].toInt() and 0xFF) shl 8)
        val out = ArrayList<Frame>(minOf(count, n.size / 10))
        var off = 8
        repeat(count) {
            if (off >= n.size) return out
            val unitLen = n[off].toInt() and 0xFF
            val unitEnd = off + 1 + unitLen
            if (unitEnd > n.size || unitLen < 8) return out
            val len = be32(n, off + 1)
            val range = be32(n, off + 5)
            if (len in 1..(unitEnd - off - 9)) out.add(Frame(n.copyOfRange(off + 9, off + 9 + len.toInt()), range))
            off = unitEnd
        }
        return out
    }

    private fun be32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)
}

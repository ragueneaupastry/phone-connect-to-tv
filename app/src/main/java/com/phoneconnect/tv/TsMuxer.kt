package com.phoneconnect.tv

import java.io.ByteArrayOutputStream

/** Minimal MPEG-2 Transport Stream muxer for a single H.264 video track (HLS compatible). */
class TsMuxer {
    private val cc = IntArray(0x2000)

    companion object {
        const val PMT_PID = 0x1000
        const val VIDEO_PID = 0x100
        private const val PTS_OFFSET = 90_000L // 1 s, keeps PCR/PTS positive
    }

    fun writeTables(out: ByteArrayOutputStream) {
        val pat = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (PMT_PID shr 8)).toByte(), (PMT_PID and 0xFF).toByte()
        )
        writeSection(out, 0, pat)
        val pmt = byteArrayOf(
            0x02, 0xB0.toByte(), 0x12, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or (VIDEO_PID shr 8)).toByte(), (VIDEO_PID and 0xFF).toByte(),
            0xF0.toByte(), 0x00,
            0x1B, (0xE0 or (VIDEO_PID shr 8)).toByte(), (VIDEO_PID and 0xFF).toByte(), 0xF0.toByte(), 0x00
        )
        writeSection(out, PMT_PID, pmt)
    }

    private fun writeSection(out: ByteArrayOutputStream, pid: Int, section: ByteArray) {
        val crc = crc32(section)
        val p = ByteArray(188) { 0xFF.toByte() }
        p[0] = 0x47
        p[1] = (0x40 or ((pid shr 8) and 0x1F)).toByte()
        p[2] = (pid and 0xFF).toByte()
        p[3] = (0x10 or nextCc(pid)).toByte()
        p[4] = 0 // pointer field
        System.arraycopy(section, 0, p, 5, section.size)
        var i = 5 + section.size
        p[i++] = (crc ushr 24).toByte()
        p[i++] = (crc ushr 16).toByte()
        p[i++] = (crc ushr 8).toByte()
        p[i] = crc.toByte()
        out.write(p)
    }

    /** Writes one access unit (Annex-B bytes) as a PES packet. */
    fun writePes(out: ByteArrayOutputStream, data: ByteArray, ptsUs: Long, key: Boolean) {
        val pts = ptsUs * 9 / 100 + PTS_OFFSET
        val header = ByteArray(14)
        header[2] = 0x01
        header[3] = 0xE0.toByte()
        header[6] = 0x80.toByte()
        header[7] = 0x80.toByte() // PTS only
        header[8] = 5
        header[9] = (0x20 or ((pts shr 29).toInt() and 0x0E) or 1).toByte()
        header[10] = (pts shr 22).toByte()
        header[11] = (((pts shr 14).toInt() and 0xFE) or 1).toByte()
        header[12] = (pts shr 7).toByte()
        header[13] = (((pts shl 1).toInt() and 0xFE) or 1).toByte()

        val payload = header + data
        var pos = 0
        var first = true
        while (pos < payload.size) {
            val p = ByteArray(188)
            p[0] = 0x47
            p[1] = ((if (first) 0x40 else 0) or ((VIDEO_PID shr 8) and 0x1F)).toByte()
            p[2] = (VIDEO_PID and 0xFF).toByte()
            val withPcr = first && key
            val remaining = payload.size - pos
            var afLen = if (withPcr) 8 else 0
            val space = 184 - afLen
            if (remaining < space) afLen += space - remaining
            val hasAf = afLen > 0
            p[3] = ((if (hasAf) 0x30 else 0x10) or nextCc(VIDEO_PID)).toByte()
            var i = 4
            if (hasAf) {
                p[i++] = (afLen - 1).toByte()
                if (afLen > 1) {
                    p[i++] = (if (withPcr) 0x50 else 0x00).toByte()
                    if (withPcr) {
                        val base = pts - 2700
                        p[i++] = (base shr 25).toByte()
                        p[i++] = (base shr 17).toByte()
                        p[i++] = (base shr 9).toByte()
                        p[i++] = (base shr 1).toByte()
                        p[i++] = (((base and 1L).toInt() shl 7) or 0x7E).toByte()
                        p[i++] = 0
                    }
                    while (i < 4 + afLen) p[i++] = 0xFF.toByte()
                }
            }
            val n = 188 - i
            System.arraycopy(payload, pos, p, i, n)
            pos += n
            out.write(p)
            first = false
        }
    }

    private fun nextCc(pid: Int): Int {
        val c = cc[pid]
        cc[pid] = (c + 1) and 0x0F
        return c
    }

    private fun crc32(d: ByteArray): Int {
        var crc = -1
        for (b in d) {
            crc = crc xor ((b.toInt() and 0xFF) shl 24)
            repeat(8) {
                crc = if (crc and Int.MIN_VALUE != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
            }
        }
        return crc
    }
}

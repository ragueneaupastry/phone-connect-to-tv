package com.phoneconnect.tv

import java.io.ByteArrayOutputStream

/** Minimal MPEG-2 Transport Stream muxer: H.264 video + optional AAC (ADTS) audio, HLS compatible. */
class TsMuxer(private val hasAudio: Boolean) {
    private val cc = IntArray(0x2000)

    companion object {
        const val PMT_PID = 0x1000
        const val VIDEO_PID = 0x100
        const val AUDIO_PID = 0x101
        private const val PTS_OFFSET = 90_000L
    }

    fun writeTables(out: ByteArrayOutputStream) {
        val pat = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (PMT_PID shr 8)).toByte(), (PMT_PID and 0xFF).toByte()
        )
        writeSection(out, 0, pat)

        val streams = ArrayList<Byte>()
        fun stream(type: Int, pid: Int) {
            streams += type.toByte(); streams += (0xE0 or (pid shr 8)).toByte(); streams += (pid and 0xFF).toByte()
            streams += 0xF0.toByte(); streams += 0x00
        }
        stream(0x1B, VIDEO_PID)
        if (hasAudio) stream(0x0F, AUDIO_PID)
        val sectionLength = 9 + streams.size + 4
        val pmt = byteArrayOf(
            0x02, (0xB0 or (sectionLength shr 8)).toByte(), (sectionLength and 0xFF).toByte(),
            0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or (VIDEO_PID shr 8)).toByte(), (VIDEO_PID and 0xFF).toByte(),
            0xF0.toByte(), 0x00
        ) + streams.toByteArray()
        writeSection(out, PMT_PID, pmt)
    }

    private fun writeSection(out: ByteArrayOutputStream, pid: Int, section: ByteArray) {
        val crc = crc32(section)
        val p = ByteArray(188) { 0xFF.toByte() }
        p[0] = 0x47
        p[1] = (0x40 or ((pid shr 8) and 0x1F)).toByte()
        p[2] = (pid and 0xFF).toByte()
        p[3] = (0x10 or nextCc(pid)).toByte()
        p[4] = 0
        System.arraycopy(section, 0, p, 5, section.size)
        var i = 5 + section.size
        p[i++] = (crc ushr 24).toByte()
        p[i++] = (crc ushr 16).toByte()
        p[i++] = (crc ushr 8).toByte()
        p[i] = crc.toByte()
        out.write(p)
    }

    private fun pesHeader(streamId: Int, pts: Long, payloadLen: Int): ByteArray {
        val h = ByteArray(14)
        h[2] = 0x01
        h[3] = streamId.toByte()
        if (payloadLen in 1..(0xFFFF - 8)) {
            val l = payloadLen + 8
            h[4] = (l shr 8).toByte(); h[5] = (l and 0xFF).toByte()
        }
        h[6] = 0x84.toByte()
        h[7] = 0x80.toByte()
        h[8] = 5
        h[9] = (0x20 or ((pts shr 29).toInt() and 0x0E) or 1).toByte()
        h[10] = (pts shr 22).toByte()
        h[11] = (((pts shr 14).toInt() and 0xFE) or 1).toByte()
        h[12] = (pts shr 7).toByte()
        h[13] = (((pts shl 1).toInt() and 0xFE) or 1).toByte()
        return h
    }

    fun writeVideo(out: ByteArrayOutputStream, data: ByteArray, ptsUs: Long, key: Boolean) {
        val pts = ptsUs * 9 / 100 + PTS_OFFSET
        val h = pesHeader(0xE0, pts, 0) // unbounded length for video
        packetize(out, VIDEO_PID, h + data, if (key) pts - 2700 else -1L, key)
    }

    fun writeAudio(out: ByteArrayOutputStream, adts: ByteArray, ptsUs: Long) {
        val pts = ptsUs * 9 / 100 + PTS_OFFSET
        packetize(out, AUDIO_PID, pesHeader(0xC0, pts, adts.size) + adts, -1L, false)
    }

    private fun packetize(out: ByteArrayOutputStream, pid: Int, payload: ByteArray, pcr: Long, randomAccess: Boolean) {
        var pos = 0
        var first = true
        while (pos < payload.size) {
            val p = ByteArray(188)
            p[0] = 0x47
            p[1] = ((if (first) 0x40 else 0) or ((pid shr 8) and 0x1F)).toByte()
            p[2] = (pid and 0xFF).toByte()
            val withPcr = first && pcr >= 0
            val remaining = payload.size - pos
            var afLen = if (withPcr) 8 else 0
            val space = 184 - afLen
            if (remaining < space) afLen += space - remaining
            val hasAf = afLen > 0
            p[3] = ((if (hasAf) 0x30 else 0x10) or nextCc(pid)).toByte()
            var i = 4
            if (hasAf) {
                p[i++] = (afLen - 1).toByte()
                if (afLen > 1) {
                    var flags = 0
                    if (withPcr) flags = flags or 0x10
                    if (first && randomAccess) flags = flags or 0x40
                    p[i++] = flags.toByte()
                    if (withPcr) {
                        p[i++] = (pcr shr 25).toByte()
                        p[i++] = (pcr shr 17).toByte()
                        p[i++] = (pcr shr 9).toByte()
                        p[i++] = (pcr shr 1).toByte()
                        p[i++] = (((pcr and 1L).toInt() shl 7) or 0x7E).toByte()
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

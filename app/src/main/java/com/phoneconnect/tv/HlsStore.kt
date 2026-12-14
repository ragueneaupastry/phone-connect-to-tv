package com.phoneconnect.tv

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Keeps the last few live HLS segments in memory and builds the playlist. */
object HlsStore {
    private class Seg(val seq: Int, val data: ByteArray, val dur: Double)

    private val segs = ArrayDeque<Seg>()
    private var nextSeq = 0

    @Synchronized fun reset() { segs.clear() }

    @Synchronized fun add(data: ByteArray, dur: Double) {
        segs.addLast(Seg(nextSeq++, data, dur))
        while (segs.size > 10) segs.removeFirst()
    }

    @Synchronized fun isReady() = segs.size >= 3

    @Synchronized fun get(seq: Int): ByteArray? = segs.firstOrNull { it.seq == seq }?.data

    @Synchronized fun playlist(): String {
        val win = segs.toList().takeLast(5)
        val sb = StringBuilder()
        sb.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n")
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(win.firstOrNull()?.seq ?: 0).append('\n')
        for (s in win) {
            sb.append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.dur))
            sb.append("seg_").append(s.seq).append(".ts\n")
        }
        return sb.toString()
    }
}

/** Cuts the encoder output into ~1 s TS segments starting on key frames. */
class HlsSegmenter {
    private val muxer = TsMuxer()
    private var config: ByteArray? = null
    private var cur = ByteArrayOutputStream()
    private var curStartUs = -1L
    private var firstPtsUs = -1L
    private val aud = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())

    fun setConfig(b: ByteArray) { config = b }

    /** @return true if the caller should request a key frame soon. */
    fun addFrame(data: ByteArray, ptsUs: Long, key: Boolean): Boolean {
        if (firstPtsUs < 0) {
            if (!key) return true
            firstPtsUs = ptsUs
        }
        val rel = ptsUs - firstPtsUs
        if (key && curStartUs >= 0 && rel - curStartUs >= 900_000L) {
            HlsStore.add(cur.toByteArray(), (rel - curStartUs) / 1_000_000.0)
            cur = ByteArrayOutputStream(512 * 1024)
            curStartUs = -1
        }
        if (curStartUs < 0) {
            if (!key) return true
            curStartUs = rel
            muxer.writeTables(cur)
        }
        val cfg = config
        val au = if (key && cfg != null) aud + cfg + data else aud + data
        muxer.writePes(cur, au, rel, key)
        return rel - curStartUs >= 900_000L
    }
}

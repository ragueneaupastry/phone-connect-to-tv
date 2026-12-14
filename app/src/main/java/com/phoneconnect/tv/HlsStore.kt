package com.phoneconnect.tv

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Keeps the last live HLS segments in memory and builds the playlist. */
object HlsStore {
    private class Seg(val seq: Int, val data: ByteArray, val dur: Double)

    private val segs = ArrayDeque<Seg>()
    private var nextSeq = 0
    private var targetDuration = 2
    private var holdBack = 3.0

    @Synchronized fun configure(target: Int, holdBackSec: Double) {
        targetDuration = target; holdBack = holdBackSec
    }

    @Synchronized fun reset() { segs.clear() }

    @Synchronized fun add(data: ByteArray, dur: Double) {
        segs.addLast(Seg(nextSeq++, data, dur))
        while (segs.size > 12) segs.removeFirst()
        if (dur > 0) LiveStats.kbps = (data.size * 8 / dur / 1000).toInt()
    }

    @Synchronized fun isReady() = segs.size >= 3

    @Synchronized fun get(seq: Int): ByteArray? = segs.firstOrNull { it.seq == seq }?.data

    @Synchronized fun playlist(): String {
        val win = segs.toList().takeLast(6)
        val sb = StringBuilder()
        sb.append("#EXTM3U\n#EXT-X-VERSION:3\n")
        sb.append("#EXT-X-TARGETDURATION:").append(targetDuration).append('\n')
        sb.append(String.format(Locale.US, "#EXT-X-SERVER-CONTROL:HOLD-BACK=%.1f\n", holdBack))
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(win.firstOrNull()?.seq ?: 0).append('\n')
        for (s in win) {
            sb.append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.dur))
            sb.append("seg_").append(s.seq).append(".ts\n")
        }
        return sb.toString()
    }
}

/** Cuts encoder output into short TS segments that start on key frames; interleaves audio. */
class HlsSegmenter(private val targetUs: Long, hasAudio: Boolean) {
    private val muxer = TsMuxer(hasAudio)
    private var config: ByteArray? = null
    private var cur = ByteArrayOutputStream(1024 * 1024)
    private var curStartUs = -1L
    private var firstPtsUs = -1L
    private val aud = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())
    private val cutUs = targetUs * 9 / 10

    @Synchronized fun setConfig(b: ByteArray) { config = b }

    /** @return true if a key frame should be requested now. */
    @Synchronized fun addVideo(data: ByteArray, ptsUs: Long, key: Boolean): Boolean {
        if (firstPtsUs < 0) {
            if (!key) return true
            firstPtsUs = ptsUs
        }
        val rel = ptsUs - firstPtsUs
        if (key && curStartUs >= 0 && rel - curStartUs >= cutUs) {
            HlsStore.add(cur.toByteArray(), (rel - curStartUs) / 1_000_000.0)
            cur = ByteArrayOutputStream(1024 * 1024)
            curStartUs = -1
        }
        if (curStartUs < 0) {
            if (!key) return true
            curStartUs = rel
            muxer.writeTables(cur)
        }
        val cfg = config
        val au = if (key && cfg != null) aud + cfg + data else aud + data
        muxer.writeVideo(cur, au, rel, key)
        return rel - curStartUs >= targetUs * 7 / 10
    }

    @Synchronized fun addAudio(adts: ByteArray, ptsUs: Long) {
        if (firstPtsUs < 0 || curStartUs < 0) return
        val rel = ptsUs - firstPtsUs
        if (rel < 0) return
        muxer.writeAudio(cur, adts, rel)
    }
}

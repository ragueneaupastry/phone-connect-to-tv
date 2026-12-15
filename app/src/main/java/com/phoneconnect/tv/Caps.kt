package com.phoneconnect.tv

import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * What a TV can decode, advertised in its network announcement (no reinstall needed later):
 * "3840x2160@60,2560x1440@60,1920x1080@120" per codec, plus the display's max refresh rate.
 */
object Caps {
    private val TEST_SIZES = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720)
    private val TEST_FPS = listOf(120, 60, 30)

    fun decodeCaps(mime: String): String {
        val infos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        } catch (e: Exception) { emptyList() }
        val parts = mutableListOf<String>()
        for ((w, h) in TEST_SIZES) {
            var best = 0
            for (info in infos) {
                val v = try { info.getCapabilitiesForType(mime).videoCapabilities } catch (e: Exception) { null } ?: continue
                for (f in TEST_FPS) {
                    if (f > best && v.areSizeAndRateSupported(w, h, f.toDouble())) best = f
                }
            }
            if (best > 0) parts += "${w}x$h@$best"
        }
        return parts.joinToString(",")
    }

    /** Parses "3840x2160@60,..." into map height -> max fps. */
    fun parse(s: String?): Map<Int, Int> {
        if (s.isNullOrBlank()) return emptyMap()
        val m = HashMap<Int, Int>()
        for (p in s.split(',')) {
            val at = p.split('@')
            val wh = at.getOrNull(0)?.split('x') ?: continue
            val h = wh.getOrNull(1)?.toIntOrNull() ?: continue
            val f = at.getOrNull(1)?.toIntOrNull() ?: continue
            m[h] = f
        }
        return m
    }

    val avcMime get() = MediaFormat.MIMETYPE_VIDEO_AVC
    val hevcMime get() = MediaFormat.MIMETYPE_VIDEO_HEVC
}

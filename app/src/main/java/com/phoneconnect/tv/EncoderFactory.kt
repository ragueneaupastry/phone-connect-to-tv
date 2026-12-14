package com.phoneconnect.tv

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/** Picks the best hardware H.264 encoder setup the phone supports for the requested quality. */
object EncoderFactory {
    private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC

    class Result(val codec: MediaCodec, val width: Int, val height: Int, val fps: Int, val bitrate: Int, val profile: String)

    private val SIZES = listOf(1280 to 720, 1920 to 1080, 2560 to 1440)

    fun create(resIndex: Int, fps: Int, fixedBitrate: Int?, iFrameSec: Float, lowLatency: Boolean = false): Result {
        val info = findEncoder()
        val caps = try { info?.getCapabilitiesForType(AVC) } catch (e: Exception) { null }
        val vcaps = caps?.videoCapabilities

        val tries = mutableListOf<Pair<Pair<Int, Int>, Int>>()
        for (i in resIndex.coerceIn(0, SIZES.lastIndex) downTo 0) {
            tries += SIZES[i] to fps
            if (fps > 30) tries += SIZES[i] to 30
        }
        val hasHigh = caps?.profileLevels?.any { it.profile == CodecProfileLevel.AVCProfileHigh } == true

        for ((size, f) in tries) {
            val (w, h) = size
            if (vcaps != null && !vcaps.areSizeAndRateSupported(w, h, f.toDouble())) continue
            var br = fixedBitrate ?: autoBitrate(w, h, f)
            vcaps?.bitrateRange?.upper?.let { br = br.coerceAtMost(it) }
            for (high in if (hasHigh) listOf(true, false) else listOf(false)) {
                var c: MediaCodec? = null
                try {
                    c = if (info != null) MediaCodec.createByCodecName(info.name) else MediaCodec.createEncoderByType(AVC)
                    c.configure(format(w, h, f, br, high, caps, iFrameSec, lowLatency), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    return Result(c, w, h, f, br, if (high) "H.264 High" else "H.264")
                } catch (e: Exception) {
                    try { c?.release() } catch (_: Exception) { }
                }
            }
        }
        // Last resort: plain 720p30
        val c = MediaCodec.createEncoderByType(AVC)
        val f = MediaFormat.createVideoFormat(AVC, 1280, 720).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return Result(c, 1280, 720, 30, 6_000_000, "H.264")
    }

    fun autoBitrate(w: Int, h: Int, fps: Int): Int =
        (w.toLong() * h * fps * 0.11).toLong().coerceIn(6_000_000L, 28_000_000L).toInt()

    private fun format(w: Int, h: Int, fps: Int, br: Int, high: Boolean,
                       caps: MediaCodecInfo.CodecCapabilities?, iFrameSec: Float, lowLatency: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, br)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            if (Build.VERSION.SDK_INT >= 25) setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameSec)
            else setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val enc = caps?.encoderCapabilities
            // CBR keeps the network load even (no spikes = no stalls); VBR as fallback.
            if (enc != null && enc.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            } else if (enc != null && enc.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
            if (lowLatency && Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            if (high) {
                setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.AVCProfileHigh)
                val level = when {
                    w * h > 2_228_224 -> CodecProfileLevel.AVCLevel51
                    fps > 30 -> CodecProfileLevel.AVCLevel42
                    else -> CodecProfileLevel.AVCLevel41
                }
                setInteger(MediaFormat.KEY_LEVEL, level)
            }
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            if (Build.VERSION.SDK_INT >= 29) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
        }

    private fun findEncoder(): MediaCodecInfo? = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(AVC, ignoreCase = true) } }
            .sortedBy { i ->
                val n = i.name.lowercase()
                if (n.startsWith("omx.google.") || n.startsWith("c2.android.")) 1 else 0
            }
            .firstOrNull()
    } catch (e: Exception) { null }
}

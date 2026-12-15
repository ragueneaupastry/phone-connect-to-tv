package com.phoneconnect.tv

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/** Picks and configures the best hardware video encoder setup the phone supports. */
object EncoderFactory {
    const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    const val HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC

    class Result(
        val codec: MediaCodec, val mime: String, val width: Int, val height: Int, val fps: Int, val bitrate: Int,
        val encoderName: String = "", val colorTags: Boolean = false,
    ) {
        val codecName get() = if (mime == HEVC) "HEVC" else "H.264"
    }

    val SIZES = listOf(1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)

    /** Legacy path (Cast/HLS, old TVs): H.264, falls back to lower sizes/fps. */
    fun create(resIndex: Int, fps: Int, fixedBitrate: Int?, iFrameSec: Float, lowLatency: Boolean = false): Result {
        for (i in resIndex.coerceIn(0, 2) downTo 0) {
            for (f in if (fps > 30) listOf(fps, 30) else listOf(fps)) {
                val (w, h) = SIZES[i]
                tryCreate(AVC, w, h, f, fixedBitrate ?: autoBitrate(AVC, w, h, f), iFrameSec, lowLatency)?.let { return it }
            }
        }
        val c = MediaCodec.createEncoderByType(AVC)
        val f = MediaFormat.createVideoFormat(AVC, 1280, 720).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return Result(c, AVC, 1280, 720, 30, 6_000_000)
    }

    /** HEVC gives the same picture at ~40 % less data, so it is used for high resolutions. */
    fun autoBitrate(mime: String, w: Int, h: Int, fps: Int): Int {
        val k = if (mime == HEVC) 0.08 else 0.13
        return (w.toLong() * h * fps * k).toLong().coerceIn(8_000_000L, 50_000_000L).toInt()
    }

    fun hasEncoder(mime: String): Boolean = findEncoder(mime) != null

    fun encoderName(mime: String): String? = findEncoder(mime)?.name

    /** Same colour pipeline as the real encoder, small size, for the colour measurement. */
    fun calibrationFormat(mime: String, w: Int, h: Int, colorTags: Boolean): MediaFormat? {
        val info = findEncoder(mime) ?: return null
        val caps = try { info.getCapabilitiesForType(mime) } catch (e: Exception) { return null }
        return format(mime, w, h, 30, 4_000_000, -1, caps, 1f, false, colorTags)
    }

    /** Exact configuration or null — never silently changes size or frame rate. */
    fun tryCreate(mime: String, w: Int, h: Int, fps: Int, bitrate: Int, iFrameSec: Float, lowLatency: Boolean): Result? {
        val info = findEncoder(mime) ?: return null
        val caps = try { info.getCapabilitiesForType(mime) } catch (e: Exception) { return null }
        val vcaps = caps.videoCapabilities
        if (vcaps != null && !vcaps.areSizeAndRateSupported(w, h, fps.toDouble())) return null
        var br = bitrate
        vcaps?.bitrateRange?.upper?.let { br = br.coerceAtMost(it) }
        val profiles = if (mime == HEVC) listOf(CodecProfileLevel.HEVCProfileMain, -1)
        else {
            val high = caps.profileLevels?.any { it.profile == CodecProfileLevel.AVCProfileHigh } == true
            if (high) listOf(CodecProfileLevel.AVCProfileHigh, -1) else listOf(-1)
        }
        for (profile in profiles) {
            for (colorTags in listOf(true, false)) {
                var c: MediaCodec? = null
                try {
                    c = MediaCodec.createByCodecName(info.name)
                    c.configure(format(mime, w, h, fps, br, profile, caps, iFrameSec, lowLatency, colorTags),
                        null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    return Result(c, mime, w, h, fps, br, info.name, colorTags)
                } catch (e: Exception) {
                    try { c?.release() } catch (_: Exception) { }
                }
            }
        }
        return null
    }

    private fun format(mime: String, w: Int, h: Int, fps: Int, br: Int, profile: Int,
                       caps: MediaCodecInfo.CodecCapabilities, iFrameSec: Float, lowLatency: Boolean,
                       colorTags: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, br)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            if (Build.VERSION.SDK_INT >= 25) setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameSec)
            else setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            val enc = caps.encoderCapabilities
            // CBR keeps the network load even (no spikes = no stalls); VBR as fallback.
            if (enc != null && enc.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            } else if (enc != null && enc.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
            if (profile >= 0) {
                setInteger(MediaFormat.KEY_PROFILE, profile)
                if (mime == AVC) {
                    val level = when {
                        w * h > 2_228_224 -> CodecProfileLevel.AVCLevel51
                        fps > 30 -> CodecProfileLevel.AVCLevel42
                        else -> CodecProfileLevel.AVCLevel41
                    }
                    setInteger(MediaFormat.KEY_LEVEL, level)
                }
            }
            // Exact HD colours: tag the stream as BT.709 so the TV shows the true colours (no washed-out or shifted tones).
            if (colorTags) {
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            if (lowLatency && Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            if (Build.VERSION.SDK_INT >= 29) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
        }

    private fun findEncoder(mime: String): MediaCodecInfo? = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, ignoreCase = true) } }
            .filter { i ->
                val n = i.name.lowercase()
                !(n.startsWith("omx.google.") || n.startsWith("c2.android.")) // hardware only
            }
            .firstOrNull()
    } catch (e: Exception) { null }
}

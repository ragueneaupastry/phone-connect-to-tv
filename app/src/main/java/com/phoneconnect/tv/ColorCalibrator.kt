package com.phoneconnect.tv

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaFormat

/**
 * Measures how this phone's hardware encoder turns RGB into video colours (each manufacturer
 * does it slightly differently), then computes a correction so the TV receives exactly
 * standard HD colours (BT.709). Done once per phone, then cached.
 *
 * How: encode colour bars (black, red, green, blue, white), decode them on the phone, read
 * the resulting Y/U/V values and solve for the encoder's real conversion.
 */
object ColorCalibrator {
    private const val W = 640
    private const val H = 480
    private const val VERSION = 1

    /** 12 floats: column-major 3×3 matrix then offset, applied as rgb' = M·rgb + o. */
    fun cached(ctx: Context, encoderName: String, mime: String, tags: Boolean): FloatArray? {
        val v = ctx.getSharedPreferences("colorcal", Context.MODE_PRIVATE).getString(key(encoderName, mime, tags), null) ?: return null
        if (v == "identity") return null
        val f = v.split(',').mapNotNull { it.toFloatOrNull() }
        return if (f.size == 12) f.toFloatArray() else null
    }

    /** Blocking (≈0.5 s per codec, only the very first time). Call off the main thread. */
    fun prepare(ctx: Context) {
        val sp = ctx.getSharedPreferences("colorcal", Context.MODE_PRIVATE)
        for (mime in listOf(EncoderFactory.HEVC, EncoderFactory.AVC)) {
            val name = EncoderFactory.encoderName(mime) ?: continue
            for (tags in listOf(true, false)) {
                val k = key(name, mime, tags)
                if (sp.contains(k)) continue
                val r = try { measure(mime, name, tags) } catch (e: Exception) { null }
                // Store even a failure as "identity" so it is never retried in a loop.
                sp.edit().putString(k, r?.joinToString(",") ?: "identity").apply()
            }
        }
    }

    private fun key(name: String, mime: String, tags: Boolean) = "v$VERSION|$name|$mime|$tags"

    private fun measure(mime: String, name: String, tags: Boolean): FloatArray? {
        val fmt = EncoderFactory.calibrationFormat(mime, W, H, tags) ?: return null
        val enc = MediaCodec.createByCodecName(name)
        val packets = ArrayList<Pair<ByteArray, Int>>()
        try {
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            val colors = intArrayOf(Color.BLACK, Color.RED, Color.GREEN, Color.BLUE, Color.WHITE)
            val paint = Paint()
            val info = MediaCodec.BufferInfo()
            var frames = 0
            val deadline = System.currentTimeMillis() + 2500
            var drawn = 0
            while (System.currentTimeMillis() < deadline && frames < 6) {
                if (drawn < 14) {
                    val canvas = surface.lockHardwareCanvas()
                    for (i in colors.indices) {
                        paint.color = colors[i]
                        canvas.drawRect(i * W / 5f, 0f, (i + 1) * W / 5f, H.toFloat(), paint)
                    }
                    surface.unlockCanvasAndPost(canvas)
                    drawn++
                }
                val idx = enc.dequeueOutputBuffer(info, 30_000)
                if (idx >= 0) {
                    val b = enc.getOutputBuffer(idx)
                    if (b != null && info.size > 0) {
                        val a = ByteArray(info.size)
                        b.position(info.offset); b.limit(info.offset + info.size); b.get(a)
                        packets += a to info.flags
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) frames++
                    }
                    enc.releaseOutputBuffer(idx, false)
                }
            }
            surface.release()
        } finally {
            try { enc.stop() } catch (_: Exception) { }
            try { enc.release() } catch (_: Exception) { }
        }
        if (packets.none { it.second and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 }) return null
        val yuv = decodeBars(mime, packets) ?: return null
        return solve(yuv)
    }

    /** Returns 5 bars × (Y, U, V) averaged around each bar centre, from the last decoded frame. */
    private fun decodeBars(mime: String, packets: List<Pair<ByteArray, Int>>): Array<FloatArray>? {
        val dec = MediaCodec.createDecoderByType(mime)
        var result: Array<FloatArray>? = null
        try {
            dec.configure(MediaFormat.createVideoFormat(mime, W, H), null, null, 0)
            dec.start()
            val info = MediaCodec.BufferInfo()
            var i = 0
            var eos = false
            val deadline = System.currentTimeMillis() + 2500
            while (System.currentTimeMillis() < deadline) {
                if (!eos) {
                    val idx = dec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        if (i < packets.size) {
                            val (data, flags) = packets[i++]
                            val b = dec.getInputBuffer(idx)!!
                            b.clear(); b.put(data)
                            val f = if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                            dec.queueInputBuffer(idx, 0, data.size, i * 33_333L, f)
                        } else {
                            dec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eos = true
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    val img = try { dec.getOutputImage(o) } catch (e: Exception) { null }
                    if (img != null && info.size > 0) {
                        val bars = Array(5) { FloatArray(3) }
                        val y = img.planes[0]; val u = img.planes[1]; val v = img.planes[2]
                        for (bar in 0 until 5) {
                            val cx = ((bar + 0.5f) * W / 5f).toInt()
                            val cy = H / 2
                            var sy = 0f; var su = 0f; var sv = 0f; var n = 0
                            for (dy in -6..6 step 2) for (dx in -6..6 step 2) {
                                val px = cx + dx; val py = cy + dy
                                sy += y.buffer.get(py * y.rowStride + px * y.pixelStride).toInt() and 0xFF
                                su += u.buffer.get((py / 2) * u.rowStride + (px / 2) * u.pixelStride).toInt() and 0xFF
                                sv += v.buffer.get((py / 2) * v.rowStride + (px / 2) * v.pixelStride).toInt() and 0xFF
                                n++
                            }
                            bars[bar][0] = sy / n; bars[bar][1] = su / n; bars[bar][2] = sv / n
                        }
                        result = bars
                        img.close()
                    }
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            try { dec.stop() } catch (_: Exception) { }
            try { dec.release() } catch (_: Exception) { }
        }
        return result
    }

    /**
     * Encoder model: yuv = A·rgb + b (8-bit units). Target: BT.709 limited range (what TVs expect).
     * Correction applied before encoding: rgb' = A⁻¹·(T·rgb + t − b).
     */
    private fun solve(bars: Array<FloatArray>): FloatArray? {
        val k = bars[0]; val r = bars[1]; val g = bars[2]; val bl = bars[3]; val wh = bars[4]
        // A columns = response to pure R, G, B
        val a = Array(3) { row -> floatArrayOf(r[row] - k[row], g[row] - k[row], bl[row] - k[row]) }
        // Linearity check with white: A·(1,1,1) + b ≈ white
        for (row in 0..2) {
            val pred = a[row][0] + a[row][1] + a[row][2] + k[row]
            if (kotlin.math.abs(pred - wh[row]) > 10f) return null
        }
        val inv = invert(a) ?: return null
        val t = arrayOf(
            floatArrayOf(219f * 0.2126f, 219f * 0.7152f, 219f * 0.0722f),
            floatArrayOf(224f * -0.11457f, 224f * -0.38543f, 224f * 0.5f),
            floatArrayOf(224f * 0.5f, 224f * -0.45415f, 224f * -0.04585f),
        )
        val tOff = floatArrayOf(16f, 128f, 128f)
        val m = Array(3) { i -> FloatArray(3) { j -> (0..2).sumOf { q -> (inv[i][q] * t[q][j]).toDouble() }.toFloat() } }
        val diff = FloatArray(3) { tOff[it] - k[it] }
        val o = FloatArray(3) { i -> (0..2).sumOf { q -> (inv[i][q] * diff[q]).toDouble() }.toFloat() }
        // Sanity: a real encoder is close to the standard; reject anything wild.
        var maxDev = 0f
        for (i in 0..2) for (j in 0..2) maxDev = maxOf(maxDev, kotlin.math.abs(m[i][j] - if (i == j) 1f else 0f))
        val maxOff = o.maxOf { kotlin.math.abs(it) }
        if (maxDev > 0.35f || maxOff > 0.15f) return null
        if (maxDev < 0.015f && maxOff < 0.01f) return null // already exact: nothing to do
        // column-major for GLSL mat3
        return floatArrayOf(m[0][0], m[1][0], m[2][0], m[0][1], m[1][1], m[2][1], m[0][2], m[1][2], m[2][2], o[0], o[1], o[2])
    }

    private fun invert(m: Array<FloatArray>): Array<FloatArray>? {
        val a = m[0][0]; val b = m[0][1]; val c = m[0][2]
        val d = m[1][0]; val e = m[1][1]; val f = m[1][2]
        val g = m[2][0]; val h = m[2][1]; val i = m[2][2]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-3f) return null
        val s = 1f / det
        return arrayOf(
            floatArrayOf((e * i - f * h) * s, (c * h - b * i) * s, (b * f - c * e) * s),
            floatArrayOf((f * g - d * i) * s, (a * i - c * g) * s, (c * d - a * f) * s),
            floatArrayOf((d * h - e * g) * s, (b * g - a * h) * s, (a * e - b * d) * s),
        )
    }
}

package com.phoneconnect.tv

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import androidx.annotation.RequiresApi
import kotlin.concurrent.thread

/** Captures the sound played by apps (Android 10+) and encodes it to AAC for the TV. */
@RequiresApi(29)
class AudioCapture private constructor(private val record: AudioRecord, private val codec: MediaCodec) {

    @Volatile private var running = false
    /** Recent loudness (0..1), used to check that muting the phone does not silence the capture. */
    @Volatile var level = 0f
        private set
    private var worker: Thread? = null

    companion object {
        private const val RATE = 48_000

        @SuppressLint("MissingPermission")
        fun create(projection: MediaProjection): AudioCapture? {
            var rec: AudioRecord? = null
            var enc: MediaCodec? = null
            return try {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(maxOf(min, 8192) * 4)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("record")
                val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }
                enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                enc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                AudioCapture(rec, enc)
            } catch (e: Exception) {
                try { rec?.release() } catch (_: Exception) { }
                try { enc?.release() } catch (_: Exception) { }
                null
            }
        }
    }

    fun start(sink: MediaSink) {
        codec.start()
        record.startRecording()
        running = true
        worker = thread(name = "pctv-audio") { loop(sink) }
    }

    private fun loop(sink: MediaSink) {
        val buf = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        var samples = 0L
        var basePts = -1L
        val ts = android.media.AudioTimestamp()
        var lastTsCheck = 0L
        while (running) {
            val n = try { record.read(buf, 0, buf.size) } catch (e: Exception) { -1 }
            if (n > 0) {
                val frames = n / 4
                if (basePts < 0) basePts = System.nanoTime() / 1000 - frames * 1_000_000L / RATE
                // Keep the audio clock locked to the system clock (same clock as the video):
                // without this, tiny clock differences add up and sound drifts away from the picture during long films.
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastTsCheck > 500) {
                    lastTsCheck = nowMs
                    try {
                        if (record.getTimestamp(ts, android.media.AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                            // exact capture time of sample #samples
                            val exact = ts.nanoTime / 1000 + (samples - ts.framePosition) * 1_000_000L / RATE
                            val predicted = basePts + samples * 1_000_000L / RATE
                            val err = exact - predicted
                            // big jump (capture restarted): re-anchor; small error: correct gently (inaudible)
                            basePts += if (kotlin.math.abs(err) > 80_000) err else err / 8
                        }
                    } catch (_: Exception) { }
                }
                val pts = basePts + samples * 1_000_000L / RATE
                samples += frames
                var sum = 0.0
                var i = 0
                while (i + 1 < n) {
                    val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                    sum += v.toDouble() * v; i += 8
                }
                level = (level * 0.8f + 0.2f * (kotlin.math.sqrt(sum / maxOf(1, n / 8)) / 32768.0).toFloat())
                try {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val ib = codec.getInputBuffer(idx)
                        if (ib != null) {
                            ib.clear()
                            val len = minOf(n, ib.remaining())
                            ib.put(buf, 0, len)
                            codec.queueInputBuffer(idx, 0, len, pts, 0)
                        } else codec.queueInputBuffer(idx, 0, 0, pts, 0)
                    }
                } catch (e: Exception) { break }
            } else if (n < 0) {
                try { Thread.sleep(5) } catch (_: Exception) { }
            }
            try {
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, 0)
                    if (o < 0) break
                    val ob = codec.getOutputBuffer(o)
                    if (ob != null && info.size > 0) {
                        val aac = ByteArray(info.size)
                        ob.position(info.offset); ob.limit(info.offset + info.size); ob.get(aac)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) sink.audioConfig(aac)
                        else sink.audio(aac, info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(o, false)
                }
            } catch (e: Exception) { break }
        }
    }

    fun stop() {
        running = false
        try { record.stop() } catch (_: Exception) { }
        try { worker?.join(800) } catch (_: Exception) { }
        try { codec.stop() } catch (_: Exception) { }
        try { codec.release() } catch (_: Exception) { }
        try { record.release() } catch (_: Exception) { }
    }
}

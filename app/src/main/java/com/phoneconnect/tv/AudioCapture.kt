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
                    setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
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

    fun start(segmenter: HlsSegmenter) {
        codec.start()
        record.startRecording()
        running = true
        worker = thread(name = "pctv-audio") { loop(segmenter) }
    }

    private fun loop(segmenter: HlsSegmenter) {
        val buf = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        var samples = 0L
        var basePts = -1L
        while (running) {
            val n = try { record.read(buf, 0, buf.size) } catch (e: Exception) { -1 }
            if (n > 0) {
                val frames = n / 4
                if (basePts < 0) basePts = System.nanoTime() / 1000 - frames * 1_000_000L / RATE
                val pts = basePts + samples * 1_000_000L / RATE
                samples += frames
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
                    if (ob != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val aac = ByteArray(info.size)
                        ob.position(info.offset); ob.limit(info.offset + info.size); ob.get(aac)
                        segmenter.addAudio(adts(aac), info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(o, false)
                }
            } catch (e: Exception) { break }
        }
    }

    private fun adts(aac: ByteArray): ByteArray {
        val len = aac.size + 7
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            0x4C.toByte(), // AAC-LC, 48 kHz
            (0x80 or (len shr 11)).toByte(), // 2 channels
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte()
        )
        return h + aac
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

package com.phoneconnect.tv

/** Where encoded audio/video goes: the TV app (direct link) or the HLS stream (Cast). */
interface MediaSink {
    fun videoConfig(b: ByteArray)
    /** @return true when the encoder should produce a key frame now. */
    fun video(b: ByteArray, ptsUs: Long, key: Boolean): Boolean
    fun audioConfig(b: ByteArray)
    fun audio(aac: ByteArray, ptsUs: Long)
}

class HlsSink(segmentUs: Long, hasAudio: Boolean) : MediaSink {
    private val seg = HlsSegmenter(segmentUs, hasAudio)
    override fun videoConfig(b: ByteArray) = seg.setConfig(b)
    override fun video(b: ByteArray, ptsUs: Long, key: Boolean) = seg.addVideo(b, ptsUs, key)
    override fun audioConfig(b: ByteArray) {}
    override fun audio(aac: ByteArray, ptsUs: Long) = seg.addAudio(adts(aac), ptsUs)

    private fun adts(aac: ByteArray): ByteArray {
        val len = aac.size + 7
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), 0x4C.toByte(),
            (0x80 or (len shr 11)).toByte(), ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(), 0xFC.toByte()
        )
        return h + aac
    }
}

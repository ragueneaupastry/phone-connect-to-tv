package com.phoneconnect.tv

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * "Sound only on the TV": mutes the phone's media volume while streaming, but first checks that
 * the TV still receives the sound afterwards (on a few phones muting also silences the capture).
 * If it does, the volume is restored at once and the phone is remembered as "can't mute".
 */
class PhoneMuter(private val ctx: Context, private val levelProvider: () -> Float) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val sp = ctx.getSharedPreferences("muter", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var saved = -1
    private var active = false
    private var stopped = false

    companion object {
        /** Restores the volume if the app was killed while the phone was muted. */
        fun restoreIfNeeded(ctx: Context) {
            val sp = ctx.getSharedPreferences("muter", Context.MODE_PRIVATE)
            val v = sp.getInt("saved", -1)
            if (v >= 0) {
                try { ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } catch (_: Exception) { }
                sp.edit().remove("saved").apply()
            }
        }
    }

    fun start() {
        if (sp.getBoolean("unsupported", false)) return
        main.postDelayed(waitForSound, 800)
    }

    private var waited = 0
    private val waitForSound = object : Runnable {
        override fun run() {
            if (stopped) return
            // Wait until something is actually playing, so the check below is meaningful.
            if (levelProvider() < 0.003f) {
                if (++waited < 600) main.postDelayed(this, 500)
                return
            }
            val before = levelProvider()
            saved = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (saved == 0) return
            sp.edit().putInt("saved", saved).apply()
            try { am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) } catch (_: Exception) { return }
            active = true
            main.postDelayed({ verify(before) }, 700)
        }
    }

    private fun verify(before: Float) {
        if (stopped || !active) return
        val after = levelProvider()
        if (after < before * 0.08f && after < 0.002f) {
            // Capture went silent right after muting: this phone can't mute without cutting the TV sound.
            restore()
            sp.edit().putBoolean("unsupported", true).apply()
        }
    }

    fun restore() {
        if (active && saved >= 0) {
            try { am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) } catch (_: Exception) { }
        }
        active = false
        sp.edit().remove("saved").apply()
    }

    fun stop() {
        stopped = true
        main.removeCallbacks(waitForSound)
        restore()
    }
}

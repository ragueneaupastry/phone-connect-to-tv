package com.phoneconnect.tv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

/** User settings, persisted and observable by the UI. */
object Prefs {
    private var sp: SharedPreferences? = null

    private val _res = mutableIntStateOf(1)        // 0=720p 1=1080p 2=1440p
    private val _fps = mutableIntStateOf(1)        // 0=30 1=60
    private val _bitrate = mutableIntStateOf(0)    // 0=auto 1=8 2=12 3=20 4=30 Mb/s
    private val _portrait = mutableIntStateOf(0)   // 0=blur 1=bars 2=zoom
    private val _latency = mutableIntStateOf(1)    // 0=low 1=balanced 2=stable
    private val _audio = mutableStateOf(true)
    private val _cinema = mutableStateOf(true)
    private val _auto = mutableStateOf(false)
    private val _keepOn = mutableStateOf(true)
    private val _onboarded = mutableStateOf(false)

    fun load(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        sp = p
        _res.intValue = p.getInt("res", 1)
        _fps.intValue = p.getInt("fps", 1)
        _bitrate.intValue = p.getInt("bitrate", 0)
        _portrait.intValue = p.getInt("portrait", 0)
        _latency.intValue = p.getInt("latency", 1)
        _audio.value = p.getBoolean("audio", true)
        _cinema.value = p.getBoolean("cinema", true)
        _auto.value = p.getBoolean("auto", false)
        _keepOn.value = p.getBoolean("keepOn", true)
        _onboarded.value = p.getBoolean("onboarded", false)
    }

    private fun put(k: String, v: Int) { sp?.edit()?.putInt(k, v)?.apply() }
    private fun put(k: String, v: Boolean) { sp?.edit()?.putBoolean(k, v)?.apply() }

    var resolution: Int get() = _res.intValue; set(v) { _res.intValue = v; put("res", v) }
    var fps: Int get() = _fps.intValue; set(v) { _fps.intValue = v; put("fps", v) }
    var bitrate: Int get() = _bitrate.intValue; set(v) { _bitrate.intValue = v; put("bitrate", v) }
    var portrait: Int get() = _portrait.intValue; set(v) { _portrait.intValue = v; put("portrait", v) }
    var latency: Int get() = _latency.intValue; set(v) { _latency.intValue = v; put("latency", v) }
    var audio: Boolean get() = _audio.value; set(v) { _audio.value = v; put("audio", v) }
    var cinema: Boolean get() = _cinema.value; set(v) { _cinema.value = v; put("cinema", v) }
    var autoConnect: Boolean get() = _auto.value; set(v) { _auto.value = v; put("auto", v) }
    var keepScreenOn: Boolean get() = _keepOn.value; set(v) { _keepOn.value = v; put("keepOn", v) }

    var onboarded: Boolean get() = _onboarded.value; set(v) { _onboarded.value = v; put("onboarded", v) }

    fun fpsValue() = if (fps == 1) 60 else 30
    fun segmentUs() = when (latency) { 0 -> 500_000L; 2 -> 2_000_000L; else -> 1_000_000L }
    fun targetDuration() = when (latency) { 0 -> 1; 2 -> 3; else -> 2 }
    fun holdBackSec() = when (latency) { 0 -> 1.5; 2 -> 6.0; else -> 3.0 }
    fun fixedBitrate(): Int? = when (bitrate) { 1 -> 8_000_000; 2 -> 12_000_000; 3 -> 20_000_000; 4 -> 30_000_000; else -> null }
}

/** Live numbers shown in the app while casting. */
object LiveStats {
    @Volatile var width = 0
    @Volatile var height = 0
    @Volatile var fps = 0
    @Volatile var audio = false
    @Volatile var kbps = 0
    @Volatile var profile = ""
}

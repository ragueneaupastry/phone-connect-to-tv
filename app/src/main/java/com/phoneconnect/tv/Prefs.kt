package com.phoneconnect.tv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

/** User settings, persisted and observable by the UI. */
object Prefs {
    private var sp: SharedPreferences? = null

    private val _quality = mutableIntStateOf(1)   // 0 = Fluide, 1 = Auto, 2 = Max
    private val _portrait = mutableIntStateOf(0)  // 0 = fond flouté, 1 = bandes noires
    private val _landscape = mutableIntStateOf(0) // 0 = plein écran (recadré), 1 = image entière
    private val _audio = mutableStateOf(true)
    private val _auto = mutableStateOf(false)
    private val _keepOn = mutableStateOf(true)

    fun load(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("settings3", Context.MODE_PRIVATE)
        sp = p
        _quality.intValue = p.getInt("quality", 1)
        _portrait.intValue = p.getInt("portrait", 0)
        _landscape.intValue = p.getInt("landscape", 0)
        _audio.value = p.getBoolean("audio", true)
        _auto.value = p.getBoolean("auto", false)
        _keepOn.value = p.getBoolean("keepOn", true)
    }

    private fun put(k: String, v: Int) { sp?.edit()?.putInt(k, v)?.apply() }
    private fun put(k: String, v: Boolean) { sp?.edit()?.putBoolean(k, v)?.apply() }

    var quality: Int get() = _quality.intValue; set(v) { _quality.intValue = v; put("quality", v) }
    var portrait: Int get() = _portrait.intValue; set(v) { _portrait.intValue = v; put("portrait", v) }
    var landscape: Int get() = _landscape.intValue; set(v) { _landscape.intValue = v; put("landscape", v) }
    var audio: Boolean get() = _audio.value; set(v) { _audio.value = v; put("audio", v) }
    var autoConnect: Boolean get() = _auto.value; set(v) { _auto.value = v; put("auto", v) }
    var keepScreenOn: Boolean get() = _keepOn.value; set(v) { _keepOn.value = v; put("keepOn", v) }

    class Preset(val resIndex: Int, val fps: Int, val bitrate: Int)

    /** Direct link (TV app) can go much higher than Cast, which has to stay conservative to never stall. */
    fun preset(direct: Boolean): Preset = if (direct) when (quality) {
        0 -> Preset(0, 60, 6_000_000)
        2 -> Preset(2, 60, 20_000_000)
        else -> Preset(1, 60, 12_000_000)
    } else when (quality) {
        0 -> Preset(0, 30, 3_500_000)
        2 -> Preset(1, 60, 10_000_000)
        else -> Preset(1, 30, 6_000_000)
    }

    fun qualityLabel(direct: Boolean = true): String {
        val p = preset(direct)
        val res = listOf("720p", "1080p", "1440p")[p.resIndex]
        return "$res · ${p.fps} i/s"
    }
}

/** Live numbers shown while streaming. */
object LiveStats {
    @Volatile var width = 0
    @Volatile var height = 0
    @Volatile var fps = 0
    @Volatile var audio = false
    @Volatile var kbps = 0
    @Volatile var direct = false
    @Volatile var delayMs = 0
    @Volatile var rxVersion = 0
}

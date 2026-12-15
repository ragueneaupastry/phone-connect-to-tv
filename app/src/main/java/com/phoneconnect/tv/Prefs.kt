package com.phoneconnect.tv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

/** User settings, persisted and observable by the UI. */
object Prefs {
    private var sp: SharedPreferences? = null

    private val _quality = mutableIntStateOf(1)   // 0 = Fluide 720p, 1 = Auto 1080p, 2 = Max 1440p, 3 = Ultra 4K
    private val _fps120 = mutableStateOf(false)
    private val _color = mutableIntStateOf(2) // 0 naturelles, 1 vives, 2 comme le téléphone
    private val _portrait = mutableIntStateOf(0)  // 0 = fond flouté, 1 = bandes noires
    private val _landscape = mutableIntStateOf(0) // 0 = plein écran (recadré), 1 = image entière
    private val _audio = mutableStateOf(true)
    private val _auto = mutableStateOf(false)
    private val _keepOn = mutableStateOf(true)
    private val _mutePhone = mutableStateOf(true)
    private val _avOffset = mutableIntStateOf(0)

    fun load(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("settings3", Context.MODE_PRIVATE)
        sp = p
        _quality.intValue = p.getInt("quality", 1)
        _fps120.value = p.getBoolean("fps120", false)
        _color.intValue = p.getInt("colorMode", 2)
        _portrait.intValue = p.getInt("portrait", 0)
        _landscape.intValue = p.getInt("landscape", 0)
        _audio.value = p.getBoolean("audio", true)
        _auto.value = p.getBoolean("auto", false)
        _keepOn.value = p.getBoolean("keepOn", true)
        _mutePhone.value = p.getBoolean("mutePhone", true)
        _avOffset.intValue = p.getInt("avOffset", 0)
    }

    private fun put(k: String, v: Int) { sp?.edit()?.putInt(k, v)?.apply() }
    private fun put(k: String, v: Boolean) { sp?.edit()?.putBoolean(k, v)?.apply() }

    var quality: Int get() = _quality.intValue; set(v) { _quality.intValue = v; put("quality", v) }
    var fps120: Boolean get() = _fps120.value; set(v) { _fps120.value = v; put("fps120", v) }
    var colorMode: Int get() = _color.intValue; set(v) { _color.intValue = v; put("colorMode", v) }
    val colorNames = listOf("Naturelles", "Vives", "Comme le tél.")
    var portrait: Int get() = _portrait.intValue; set(v) { _portrait.intValue = v; put("portrait", v) }
    var landscape: Int get() = _landscape.intValue; set(v) { _landscape.intValue = v; put("landscape", v) }
    var audio: Boolean get() = _audio.value; set(v) { _audio.value = v; put("audio", v) }
    var autoConnect: Boolean get() = _auto.value; set(v) { _auto.value = v; put("auto", v) }
    var mutePhone: Boolean get() = _mutePhone.value; set(v) { _mutePhone.value = v; put("mutePhone", v) }
    /** Extra audio delay on the TV in ms (positive = sound later), e.g. for a soundbar. */
    var avOffset: Int get() = _avOffset.intValue; set(v) { _avOffset.intValue = v.coerceIn(-200, 300); put("avOffset", _avOffset.intValue) }
    var keepScreenOn: Boolean get() = _keepOn.value; set(v) { _keepOn.value = v; put("keepOn", v) }

    class Preset(val resIndex: Int, val fps: Int, val bitrate: Int)

    /** Direct link (TV app) can go much higher than Cast, which has to stay conservative to never stall. */
    fun preset(direct: Boolean): Preset = if (direct) when (quality) {
        0 -> Preset(0, 60, 8_000_000)
        2 -> Preset(2, 60, 24_000_000)
        3 -> Preset(2, 60, 24_000_000) // old TV apps: 4K needs the updated TV app (HEVC)
        else -> Preset(1, 60, 15_000_000)
    } else when (quality) {
        0 -> Preset(0, 30, 3_500_000)
        2, 3 -> Preset(1, 60, 10_000_000)
        else -> Preset(1, 30, 6_000_000)
    }

    val qualityNames = listOf("Fluide", "Auto", "Max", "Ultra 4K")

    fun qualityLabel(direct: Boolean = true): String {
        val p = preset(direct)
        if (!direct) return listOf("720p", "1080p", "1440p")[p.resIndex] + " · ${p.fps} i/s"
        val res = listOf("720p", "1080p", "1440p", "4K")[quality.coerceIn(0, 3)]
        return "$res · ${if (fps120) 120 else 60} i/s"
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
    @Volatile var codec = ""
}

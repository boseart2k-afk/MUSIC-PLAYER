package com.example.musicplayer

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EqInfo(val freqsHz: List<Int>, val minLevel: Int, val maxLevel: Int, val presets: List<String>)

/** Equalizer + bass boost attached to the player's audio session. Owned by PlaybackService, read by the UI. */
object AudioFx {
    private var prefs: SharedPreferences? = null
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _levels = MutableStateFlow<List<Int>>(emptyList())
    val levels: StateFlow<List<Int>> = _levels.asStateFlow()

    private val _info = MutableStateFlow<EqInfo?>(null)
    val info: StateFlow<EqInfo?> = _info.asStateFlow()

    private val _bassStrength = MutableStateFlow(0)
    val bassStrength: StateFlow<Int> = _bassStrength.asStateFlow()

    private val _bassSupported = MutableStateFlow(false)
    val bassSupported: StateFlow<Boolean> = _bassSupported.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        _enabled.value = p.getBoolean("eq_on", false)
        _bassStrength.value = p.getInt("bass", 0)
    }

    fun attach(session: Int) {
        release()
        if (session == 0) return
        try {
            val e = Equalizer(0, session)
            val n = e.numberOfBands.toInt()
            val range = e.bandLevelRange
            val minL = range[0].toInt()
            val maxL = range[1].toInt()
            val freqs = (0 until n).map { e.getCenterFreq(it.toShort()) / 1000 }
            val presets = (0 until e.numberOfPresets.toInt()).map { e.getPresetName(it.toShort()) }
            val saved = (prefs?.getString("eq_levels", "") ?: "").split(",").mapNotNull { it.toIntOrNull() }
            val levels = (0 until n).map { i ->
                (if (saved.size == n) saved[i] else e.getBandLevel(i.toShort()).toInt()).coerceIn(minL, maxL)
            }
            levels.forEachIndexed { i, l -> e.setBandLevel(i.toShort(), l.toShort()) }
            e.enabled = _enabled.value
            eq = e
            _levels.value = levels
            _info.value = EqInfo(freqs, minL, maxL, presets)
            _available.value = true
        } catch (ex: Exception) {
            _available.value = false
        }
        try {
            val b = BassBoost(0, session)
            if (b.strengthSupported) {
                b.setStrength(_bassStrength.value.toShort())
                b.enabled = _enabled.value
                bass = b
                _bassSupported.value = true
            } else {
                b.release()
            }
        } catch (ex: Exception) {
            _bassSupported.value = false
        }
    }

    fun release() {
        try { eq?.release() } catch (e: Exception) { }
        try { bass?.release() } catch (e: Exception) { }
        eq = null
        bass = null
        _available.value = false
        _bassSupported.value = false
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        prefs?.edit()?.putBoolean("eq_on", on)?.apply()
        try { eq?.enabled = on } catch (e: Exception) { }
        try { bass?.enabled = on } catch (e: Exception) { }
    }

    fun setBand(index: Int, level: Int) {
        val e = eq ?: return
        try { e.setBandLevel(index.toShort(), level.toShort()) } catch (ex: Exception) { return }
        val l = _levels.value.toMutableList()
        if (index in l.indices) {
            l[index] = level
            _levels.value = l
            saveLevels()
        }
    }

    fun usePreset(index: Int) {
        val e = eq ?: return
        try {
            e.usePreset(index.toShort())
            _levels.value = (0 until e.numberOfBands.toInt()).map { e.getBandLevel(it.toShort()).toInt() }
            saveLevels()
        } catch (ex: Exception) { }
    }

    fun flat() {
        val e = eq ?: return
        val inf = _info.value ?: return
        val zero = 0.coerceIn(inf.minLevel, inf.maxLevel)
        try {
            for (i in _levels.value.indices) e.setBandLevel(i.toShort(), zero.toShort())
            _levels.value = _levels.value.map { zero }
            saveLevels()
        } catch (ex: Exception) { }
    }

    fun setBass(strength: Int) {
        _bassStrength.value = strength
        prefs?.edit()?.putInt("bass", strength)?.apply()
        try { bass?.setStrength(strength.toShort()) } catch (e: Exception) { }
    }

    private fun saveLevels() {
        prefs?.edit()?.putString("eq_levels", _levels.value.joinToString(","))?.apply()
    }
}

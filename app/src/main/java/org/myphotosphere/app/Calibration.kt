package org.myphotosphere.app

import android.content.Context
import kotlin.math.atan
import kotlin.math.tan

object Calibration {
    private const val PREFS = "calibrazione"
    private const val KEY = "fov_scale"
    private const val KEY_DELAY = "ritardo_cerchi_ms"
    const val DEFAULT_DELAY_MS = 200
    const val MAX_DELAY_MS = 500

    // Scala salvata del campo visivo rispetto a quello calcolato da Android (null se mai calibrato).
    fun load(context: Context): Float? {
        val v = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY, -1f)
        return if (v in 0.6f..1.2f) v else null
    }

    fun save(context: Context, scale: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(KEY, scale).apply()
    }

    // Ritardo (in millisecondi) con cui disegno i cerchi rispetto ai sensori.
    fun loadDelayMs(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_DELAY, DEFAULT_DELAY_MS).coerceIn(0, MAX_DELAY_MS)

    fun saveDelayMs(context: Context, ms: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_DELAY, ms.coerceIn(0, MAX_DELAY_MS)).apply()
    }

    fun scaled(fov: FovInfo, scale: Double): FovInfo {
        val h = Math.toDegrees(2.0 * atan(tan(Math.toRadians(fov.horizontalDeg / 2.0)) * scale)).toFloat()
        val v = Math.toDegrees(2.0 * atan(tan(Math.toRadians(fov.verticalDeg / 2.0)) * scale)).toFloat()
        return fov.copy(horizontalDeg = h, verticalDeg = v)
    }

    // Campo visivo da usare: quello di Android, corretto con la calibrazione se esiste.
    fun calibratedFov(context: Context): FovInfo {
        val raw = readPortraitFov(context)
        val s = load(context) ?: return raw
        return scaled(raw, s.toDouble())
    }
}
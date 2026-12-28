package org.myphotosphere.app

import android.content.Context

object Options {
    private const val PREFS = "opzioni"
    const val LANG_SYSTEM = "system"
    const val LANG_IT = "it"
    const val LANG_EN = "en"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun languageMode(context: Context): String =
        prefs(context).getString("lingua", LANG_SYSTEM) ?: LANG_SYSTEM

    fun saveLanguageMode(context: Context, mode: String) {
        prefs(context).edit().putString("lingua", mode).apply()
    }

    // Posizione (GPS) nei dati della sfera: spenta finché l'utente non la attiva.
    fun saveLocation(context: Context): Boolean =
        prefs(context).getBoolean("salva_posizione", false)

    fun saveSaveLocation(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("salva_posizione", on).apply()
    }

    // Suoni di conferma/errore dopo ogni scatto: accesi di default.
    fun shotSounds(context: Context): Boolean =
        prefs(context).getBoolean("suoni_scatto", true)

    fun saveShotSounds(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("suoni_scatto", on).apply()
    }

    // Per ora il valore predefinito è "conserva", per non perdere sessioni durante i test.
    fun keepPartials(context: Context): Boolean =
        prefs(context).getBoolean("conserva_parziali", true)

    fun saveKeepPartials(context: Context, keep: Boolean) {
        prefs(context).edit().putBoolean("conserva_parziali", keep).apply()
    }

    // Il tutorial si apre da solo soltanto la prima volta.
    fun tutorialSeen(context: Context): Boolean =
        prefs(context).getBoolean("tutorial_visto", false)

    fun saveTutorialSeen(context: Context) {
        prefs(context).edit().putBoolean("tutorial_visto", true).apply()
    }
}

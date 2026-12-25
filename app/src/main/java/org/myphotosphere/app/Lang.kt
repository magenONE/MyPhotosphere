package org.myphotosphere.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

object Lang {
    // Lingua in uso: "it" oppure "en". È uno stato di Compose: cambiandolo, lo schermo si aggiorna.
    var current: String by mutableStateOf("it")
        private set

    fun init(context: Context) = setMode(Options.languageMode(context))

    fun setMode(mode: String) {
        current = when (mode) {
            Options.LANG_IT -> "it"
            Options.LANG_EN -> "en"
            else -> if (Locale.getDefault().language == "it") "it" else "en"
        }
    }

    // Restituisce il testo nella lingua in uso.
    fun t(ita: String, eng: String): String = if (current == "it") ita else eng
}
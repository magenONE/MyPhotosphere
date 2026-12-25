package org.myphotosphere.app

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.util.Locale
import kotlin.math.tan

class PipelineOutput(val uri: Uri, val report: String)

object Pipeline {

    private const val TAG = "Fotosfera"

    private class Meta(val hfov: Float, val vfov: Float, val startYaw: Float, val landscape: Boolean, val geo: DoubleArray?)

    // "lat,lon,alt" (alt può essere "nd") -> [lat, lon, alt o NaN]; "nd" o assente -> null.
    private fun parseGeo(s: String?): DoubleArray? {
        if (s == null) return null
        val p = s.split(",")
        if (p.size < 2) return null
        val lat = p[0].trim().toDoubleOrNull() ?: return null
        val lon = p[1].trim().toDoubleOrNull() ?: return null
        val alt = p.getOrNull(2)?.trim()?.toDoubleOrNull() ?: Double.NaN
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return doubleArrayOf(lat, lon, alt)
    }

    private fun readMeta(file: File): Meta {
        val map = HashMap<String, String>()
        file.readLines().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
        fun num(key: String): Float =
            map[key]?.toFloat() ?: throw IllegalStateException("'$key' missing in sessione.txt")
        return Meta(
            num("fov_orizzontale_gradi"),
            num("fov_verticale_gradi"),
            num("direzione_iniziale_gradi"),
            map["orientamento"] == "orizzontale",
            parseGeo(map["posizione"])
        )
    }

    // Momento in cui è stata scattata la sfera: si legge dal nome della cartella (sessione_AAAAMMGG_OOMMSS).
    // Così la data resta quella dello scatto anche se rielabori la sessione più tardi.
    private fun takenMillis(dir: File): Long {
        return try {
            val txt = dir.name.removePrefix("sessione_")
            java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(txt)?.time
                ?: System.currentTimeMillis()
        } catch (e: Exception) {
            System.currentTimeMillis()
        }
    }

    fun run(context: Context, dir: File, onProgress: (Float, String) -> Unit): PipelineOutput {
        val meta = readMeta(File(dir, "sessione.txt"))

        val lines = File(dir, "scatti.csv").readLines().drop(1).filter { it.isNotBlank() }
        var fromExposure = 0
        val shots = lines.map { line ->
            val p = line.split(",")
            if (p[6] == "esposizione") fromExposure++
            Shot(
                File(dir, p[1]),
                p[5].toInt(),
                FloatArray(9) { i -> p[7 + i].toFloat() }
            )
        }
        if (shots.isEmpty()) {
            throw IllegalStateException(Lang.t("Nessuno scatto da cucire.", "No shots to stitch."))
        }

        // Allineamento con le immagini (se fallisce si usano solo i sensori).
        var usedShots = shots
        var hf = meta.hfov
        var vf = meta.vfov
        var alignReport: String
        try {
            val a = ShotAligner.refine(shots, hf, vf) { p, t -> onProgress(p * 0.45f, t) }
            usedShots = a.shots
            hf = a.hfovDeg
            vf = a.vfovDeg
            alignReport = a.report

            // Se il campo visivo è stato stimato in modo affidabile, lo ricordo per le prossime sessioni.
            val rel = a.relScale
            if (rel != null) {
                val raw = readPortraitFov(context)
                if (!raw.isFallback) {
                    // In orizzontale il lato largo della foto corrisponde al campo visivo "verticale" di Android.
                    val rawWide = if (meta.landscape) raw.verticalDeg else raw.horizontalDeg
                    val abs = tan(Math.toRadians(hf / 2.0)) / tan(Math.toRadians(rawWide / 2.0))
                    if (abs in 0.6..1.2) {
                        Calibration.save(context, abs.toFloat())
                        val s = String.format(Locale.US, "%.3f", abs)
                        alignReport += "\n" + Lang.t(
                            "Calibrazione salvata: scala $s (verrà usata dalle prossime sessioni)",
                            "Calibration saved: scale $s (it will be used by the next sessions)"
                        )
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Allineamento fallito", e)
            onProgress(
                0.45f,
                Lang.t("Allineamento non riuscito: uso solo i sensori", "Alignment failed: using sensors only")
            )
            usedShots = shots
            hf = meta.hfov
            vf = meta.vfov
            alignReport = Lang.t(
                "Allineamento NON riuscito (${e.javaClass.simpleName}: ${e.message}): usati solo i sensori.",
                "Alignment FAILED (${e.javaClass.simpleName}: ${e.message}): sensors only."
            )
        }

        val res = Stitcher.stitch(usedShots, hf, vf, meta.startYaw) { p, t ->
            onProgress(0.45f + p * 0.5f, t)
        }
        onProgress(0.95f, Lang.t("Salvataggio in galleria…", "Saving to the gallery…"))
        val uri = PhotosphereWriter.save(context, res, takenMillis(dir), meta.geo)
        var report = res.info + "\n" + Lang.t(
            "Orientamento letto all'istante dell'esposizione: $fromExposure su ${shots.size} scatti",
            "Orientation read at exposure time: $fromExposure of ${shots.size} shots"
        ) + "\n" + alignReport
        res.bitmap.recycle()

        report += "\n" + handlePartials(context, dir, report, meta.geo)
        return PipelineOutput(uri, report)
    }

    // Foto parziali: copiate (e nascoste) nella galleria oppure cancellate, secondo le opzioni.
    private fun handlePartials(context: Context, dir: File, report: String, geo: DoubleArray?): String {
        return try {
            // Le sessioni più vecchie di questa non servono più.
            dir.parentFile?.listFiles { f ->
                f.isDirectory && f.name.startsWith("sessione_") && f.name < dir.name
            }?.forEach { it.deleteRecursively() }

            if (Options.keepPartials(context)) {
                val n = PhotosphereWriter.copyPartials(dir, geo)
                // Controllo davvero se la cartella è nascosta dalla galleria.
                val hidden = NoMedia.ensure(context)
                val hideNote = if (hidden) {
                    Lang.t("Nascoste dalla galleria.", "Hidden from the gallery.")
                } else {
                    Lang.t(
                        "ATTENZIONE: NON nascoste dalla galleria (vedi Opzioni → Nascondi le parziali).",
                        "WARNING: NOT hidden from the gallery (see Options → Hide the partial photos)."
                    )
                }
                try {
                    File(dir, "risultato.txt").writeText(report)
                } catch (e: Exception) {
                    Log.w(TAG, "risultato.txt non scritto", e)
                }
                // Dati della sessione accanto alle foto, per poterla rielaborare in seguito.
                val textsOk = listOf("sessione.txt", "scatti.csv", "risultato.txt").map { name ->
                    val f = File(dir, name)
                    f.exists() && NoMedia.writeText(context, dir.name, name, f.readText())
                }.all { it }
                val textNote = if (textsOk) {
                    Lang.t("Dati della sessione copiati. ", "Session data copied. ")
                } else {
                    Lang.t(
                        "Dati della sessione (txt/csv) NON copiati: servono Opzioni → Nascondi le parziali. ",
                        "Session data (txt/csv) NOT copied: needs Options → Hide the partial photos. "
                    )
                }
                when {
                    n > 0 -> Lang.t(
                        "Foto parziali: $n copiate in ${PhotosphereWriter.GALLERY_DIR}/Partials/${dir.name}. ",
                        "Partial photos: $n copied to ${PhotosphereWriter.GALLERY_DIR}/Partials/${dir.name}. "
                    ) + textNote + hideNote
                    n < 0 -> Lang.t(
                        "Foto parziali già copiate in precedenza. ",
                        "Partial photos were already copied earlier. "
                    ) + textNote + hideNote
                    else -> Lang.t(
                        "Foto parziali NON copiate: restano nella memoria privata dell'app.",
                        "Partial photos were NOT copied: they remain in the app's private storage."
                    )
                }
            } else {
                dir.deleteRecursively()
                Lang.t("Foto parziali eliminate.", "Partial photos deleted.")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Gestione delle foto parziali non riuscita", e)
            Lang.t(
                "Gestione delle foto parziali non riuscita: ${e.message}. Restano nella memoria privata dell'app.",
                "Could not handle the partial photos: ${e.message}. They remain in the app's private storage."
            )
        }
    }
}
package org.myphotosphere.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.File
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Uno scatto: il file, di quanti gradi ruotarlo per averlo dritto, e la matrice di orientamento.
class Shot(val file: File, val rotationDeg: Int, val r: FloatArray)

class StitchResult(
    val bitmap: Bitmap,
    val fullWidth: Int,
    val fullHeight: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val poseHeadingDeg: Float,
    val initialHeadingDeg: Float,
    val info: String
)

private class Geo(
    val shot: Shot,
    val rx: Float, val ry: Float, val rz: Float,   // destra del telefono
    val ux: Float, val uy: Float, val uz: Float,   // alto del telefono
    val fx: Float, val fy: Float, val fz: Float,   // direzione della fotocamera
    val pitchDeg: Float,
    val yawDeg: Float
)

object Stitcher {

    // Fattore di riduzione delle miniature usate per la parte "lenta" dell'immagine.
    private const val THUMB_FACTOR = 24

    fun stitch(
        shots: List<Shot>,
        hfovDeg: Float,
        vfovDeg: Float,
        startYawDeg: Float,
        onProgress: (Float, String) -> Unit
    ): StitchResult {
        var width = 8192
        var lastError: Throwable? = null
        while (width >= 2048) {
            try {
                return render(shots, hfovDeg, vfovDeg, startYawDeg, width, onProgress)
            } catch (e: OutOfMemoryError) {
                lastError = e
                width /= 2
                System.gc()
                onProgress(
                    0f,
                    Lang.t(
                        "Memoria insufficiente: riprovo con una risoluzione minore…",
                        "Not enough memory: retrying at a lower resolution…"
                    )
                )
            }
        }
        throw IllegalStateException(
            Lang.t(
                "Memoria insufficiente anche a bassa risoluzione",
                "Not enough memory even at low resolution"
            ),
            lastError
        )
    }

    // Rettangolo più grande fatto solo di celle vere. Restituisce [colonna sinistra, riga alta,
    // colonna destra, riga bassa] (estremi inclusi), oppure null se non c'è nessuna cella.
    private fun largestRect(ok: BooleanArray, w: Int, h: Int): IntArray? {
        val hist = IntArray(w)
        val stack = IntArray(w + 1)
        var best = 0
        var res: IntArray? = null
        for (r in 0 until h) {
            for (c in 0 until w) hist[c] = if (ok[r * w + c]) hist[c] + 1 else 0
            var sp = 0
            for (c in 0..w) {
                val cur = if (c == w) 0 else hist[c]
                while (sp > 0 && hist[stack[sp - 1]] >= cur) {
                    sp--
                    val hh = hist[stack[sp]]
                    val l = if (sp == 0) 0 else stack[sp - 1] + 1
                    val area = hh * (c - l)
                    if (area > best) {
                        best = area
                        res = intArrayOf(l, r - hh + 1, c - 1, r)
                    }
                }
                stack[sp++] = c
            }
        }
        return res
    }

    private fun norm360(x: Float): Float = ((x % 360f) + 360f) % 360f

    // Medie a blocchi: una piccola miniatura della foto (colori medi), usata come parte "lenta".
    private fun buildThumb(
        pixels: IntArray, pw: Int, ph: Int, tw: Int, th: Int, f: Int
    ): FloatArray {
        val out = FloatArray(tw * th * 3)
        IntStream.range(0, th).parallel().forEach { ty ->
            val y0 = ty * f
            val y1 = min(ph, y0 + f)
            for (tx in 0 until tw) {
                val x0 = tx * f
                val x1 = min(pw, x0 + f)
                var sr = 0
                var sg = 0
                var sb = 0
                for (y in y0 until y1) {
                    var idx = y * pw + x0
                    for (x in x0 until x1) {
                        val p = pixels[idx++]
                        sr += (p shr 16) and 255
                        sg += (p shr 8) and 255
                        sb += p and 255
                    }
                }
                val cnt = ((y1 - y0) * (x1 - x0)).toFloat()
                val o = (ty * tw + tx) * 3
                out[o] = sr / cnt
                out[o + 1] = sg / cnt
                out[o + 2] = sb / cnt
            }
        }
        return out
    }

    private fun render(
        shots: List<Shot>,
        hfovDeg: Float,
        vfovDeg: Float,
        startYawDeg: Float,
        width: Int,
        onProgress: (Float, String) -> Unit
    ): StitchResult {
        val t0 = System.currentTimeMillis()
        val height = width / 2
        val tanH = tan(Math.toRadians(hfovDeg / 2.0)).toFloat()
        val tanV = tan(Math.toRadians(vfovDeg / 2.0)).toFloat()
        val footprintDeg =
            Math.toDegrees(atan(sqrt((tanH * tanH + tanV * tanV).toDouble()))).toFloat() + 2f

        // Geometria di ogni scatto.
        val geos = shots.map { s ->
            val r = s.r
            val fx = -r[2]
            val fy = -r[5]
            val fz = -r[8]
            Geo(
                s,
                r[0], r[3], r[6],
                r[1], r[4], r[7],
                fx, fy, fz,
                Math.toDegrees(asin(fz.coerceIn(-1f, 1f).toDouble())).toFloat(),
                Math.toDegrees(atan2(fx.toDouble(), fy.toDouble())).toFloat()
            )
        }

        // Dove mettere il "bordo sinistro" dell'immagine: nel buco più grande tra gli scatti,
        // così una sfera parziale non viene spezzata a metà. Per una sfera completa
        // il primo scatto finisce al centro dell'immagine.
        val yaws = geos.filter { abs(it.pitchDeg) < 60f }.map { norm360(it.yawDeg) }.sorted()
        var h0 = startYawDeg - 180f
        if (yaws.isNotEmpty()) {
            var bestGap = -1f
            var gapStart = 0f
            for (i in yaws.indices) {
                val a = yaws[i]
                val b = if (i + 1 < yaws.size) yaws[i + 1] else yaws[0] + 360f
                if (b - a > bestGap) {
                    bestGap = b - a
                    gapStart = a
                }
            }
            if (bestGap > 100f) h0 = gapStart + bestGap / 2f
        }

        // Tabelle trigonometriche per colonne e righe.
        val sinLon = FloatArray(width)
        val cosLon = FloatArray(width)
        for (x in 0 until width) {
            val yawRad = Math.toRadians((h0 + 360f * (x + 0.5f) / width).toDouble())
            sinLon[x] = sin(yawRad).toFloat()
            cosLon[x] = cos(yawRad).toFloat()
        }
        val latDeg = FloatArray(height)
        val sinLat = FloatArray(height)
        val cosLat = FloatArray(height)
        for (y in 0 until height) {
            latDeg[y] = 90f - 180f * (y + 0.5f) / height
            val latRad = Math.toRadians(latDeg[y].toDouble())
            sinLat[y] = sin(latRad).toFloat()
            cosLat[y] = cos(latRad).toFloat()
        }

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val rowWritten = BooleanArray(height)
        val colWritten = BooleanArray(width)
        // Mappa della copertura a blocchi di 8x8 pixel: quanti pixel di ogni blocco hanno un colore.
        val cw8 = width / 8
        val ch8 = height / 8
        val cellCnt = ByteArray(cw8 * ch8)

        // Due "bande": dettagli fini (fusione stretta) e parte lenta (fusione larga).
        val bandH = 256
        val bands = ceil(height / bandH.toDouble()).toInt()
        val sz = width * bandH
        val hiR = FloatArray(sz)
        val hiG = FloatArray(sz)
        val hiB = FloatArray(sz)
        val hiW = FloatArray(sz)
        val loR = FloatArray(sz)
        val loG = FloatArray(sz)
        val loB = FloatArray(sz)
        val loW = FloatArray(sz)
        val line = IntArray(sz)
        var firstDims = ""
        val f = THUMB_FACTOR
        val fF = f.toFloat()

        for (b in 0 until bands) {
            val y0 = b * bandH
            val y1 = min(height, y0 + bandH)
            val rows = y1 - y0
            java.util.Arrays.fill(hiR, 0f)
            java.util.Arrays.fill(hiG, 0f)
            java.util.Arrays.fill(hiB, 0f)
            java.util.Arrays.fill(hiW, 0f)
            java.util.Arrays.fill(loR, 0f)
            java.util.Arrays.fill(loG, 0f)
            java.util.Arrays.fill(loB, 0f)
            java.util.Arrays.fill(loW, 0f)

            val latTop = latDeg[y0]
            val latBottom = latDeg[y1 - 1]

            for (g in geos) {
                // Scatto troppo in alto o in basso per questa fascia: lo salto.
                if (g.pitchDeg + footprintDeg < latBottom || g.pitchDeg - footprintDeg > latTop) continue

                val bmp = loadShot(g.shot, hfovDeg, width) ?: continue
                val pw = bmp.width
                val ph = bmp.height
                if (firstDims.isEmpty()) firstDims = "${pw}x${ph}"
                val pixels = IntArray(pw * ph)
                bmp.getPixels(pixels, 0, pw, 0, 0, pw, ph)
                bmp.recycle()

                val tw = max(2, pw / f)
                val th = max(2, ph / f)
                val thumb = buildThumb(pixels, pw, ph, tw, th, f)

                IntStream.range(0, rows).parallel().forEach { yy ->
                    val y = y0 + yy
                    if (latDeg[y] > g.pitchDeg + footprintDeg || latDeg[y] < g.pitchDeg - footprintDeg) {
                        return@forEach
                    }
                    val sl = sinLat[y]
                    val cl = cosLat[y]
                    val base = yy * width
                    for (x in 0 until width) {
                        val dx = cl * sinLon[x]
                        val dy = cl * cosLon[x]
                        val zc = dx * g.fx + dy * g.fy + sl * g.fz
                        if (zc <= 0.05f) continue
                        val u = (dx * g.rx + dy * g.ry + sl * g.rz) / zc / tanH
                        if (u < -1f || u > 1f) continue
                        val v = (dx * g.ux + dy * g.uy + sl * g.uz) / zc / tanV
                        if (v < -1f || v > 1f) continue

                        val fxp = (u + 1f) * 0.5f * (pw - 1)
                        val fyp = (1f - v) * 0.5f * (ph - 1)
                        val ix = fxp.toInt().coerceIn(0, pw - 2)
                        val iy = fyp.toInt().coerceIn(0, ph - 2)
                        val ax = fxp - ix
                        val ay = fyp - iy
                        val i00 = iy * pw + ix
                        val p00 = pixels[i00]
                        val p10 = pixels[i00 + 1]
                        val p01 = pixels[i00 + pw]
                        val p11 = pixels[i00 + pw + 1]
                        val w00 = (1f - ax) * (1f - ay)
                        val w10 = ax * (1f - ay)
                        val w01 = (1f - ax) * ay
                        val w11 = ax * ay
                        val cr = ((p00 shr 16) and 255) * w00 + ((p10 shr 16) and 255) * w10 +
                                ((p01 shr 16) and 255) * w01 + ((p11 shr 16) and 255) * w11
                        val cg = ((p00 shr 8) and 255) * w00 + ((p10 shr 8) and 255) * w10 +
                                ((p01 shr 8) and 255) * w01 + ((p11 shr 8) and 255) * w11
                        val cb = (p00 and 255) * w00 + (p10 and 255) * w10 +
                                (p01 and 255) * w01 + (p11 and 255) * w11

                        // Parte lenta: stessa posizione, letta dalla miniatura.
                        val tfx = ((fxp + 0.5f) / fF - 0.5f).coerceIn(0f, (tw - 1).toFloat())
                        val tfy = ((fyp + 0.5f) / fF - 0.5f).coerceIn(0f, (th - 1).toFloat())
                        val tx0 = tfx.toInt().coerceAtMost(tw - 2)
                        val ty0 = tfy.toInt().coerceAtMost(th - 2)
                        val tax = tfx - tx0
                        val tay = tfy - ty0
                        val t00 = (ty0 * tw + tx0) * 3
                        val t10 = t00 + 3
                        val t01 = t00 + tw * 3
                        val t11 = t01 + 3
                        val q00 = (1f - tax) * (1f - tay)
                        val q10 = tax * (1f - tay)
                        val q01 = (1f - tax) * tay
                        val q11 = tax * tay
                        val lr = thumb[t00] * q00 + thumb[t10] * q10 + thumb[t01] * q01 + thumb[t11] * q11
                        val lg = thumb[t00 + 1] * q00 + thumb[t10 + 1] * q10 + thumb[t01 + 1] * q01 + thumb[t11 + 1] * q11
                        val lb = thumb[t00 + 2] * q00 + thumb[t10 + 2] * q10 + thumb[t01 + 2] * q01 + thumb[t11 + 2] * q11

                        // Pesi: massimo al centro dello scatto, vicino a zero ai bordi.
                        val wl = (1f - abs(u)) * (1f - abs(v))
                        val wl2 = wl * wl
                        val wl4 = wl2 * wl2
                        val wHi = wl4 * wl4 + 1e-10f      // dettagli: fusione molto stretta
                        val wLo = wl + 1e-6f              // parte lenta: fusione larga

                        val i = base + x
                        hiR[i] += (cr - lr) * wHi
                        hiG[i] += (cg - lg) * wHi
                        hiB[i] += (cb - lb) * wHi
                        hiW[i] += wHi
                        loR[i] += lr * wLo
                        loG[i] += lg * wLo
                        loB[i] += lb * wLo
                        loW[i] += wLo
                    }
                }
            }

            // Somma delle due bande e scrittura della fascia.
            for (yy in 0 until rows) {
                val y = y0 + yy
                var any = false
                for (x in 0 until width) {
                    val i = yy * width + x
                    val wh = hiW[i]
                    if (wh > 0f) {
                        val wlw = loW[i]
                        val r = (hiR[i] / wh + loR[i] / wlw + 0.5f).toInt().coerceIn(0, 255)
                        val gg = (hiG[i] / wh + loG[i] / wlw + 0.5f).toInt().coerceIn(0, 255)
                        val bb = (hiB[i] / wh + loB[i] / wlw + 0.5f).toInt().coerceIn(0, 255)
                        line[i] = (0xFF shl 24) or (r shl 16) or (gg shl 8) or bb
                        colWritten[x] = true
                        val ci = (y shr 3) * cw8 + (x shr 3)
                        cellCnt[ci] = (cellCnt[ci] + 1).toByte()
                        any = true
                    } else {
                        line[i] = 0xFF000000.toInt()
                    }
                }
                if (any) rowWritten[y] = true
            }
            out.setPixels(line, 0, width, 0, y0, width, rows)
            onProgress(
                (b + 1f) / bands * 0.9f,
                Lang.t("Cucitura: fascia ${b + 1} di $bands", "Stitching: band ${b + 1} of $bands")
            )
        }

        // Ritaglio sull'area realmente coperta.
        var top = rowWritten.indexOfFirst { it }
        var bottom = rowWritten.indexOfLast { it }
        var left = colWritten.indexOfFirst { it }
        var right = colWritten.indexOfLast { it }
        if (top < 0 || left < 0) {
            out.recycle()
            throw IllegalStateException(
                Lang.t(
                    "Nessun pixel coperto: gli scatti non producono immagine (controlla orientamento e campo visivo).",
                    "No pixel covered: the shots produce no image (check orientation and field of view)."
                )
            )
        }
        if (top <= 1) top = 0
        if (bottom >= height - 2) bottom = height - 1
        if (left <= 1) left = 0
        if (right >= width - 2) right = width - 1

        // Sfera parziale: invece del rettangolo che contiene tutta l'area coperta (con bordi neri
        // ondulati) cerco il rettangolo PIÙ GRANDE completamente coperto. Se la copertura è già
        // quasi totale (solo qualche buco piccolo) lascio tutto com'era.
        var cropNote = ""
        run {
            var coveredPx = 0L
            for (v in cellCnt) coveredPx += v.toInt()
            val bboxPx = (right - left + 1).toLong() * (bottom - top + 1)
            val frac = coveredPx.toDouble() / bboxPx
            if (frac < 0.985) {
                val ok = BooleanArray(cw8 * ch8) { cellCnt[it].toInt() >= 64 }
                val rc = largestRect(ok, cw8, ch8)
                if (rc != null) {
                    val m = 4   // piccolo margine di sicurezza dai bordi
                    var l = rc[0] * 8 + m
                    var t = rc[1] * 8 + m
                    var rr = rc[2] * 8 + 7 - m
                    var bb = rc[3] * 8 + 7 - m
                    if (rc[0] == 0) l = 0
                    if (rc[1] == 0) t = 0
                    if (rc[2] == cw8 - 1) rr = width - 1
                    if (rc[3] == ch8 - 1) bb = height - 1
                    val newArea = (rr - l + 1).toLong() * (bb - t + 1)
                    if (rr > l && bb > t && newArea >= coveredPx * 55 / 100) {
                        left = l; top = t; right = rr; bottom = bb
                        cropNote = Lang.t(
                            "Sfera parziale: ritagliato il rettangolo più grande interamente coperto " +
                                    "(copertura dell'area originale ${"%.0f".format(java.util.Locale.US, frac * 100)}%)",
                            "Partial sphere: cropped to the largest fully covered rectangle " +
                                    "(coverage of the original area ${"%.0f".format(java.util.Locale.US, frac * 100)}%)"
                        )
                    } else {
                        // Il rettangolo pulito sarebbe troppo piccolo: i buchi sono "dentro" la sfera,
                        // non ai bordi. Meglio non ritagliare che buttare via quasi tutto.
                        cropNote = Lang.t(
                            "Copertura ${"%.0f".format(java.util.Locale.US, frac * 100)}% con buchi interni: nessun ritaglio " +
                                    "(rettangolo pulito troppo piccolo: ${(rr - l + 1)}x${(bb - t + 1)} px)",
                            "Coverage ${"%.0f".format(java.util.Locale.US, frac * 100)}% with inner holes: no crop " +
                                    "(clean rectangle too small: ${(rr - l + 1)}x${(bb - t + 1)} px)"
                        )
                    }
                }
            }
        }
        val cw = right - left + 1
        val ch = bottom - top + 1

        onProgress(0.92f, Lang.t("Ritaglio dell'area coperta…", "Cropping the covered area…"))
        val result = if (cw == width && ch == height) {
            out
        } else {
            val cropped = Bitmap.createBitmap(out, left, top, cw, ch)
            out.recycle()
            cropped
        }

        val seconds = (System.currentTimeMillis() - t0) / 1000f
        val secText = "%.1f".format(java.util.Locale.US, seconds)
        val info = Lang.t(
            "Immagine completa: ${width}x${height} px\n" +
                    "Area coperta salvata: ${cw}x${ch} px (partenza colonna $left, riga $top)\n" +
                    "Scatti usati: ${shots.size} (decodificati a ${firstDims}); fusione a due bande\n" +
                    "Tempo di cucitura: $secText s" +
                    (if (cropNote.isNotEmpty()) "\n$cropNote" else ""),
            "Full image: ${width}x${height} px\n" +
                    "Covered area saved: ${cw}x${ch} px (starting at column $left, row $top)\n" +
                    "Shots used: ${shots.size} (decoded at ${firstDims}); two-band blending\n" +
                    "Stitching time: $secText s" +
                    (if (cropNote.isNotEmpty()) "\n$cropNote" else "")
        )

        return StitchResult(
            result, width, height, left, top,
            norm360(h0 + 180f), norm360(startYawDeg), info
        )
    }

    // Carica uno scatto a una risoluzione adatta e lo raddrizza.
    private fun loadShot(shot: Shot, hfovDeg: Float, outWidth: Int): Bitmap? {
        val path = shot.file.absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val srcShort = min(bounds.outWidth, bounds.outHeight)
        val needShort = outWidth / 360f * hfovDeg
        var sample = 1
        while (srcShort / (sample * 2) >= needShort) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        if (shot.rotationDeg != 0) {
            val m = Matrix()
            m.postRotate(shot.rotationDeg.toFloat())
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }
}
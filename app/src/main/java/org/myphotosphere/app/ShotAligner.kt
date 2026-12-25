package org.myphotosphere.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.Size
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class AlignResult(
    val shots: List<Shot>,
    val hfovDeg: Float,
    val vfovDeg: Float,
    val report: String,
    val relScale: Double?      // scala del campo visivo trovata (solo se affidabile)
)

private class Features(val u: FloatArray, val v: FloatArray, val desc: Mat)

// Corrispondenze candidate tra scatti: per ognuna, (u,v) nel primo scatto e (u,v) nel secondo.
private class Cand(val m: Int, val si: IntArray, val sj: IntArray, val u: FloatArray)

object ShotAligner {

    private const val TAG = "Fotosfera"

    // --- Estrazione e confronto dei punti ---
    private const val FEATURE_SHORT_SIDE = 960
    private const val FEATURES_PER_SHOT = 4000
    private const val LOWE_RATIO = 0.75f
    private const val MAX_PAIR_ANGLE_DEG = 58f

    // --- Ricerca della scala del campo visivo ---
    private const val SCALE_MIN = 0.70
    private const val SCALE_MAX = 1.10
    private const val SCALE_STEP = 0.01

    // --- Ottimizzazione ---
    private const val SEL_DEG_FIRST = 4.0     // primo giro: corrispondenze entro questo errore
    private const val SEL_DEG_SECOND = 2.0    // secondo giro, con le rotazioni già corrette
    private const val COHERENT_DEG = 0.5      // una corrispondenza è "coerente" sotto questo errore
    private const val SOFT_DEG = 0.3          // scala della perdita robusta
    private const val LAMBDA_TILT = 9.0       // freno alle correzioni di inclinazione
    private const val LAMBDA_YAW = 1e-4       // la direzione di sguardo resta libera

    // --- Controlli di buon senso ---
    private const val MIN_COHERENT = 300
    private const val MIN_COHERENT_FRACTION = 0.15
    private const val MAX_TILT_CORR_DEG = 6.0
    private const val MAX_YAW_DEV_DEG = 20.0

    private fun rad(d: Double) = Math.toRadians(d)

    // ---------- piccola algebra 3x3 (matrici in righe: indice = riga*3 + colonna) ----------

    private fun identity() = DoubleArray(9) { if (it % 4 == 0) 1.0 else 0.0 }

    private fun mul(a: DoubleArray, b: DoubleArray): DoubleArray {
        val o = DoubleArray(9)
        for (i in 0..2) for (j in 0..2) {
            var s = 0.0
            for (k in 0..2) s += a[i * 3 + k] * b[k * 3 + j]
            o[i * 3 + j] = s
        }
        return o
    }

    private fun rodrigues(wx: Double, wy: Double, wz: Double): DoubleArray {
        val th = sqrt(wx * wx + wy * wy + wz * wz)
        if (th < 1e-12) return identity()
        val kx = wx / th
        val ky = wy / th
        val kz = wz / th
        val c = cos(th)
        val s = sin(th)
        val t = 1.0 - c
        return doubleArrayOf(
            c + kx * kx * t, kx * ky * t - kz * s, kx * kz * t + ky * s,
            ky * kx * t + kz * s, c + ky * ky * t, ky * kz * t - kx * s,
            kz * kx * t - ky * s, kz * ky * t + kx * s, c + kz * kz * t
        )
    }

    private fun applyRot(c: DoubleArray, src: DoubleArray, off: Int, out: DoubleArray) {
        val x = src[off]
        val y = src[off + 1]
        val z = src[off + 2]
        out[0] = c[0] * x + c[1] * y + c[2] * z
        out[1] = c[3] * x + c[4] * y + c[5] * z
        out[2] = c[6] * x + c[7] * y + c[8] * z
    }

    // Vettore (piccola rotazione) di una matrice vicina all'identità.
    private fun logVec(c: DoubleArray, out: DoubleArray) {
        out[0] = 0.5 * (c[7] - c[5])
        out[1] = 0.5 * (c[2] - c[6])
        out[2] = 0.5 * (c[3] - c[1])
    }

    private fun choleskySolve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) {
            for (j in 0..i) {
                var sum = a[i][j]
                for (k in 0 until j) sum -= l[i][k] * l[j][k]
                if (i == j) {
                    if (sum <= 1e-12) return null
                    l[i][i] = sqrt(sum)
                } else {
                    l[i][j] = sum / l[j][j]
                }
            }
        }
        val y = DoubleArray(n)
        for (i in 0 until n) {
            var s = b[i]
            for (k in 0 until i) s -= l[i][k] * y[k]
            y[i] = s / l[i][i]
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = y[i]
            for (k in i + 1 until n) s -= l[k][i] * x[k]
            x[i] = s / l[i][i]
        }
        return x
    }

    // Direzione nel mondo di un punto dell'immagine (u, v tra -1 e 1), vettore di lunghezza 1.
    private fun worldRay(
        r: FloatArray, u: Float, v: Float,
        tanH: Double, tanV: Double, out: DoubleArray
    ) {
        val x = u * tanH
        val y = v * tanV
        val z = -1.0
        val wx = r[0] * x + r[1] * y + r[2] * z
        val wy = r[3] * x + r[4] * y + r[5] * z
        val wz = r[6] * x + r[7] * y + r[8] * z
        val len = sqrt(wx * wx + wy * wy + wz * wz)
        out[0] = wx / len
        out[1] = wy / len
        out[2] = wz / len
    }

    // ---------- estrazione dei punti caratteristici ----------

    private fun extract(orb: ORB, shot: Shot): Features? {
        val path = shot.file.absolutePath
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val srcShort = min(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (srcShort / (sample * 2) >= FEATURE_SHORT_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null

        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        bmp.recycle()
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()

        val upright = Mat()
        when (shot.rotationDeg) {
            90 -> Core.rotate(gray, upright, Core.ROTATE_90_CLOCKWISE)
            180 -> Core.rotate(gray, upright, Core.ROTATE_180)
            270 -> Core.rotate(gray, upright, Core.ROTATE_90_COUNTERCLOCKWISE)
            else -> gray.copyTo(upright)
        }
        gray.release()

        val scale = FEATURE_SHORT_SIDE.toDouble() / min(upright.cols(), upright.rows())
        val small = Mat()
        if (scale < 1.0) {
            Imgproc.resize(
                upright, small,
                Size(upright.cols() * scale, upright.rows() * scale),
                0.0, 0.0, Imgproc.INTER_AREA
            )
        } else {
            upright.copyTo(small)
        }
        upright.release()

        val kps = MatOfKeyPoint()
        val desc = Mat()
        orb.detectAndCompute(small, Mat(), kps, desc)
        val w = small.cols()
        val h = small.rows()
        small.release()

        val arr = kps.toArray()
        kps.release()
        if (arr.size < 20 || desc.empty()) {
            desc.release()
            return null
        }
        val u = FloatArray(arr.size) { (2.0 * arr[it].pt.x / (w - 1) - 1.0).toFloat() }
        val v = FloatArray(arr.size) { (1.0 - 2.0 * arr[it].pt.y / (h - 1)).toFloat() }
        return Features(u, v, desc)
    }

    // ---------- calcoli sulle corrispondenze ----------

    // Direzioni nel mondo di tutte le corrispondenze, per una data scala del campo visivo.
    private fun baseRays(
        shots: List<Shot>, cand: Cand, scale: Double, tanH: Double, tanV: Double,
        a0: DoubleArray, b0: DoubleArray
    ) {
        val tmp = DoubleArray(3)
        for (k in 0 until cand.m) {
            worldRay(shots[cand.si[k]].r, cand.u[4 * k], cand.u[4 * k + 1], tanH * scale, tanV * scale, tmp)
            a0[3 * k] = tmp[0]; a0[3 * k + 1] = tmp[1]; a0[3 * k + 2] = tmp[2]
            worldRay(shots[cand.sj[k]].r, cand.u[4 * k + 2], cand.u[4 * k + 3], tanH * scale, tanV * scale, tmp)
            b0[3 * k] = tmp[0]; b0[3 * k + 1] = tmp[1]; b0[3 * k + 2] = tmp[2]
        }
    }

    // Errore di ogni corrispondenza (distanza tra le due direzioni) con le rotazioni c.
    private fun errorsOf(
        c: Array<DoubleArray>, cand: Cand, a0: DoubleArray, b0: DoubleArray, out: DoubleArray
    ) {
        val a = DoubleArray(3)
        val b = DoubleArray(3)
        for (k in 0 until cand.m) {
            applyRot(c[cand.si[k]], a0, 3 * k, a)
            applyRot(c[cand.sj[k]], b0, 3 * k, b)
            val dx = a[0] - b[0]
            val dy = a[1] - b[1]
            val dz = a[2] - b[2]
            out[k] = sqrt(dx * dx + dy * dy + dz * dz)
        }
    }

    private fun countBelow(err: DoubleArray, thr: Double): Int {
        var n = 0
        for (e in err) if (e < thr) n++
        return n
    }

    // Un giro di ottimizzazione: corregge le rotazioni c usando le corrispondenze con errore
    // iniziale sotto selDeg, con pesi robusti e un freno all'inclinazione.
    private fun solveRound(
        c: Array<DoubleArray>, cand: Cand, a0: DoubleArray, b0: DoubleArray,
        n: Int, selDeg: Double, iters: Int, err: DoubleArray
    ) {
        errorsOf(c, cand, a0, b0, err)
        val selThr = rad(selDeg)
        var cnt = 0
        for (e in err) if (e < selThr) cnt++
        val sel = IntArray(cnt)
        var p0 = 0
        for (k in 0 until cand.m) if (err[k] < selThr) sel[p0++] = k

        val soft = rad(SOFT_DEG)
        val dim = 3 * n
        val a = DoubleArray(3)
        val b = DoubleArray(3)
        val wv = DoubleArray(3)

        for (iter in 0 until iters) {
            val h = Array(dim) { DoubleArray(dim) }
            val g = DoubleArray(dim)
            for (k in sel) {
                val i = cand.si[k]
                val j = cand.sj[k]
                applyRot(c[i], a0, 3 * k, a)
                applyRot(c[j], b0, 3 * k, b)
                val rx = a[0] - b[0]
                val ry = a[1] - b[1]
                val rz = a[2] - b[2]
                val e = sqrt(rx * rx + ry * ry + rz * rz)
                val wgt = 1.0 / sqrt(1.0 + (e / soft) * (e / soft))

                val dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
                val ai = 3 * i
                val aj = 3 * j
                for (p in 0..2) {
                    for (q in 0..2) {
                        val del = if (p == q) 1.0 else 0.0
                        h[ai + p][ai + q] += wgt * (del - a[p] * a[q])
                        h[aj + p][aj + q] += wgt * (del - b[p] * b[q])
                        val mpq = wgt * (b[p] * a[q] - dot * del)
                        h[ai + p][aj + q] += mpq
                        h[aj + q][ai + p] += mpq
                    }
                }
                g[ai] += wgt * (a[1] * rz - a[2] * ry)
                g[ai + 1] += wgt * (a[2] * rx - a[0] * rz)
                g[ai + 2] += wgt * (a[0] * ry - a[1] * rx)
                g[aj] -= wgt * (b[1] * rz - b[2] * ry)
                g[aj + 1] -= wgt * (b[2] * rx - b[0] * rz)
                g[aj + 2] -= wgt * (b[0] * ry - b[1] * rx)
            }
            // Freno sulle correzioni accumulate: inclinazione forte, direzione quasi libera.
            for (i in 0 until n) {
                logVec(c[i], wv)
                h[3 * i][3 * i] += LAMBDA_TILT
                h[3 * i + 1][3 * i + 1] += LAMBDA_TILT
                h[3 * i + 2][3 * i + 2] += LAMBDA_YAW
                g[3 * i] += LAMBDA_TILT * wv[0]
                g[3 * i + 1] += LAMBDA_TILT * wv[1]
                g[3 * i + 2] += LAMBDA_YAW * wv[2]
            }
            val rhs = DoubleArray(dim) { -g[it] }
            val d = choleskySolve(h, rhs) ?: break
            for (i in 0 until n) {
                c[i] = mul(rodrigues(d[3 * i], d[3 * i + 1], d[3 * i + 2]), c[i])
            }
        }
        errorsOf(c, cand, a0, b0, err)
    }

    // ---------- procedura completa ----------

    fun refine(
        shots: List<Shot>,
        hfovDeg: Float,
        vfovDeg: Float,
        onProgress: (Float, String) -> Unit
    ): AlignResult {
        if (!OpenCVLoader.initLocal()) {
            throw IllegalStateException(Lang.t("OpenCV non si è caricato", "OpenCV failed to load"))
        }
        val n = shots.size
        if (n < 2) {
            return AlignResult(
                shots, hfovDeg, vfovDeg,
                Lang.t("Allineamento: serve più di uno scatto.", "Alignment: more than one shot is needed."),
                null
            )
        }

        val tanH0 = tan(rad(hfovDeg / 2.0))
        val tanV0 = tan(rad(vfovDeg / 2.0))
        val fmt = { x: Double -> String.format(Locale.US, "%.2f", x) }
        val fmt3 = { x: Double -> String.format(Locale.US, "%.3f", x) }

        // 1. Punti caratteristici di ogni scatto
        val orb = ORB.create(FEATURES_PER_SHOT)
        val feats = ArrayList<Features?>()
        for ((i, s) in shots.withIndex()) {
            onProgress(
                0.5f * i / n,
                Lang.t("Ricerca di punti nello scatto ${i + 1} di $n", "Finding points in shot ${i + 1} of $n")
            )
            val f = try {
                extract(orb, s)
            } catch (e: Exception) {
                Log.w(TAG, "Punti non estratti per ${s.file.name}", e)
                null
            }
            feats.add(f)
        }
        val withFeatures = feats.count { it != null }

        // 2. Corrispondenze tra scatti vicini (senza filtri sui sensori: la scala è ancora ignota)
        val matcher = DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE_HAMMING)
        val fwd = shots.map { Vec3(-it.r[2], -it.r[5], -it.r[8]) }
        val lsi = ArrayList<Int>()
        val lsj = ArrayList<Int>()
        val lu = ArrayList<Float>()
        var pairs = 0

        for (i in 0 until n) {
            val fi = feats[i] ?: continue
            onProgress(
                0.5f + 0.2f * i / n,
                Lang.t("Confronto tra scatti: $i di $n", "Comparing shots: $i of $n")
            )
            for (j in i + 1 until n) {
                val fj = feats[j] ?: continue
                if (angleBetweenDeg(fwd[i], fwd[j]) > MAX_PAIR_ANGLE_DEG) continue
                val knn = ArrayList<MatOfDMatch>()
                matcher.knnMatch(fi.desc, fj.desc, knn, 2)
                var added = 0
                for (mm in knn) {
                    val arr = mm.toArray()
                    mm.release()
                    if (arr.size < 2) continue
                    if (arr[0].distance >= LOWE_RATIO * arr[1].distance) continue
                    val qa = arr[0].queryIdx
                    val tb = arr[0].trainIdx
                    lsi.add(i); lsj.add(j)
                    lu.add(fi.u[qa]); lu.add(fi.v[qa]); lu.add(fj.u[tb]); lu.add(fj.v[tb])
                    added++
                }
                if (added > 0) pairs++
            }
        }
        feats.forEach { it?.desc?.release() }

        val m = lsi.size
        val head = Lang.t(
            "Scatti con punti riconoscibili: $withFeatures su $n\n" +
                    "Coppie di scatti con corrispondenze: $pairs; corrispondenze candidate: $m",
            "Shots with recognizable points: $withFeatures of $n\n" +
                    "Shot pairs with matches: $pairs; candidate matches: $m"
        )

        if (m < MIN_COHERENT) {
            return AlignResult(
                shots, hfovDeg, vfovDeg,
                Lang.t(
                    "Allineamento NON applicato: troppe poche corrispondenze.\n$head",
                    "Alignment NOT applied: too few matches.\n$head"
                ),
                null
            )
        }

        val cand = Cand(m, lsi.toIntArray(), lsj.toIntArray(), lu.toFloatArray())
        val a0 = DoubleArray(3 * m)
        val b0 = DoubleArray(3 * m)
        val err = DoubleArray(m)
        val ident = Array(n) { identity() }

        // 3a. Ricerca grossolana della scala: quante corrispondenze concordano usando solo i sensori
        onProgress(0.72f, Lang.t("Stima del campo visivo reale…", "Estimating the real field of view…"))
        val nScales = ((SCALE_MAX - SCALE_MIN) / SCALE_STEP).roundToInt() + 1
        val coarse = IntArray(nScales)
        for (idx in 0 until nScales) {
            val s = SCALE_MIN + idx * SCALE_STEP
            baseRays(shots, cand, s, tanH0, tanV0, a0, b0)
            errorsOf(ident, cand, a0, b0, err)
            coarse[idx] = countBelow(err, rad(1.0))
        }
        var bestIdx = 0
        var bestSm = -1.0
        for (idx in 0 until nScales) {
            var sum = 0.0
            var cnt = 0
            for (d in -2..2) {
                val q = idx + d
                if (q in 0 until nScales) {
                    sum += coarse[q]
                    cnt++
                }
            }
            val sm = sum / cnt
            if (sm > bestSm) {
                bestSm = sm
                bestIdx = idx
            }
        }
        val coarseScale = SCALE_MIN + bestIdx * SCALE_STEP

        // 3b. Ricerca fine: ottimizzazione completa per scale vicine al picco
        fun trial(s: Double): Int {
            val c = Array(n) { identity() }
            baseRays(shots, cand, s, tanH0, tanV0, a0, b0)
            solveRound(c, cand, a0, b0, n, SEL_DEG_FIRST, 10, err)
            return countBelow(err, rad(COHERENT_DEG))
        }

        var bestScale = coarseScale
        var bestCount = -1
        var tried = 0
        var s = coarseScale - 0.04
        while (s <= coarseScale + 0.0401) {
            onProgress(
                0.75f + 0.12f * tried / 9f,
                Lang.t("Stima del campo visivo reale (${fmt3(s)})", "Estimating the real field of view (${fmt3(s)})")
            )
            val cnt = trial(s)
            if (cnt > bestCount) {
                bestCount = cnt
                bestScale = s
            }
            tried++
            s += 0.01
        }
        val center = bestScale
        for (d in doubleArrayOf(-0.0075, -0.005, -0.0025, 0.0025, 0.005, 0.0075)) {
            val cnt = trial(center + d)
            if (cnt > bestCount) {
                bestCount = cnt
                bestScale = center + d
            }
        }

        // 4. Soluzione finale con la scala scelta
        onProgress(0.9f, Lang.t("Calcolo delle correzioni…", "Computing corrections…"))
        val c = Array(n) { identity() }
        baseRays(shots, cand, bestScale, tanH0, tanV0, a0, b0)
        solveRound(c, cand, a0, b0, n, SEL_DEG_FIRST, 12, err)
        solveRound(c, cand, a0, b0, n, SEL_DEG_SECOND, 12, err)

        val coherent = countBelow(err, rad(COHERENT_DEG))
        val goodErr = ArrayList<Double>()
        for (e in err) if (e < rad(SEL_DEG_SECOND)) goodErr.add(e)
        goodErr.sort()
        val medianErrDeg = if (goodErr.isEmpty()) 0.0 else Math.toDegrees(goodErr[goodErr.size / 2])

        val newH = Math.toDegrees(2.0 * atan(tanH0 * bestScale)).toFloat()
        val newV = Math.toDegrees(2.0 * atan(tanV0 * bestScale)).toFloat()

        val scaleAtEdge = coarseScale < SCALE_MIN + 0.03 || coarseScale > SCALE_MAX - 0.03
        val enough = coherent >= max(MIN_COHERENT, (MIN_COHERENT_FRACTION * m).toInt())

        val scaleLine = Lang.t(
            "Campo visivo: scala ${fmt3(bestScale)} rispetto a quello di partenza " +
                    "(orizzontale ${fmt(hfovDeg.toDouble())}° → ${fmt(newH.toDouble())}°, " +
                    "verticale ${fmt(vfovDeg.toDouble())}° → ${fmt(newV.toDouble())}°)",
            "Field of view: scale ${fmt3(bestScale)} relative to the starting one " +
                    "(horizontal ${fmt(hfovDeg.toDouble())}° → ${fmt(newH.toDouble())}°, " +
                    "vertical ${fmt(vfovDeg.toDouble())}° → ${fmt(newV.toDouble())}°)"
        )
        val pct = (100.0 * coherent / m).roundToInt()
        val fitLine = Lang.t(
            "Corrispondenze coerenti (sotto ${fmt(COHERENT_DEG)}°): $coherent su $m ($pct%); " +
                    "errore mediano ${fmt(medianErrDeg)}°",
            "Consistent matches (below ${fmt(COHERENT_DEG)}°): $coherent of $m ($pct%); " +
                    "median error ${fmt(medianErrDeg)}°"
        )

        if (scaleAtEdge || !enough) {
            return AlignResult(
                shots, hfovDeg, vfovDeg,
                Lang.t(
                    "Allineamento NON applicato: stima poco affidabile" +
                            (if (scaleAtEdge) " (scala ai limiti dell'intervallo)" else "") +
                            (if (!enough) " (poche corrispondenze coerenti)" else "") +
                            ".\n$head\n$scaleLine\n$fitLine",
                    "Alignment NOT applied: unreliable estimate" +
                            (if (scaleAtEdge) " (scale at the edge of the range)" else "") +
                            (if (!enough) " (few consistent matches)" else "") +
                            ".\n$head\n$scaleLine\n$fitLine"
                ),
                null
            )
        }

        // 5. Statistiche delle correzioni e controlli
        val wv = DoubleArray(3)
        val tilts = DoubleArray(n)
        val yaws = DoubleArray(n)
        for (i in 0 until n) {
            logVec(c[i], wv)
            tilts[i] = Math.toDegrees(sqrt(wv[0] * wv[0] + wv[1] * wv[1]))
            yaws[i] = Math.toDegrees(wv[2])
        }
        val sortedYaw = yaws.sortedArray()
        val medYaw = sortedYaw[n / 2]
        var maxYawDev = 0.0
        for (y in yaws) maxYawDev = max(maxYawDev, abs(y - medYaw))
        val maxTilt = tilts.max()
        val meanTilt = tilts.average()

        val corrLine = Lang.t(
            "Correzioni: inclinazione media ${fmt(meanTilt)}°, massima ${fmt(maxTilt)}°; " +
                    "direzione di sguardo: scarto massimo ${fmt(maxYawDev)}°",
            "Corrections: mean tilt ${fmt(meanTilt)}°, maximum ${fmt(maxTilt)}°; " +
                    "viewing direction: maximum deviation ${fmt(maxYawDev)}°"
        )

        if (maxTilt > MAX_TILT_CORR_DEG || maxYawDev > MAX_YAW_DEV_DEG) {
            return AlignResult(
                shots, newH, newV,
                Lang.t(
                    "Applicata SOLO la scala del campo visivo: le correzioni di rotazione sono troppo " +
                            "grandi per essere credibili.\n$head\n$scaleLine\n$fitLine\n$corrLine",
                    "Only the field-of-view scale was applied: the rotation corrections are too large " +
                            "to be credible.\n$head\n$scaleLine\n$fitLine\n$corrLine"
                ),
                bestScale
            )
        }

        val newShots = shots.mapIndexed { i, sh ->
            val ci = c[i]
            val rr = FloatArray(9)
            for (row in 0..2) for (col in 0..2) {
                var acc = 0.0
                for (k in 0..2) acc += ci[row * 3 + k] * sh.r[k * 3 + col]
                rr[row * 3 + col] = acc.toFloat()
            }
            Shot(sh.file, sh.rotationDeg, rr)
        }

        return AlignResult(
            newShots, newH, newV,
            Lang.t(
                "Allineamento APPLICATO (campo visivo e rotazioni)\n$head\n$scaleLine\n$fitLine\n$corrLine",
                "Alignment APPLIED (field of view and rotations)\n$head\n$scaleLine\n$fitLine\n$corrLine"
            ),
            bestScale
        )
    }
}
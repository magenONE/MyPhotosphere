package org.myphotosphere.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

// Una sfera equirettangolare in memoria (pixel ARGB).
class EquirectSource(val pixels: IntArray, val width: Int, val height: Int)

object TinyPlanet {

    // Legge una sfera 2:1 da un Uri, ridotta a non più di maxWidth. Null se non è 2:1.
    fun loadSource(context: Context, uri: Uri, maxWidth: Int): EquirectSource? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val ratio = bounds.outWidth.toFloat() / bounds.outHeight
        if (ratio < 1.9f || ratio > 2.1f) return null

        var sample = 1
        while (bounds.outWidth / sample > maxWidth) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val src = EquirectSource(px, bmp.width, bmp.height)
        bmp.recycle()
        return src
    }

    // Costruisce il pianeta.
    // horizonRadius: raggio dell'orizzonte rispetto alla metà dell'immagine (più grande = pianeta più grande).
    // squash: da 0 a 1; comprime la parte esterna (0 = proiezione stereografica pura).
    // rotationDeg: gira il pianeta. inverted: se vero, il cielo sta al centro.
    fun render(
        src: EquirectSource,
        outSize: Int,
        horizonRadius: Float,
        squash: Float,
        rotationDeg: Float,
        inverted: Boolean
    ): Bitmap {
        val sw = src.width
        val sh = src.height
        val px = src.pixels
        val out = IntArray(outSize * outSize)
        val half = outSize / 2f
        val rotRad = Math.toRadians(rotationDeg.toDouble()).toFloat()
        val pi = PI.toFloat()
        // Con squash > 0 l'esponente scende sotto 1: l'orizzonte resta dov'è, l'esterno si comprime.
        val power = 1f - 0.6f * squash.coerceIn(0f, 1f)
        val invPower = 1f / power

        IntStream.range(0, outSize).parallel().forEach { y ->
            val py = -((y + 0.5f) - half) / half          // verso l'alto = positivo
            val base = y * outSize
            for (x in 0 until outSize) {
                val pxn = ((x + 0.5f) - half) / half
                val r = sqrt(pxn * pxn + py * py)

                // Proiezione stereografica (con compressione esterna opzionale):
                // angolo dal "polo" al centro dell'immagine.
                val u0 = (r / horizonRadius).pow(invPower)
                val theta = 2f * atan(u0)                      // da 0 a pi greco

                // Direzione attorno al centro. Nel pianeta invertito il verso si capovolge,
                // così le scritte non risultano specchiate.
                var phi = atan2(pxn, py)
                if (inverted) phi = -phi
                val lon = phi + rotRad
                val lat = if (inverted) pi / 2f - theta else theta - pi / 2f

                // Posizione nella sfera equirettangolare.
                var u = (lon / (2f * pi) + 0.5f) * sw - 0.5f
                val v = ((0.5f - lat / pi) * sh - 0.5f).coerceIn(0f, (sh - 1).toFloat())
                u = ((u % sw) + sw) % sw

                val x0 = u.toInt().coerceAtMost(sw - 1)
                val x1 = if (x0 + 1 >= sw) 0 else x0 + 1
                val y0 = v.toInt().coerceAtMost(sh - 2)
                val y1 = y0 + 1
                val fx = u - x0
                val fy = v - y0

                val p00 = px[y0 * sw + x0]
                val p10 = px[y0 * sw + x1]
                val p01 = px[y1 * sw + x0]
                val p11 = px[y1 * sw + x1]
                val w00 = (1f - fx) * (1f - fy)
                val w10 = fx * (1f - fy)
                val w01 = (1f - fx) * fy
                val w11 = fx * fy
                val cr = ((p00 shr 16) and 255) * w00 + ((p10 shr 16) and 255) * w10 +
                        ((p01 shr 16) and 255) * w01 + ((p11 shr 16) and 255) * w11
                val cg = ((p00 shr 8) and 255) * w00 + ((p10 shr 8) and 255) * w10 +
                        ((p01 shr 8) and 255) * w01 + ((p11 shr 8) and 255) * w11
                val cb = (p00 and 255) * w00 + (p10 and 255) * w10 +
                        (p01 and 255) * w01 + (p11 and 255) * w11
                out[base + x] = (0xFF shl 24) or
                        ((cr + 0.5f).toInt().coerceIn(0, 255) shl 16) or
                        ((cg + 0.5f).toInt().coerceIn(0, 255) shl 8) or
                        (cb + 0.5f).toInt().coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(out, outSize, outSize, Bitmap.Config.ARGB_8888)
    }
}
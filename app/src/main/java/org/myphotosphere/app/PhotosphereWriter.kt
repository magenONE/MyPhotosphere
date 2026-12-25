package org.myphotosphere.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

object PhotosphereWriter {

    private const val TAG = "Fotosfera"

    // Cartella nella galleria (DCIM) dove l'app salva tutto.
    const val GALLERY_DIR = "DCIM/MyPhotosphere"

    private fun stamp(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(ms)

    // Crea un JPEG nella galleria e lo riempie con "write". Se qualcosa va storto lo cancella.
    private fun insertJpeg(
        context: Context, name: String, relativePath: String, takenMs: Long? = null,
        write: (OutputStream) -> Unit
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
            if (takenMs != null) put(MediaStore.Images.Media.DATE_TAKEN, takenMs)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException(
                Lang.t("Impossibile creare il file nella galleria", "Could not create the file in the gallery")
            )
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException(
                    Lang.t("Impossibile scrivere il file", "Could not write the file")
                )
            out.use { write(it) }
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    // Salva la sfera con i metadati GPano (XMP) e i dati EXIF di base (data, telefono, programma,
    // ed eventualmente la posizione). takenMs = momento dello scatto (non quello della cucitura).
    // geo = [latitudine, longitudine, altitudine o NaN], oppure null.
    fun save(
        context: Context, res: StitchResult,
        takenMs: Long = System.currentTimeMillis(), geo: DoubleArray? = null
    ): Uri {
        val baos = ByteArrayOutputStream(16 * 1024 * 1024)
        res.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        val make = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val exif = buildExif(make, Build.MODEL.orEmpty(), "MyPhotosphere", takenMs, geo)
        val jpeg = injectSegments(baos.toByteArray(), listOf(exif, buildXmpSegment(res)))
        return insertJpeg(context, "PANO_${stamp(takenMs)}.jpg", GALLERY_DIR, takenMs) { it.write(jpeg) }
    }

    // ---- EXIF minimale scritto a mano ----
    // Una voce di un blocco EXIF: numero, tipo (1 byte, 2 testo, 4 intero, 5 frazione), quante, dati.
    private class Ent(val tag: Int, val type: Int, val count: Int, val data: ByteArray) {
        var off = 0
    }

    private fun entAscii(tag: Int, s: String): Ent {
        val b = s.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        return Ent(tag, 2, b.size, b)
    }

    private fun entLong(tag: Int, v: Int): Ent =
        Ent(tag, 4, 1, ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array())

    private fun entByte(tag: Int, vararg v: Int): Ent =
        Ent(tag, 1, v.size, ByteArray(v.size) { v[it].toByte() })

    private fun entRational(tag: Int, nums: LongArray, dens: LongArray): Ent {
        val bb = ByteBuffer.allocate(8 * nums.size).order(ByteOrder.BIG_ENDIAN)
        for (i in nums.indices) {
            bb.putInt(nums[i].toInt())
            bb.putInt(dens[i].toInt())
        }
        return Ent(tag, 5, nums.size, bb.array())
    }

    // Gradi decimali -> gradi, primi, secondi (come frazioni).
    private fun dms(tag: Int, value: Double): Ent {
        val v = Math.abs(value)
        var d = Math.floor(v).toLong()
        val mFull = (v - d) * 60.0
        var m = Math.floor(mFull).toLong()
        var secUnits = Math.round((mFull - m) * 60.0 * 10000.0)
        // Evita "60 secondi" per arrotondamento: riporta sui primi e sui gradi.
        if (secUnits >= 600000L) { secUnits = 0L; m += 1 }
        if (m >= 60L) { m = 0L; d += 1 }
        return entRational(tag, longArrayOf(d, m, secUnits), longArrayOf(1L, 1L, 10000L))
    }

    // Gradi decimali -> testo "gradi/1,primi/1,secondi*10000/10000" come lo vuole l'EXIF.
    private fun dmsText(value: Double): String {
        val v = Math.abs(value)
        var d = Math.floor(v).toLong()
        val mFull = (v - d) * 60.0
        var m = Math.floor(mFull).toLong()
        var secUnits = Math.round((mFull - m) * 60.0 * 10000.0)
        if (secUnits >= 600000L) { secUnits = 0L; m += 1 }
        if (m >= 60L) { m = 0L; d += 1 }
        return "$d/1,$m/1,$secUnits/10000"
    }

    private fun ifdSize(n: Int) = 2 + 12 * n + 4

    // Restituisce il segmento APP1 completo (marcatore FFE1 + lunghezza + "Exif" + dati TIFF).
    private fun buildExif(
        make: String, model: String, software: String, takenMs: Long, geo: DoubleArray?
    ): ByteArray {
        val dt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(takenMs)
        val ifd0 = ArrayList<Ent>()
        ifd0.add(entAscii(0x010F, make))
        ifd0.add(entAscii(0x0110, model))
        ifd0.add(entAscii(0x0131, software))
        ifd0.add(entAscii(0x0132, dt))
        val exifIfd = listOf(entAscii(0x9003, dt), entAscii(0x9004, dt))
        val gps = ArrayList<Ent>()
        if (geo != null) {
            val lat = geo[0]
            val lon = geo[1]
            val alt = geo[2]
            gps.add(entByte(0x0000, 2, 3, 0, 0))
            gps.add(entAscii(0x0001, if (lat >= 0) "N" else "S"))
            gps.add(dms(0x0002, lat))
            gps.add(entAscii(0x0003, if (lon >= 0) "E" else "W"))
            gps.add(dms(0x0004, lon))
            if (!alt.isNaN()) {
                gps.add(entByte(0x0005, if (alt >= 0) 0 else 1))
                gps.add(entRational(0x0006, longArrayOf(Math.round(Math.abs(alt) * 100.0)), longArrayOf(100L)))
            }
        }
        // Posizione dei blocchi: IFD0, poi IFD Exif, poi IFD GPS, poi i dati lunghi.
        val offExif = 8 + ifdSize(ifd0.size + 1 + (if (gps.isNotEmpty()) 1 else 0))
        val offGps = offExif + ifdSize(exifIfd.size)
        val dataStart = if (gps.isNotEmpty()) offGps + ifdSize(gps.size) else offGps
        ifd0.add(entLong(0x8769, offExif))
        if (gps.isNotEmpty()) ifd0.add(entLong(0x8825, offGps))

        var run = dataStart
        for (e in ifd0 + exifIfd + gps) {
            if (e.data.size > 4) {
                e.off = run
                run += (e.data.size + 1) and 1.inv()
            }
        }
        val tiff = ByteBuffer.allocate(run).order(ByteOrder.BIG_ENDIAN)
        tiff.put('M'.code.toByte()).put('M'.code.toByte())
        tiff.putShort(0x002A).putInt(8)

        fun writeIfd(pos: Int, list: List<Ent>) {
            tiff.position(pos)
            tiff.putShort(list.size.toShort())
            for (e in list.sortedBy { it.tag }) {
                tiff.putShort(e.tag.toShort()).putShort(e.type.toShort()).putInt(e.count)
                if (e.data.size <= 4) {
                    val p = ByteArray(4)
                    e.data.copyInto(p)
                    tiff.put(p)
                } else tiff.putInt(e.off)
            }
            tiff.putInt(0)
        }
        writeIfd(8, ifd0)
        writeIfd(offExif, exifIfd)
        if (gps.isNotEmpty()) writeIfd(offGps, gps)
        for (e in ifd0 + exifIfd + gps) {
            if (e.data.size > 4) {
                tiff.position(e.off)
                tiff.put(e.data)
            }
        }
        val header = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
        return marker(0xE1, header + tiff.array())
    }

    private fun marker(code: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        require(len <= 65535) { "JPEG segment too large" }
        val out = ByteArray(payload.size + 4)
        out[0] = 0xFF.toByte(); out[1] = code.toByte()
        out[2] = (len shr 8).toByte(); out[3] = (len and 0xFF).toByte()
        payload.copyInto(out, 4)
        return out
    }

    // Salva una normale immagine JPEG (per esempio un Tiny Planet).
    fun saveBitmapJpeg(context: Context, bmp: Bitmap, prefix: String, quality: Int = 92): Uri {
        val baos = ByteArrayOutputStream(8 * 1024 * 1024)
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        val bytes = baos.toByteArray()
        return insertJpeg(context, "${prefix}_${stamp()}.jpg", GALLERY_DIR) { it.write(bytes) }
    }

    // Copia le foto parziali in DCIM/MyPhotosphere/Partials/<sessione>, nascoste dalla galleria
    // con un file .nomedia. Si usa l'accesso classico ai file (con .nomedia presente, MediaStore
    // non può più creare file lì dentro).
    // Restituisce: quante foto copiate; -1 se erano già state copiate in precedenza.
    fun copyPartials(dir: File, geo: DoubleArray? = null): Int {
        val marker = File(dir, ".copiate")
        if (marker.exists()) return -1
        val files = dir.listFiles { f ->
            f.isFile && f.name.startsWith("foto_") && f.name.endsWith(".jpg")
        }?.sortedBy { it.name } ?: return 0
        if (files.isEmpty()) return 0

        @Suppress("DEPRECATION")
        val dcim = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        val root = File(dcim, "MyPhotosphere/Partials")
        if (!root.exists() && !root.mkdirs()) {
            throw IllegalStateException(
                Lang.t("Impossibile creare la cartella ${root.path}", "Could not create the folder ${root.path}")
            )
        }
        // Il file .nomedia nasconde la cartella e le sue sottocartelle dalla galleria.
        try {
            val nomedia = File(root, ".nomedia")
            if (!nomedia.exists()) nomedia.createNewFile()
        } catch (e: Exception) {
            Log.w(TAG, "File .nomedia non creato", e)
        }

        val target = File(root, dir.name)
        if (!target.exists() && !target.mkdirs()) {
            throw IllegalStateException(
                Lang.t("Impossibile creare la cartella ${target.path}", "Could not create the folder ${target.path}")
            )
        }
        var n = 0
        for (f in files) {
            try {
                // Posizione nei dati della foto: la scrivo sull'originale (memoria privata dell'app),
                // poi copio. In DCIM Android non permette di riscrivere il file con i file temporanei.
                if (geo != null) {
                    try {
                        val ex = android.media.ExifInterface(f.absolutePath)
                        ex.setAttribute("GPSLatitudeRef", if (geo[0] >= 0) "N" else "S")
                        ex.setAttribute("GPSLatitude", dmsText(geo[0]))
                        ex.setAttribute("GPSLongitudeRef", if (geo[1] >= 0) "E" else "W")
                        ex.setAttribute("GPSLongitude", dmsText(geo[1]))
                        if (!geo[2].isNaN()) {
                            ex.setAttribute("GPSAltitudeRef", if (geo[2] >= 0) "0" else "1")
                            ex.setAttribute("GPSAltitude", "${Math.round(Math.abs(geo[2]) * 100.0)}/100")
                        }
                        ex.saveAttributes()
                    } catch (e: Exception) {
                        Log.w(TAG, "Posizione non scritta in ${f.name}", e)
                    }
                }
                f.copyTo(File(target, f.name), overwrite = true)
                n++
            } catch (e: Exception) {
                Log.w(TAG, "Copia fallita per ${f.name}", e)
            }
        }
        if (n > 0) {
            try {
                marker.writeText("ok")
            } catch (e: Exception) {
                Log.w(TAG, "Marcatore non scritto", e)
            }
        }
        return n
    }

    private fun f(x: Float): String = String.format(Locale.US, "%.2f", x)

    private fun buildXmpSegment(res: StitchResult): ByteArray {
        val header = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        return marker(0xE1, header + buildXmp(res).toByteArray(Charsets.UTF_8))
    }

    private fun buildXmp(res: StitchResult): String {
        return "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"MyPhotosphere\">\n" +
                " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
                "  <rdf:Description rdf:about=\"\" xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\">\n" +
                "   <GPano:UsePanoramaViewer>True</GPano:UsePanoramaViewer>\n" +
                "   <GPano:ProjectionType>equirectangular</GPano:ProjectionType>\n" +
                "   <GPano:StitchingSoftware>MyPhotosphere</GPano:StitchingSoftware>\n" +
                "   <GPano:PoseHeadingDegrees>${f(res.poseHeadingDeg)}</GPano:PoseHeadingDegrees>\n" +
                "   <GPano:InitialViewHeadingDegrees>${f(res.initialHeadingDeg)}</GPano:InitialViewHeadingDegrees>\n" +
                "   <GPano:InitialViewPitchDegrees>0</GPano:InitialViewPitchDegrees>\n" +
                "   <GPano:InitialViewRollDegrees>0</GPano:InitialViewRollDegrees>\n" +
                "   <GPano:CroppedAreaLeftPixels>${res.cropLeft}</GPano:CroppedAreaLeftPixels>\n" +
                "   <GPano:CroppedAreaTopPixels>${res.cropTop}</GPano:CroppedAreaTopPixels>\n" +
                "   <GPano:CroppedAreaImageWidthPixels>${res.bitmap.width}</GPano:CroppedAreaImageWidthPixels>\n" +
                "   <GPano:CroppedAreaImageHeightPixels>${res.bitmap.height}</GPano:CroppedAreaImageHeightPixels>\n" +
                "   <GPano:FullPanoWidthPixels>${res.fullWidth}</GPano:FullPanoWidthPixels>\n" +
                "   <GPano:FullPanoHeightPixels>${res.fullHeight}</GPano:FullPanoHeightPixels>\n" +
                "  </rdf:Description>\n" +
                " </rdf:RDF>\n" +
                "</x:xmpmeta>\n" +
                "<?xpacket end=\"w\"?>"
    }

    // Inserisce i segmenti (EXIF, XMP...) subito dopo l'inizio del JPEG, dopo l'eventuale blocco JFIF.
    private fun injectSegments(jpeg: ByteArray, segments: List<ByteArray>): ByteArray {
        if (jpeg.size < 4 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) {
            return jpeg
        }
        var pos = 2
        if (jpeg.size > 6 && (jpeg[2].toInt() and 0xFF) == 0xFF && (jpeg[3].toInt() and 0xFF) == 0xE0) {
            pos = 2 + 2 + (((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF))
        }
        val out = ByteArrayOutputStream(jpeg.size + segments.sumOf { it.size })
        out.write(jpeg, 0, pos)
        for (seg in segments) out.write(seg)
        out.write(jpeg, pos, jpeg.size - pos)
        return out.toByteArray()
    }
}
package org.myphotosphere.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.view.Surface
import android.view.WindowManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint as AndroidPaint
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.applyCamera2Interop
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private const val TAG = "Fotosfera"

// ---- Parametri di aggancio (si possono regolare più avanti) ----
private const val SNAP_DEG = 5f
private const val MAX_SPEED_DEG_S = 15f
private const val HOLD_SECONDS = 0.6f

// Sovrapposizione prevista tra scatti vicini (con il campo visivo calibrato).
private const val OVERLAP = 0.30f

// Larghezza del rettangolo con l'anteprima della fotocamera, rispetto alla larghezza dello schermo.
private const val PREVIEW_FRACTION = 0.32f
// In orizzontale il rettangolo (4:3) è alto questa parte dell'altezza dello schermo.
private const val PREVIEW_FRACTION_LAND_H = 0.41f

// ---- Livella: soglie in gradi ----
private const val LEVEL_GREEN_DEG = 3f
private const val LEVEL_YELLOW_DEG = 8f

private val COLOR_GREEN = Color(0xFF4CAF50)
private val COLOR_YELLOW = Color(0xFFFFC107)
private val COLOR_RED = Color(0xFFF44336)

private enum class Stato { PRONTO, ACQUISIZIONE, ELABORAZIONE, RISULTATO }

private class Tracking {
    var lastTsNs = 0L
    var lastForward: Vec3? = null
    var lastUp: Vec3? = null
    var speed = 0f
    var holdSeconds = 0f
    var busy = false
    var latest: FloatArray? = null

    fun reset() {
        holdSeconds = 0f
        busy = false
    }
}

// Miniatura di uno scatto già fatto, con la sua orientazione (per disegnarla intorno all'anteprima).
// targetId serve per poterla togliere se rifai lo scatto.
private class ShotThumb(val bmp: Bitmap, val r: FloatArray, val targetId: Int)

// Cartella della sessione più recente (con scatti salvati), se esiste.
private fun findLastSession(context: Context): File? {
    val base = context.getExternalFilesDir(null) ?: context.filesDir
    return base.listFiles { f ->
        f.isDirectory && f.name.startsWith("sessione_") && File(f, "scatti.csv").exists()
    }?.maxByOrNull { it.name }
}

// Rotazione attuale dello schermo (Surface.ROTATION_0/90/180/270).
@Suppress("DEPRECATION")
private fun currentDisplayRotation(context: Context): Int {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    return wm.defaultDisplay.rotation
}

// Matrice di rotazione espressa rispetto allo SCHERMO (non al telefono in verticale):
// colonna 0 = destra dello schermo, colonna 1 = alto dello schermo, colonna 2 = come l'originale.
// Con il telefono in verticale è identica alla matrice dei sensori.
private fun screenMatrix(r: FloatArray, rot: Int): FloatArray {
    if (rot == Surface.ROTATION_0) return r
    val o = r.copyOf()
    for (i in 0 until 3) {
        val rightC = r[3 * i]       // destra del telefono
        val upC = r[3 * i + 1]      // alto del telefono
        when (rot) {
            Surface.ROTATION_90 -> { o[3 * i] = -upC; o[3 * i + 1] = rightC }
            Surface.ROTATION_180 -> { o[3 * i] = -rightC; o[3 * i + 1] = -upC }
            else -> { o[3 * i] = upC; o[3 * i + 1] = -rightC }   // ROTATION_270
        }
    }
    return o
}

// Inclinazione laterale del telefono rispetto all'orizzonte, in gradi.
// Restituisce null quando punti troppo in alto o in basso (non è definita).
private fun computeTiltDeg(r: FloatArray): Float? {
    val fx = -r[2]
    val fy = -r[5]
    val n = sqrt(fx * fx + fy * fy)
    if (n < 0.3f) return null
    val hr = (fy * r[0] - fx * r[3]) / n
    val hu = (fy * r[1] - fx * r[4]) / n
    return Math.toDegrees(atan2(hu.toDouble(), hr.toDouble())).toFloat()
}

private fun levelColor(absDeg: Float): Color = when {
    absDeg <= LEVEL_GREEN_DEG -> COLOR_GREEN
    absDeg <= LEVEL_YELLOW_DEG -> COLOR_YELLOW
    else -> COLOR_RED
}

// Piccola immagine (miniatura) da un JPEG in memoria, già raddrizzata.
private fun makeThumb(data: ByteArray, rotationDeg: Int): Bitmap? {
    return try {
        val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
        val raw = BitmapFactory.decodeByteArray(data, 0, data.size, opts) ?: return null
        if (rotationDeg == 0) return raw
        val m = AndroidMatrix()
        m.postRotate(rotationDeg.toFloat())
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (rotated !== raw) raw.recycle()
        rotated
    } catch (e: Exception) {
        Log.w(TAG, "Miniatura non creata", e)
        null
    }
}

// Blocca (o sblocca) esposizione e bilanciamento del bianco, con l'API attuale di CameraX 1.7.
private suspend fun setExposureLock(control: CameraControl?, locked: Boolean) {
    if (control == null) return
    try {
        control.applyCamera2Interop {
            setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, locked)
            setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, locked)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Blocco esposizione non applicato", e)
    }
}

@Composable
fun CameraScreen() {
    val context = LocalContext.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (hasPermission) {
        CameraContent()
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = Lang.t(
                    "Per scattare serve il permesso di usare la fotocamera.",
                    "The camera permission is needed to take photos."
                ),
                color = Color.White
            )
            Button(
                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                modifier = Modifier.padding(top = 16.dp)
            ) {
                Text(Lang.t("Concedi il permesso", "Grant permission"))
            }
        }
    }
}

@Composable
private fun CameraContent() {
    val context = LocalContext.current
    val lifecycleOwner = context as LifecycleOwner
    val scope = rememberCoroutineScope()

    // ---------- Fotocamera ----------
    val resolutionSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
    }

    val previewView = remember {
        PreviewView(context).apply {
            // Modalità "compatibile": si comporta come una normale vista, così si può disegnare intorno.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .build()
    }

    // Orientamento dello schermo (cambia quando ruoti il telefono, finché non inizia una sfera).
    var dispRot by remember { mutableIntStateOf(currentDisplayRotation(context)) }
    DisposableEffect(Unit) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                dispRot = currentDisplayRotation(context)
            }
        }
        dm.registerDisplayListener(l, null)
        onDispose { dm.unregisterDisplayListener(l) }
    }
    val landscape = dispRot == Surface.ROTATION_90 || dispRot == Surface.ROTATION_270
    // Se l'utente ha attivato la posizione, la chiedo in anticipo al telefono (ci mette qualche secondo).
    LaunchedEffect(Unit) {
        if (Options.saveLocation(context)) Gps.refresh(context)
    }
    // Le foto scattate seguono l'orientamento dello schermo: così escono già "dritte".
    LaunchedEffect(dispRot) { imageCapture.targetRotation = dispRot }

    // Campo visivo: quello di Android corretto con la calibrazione, se esiste.
    var fovPortrait by remember { mutableStateOf(Calibration.calibratedFov(context)) }
    // Campo visivo come lo vede lo schermo: in orizzontale larghezza e altezza si scambiano.
    val fov = if (landscape) fovPortrait.copy(
        horizontalDeg = fovPortrait.verticalDeg,
        verticalDeg = fovPortrait.horizontalDeg
    ) else fovPortrait
    var calScale by remember { mutableStateOf(Calibration.load(context)) }
    // Ritardo con cui disegno i cerchi rispetto ai sensori (regolabile).
    var delayMs by remember { mutableIntStateOf(Calibration.loadDelayMs(context)) }
    val history = remember { OrientationHistory() }

    fun changeDelay(ms: Int) {
        delayMs = ms.coerceIn(0, Calibration.MAX_DELAY_MS)
        Calibration.saveDelayMs(context, delayMs)
    }

    // ---------- Stato della sessione ----------
    var stato by remember { mutableStateOf(Stato.PRONTO) }
    var targets by remember { mutableStateOf<List<Target>>(emptyList()) }
    // Bersagli già fatti, nell'ordine in cui sono stati scattati (l'ultimo è l'ultimo scatto).
    var captured by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var thumbs by remember { mutableStateOf<List<ShotThumb>>(emptyList()) }
    var rotation by remember {
        mutableStateOf(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    }
    var aimTargetId by remember { mutableIntStateOf(-1) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var speedDeg by remember { mutableFloatStateOf(0f) }
    var sessionDir by remember { mutableStateOf<File?>(null) }
    var lastSession by remember { mutableStateOf<File?>(findLastSession(context)) }
    var cameraControl by remember { mutableStateOf<CameraControl?>(null) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var tinyUri by remember { mutableStateOf<Uri?>(null) }
    val tracking = remember { Tracking() }

    // Scelta di una sfera dalla galleria, per il Tiny Planet.
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? -> if (uri != null) tinyUri = uri }

    // ---------- Cucitura e salvataggio ----------
    // Senza parametro cuce la sessione in corso; con una cartella rielabora quella.
    fun startStitching(dirOverride: File? = null) {
        val dir = dirOverride ?: sessionDir ?: return
        if (stato == Stato.ELABORAZIONE) return
        scope.launch { setExposureLock(cameraControl, false) }
        stato = Stato.ELABORAZIONE
        progress = 0f
        showDetails = false

        scope.launch {
            // Se uno scatto è ancora in corso di scrittura, aspetto.
            while (tracking.busy) delay(50)
            try {
                val out = withContext(Dispatchers.Default) {
                    Pipeline.run(context, dir) { pr, _ -> progress = pr }
                }
                resultUri = out.uri
                resultText = out.report
                resultIsError = false
                // La calibrazione può essere cambiata: ricarico il campo visivo.
                fovPortrait = Calibration.calibratedFov(context)
                calScale = Calibration.load(context)
            } catch (e: Throwable) {
                Log.e(TAG, "Elaborazione fallita", e)
                resultIsError = true
                resultText = "${e.javaClass.simpleName}: ${e.message}"
                resultUri = null
            }
            progress = 1f
            stato = Stato.RISULTATO
        }
    }

    // ---------- Scatto di un bersaglio ----------
    fun captureTarget(target: Target, requestMatrix: FloatArray) {
        val dir = sessionDir ?: return

        tracking.busy = true
        tracking.holdSeconds = 0f
        holdProgress = 0f

        val index = captured.size + 1
        val file = File(dir, String.format(Locale.US, "foto_%02d.jpg", index))
        captured = captured + target.id
        val requestCopy = requestMatrix.copyOf()

        imageCapture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val (data, rot, ts) = image.use { img ->
                        val buf = img.planes[0].buffer
                        val bytes = ByteArray(buf.remaining())
                        buf.get(bytes)
                        Triple(bytes, img.imageInfo.rotationDegrees, img.imageInfo.timestamp)
                    }
                    val exposureMatrix = history.nearest(ts, 150_000_000L)
                    val used = screenMatrix(exposureMatrix ?: requestCopy, dispRot)
                    val source = if (exposureMatrix != null) "esposizione" else "richiesta"

                    scope.launch {
                        var ok = true
                        var thumbBmp: Bitmap? = null
                        withContext(Dispatchers.IO) {
                            try {
                                file.writeBytes(data)
                                val line = listOf(
                                    index.toString(),
                                    file.name,
                                    target.id.toString(),
                                    target.yawDeg.toString(),
                                    target.pitchDeg.toString(),
                                    rot.toString(),
                                    source
                                ).plus(used.map { it.toString() }).joinToString(",")
                                File(dir, "scatti.csv").appendText(line + "\n")
                                thumbBmp = makeThumb(data, rot)
                            } catch (e: Exception) {
                                Log.e(TAG, "Scrittura scatto fallita", e)
                                ok = false
                            }
                        }
                        tracking.busy = false
                        if (sessionDir != dir) return@launch // sessione annullata nel frattempo
                        if (!ok) {
                            captured = captured - target.id
                            Toast.makeText(
                                context,
                                Lang.t("Errore nel salvare lo scatto", "Error saving the shot"),
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            val tb = thumbBmp
                            if (tb != null) thumbs = thumbs + ShotThumb(tb, used, target.id)
                            if (stato == Stato.ACQUISIZIONE && captured.size >= targets.size) {
                                startStitching()
                            }
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    captured = captured - target.id
                    tracking.busy = false
                    Toast.makeText(
                        context,
                        Lang.t("Errore scatto: ", "Capture error: ") + exception.message,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }

    // ---------- Rifai l'ultimo scatto ----------
    // Cancella l'ultima foto (file, riga nei dati, miniatura) e rende di nuovo disponibile il suo bersaglio.
    fun undoLastShot() {
        val dir = sessionDir ?: return
        if (tracking.busy || captured.isEmpty() || stato != Stato.ACQUISIZIONE) return

        val lastId = captured.last()
        val index = captured.size // numero del file foto_NN dell'ultimo scatto
        captured = captured - lastId
        thumbs = thumbs.filter { it.targetId != lastId }
        tracking.holdSeconds = 0f
        holdProgress = 0f

        // Finché i file non sono a posto, non si possono fare nuovi scatti.
        tracking.busy = true
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    File(dir, String.format(Locale.US, "foto_%02d.jpg", index)).delete()
                    val csv = File(dir, "scatti.csv")
                    val lines = csv.readLines().filter { it.isNotBlank() }.toMutableList()
                    // Tolgo l'ultima riga dei dati (la prima riga è l'intestazione).
                    if (lines.size > 1) {
                        lines.removeAt(lines.size - 1)
                        csv.writeText(lines.joinToString("\n") + "\n")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Annullamento dell'ultimo scatto non completo", e)
                }
            }
            tracking.busy = false
        }
    }

    // ---------- Elaborazione a ogni lettura dei sensori ----------
    fun processFrame(r: FloatArray, tsNs: Long) {
        history.add(tsNs, r)
        tracking.latest = r
        // I cerchi si disegnano con l'orientamento di un attimo fa (ritardo regolabile),
        // per allinearli all'immagine dell'anteprima, che arriva con un po' di ritardo.
        rotation = history.nearest(tsNs - delayMs * 1_000_000L, 100_000_000L) ?: r

        val forward = Vec3(-r[2], -r[5], -r[8])
        val up = Vec3(r[1], r[4], r[7])
        val tr = tracking

        var dt = 0f
        val lastF = tr.lastForward
        val lastU = tr.lastUp
        if (lastF != null && lastU != null && tr.lastTsNs != 0L) {
            dt = (tsNs - tr.lastTsNs) / 1_000_000_000f
            if (dt > 0f && dt < 0.5f) {
                val ang = maxOf(angleBetweenDeg(forward, lastF), angleBetweenDeg(up, lastU))
                tr.speed = 0.8f * tr.speed + 0.2f * (ang / dt)
            }
        }
        tr.lastForward = forward
        tr.lastUp = up
        tr.lastTsNs = tsNs
        speedDeg = tr.speed

        if (stato != Stato.ACQUISIZIONE) return

        var best: Target? = null
        var bestAngle = 999f
        for (t in targets) {
            if (t.id in captured) continue
            val a = angleBetweenDeg(forward, t.direction)
            if (a < bestAngle) {
                bestAngle = a
                best = t
            }
        }
        aimTargetId = best?.id ?: -1

        if (best == null || tr.busy) {
            tr.holdSeconds = 0f
            holdProgress = 0f
            return
        }

        if (bestAngle < SNAP_DEG && tr.speed < MAX_SPEED_DEG_S) {
            tr.holdSeconds += dt
        } else {
            tr.holdSeconds = 0f
        }
        holdProgress = (tr.holdSeconds / HOLD_SECONDS).coerceIn(0f, 1f)

        if (tr.holdSeconds >= HOLD_SECONDS) {
            captureTarget(best, r)
        }
    }

    // ---------- Avvio / annullamento ----------
    // Riga "posizione=lat,lon,alt" per sessione.txt (solo se l'opzione è attiva).
    fun startLocationLine(): String {
        if (!Options.saveLocation(context)) return ""
        val l = Gps.best(context) ?: return "posizione=nd\n"
        val alt = if (l.hasAltitude()) l.altitude.toString() else "nd"
        return "posizione=${l.latitude},${l.longitude},$alt\n"
    }

    fun startSession() {
        val r = tracking.latest ?: rotation
        // Da qui in poi l'orientamento dello schermo resta bloccato fino alla fine della sfera.
        (context as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val fwdX = -r[2]
        val fwdY = -r[5]
        val startYaw = Math.toDegrees(atan2(fwdX.toDouble(), fwdY.toDouble())).toFloat()

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(base, "sessione_$stamp")
        dir.mkdirs()

        // Senza calibrazione il campo visivo di Android è troppo largo (sul Pixel ~15%): per i bersagli
        // uso un valore prudente, così la prima sfera ha più sovrapposizione e niente buchi.
        val targetFov = if (calScale == null) Calibration.scaled(fov, 0.85) else fov
        val newTargets = buildTargets(targetFov.horizontalDeg, targetFov.verticalDeg, startYaw, OVERLAP)

        File(dir, "sessione.txt").writeText(
            "fov_orizzontale_gradi=${fov.horizontalDeg}\n" +
                    "fov_verticale_gradi=${fov.verticalDeg}\n" +
                    "focale_mm=${fov.focalLengthMm}\n" +
                    "camera_id=${fov.cameraId}\n" +
                    "orientamento=${if (landscape) "orizzontale" else "verticale"}\n" +
                    "fov_di_riserva=${fov.isFallback}\n" +
                    "scala_calibrazione=${calScale ?: "nessuna"}\n" +
                    "direzione_iniziale_gradi=$startYaw\n" +
                    startLocationLine() +
                    "bersagli=${newTargets.size}\n"
        )
        File(dir, "scatti.csv").writeText(
            "indice,file,bersaglio_id,bersaglio_yaw,bersaglio_pitch,rot_gradi,fonte_orientamento," +
                    "r0,r1,r2,r3,r4,r5,r6,r7,r8\n"
        )

        sessionDir = dir
        targets = newTargets
        captured = emptySet()
        thumbs = emptyList()
        aimTargetId = -1
        holdProgress = 0f
        tracking.reset()
        resultUri = null
        resultText = ""
        resultIsError = false
        stato = Stato.ACQUISIZIONE
        scope.launch { setExposureLock(cameraControl, true) }
    }

    fun resetToReady(deleteFiles: Boolean) {
        // Finita la sfera: lo schermo può tornare a ruotare liberamente.
        (context as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        scope.launch { setExposureLock(cameraControl, false) }
        val dir = sessionDir
        sessionDir = null
        if (deleteFiles) dir?.deleteRecursively()
        targets = emptyList()
        captured = emptySet()
        thumbs = emptyList()
        aimTargetId = -1
        holdProgress = 0f
        tracking.reset()
        lastSession = findLastSession(context)
        stato = Stato.PRONTO
    }

    // ---------- Sensori ----------
    val tracker = remember {
        OrientationTracker(context) { r, ts -> processFrame(r, ts) }
    }

    DisposableEffect(Unit) {
        tracker.start()
        onDispose { tracker.stop() }
    }

    // ---------- Accensione fotocamera ----------
    LaunchedEffect(Unit) {
        val cameraProvider = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }
        cameraProvider.unbindAll()
        val camera = cameraProvider.bindToLifecycle(
            lifecycleOwner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
            imageCapture
        )
        cameraControl = camera.cameraControl
    }

    // Il tasto "indietro" chiude le schermate aperte sopra l'anteprima.
    BackHandler(enabled = showOptions || tinyUri != null) {
        if (showOptions) showOptions = false else tinyUri = null
    }

    // ---------- Interfaccia ----------
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        // 1) Griglia sferica e miniature degli scatti già fatti (sotto l'anteprima)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val tanHf = tan(Math.toRadians(fov.horizontalDeg / 2.0)).toFloat()
            val tanVf = tan(Math.toRadians(fov.verticalDeg / 2.0)).toFloat()
            // Pixel per unità di tangente: il rettangolo dell'anteprima ha la stessa scala.
            val rectW0 = if (landscape) h * PREVIEW_FRACTION_LAND_H * 4f / 3f else w * PREVIEW_FRACTION
            val f = rectW0 / (2f * tanHf)

            val r = screenMatrix(rotation, dispRot)
            val rx = r[0]; val ry = r[3]; val rz = r[6]       // destra
            val ux = r[1]; val uy = r[4]; val uz = r[7]       // alto
            val fx = -r[2]; val fy = -r[5]; val fz = -r[8]    // avanti
            val pt = FloatArray(2)

            // Proietta una direzione del mondo sullo schermo. Falso se è dietro di noi.
            fun proj(dx: Float, dy: Float, dz: Float): Boolean {
                val zc = dx * fx + dy * fy + dz * fz
                if (zc < 0.05f) return false
                pt[0] = cx + f * (dx * rx + dy * ry + dz * rz) / zc
                pt[1] = cy - f * (dx * ux + dy * uy + dz * uz) / zc
                return true
            }

            val gridColor = Color.White.copy(alpha = 0.38f)
            val horizonColor = Color.White.copy(alpha = 0.7f)
            val gw = 1.5f.dp.toPx()

            // Meridiani ogni 30°
            for (lonDeg in 0 until 360 step 30) {
                val lo = Math.toRadians(lonDeg.toDouble())
                val sl = sin(lo).toFloat()
                val cl = cos(lo).toFloat()
                var prev = false
                var px = 0f
                var py = 0f
                var latDeg = -85
                while (latDeg <= 85) {
                    val la = Math.toRadians(latDeg.toDouble())
                    val ca = cos(la).toFloat()
                    val sa = sin(la).toFloat()
                    val ok = proj(ca * sl, ca * cl, sa)
                    if (ok && prev) {
                        drawLine(gridColor, Offset(px, py), Offset(pt[0], pt[1]), strokeWidth = gw)
                    }
                    prev = ok
                    px = pt[0]
                    py = pt[1]
                    latDeg += 5
                }
            }
            // Paralleli ogni 30° (l'orizzonte è più evidente)
            for (latDeg in -60..60 step 30) {
                val la = Math.toRadians(latDeg.toDouble())
                val ca = cos(la).toFloat()
                val sa = sin(la).toFloat()
                val color = if (latDeg == 0) horizonColor else gridColor
                val width = if (latDeg == 0) gw * 1.6f else gw
                var prev = false
                var px = 0f
                var py = 0f
                var lonDeg = 0
                while (lonDeg <= 360) {
                    val lo = Math.toRadians(lonDeg.toDouble())
                    val ok = proj(ca * sin(lo).toFloat(), ca * cos(lo).toFloat(), sa)
                    if (ok && prev) {
                        drawLine(color, Offset(px, py), Offset(pt[0], pt[1]), strokeWidth = width)
                    }
                    prev = ok
                    px = pt[0]
                    py = pt[1]
                    lonDeg += 5
                }
            }

            // Miniature degli scatti già fatti, disegnate in prospettiva nella loro posizione.
            if (thumbs.isNotEmpty()) {
                val paint = AndroidPaint().apply {
                    isFilterBitmap = true
                    alpha = 235
                }
                val matrix = AndroidMatrix()
                val srcPts = FloatArray(8)
                val dstPts = FloatArray(8)
                drawIntoCanvas { canvas ->
                    for (t in thumbs) {
                        val bw = t.bmp.width.toFloat()
                        val bh = t.bmp.height.toFloat()
                        val m = t.r
                        var allIn = true
                        for (k in 0 until 4) {
                            // Angoli: alto-sinistra, alto-destra, basso-destra, basso-sinistra
                            val u = if (k == 0 || k == 3) -1f else 1f
                            val v = if (k < 2) 1f else -1f
                            val dx0 = u * tanHf
                            val dy0 = v * tanVf
                            val dz0 = -1f
                            val wx = m[0] * dx0 + m[1] * dy0 + m[2] * dz0
                            val wy = m[3] * dx0 + m[4] * dy0 + m[5] * dz0
                            val wz = m[6] * dx0 + m[7] * dy0 + m[8] * dz0
                            if (!proj(wx, wy, wz)) {
                                allIn = false
                                break
                            }
                            dstPts[2 * k] = pt[0]
                            dstPts[2 * k + 1] = pt[1]
                        }
                        if (!allIn) continue
                        srcPts[0] = 0f; srcPts[1] = 0f
                        srcPts[2] = bw; srcPts[3] = 0f
                        srcPts[4] = bw; srcPts[5] = bh
                        srcPts[6] = 0f; srcPts[7] = bh
                        matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
                        canvas.nativeCanvas.drawBitmap(t.bmp, matrix, paint)
                    }
                }
            }
        }

        // 2) Anteprima della fotocamera, in un rettangolo al centro
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .align(Alignment.Center)
                .then(
                    if (landscape) Modifier.fillMaxHeight(PREVIEW_FRACTION_LAND_H).aspectRatio(4f / 3f)
                    else Modifier.fillMaxWidth(PREVIEW_FRACTION).aspectRatio(3f / 4f)
                )
                .border(1.dp, Color.White.copy(alpha = 0.5f))
        )

        // 3) Mirino, livella e bersagli (sopra l'anteprima)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val tanHf = tan(Math.toRadians(fov.horizontalDeg / 2.0)).toFloat()
            val rectW = if (landscape) h * PREVIEW_FRACTION_LAND_H * 4f / 3f else w * PREVIEW_FRACTION
            val fx = rectW / (2f * tanHf)

            val r = screenMatrix(rotation, dispRot)
            val right = Vec3(r[0], r[3], r[6])
            val upV = Vec3(r[1], r[4], r[7])
            val fwd = Vec3(-r[2], -r[5], -r[8])

            val guiding = stato == Stato.PRONTO || stato == Stato.ACQUISIZIONE

            if (guiding) {
                val ringColor = if (speedDeg > MAX_SPEED_DEG_S) COLOR_RED else Color.White
                drawCircle(
                    color = ringColor,
                    radius = 16.dp.toPx(),
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(color = ringColor, radius = 2.dp.toPx(), center = Offset(cx, cy))

                val nh = sqrt(fwd.x * fwd.x + fwd.y * fwd.y)
                if (nh > 0.3f) {
                    val hr = (fwd.y * right.x - fwd.x * right.y) / nh
                    val hu = (fwd.y * upV.x - fwd.x * upV.y) / nh
                    val tiltAbs = abs(Math.toDegrees(atan2(hu.toDouble(), hr.toDouble())).toFloat())
                    val lvColor = levelColor(tiltAbs)

                    // Le misure della livella seguono le dimensioni del rettangolo dell'anteprima.
                    val gap = 22.dp.toPx()
                    val len = rectW * 0.45f
                    val tick = rectW * 0.12f

                    drawLine(
                        color = Color.White.copy(alpha = 0.7f),
                        start = Offset(cx - len - tick, cy),
                        end = Offset(cx - len, cy),
                        strokeWidth = 3.dp.toPx()
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.7f),
                        start = Offset(cx + len, cy),
                        end = Offset(cx + len + tick, cy),
                        strokeWidth = 3.dp.toPx()
                    )
                    drawLine(
                        color = lvColor,
                        start = Offset(cx - hr * gap, cy + hu * gap),
                        end = Offset(cx - hr * len, cy + hu * len),
                        strokeWidth = 4.dp.toPx()
                    )
                    drawLine(
                        color = lvColor,
                        start = Offset(cx + hr * gap, cy - hu * gap),
                        end = Offset(cx + hr * len, cy - hu * len),
                        strokeWidth = 4.dp.toPx()
                    )
                }
            }

            if (stato == Stato.ACQUISIZIONE) {
                var aimOnScreen = false

                for (t in targets) {
                    val d = t.direction
                    val zc = d.dot(fwd)
                    if (zc <= 0.1f) continue
                    val sx = cx + d.dot(right) / zc * fx
                    val sy = cy - d.dot(upV) / zc * fx
                    if (sx < -40f || sx > w + 40f || sy < -40f || sy > h + 40f) continue

                    if (t.id in captured) {
                        // Scatto fatto: punto verde con bordo bianco. Il primo (l'orizzonte di partenza)
                        // è più grande, così resta sempre ben riconoscibile.
                        val rr = if (t.id == 0) 15.dp.toPx() else 10.dp.toPx()
                        drawCircle(color = COLOR_GREEN, radius = rr, center = Offset(sx, sy))
                        drawCircle(
                            color = Color.White,
                            radius = rr,
                            center = Offset(sx, sy),
                            style = Stroke(width = 1.5f.dp.toPx())
                        )
                    } else if (t.id == aimTargetId) {
                        aimOnScreen = true
                        val rad = 24.dp.toPx()
                        drawCircle(
                            color = COLOR_YELLOW,
                            radius = rad,
                            center = Offset(sx, sy),
                            style = Stroke(width = 3.dp.toPx())
                        )
                        if (holdProgress > 0f) {
                            drawArc(
                                color = COLOR_GREEN,
                                startAngle = -90f,
                                sweepAngle = 360f * holdProgress,
                                useCenter = false,
                                topLeft = Offset(sx - rad, sy - rad),
                                size = Size(rad * 2f, rad * 2f),
                                style = Stroke(width = 6.dp.toPx())
                            )
                        }
                    } else {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.8f),
                            radius = 12.dp.toPx(),
                            center = Offset(sx, sy),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }

                val aim = targets.firstOrNull { it.id == aimTargetId }
                if (aim != null && !aimOnScreen) {
                    val ax = aim.direction.dot(right)
                    val ay = -aim.direction.dot(upV)
                    val len = sqrt(ax * ax + ay * ay)
                    if (len > 0.001f) {
                        val ux = ax / len
                        val uy = ay / len
                        val r1 = 90.dp.toPx()
                        val r2 = 140.dp.toPx()
                        drawLine(
                            color = COLOR_YELLOW,
                            start = Offset(cx + ux * r1, cy + uy * r1),
                            end = Offset(cx + ux * r2, cy + uy * r2),
                            strokeWidth = 6.dp.toPx()
                        )
                        drawCircle(
                            color = COLOR_YELLOW,
                            radius = 10.dp.toPx(),
                            center = Offset(cx + ux * r2, cy + uy * r2)
                        )
                    }
                }
            }
        }

        // Numero grande della livella, sotto il mirino
        if (stato == Stato.PRONTO || stato == Stato.ACQUISIZIONE) {
            val tilt = computeTiltDeg(screenMatrix(rotation, dispRot))
            if (tilt != null) {
                val a = abs(tilt)
                Text(
                    text = "${a.roundToInt()}°",
                    color = levelColor(a),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(y = 44.dp)
                )
            }
        }

        // Testi in alto
        if (stato == Stato.PRONTO || stato == Stato.ACQUISIZIONE) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (stato == Stato.PRONTO) {
                    Text(
                        Lang.t(
                            "Tieni il telefono dritto (verticale o orizzontale), verso l'orizzonte, e premi il cerchio bianco per iniziare.",
                            "Hold the phone upright (portrait or landscape), facing the horizon, and press the white circle to start."
                        ),
                        color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center
                    )
                    if (calScale == null) {
                        Text(
                            Lang.t(
                                "Prima sfera: la fotocamera si calibra da sola. Scegli un posto aperto, con edifici o alberi lontani e ben visibili (evita stanze e muri vicini).",
                                "First sphere: the camera calibrates itself. Choose an open place with distant, clearly visible buildings or trees (avoid rooms and nearby walls)."
                            ),
                            color = COLOR_YELLOW, fontSize = 12.sp, textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Text(
                        Lang.t("Scatti: ", "Shots: ") + "${captured.size} / ${targets.size}",
                        color = Color.White, fontSize = 18.sp
                    )
                    Text(
                        if (speedDeg > MAX_SPEED_DEG_S) Lang.t("Muovi più piano…", "Move slower…")
                        else Lang.t(
                            "Punta il mirino sul cerchio giallo e tieni fermo.",
                            "Aim the crosshair at the yellow circle and hold still."
                        ),
                        color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center
                    )
                    if (!landscape) {
                        Text(
                            Lang.t(
                                "Cerca di ruotare il telefono sul suo asse verticale per avere una migliore composizione.",
                                "Try to rotate the phone around its vertical axis for a better composition."
                            ),
                            color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            Lang.t(
                                "Esposizione e bilanciamento del bianco bloccati. Premi Termina per cucire quello che hai.",
                                "Exposure and white balance locked. Press Finish to stitch what you have."
                            ),
                            color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                val info = if (fov.isFallback) Lang.t("FOV DI RISERVA", "FALLBACK FOV") else "FOV"
                val cal = calScale?.let { " (cal ×${"%.3f".format(Locale.US, it)})" }
                    ?: Lang.t(" (non calibrato)", " (not calibrated)")
                Text(
                    "$info ${"%.1f".format(Locale.US, fov.horizontalDeg)}° x " +
                            "${"%.1f".format(Locale.US, fov.verticalDeg)}°$cal · " +
                            "f=${"%.2f".format(Locale.US, fov.focalLengthMm)} mm · " +
                            "cam ${fov.cameraId} · " +
                            (if (tracker.isAvailable) tracker.sensorName
                            else Lang.t("SENSORE NON DISPONIBILE", "SENSOR UNAVAILABLE")) +
                            " · ${speedDeg.toInt()}°/s",
                    color = Color.White.copy(alpha = 0.5f), fontSize = 10.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Controlli in basso
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (stato) {
                Stato.PRONTO -> {
                    // Tiny Planet a sinistra, pulsante di scatto al centro, Opzioni a destra
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            Button(
                                onClick = { pickLauncher.launch("image/*") },
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) { Text("Tiny Planet", fontSize = 13.sp, maxLines = 1) }
                        }
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .border(4.dp, Color.White, CircleShape)
                                    .padding(8.dp)
                                    .background(Color.White, CircleShape)
                                    .clickable { startSession() }
                            )
                        }
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Button(
                                onClick = { showOptions = true },
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) { Text(Lang.t("Opzioni", "Options"), fontSize = 13.sp, maxLines = 1) }
                        }
                    }
                }
                Stato.ACQUISIZIONE -> {
                    // In orizzontale c'è poco spazio in altezza: i pulsanti stanno tutti su una riga.
                    if (!landscape) {
                        Button(
                            onClick = { undoLastShot() },
                            enabled = captured.isNotEmpty()
                        ) { Text(Lang.t("Rifai l'ultimo scatto", "Retake last shot")) }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (landscape) {
                            Button(
                                onClick = { undoLastShot() },
                                enabled = captured.isNotEmpty()
                            ) { Text(Lang.t("Rifai l'ultimo", "Retake last")) }
                        }
                        Button(onClick = { showCancelDialog = true }) {
                            Text(Lang.t("Annulla", "Cancel"))
                        }
                        Button(
                            onClick = { startStitching() },
                            enabled = captured.isNotEmpty()
                        ) { Text(Lang.t("Termina", "Finish")) }
                    }
                }
                else -> {}
            }
        }

        // Schermata di elaborazione / risultato
        if (stato == Stato.ELABORAZIONE || stato == Stato.RISULTATO) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (stato == Stato.ELABORAZIONE) {
                    val phase = when {
                        progress < 0.45f -> Lang.t("Allineamento degli scatti…", "Aligning the shots…")
                        progress < 0.95f -> Lang.t("Cucitura della sfera…", "Stitching the sphere…")
                        else -> Lang.t("Salvataggio…", "Saving…")
                    }
                    Text(
                        Lang.t("Sto costruendo la sfera…", "Building the sphere…"),
                        color = Color.White, fontSize = 20.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "$phase ${(progress * 100).roundToInt()}%",
                        color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        Lang.t(
                            "Può volerci da qualche decina di secondi a un paio di minuti. Tieni lo schermo acceso e l'app aperta.",
                            "This can take from several seconds to a couple of minutes. Keep the screen on and the app open."
                        ),
                        color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                } else {
                    Text(
                        if (resultIsError) Lang.t("Qualcosa è andato storto", "Something went wrong")
                        else Lang.t(
                            "Sfera salvata in ${PhotosphereWriter.GALLERY_DIR}",
                            "Sphere saved to ${PhotosphereWriter.GALLERY_DIR}"
                        ),
                        color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    val uri = resultUri
                    if (uri != null) {
                        Button(onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(uri, "image/jpeg")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Log.w(TAG, "Impossibile aprire l'immagine", e)
                                Toast.makeText(
                                    context,
                                    Lang.t(
                                        "Nessuna app per aprire l'immagine",
                                        "No app available to open the image"
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }) { Text(Lang.t("Apri", "Open")) }
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { tinyUri = uri }) { Text("Tiny Planet") }
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(onClick = { resetToReady(deleteFiles = false) }) {
                        Text(Lang.t("Nuova sessione", "New session"))
                    }
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { showDetails = !showDetails }) {
                        Text(
                            Lang.t("Dettagli tecnici", "Technical details") +
                                    if (showDetails || resultIsError) " ▲" else " ▼",
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                    if (showDetails || resultIsError) {
                        Text(
                            resultText,
                            color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        if (showCancelDialog) {
            AlertDialog(
                onDismissRequest = { showCancelDialog = false },
                title = { Text(Lang.t("Annullare la sessione?", "Cancel the session?")) },
                text = {
                    Text(
                        Lang.t(
                            "Gli scatti fatti finora verranno cancellati. Per tenerli e cucire la sfera premi Termina.",
                            "The shots taken so far will be deleted. To keep them and stitch the sphere, press Finish."
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showCancelDialog = false
                        resetToReady(deleteFiles = true)
                    }) { Text(Lang.t("Sì, cancella", "Yes, delete")) }
                },
                dismissButton = {
                    TextButton(onClick = { showCancelDialog = false }) {
                        Text(Lang.t("No, continua", "No, continue"))
                    }
                }
            )
        }

        // Schermate aperte sopra tutto il resto
        val tinyNow = tinyUri
        if (tinyNow != null) {
            TinyPlanetScreen(sourceUri = tinyNow, onClose = { tinyUri = null })
        }
        if (showOptions) {
            OptionsScreen(
                delayMs = delayMs,
                onDelayChange = { changeDelay(it) },
                canReprocess = lastSession != null && stato == Stato.PRONTO,
                onReprocess = {
                    showOptions = false
                    lastSession?.let { startStitching(it) }
                },
                onDeleteSession = {
                    lastSession?.deleteRecursively()
                    lastSession = findLastSession(context)
                },
                onClose = { showOptions = false }
            )
        }
    }
}
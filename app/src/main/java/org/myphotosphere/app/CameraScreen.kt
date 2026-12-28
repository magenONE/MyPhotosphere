package org.myphotosphere.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContentUris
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
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size as AndroidSize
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.myphotosphere.app.ui.theme.AppGold
import org.myphotosphere.app.ui.theme.AppGreen
import org.myphotosphere.app.ui.theme.AppGreenLight
import org.myphotosphere.app.ui.theme.AppHint
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppNightMid
import org.myphotosphere.app.ui.theme.AppNightTop
import org.myphotosphere.app.ui.theme.AppRed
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

// Se al momento dell'esposizione il telefono è più lontano di così dal bersaglio, lo scatto non vale
// e va rifatto (altrimenti resterebbe un buco nella sfera).
private const val MISS_DEG = 12f

// Se per più di questo tempo non arrivano dati dal sensore di movimento, la cattura si ferma.
private const val STALL_MS = 500L
// Dopo la ripresa del sensore aspetto ancora un po' prima di permettere nuovi scatti.
private const val RESUME_GRACE_MS = 1000L
// Se alla ripresa l'orientamento è cambiato di più di così, avviso che il riferimento potrebbe essersi spostato.
private const val JUMP_WARN_DEG = 20f

// Sovrapposizione prevista tra scatti vicini (con il campo visivo calibrato).
private const val OVERLAP = 0.30f

// Larghezza del rettangolo con l'anteprima della fotocamera, rispetto alla larghezza dello schermo.
private const val PREVIEW_FRACTION = 0.32f
// In orizzontale il rettangolo (4:3) è alto questa parte dell'altezza dello schermo.
private const val PREVIEW_FRACTION_LAND_H = 0.41f

// ---- Livella: soglie in gradi ----
private const val LEVEL_GREEN_DEG = 3f
private const val LEVEL_YELLOW_DEG = 8f

private enum class Stato { PRONTO, ACQUISIZIONE, ELABORAZIONE, RISULTATO }

private class Tracking {
    var lastTsNs = 0L
    var lastForward: Vec3? = null
    var lastUp: Vec3? = null
    var speed = 0f
    var holdSeconds = 0f
    var busy = false
    var latest: FloatArray? = null
    var lastEventMs = 0L
    var resumeUntilMs = 0L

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
    absDeg <= LEVEL_GREEN_DEG -> AppGreenLight
    absDeg <= LEVEL_YELLOW_DEG -> AppGold
    else -> AppRed
}

// ---- Griglia sferica: le direzioni non cambiano mai, quindi si calcolano una volta sola ----
// Ogni linea è una sequenza di punti x,y,z.
private const val GRID_STEP_DEG = 15

private fun gridPoint(lonDeg: Int, latDeg: Int): List<Float> {
    val lo = Math.toRadians(lonDeg.toDouble())
    val la = Math.toRadians(latDeg.toDouble())
    return listOf(
        (cos(la) * sin(lo)).toFloat(),
        (cos(la) * cos(lo)).toFloat(),
        sin(la).toFloat()
    )
}

private val GRID_HORIZON: FloatArray by lazy {
    (0..360 step 5).flatMap { gridPoint(it, 0) }.toFloatArray()
}

private val GRID_LINES: List<FloatArray> by lazy {
    val lines = mutableListOf<FloatArray>()
    // Meridiani: solo quelli principali arrivano fino ai poli, per non affollarli.
    for (lon in 0 until 360 step GRID_STEP_DEG) {
        val lim = if (lon % 90 == 0) 90 else 75
        lines.add((-lim..lim step 5).flatMap { gridPoint(lon, it) }.toFloatArray())
    }
    // Paralleli (l'orizzonte è a parte, più evidente)
    for (lat in -75..75 step GRID_STEP_DEG) {
        if (lat != 0) lines.add((0..360 step 5).flatMap { gridPoint(it, lat) }.toFloatArray())
    }
    lines
}

private fun strokePaint(color: Color) = AndroidPaint().apply {
    isAntiAlias = true
    style = AndroidPaint.Style.STROKE
    strokeCap = AndroidPaint.Cap.ROUND
    this.color = color.toArgb()
}

// Ultima sfera salvata dall'app (indirizzo e miniatura), per il pulsante accanto all'otturatore.
private class LastSphere(val uri: Uri, val thumb: Bitmap)

// L'app può leggere senza permessi le immagini che ha creato lei stessa.
private fun findLastSphere(context: Context): LastSphere? {
    return try {
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val id = context.contentResolver.query(
            images,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("${PhotosphereWriter.GALLERY_DIR}/", "PANO%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return null
        val uri = ContentUris.withAppendedId(images, id)
        LastSphere(uri, context.contentResolver.loadThumbnail(uri, AndroidSize(512, 256), null))
    } catch (e: Exception) {
        Log.w(TAG, "Ultima sfera non trovata", e)
        null
    }
}

// Gradi di inclinazione, sotto il mirino. Sta in una funzione a parte così si ridisegna solo il numero.
@Composable
private fun LevelPill(tilt: () -> Float?, modifier: Modifier = Modifier) {
    val currentTilt by rememberUpdatedState(tilt)
    val degrees by remember { derivedStateOf { currentTilt()?.let { abs(it).roundToInt() } } }
    val d = degrees ?: return
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(AppNight.copy(alpha = 0.86f), RoundedCornerShape(16.dp))
            .defaultMinSize(minWidth = 60.dp, minHeight = 32.dp)
    ) {
        Text(
            text = "$d°",
            color = levelColor(d.toFloat()),
            fontSize = 21.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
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

    // La prima volta si apre il tutorial, che chiede anche il permesso della fotocamera.
    var firstTutorial by remember { mutableStateOf(!Options.tutorialSeen(context)) }
    // Tutorial riaperto dalle Opzioni.
    var reviewTutorial by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!hasPermission && !firstTutorial) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (firstTutorial) {
        TutorialScreen(
            review = false,
            hasCamera = hasPermission,
            onCameraResult = { hasPermission = it },
            onFinish = {
                Options.saveTutorialSeen(context)
                firstTutorial = false
            }
        )
        return
    }

    if (hasPermission) {
        Box(modifier = Modifier.fillMaxSize()) {
            CameraContent(onShowTutorial = { reviewTutorial = true })
            if (reviewTutorial) {
                TutorialScreen(
                    review = true,
                    hasCamera = true,
                    onCameraResult = {},
                    onFinish = { reviewTutorial = false }
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AppNight)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = Lang.t(
                    "Per scattare serve il permesso di usare la fotocamera.",
                    "The camera permission is needed to take photos."
                ),
                color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center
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
private fun CameraContent(onShowTutorial: () -> Unit) {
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
    var sensorStalled by remember { mutableStateOf(false) }
    var jumpDeg by remember { mutableFloatStateOf(0f) }
    var sessionDir by remember { mutableStateOf<File?>(null) }
    var lastSession by remember { mutableStateOf<File?>(findLastSession(context)) }
    var cameraControl by remember { mutableStateOf<CameraControl?>(null) }
    var showCancelDialog by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var tinyUri by remember { mutableStateOf<Uri?>(null) }
    var lastSphere by remember { mutableStateOf<LastSphere?>(null) }
    val tracking = remember { Tracking() }

    // Suoni dopo lo scatto: bip breve = scatto buono, doppio bip grave = fuori bersaglio.
    val tone = remember {
        try { ToneGenerator(AudioManager.STREAM_MUSIC, 80) } catch (e: Exception) { null }
    }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    fun beep(good: Boolean) {
        if (!Options.shotSounds(context)) return
        try {
            if (good) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            else tone?.startTone(ToneGenerator.TONE_PROP_NACK, 400)
        } catch (e: Exception) {
            Log.w(TAG, "Suono non riprodotto", e)
        }
    }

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

                    // Controllo: dove puntava davvero il telefono quando è stata scattata la foto?
                    val missDeg = if (exposureMatrix != null)
                        angleBetweenDeg(Vec3(-used[2], -used[5], -used[8]), target.direction)
                    else 0f
                    if (missDeg > MISS_DEG) {
                        captured = captured - target.id
                        tracking.busy = false
                        beep(false)
                        Toast.makeText(
                            context,
                            Lang.t(
                                "Fuori bersaglio di ${missDeg.roundToInt()}°: rifai questo cerchio",
                                "Off target by ${missDeg.roundToInt()}°: aim at this circle again"
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }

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
                            beep(true)
                            jumpDeg = 0f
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

        // Controllo del sensore: se si era fermato, ora è ripartito.
        val nowMs = SystemClock.elapsedRealtime()
        tr.lastEventMs = nowMs
        if (sensorStalled) {
            val before = tr.lastForward
            val jump = if (before != null) angleBetweenDeg(forward, before) else 0f
            sensorStalled = false
            tr.holdSeconds = 0f
            holdProgress = 0f
            tr.resumeUntilMs = nowMs + RESUME_GRACE_MS
            jumpDeg = if (jump > JUMP_WARN_DEG) jump else 0f
        }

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

        if (best == null || tr.busy || sensorStalled || nowMs < tr.resumeUntilMs) {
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

    // Guardiano del sensore: durante la cattura, se non arrivano più dati per un po', metto in pausa.
    LaunchedEffect(stato) {
        if (stato == Stato.ACQUISIZIONE) {
            tracking.lastEventMs = SystemClock.elapsedRealtime()
            while (true) {
                delay(100)
                if (!sensorStalled && SystemClock.elapsedRealtime() - tracking.lastEventMs > STALL_MS) {
                    sensorStalled = true
                    tracking.holdSeconds = 0f
                    holdProgress = 0f
                    beep(false)
                }
            }
        } else {
            sensorStalled = false
            jumpDeg = 0f
        }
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

    // Miniatura dell'ultima sfera: si aggiorna ogni volta che torni alla schermata iniziale o all'app.
    LaunchedEffect(stato) {
        if (stato == Stato.PRONTO) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                lastSphere = withContext(Dispatchers.IO) { findLastSphere(context) }
            }
        }
    }

    // Apre una sfera con l'app Foto (o un'altra app scelta dall'utente).
    fun openSphere(uri: Uri) {
        try {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "image/jpeg")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile aprire l'immagine", e)
            Toast.makeText(
                context,
                Lang.t("Nessuna app per aprire l'immagine", "No app available to open the image"),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // Il tasto "indietro" chiude le schermate aperte sopra l'anteprima.
    // Durante la cattura chiede conferma; durante la cucitura non fa uscire; dal risultato torna all'inizio.
    BackHandler(enabled = showOptions || tinyUri != null || stato != Stato.PRONTO) {
        when {
            showOptions -> showOptions = false
            tinyUri != null -> tinyUri = null
            stato == Stato.ACQUISIZIONE -> showCancelDialog = true
            stato == Stato.RISULTATO -> resetToReady(deleteFiles = false)
            else -> Toast.makeText(
                context,
                Lang.t("Attendi: la sfera è quasi pronta", "Please wait: the sphere is almost ready"),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Pennelli riutilizzati a ogni disegno (crearne di nuovi ogni volta rallenterebbe).
    val gridPaint = remember { strokePaint(Color(0xFFBAD4F0).copy(alpha = 0.34f)) }
    val horizonPaint = remember { strokePaint(Color.White.copy(alpha = 0.8f)) }
    val thumbEdgePaint = remember { strokePaint(Color.White.copy(alpha = 0.35f)) }
    val thumbPaint = remember {
        AndroidPaint().apply {
            isFilterBitmap = true
            alpha = 235
        }
    }
    val guiding = stato == Stato.PRONTO || stato == Stato.ACQUISIZIONE

    // ---------- Interfaccia ----------
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(AppNightTop, AppNightMid, AppNight)))
    ) {

        // 1) Griglia sferica e miniature degli scatti già fatti (sotto l'anteprima)
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Durante la cucitura e il risultato non si vede: non spreco potenza a disegnarla.
            if (!guiding) return@Canvas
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

            // Disegna una linea della griglia, saltando i tratti dietro di noi.
            fun drawSphereLine(canvas: android.graphics.Canvas, pts: FloatArray, paint: AndroidPaint) {
                val seg = FloatArray(pts.size / 3 * 4)
                var n = 0
                var prev = false
                var px = 0f
                var py = 0f
                var i = 0
                while (i < pts.size) {
                    val ok = proj(pts[i], pts[i + 1], pts[i + 2])
                    if (ok && prev) {
                        seg[n] = px
                        seg[n + 1] = py
                        seg[n + 2] = pt[0]
                        seg[n + 3] = pt[1]
                        n += 4
                    }
                    prev = ok
                    px = pt[0]
                    py = pt[1]
                    i += 3
                }
                if (n > 0) canvas.drawLines(seg, 0, n, paint)
            }

            gridPaint.strokeWidth = 1.2f.dp.toPx()
            horizonPaint.strokeWidth = 2.2f.dp.toPx()
            thumbEdgePaint.strokeWidth = 1.dp.toPx()
            drawIntoCanvas { canvas ->
                for (line in GRID_LINES) drawSphereLine(canvas.nativeCanvas, line, gridPaint)
                drawSphereLine(canvas.nativeCanvas, GRID_HORIZON, horizonPaint)
            }

            // Miniature degli scatti già fatti, disegnate in prospettiva nella loro posizione.
            if (thumbs.isNotEmpty()) {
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
                        canvas.nativeCanvas.drawBitmap(t.bmp, matrix, thumbPaint)
                        // Bordo sottile, per distinguere gli scatti vicini
                        for (k in 0 until 4) {
                            val j = (k + 1) % 4
                            canvas.nativeCanvas.drawLine(
                                dstPts[2 * k], dstPts[2 * k + 1],
                                dstPts[2 * j], dstPts[2 * j + 1],
                                thumbEdgePaint
                            )
                        }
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
                .clip(RoundedCornerShape(10.dp))
                .border(2.5f.dp, Color.White, RoundedCornerShape(10.dp))
        )

        // 3) Mirino, livella e bersagli (sopra l'anteprima)
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Durante la cucitura e il risultato non si vede: non spreco potenza a disegnarla.
            if (!guiding) return@Canvas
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

            val aim = if (stato == Stato.ACQUISIZIONE) targets.firstOrNull { it.id == aimTargetId } else null

            // Cerchi dei bersagli
            if (stato == Stato.ACQUISIZIONE) {
                // Zona in cui il prossimo cerchio si vede bene, senza finire sotto pulsanti e contatore.
                val margin = 24.dp.toPx()
                val safeTop = if (landscape) margin else 120.dp.toPx()
                val safeRight = if (landscape) w - 150.dp.toPx() else w - margin
                val safeBottom = if (landscape) h - margin else h - 200.dp.toPx()
                var aimVisible = false

                for (t in targets) {
                    val d = t.direction
                    val zc = d.dot(fwd)
                    if (zc <= 0.1f) continue
                    val sx = cx + d.dot(right) / zc * fx
                    val sy = cy - d.dot(upV) / zc * fx
                    if (sx < -40f || sx > w + 40f || sy < -40f || sy > h + 40f) continue
                    val c = Offset(sx, sy)

                    if (t.id in captured) {
                        // Scatto fatto: punto verde con la spunta. Il primo (l'orizzonte di partenza)
                        // è più grande, così resta sempre ben riconoscibile.
                        val rr = if (t.id == 0) 14.dp.toPx() else 10.dp.toPx()
                        drawCircle(color = AppGreen, radius = rr, center = c)
                        drawCircle(color = Color.White, radius = rr, center = c, style = Stroke(width = 2.dp.toPx()))
                        val check = Path().apply {
                            moveTo(sx - rr * 0.42f, sy + rr * 0.05f)
                            lineTo(sx - rr * 0.1f, sy + rr * 0.37f)
                            lineTo(sx + rr * 0.45f, sy - rr * 0.32f)
                        }
                        drawPath(
                            check, Color.White,
                            style = Stroke(width = rr * 0.26f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    } else if (t.id == aimTargetId) {
                        aimVisible = sx > margin && sx < safeRight && sy > safeTop && sy < safeBottom
                        drawCircle(color = AppGold, radius = 17.dp.toPx(), center = c)
                        drawCircle(
                            color = Color.White, radius = 17.dp.toPx(), center = c,
                            style = Stroke(width = 3.5f.dp.toPx())
                        )
                    } else {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.9f), radius = 10.dp.toPx(), center = c,
                            style = Stroke(width = 2.5f.dp.toPx())
                        )
                    }
                }

                // Freccia verso il prossimo cerchio, quando non è ben visibile sullo schermo
                if (aim != null && !aimVisible) {
                    val ax = aim.direction.dot(right)
                    val ay = -aim.direction.dot(upV)
                    val len = sqrt(ax * ax + ay * ay)
                    if (len > 0.001f) {
                        val ux = ax / len
                        val uy = ay / len
                        val base = minOf(w, h) * 0.36f
                        // Punto a distanza "along" dal centro e "side" di lato rispetto alla direzione
                        fun at(along: Float, side: Float) =
                            Offset(cx + ux * along - uy * side, cy + uy * along + ux * side)
                        val tip = at(base + 22.dp.toPx(), 0f)
                        val wingA = at(base - 8.dp.toPx(), -20.dp.toPx())
                        val notch = at(base, 0f)
                        val wingB = at(base - 8.dp.toPx(), 20.dp.toPx())
                        val arrow = Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo(wingA.x, wingA.y)
                            lineTo(notch.x, notch.y)
                            lineTo(wingB.x, wingB.y)
                            close()
                        }
                        drawPath(arrow, AppGold)
                        drawPath(arrow, Color.White, style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round))
                    }
                }
            }

            // Mirino e livella, sempre sopra ai cerchi
            if (guiding) {
                val ringR = 25.dp.toPx()
                // L'anello diventa arancio se sei sul cerchio giusto ma ti muovi troppo in fretta per scattare.
                val tooFast = aim != null && speedDeg > MAX_SPEED_DEG_S &&
                        angleBetweenDeg(fwd, aim.direction) < SNAP_DEG
                drawCircle(
                    color = if (tooFast) AppHint else Color.White,
                    radius = ringR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 4.dp.toPx())
                )
                if (holdProgress > 0f) {
                    drawArc(
                        color = AppGreen,
                        startAngle = -90f,
                        sweepAngle = 360f * holdProgress,
                        useCenter = false,
                        topLeft = Offset(cx - ringR, cy - ringR),
                        size = Size(ringR * 2f, ringR * 2f),
                        style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                val nh = sqrt(fwd.x * fwd.x + fwd.y * fwd.y)
                if (nh > 0.3f) {
                    val hr = (fwd.y * right.x - fwd.x * right.y) / nh
                    val hu = (fwd.y * upV.x - fwd.x * upV.y) / nh
                    val tiltAbs = abs(Math.toDegrees(atan2(hu.toDouble(), hr.toDouble())).toFloat())
                    val lvColor = levelColor(tiltAbs.roundToInt().toFloat())

                    // Le misure della livella seguono le dimensioni del rettangolo dell'anteprima.
                    val gap = 36.dp.toPx()
                    val len = rectW / 2f + 8.dp.toPx()
                    val leftA = Offset(cx - hr * gap, cy + hu * gap)
                    val leftB = Offset(cx - hr * len, cy + hu * len)
                    val rightA = Offset(cx + hr * gap, cy - hu * gap)
                    val rightB = Offset(cx + hr * len, cy - hu * len)
                    // Prima un contorno scuro, poi il colore: così si legge anche sul cielo chiaro.
                    val outline = AppNight.copy(alpha = 0.75f)
                    drawLine(outline, leftA, leftB, strokeWidth = 9.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(outline, rightA, rightB, strokeWidth = 9.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(lvColor, leftA, leftB, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(lvColor, rightA, rightB, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }

        if (guiding) {
            // Gradi di inclinazione, sotto il mirino
            LevelPill(
                tilt = { computeTiltDeg(screenMatrix(rotation, dispRot)) },
                modifier = Modifier.align(Alignment.Center).offset(y = 53.dp)
            )

            // Sfumatura scura dietro ai pulsanti
            val fade = listOf(AppNight.copy(alpha = 0f), AppNight.copy(alpha = 0.92f))
            if (landscape) {
                Box(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(200.dp)
                        .background(Brush.horizontalGradient(fade))
                )
            } else {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(230.dp)
                        .background(Brush.verticalGradient(fade))
                )
            }

            // Testi in alto: solo quelli che servono in quel momento
            Column(
                modifier = Modifier
                    .align(if (landscape && stato == Stato.ACQUISIZIONE) Alignment.TopStart else Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = if (landscape) 480.dp else 420.dp),
                horizontalAlignment =
                    if (landscape && stato == Stato.ACQUISIZIONE) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!tracker.isAvailable) {
                    InfoPill(
                        Lang.t(
                            "Questo telefono non ha il sensore di movimento necessario per scattare.",
                            "This phone lacks the motion sensor needed to shoot."
                        ),
                        color = AppRed
                    )
                }
                if (stato == Stato.PRONTO) {
                    InfoPill(
                        Lang.t("Inquadra l'orizzonte e premi", "Face the horizon and press"),
                        fontSize = 17.sp
                    )
                    if (calScale == null) {
                        InfoPill(
                            Lang.t(
                                "Prima sfera: la fotocamera si calibra da sola. Scegli un posto aperto, con edifici o alberi lontani e ben visibili (evita stanze e muri vicini).",
                                "First sphere: the camera calibrates itself. Choose an open place with distant, clearly visible buildings or trees (avoid rooms and nearby walls)."
                            ),
                            color = AppHint, fontSize = 13.sp
                        )
                    } else if (!landscape) {
                        InfoPill(
                            Lang.t("Consiglio: gira il telefono in orizzontale", "Tip: turn the phone sideways"),
                            color = AppHint, fontSize = 14.sp
                        )
                    }
                } else {
                    ShotCounter(done = captured.size, total = targets.size)
                    if (sensorStalled) {
                        InfoPill(
                            Lang.t(
                                "Sensore di movimento fermo: attendi, la cattura è in pausa.",
                                "Motion sensor stalled: wait, capture is paused."
                            ),
                            color = AppRed
                        )
                    } else if (jumpDeg > 0f) {
                        InfoPill(
                            Lang.t(
                                "Dopo la pausa l'orientamento è cambiato di ${jumpDeg.roundToInt()}°. " +
                                        "Se le miniature sembrano fuori posto, termina o annulla la sfera.",
                                "After the pause the orientation changed by ${jumpDeg.roundToInt()}°. " +
                                        "If the thumbnails look misplaced, finish or cancel the sphere."
                            ),
                            color = AppHint, fontSize = 14.sp
                        )
                    } else if (captured.isEmpty()) {
                        InfoPill(
                            Lang.t(
                                "Porta il mirino sul cerchio giallo e resta fermo",
                                "Bring the crosshair onto the yellow circle and hold still"
                            )
                        )
                    }
                }
            }

            // Pulsanti: in basso con il telefono in verticale, a destra in orizzontale
            val lastButton: @Composable () -> Unit = {
                val sphere = lastSphere
                if (sphere != null) {
                    LastSphereButton(
                        thumb = sphere.thumb,
                        description = Lang.t("Apri l'ultima sfera", "Open the last sphere"),
                        onClick = { openSphere(sphere.uri) }
                    )
                } else {
                    Spacer(Modifier.size(62.dp))
                }
            }
            val shutterButton: @Composable () -> Unit = {
                ShutterButton(
                    description = Lang.t("Inizia la sfera", "Start the sphere"),
                    onClick = { startSession() }
                )
            }
            val optionsButton: @Composable () -> Unit = {
                SideButton(
                    icon = AppIcon.SLIDERS,
                    description = Lang.t("Opzioni", "Options"),
                    onClick = { showOptions = true }
                )
            }
            val undoButton: @Composable () -> Unit = {
                SideButton(
                    icon = AppIcon.UNDO,
                    description = Lang.t("Rifai l'ultimo scatto", "Retake last shot"),
                    label = Lang.t("Rifai ultimo", "Retake last"),
                    enabled = captured.isNotEmpty(),
                    onClick = { undoLastShot() }
                )
            }
            val finishButton: @Composable () -> Unit = {
                FinishButton(
                    progress = if (targets.isEmpty()) 0f else captured.size.toFloat() / targets.size,
                    label = Lang.t("Termina", "Finish"),
                    enabled = captured.isNotEmpty(),
                    onClick = { startStitching() }
                )
            }
            val cancelButton: @Composable () -> Unit = {
                SideButton(
                    icon = AppIcon.CLOSE,
                    description = Lang.t("Annulla la sfera", "Cancel the sphere"),
                    label = Lang.t("Annulla", "Cancel"),
                    onClick = { showCancelDialog = true }
                )
            }
            val buttons = if (stato == Stato.PRONTO) listOf(lastButton, shutterButton, optionsButton)
            else listOf(undoButton, finishButton, cancelButton)

            if (landscape) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .safeDrawingPadding()
                        .padding(end = 16.dp)
                        .width(110.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (stato == Stato.PRONTO) 26.dp else 10.dp)
                ) {
                    for (b in buttons) b()
                }
                if (stato == Stato.PRONTO) {
                    ModeSwitch(
                        onTinyPlanet = { pickLauncher.launch("image/*") },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .safeDrawingPadding()
                            .padding(bottom = 12.dp)
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .safeDrawingPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (stato == Stato.PRONTO) {
                        ModeSwitch(onTinyPlanet = { pickLauncher.launch("image/*") })
                        Spacer(Modifier.height(24.dp))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        for (b in buttons) {
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) { b() }
                        }
                    }
                }
            }
        }

        if (stato == Stato.ELABORAZIONE) {
            ProcessingScreen(progress = { progress })
        }
        if (stato == Stato.RISULTATO) {
            ResultScreen(
                uri = resultUri,
                isError = resultIsError,
                report = resultText,
                shots = captured.size,
                landscape = landscape,
                onOpen = { openSphere(it) },
                onTinyPlanet = { tinyUri = it },
                onRetry = { findLastSession(context)?.let { startStitching(it) } },
                onNew = { resetToReady(deleteFiles = false) }
            )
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
            // "key": scegliendo un'altra sfera la schermata riparte da zero.
            key(tinyNow) {
                TinyPlanetScreen(
                    sourceUri = tinyNow,
                    onPickAnother = { pickLauncher.launch("image/*") },
                    onOpen = { openSphere(it) },
                    onClose = { tinyUri = null }
                )
            }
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
                techInfo = "FOV ${"%.1f".format(Locale.US, fov.horizontalDeg)}° x " +
                        "${"%.1f".format(Locale.US, fov.verticalDeg)}°" +
                        (if (fov.isFallback) Lang.t(" (di riserva)", " (fallback)") else "") + "\n" +
                        Lang.t("Calibrazione: ", "Calibration: ") +
                        (calScale?.let { "×${"%.3f".format(Locale.US, it)}" }
                            ?: Lang.t("non ancora fatta", "not done yet")) + "\n" +
                        Lang.t("Focale: ", "Focal length: ") +
                        "${"%.2f".format(Locale.US, fov.focalLengthMm)} mm · cam ${fov.cameraId}\n" +
                        Lang.t("Sensore: ", "Sensor: ") +
                        (if (tracker.isAvailable) tracker.sensorName
                        else Lang.t("non disponibile", "unavailable")),
                onShowTutorial = onShowTutorial,
                onClose = { showOptions = false }
            )
        }
    }
}

package org.myphotosphere.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.myphotosphere.app.ui.theme.AppHint
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppPanel
import org.myphotosphere.app.ui.theme.AppTextSoft
import kotlin.math.atan2
import kotlin.math.hypot

private const val TAG_TP = "Fotosfera"

private data class PlanetParams(
    val size: Float,
    val squash: Float,
    val rotation: Float,
    val inverted: Boolean
)

private val SIZE_RANGE = 0.25f..0.9f

// Riporta un angolo tra -180 e 180 gradi.
private fun wrapDeg(a: Float): Float {
    var x = a
    while (x > 180f) x -= 360f
    while (x < -180f) x += 360f
    return x
}

@Composable
fun TinyPlanetScreen(
    sourceUri: Uri,
    onPickAnother: () -> Unit,
    onOpen: (Uri) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var srcLow by remember { mutableStateOf<EquirectSource?>(null) }
    var srcHigh by remember { mutableStateOf<EquirectSource?>(null) }
    var failed by remember { mutableStateOf(false) }
    var planetSize by remember { mutableFloatStateOf(0.45f) }
    var squash by remember { mutableFloatStateOf(0f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var inverted by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var savedUri by remember { mutableStateOf<Uri?>(null) }

    // Carica prima una versione piccola (veloce) e poi una più grande (anteprima nitida).
    LaunchedEffect(sourceUri) {
        val low = withContext(Dispatchers.IO) {
            try {
                TinyPlanet.loadSource(context, sourceUri, 1024)
            } catch (e: Throwable) {
                Log.w(TAG_TP, "Sfera non caricata", e)
                null
            }
        }
        if (low == null) {
            failed = true
            return@LaunchedEffect
        }
        srcLow = low
        srcHigh = withContext(Dispatchers.IO) {
            try {
                TinyPlanet.loadSource(context, sourceUri, 2048)
            } catch (e: Throwable) {
                null
            }
        }
    }

    // Anteprima "live": ripete sempre il calcolo con gli ultimi valori dei cursori.
    // Durante il movimento usa la versione veloce; da fermo, dopo un attimo, quella nitida.
    LaunchedEffect(srcLow) {
        val low = srcLow ?: return@LaunchedEffect
        var last: PlanetParams? = null
        var sharpDone = false
        var idle = 0
        while (isActive) {
            val p = PlanetParams(planetSize, squash, rotation, inverted)
            if (p != last) {
                preview = withContext(Dispatchers.Default) {
                    TinyPlanet.render(low, 560, p.size, p.squash, p.rotation, p.inverted)
                }
                last = p
                sharpDone = false
                idle = 0
            } else if (!sharpDone) {
                idle++
                if (idle >= 8) {
                    val sharp = srcHigh ?: low
                    preview = withContext(Dispatchers.Default) {
                        TinyPlanet.render(sharp, 900, p.size, p.squash, p.rotation, p.inverted)
                    }
                    sharpDone = true
                }
            }
            delay(16)
        }
    }

    fun save() {
        saving = true
        savedUri = null
        message = ""
        val p = PlanetParams(planetSize, squash, rotation, inverted)
        scope.launch {
            withContext(Dispatchers.Default) {
                try {
                    // Sfera alla massima risoluzione possibile.
                    val big = try {
                        TinyPlanet.loadSource(context, sourceUri, 8192)
                    } catch (e: OutOfMemoryError) {
                        null
                    } ?: TinyPlanet.loadSource(context, sourceUri, 4096)
                    if (big == null) {
                        message = Lang.t("Impossibile leggere la sfera.", "Could not read the sphere.")
                    } else {
                        val bmp = TinyPlanet.render(big, 3000, p.size, p.squash, p.rotation, p.inverted)
                        val uri = PhotosphereWriter.saveBitmapJpeg(context, bmp, "PLANET", 92)
                        bmp.recycle()
                        savedUri = uri
                        message = Lang.t(
                            "Salvato in ${PhotosphereWriter.GALLERY_DIR}",
                            "Saved to ${PhotosphereWriter.GALLERY_DIR}"
                        )
                    }
                } catch (e: Throwable) {
                    Log.e(TAG_TP, "Salvataggio del pianeta fallito", e)
                    message = Lang.t("Errore: ${e.message}", "Error: ${e.message}")
                }
            }
            saving = false
        }
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Titolo con la freccia per tornare indietro.
    @Composable
    fun Header() {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            SideButton(
                icon = AppIcon.BACK,
                description = Lang.t("Indietro", "Back"),
                onClick = onClose,
                size = 50.dp
            )
            Spacer(Modifier.width(14.dp))
            Text("Tiny Planet", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
    }

    // Il pianeta (quadrato). Si può toccare: un dito lo gira, due dita lo ingrandiscono o lo girano.
    @Composable
    fun PlanetPicture(mod: Modifier) {
        val p = preview
        Box(
            contentAlignment = Alignment.Center,
            modifier = mod
                .clip(RoundedCornerShape(28.dp))
                .background(AppPanel)
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, twist ->
                        planetSize = (planetSize * zoom).coerceIn(SIZE_RANGE)
                        var clockwise = twist
                        if (twist == 0f && zoom == 1f) {
                            // Un dito solo: conta quanto si è spostato intorno al centro del pianeta.
                            val cx = this.size.width / 2f
                            val cy = this.size.height / 2f
                            val nx = centroid.x - cx
                            val ny = centroid.y - cy
                            val ox = nx - pan.x
                            val oy = ny - pan.y
                            val minR = this.size.width * 0.08f
                            if (hypot(nx, ny) > minR && hypot(ox, oy) > minR) {
                                clockwise = wrapDeg(
                                    Math.toDegrees((atan2(ny, nx) - atan2(oy, ox)).toDouble()).toFloat()
                                )
                            }
                        }
                        // Nel pianeta con la terra al centro la rotazione cresce in senso antiorario.
                        rotation = wrapDeg(if (inverted) rotation + clockwise else rotation - clockwise)
                    }
                }
        ) {
            if (p != null) {
                Image(
                    bitmap = remember(p) { p.asImageBitmap() },
                    contentDescription = Lang.t("Anteprima del pianeta", "Planet preview"),
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(Lang.t("Caricamento…", "Loading…"), color = AppTextSoft, fontSize = 16.sp)
            }
        }
    }

    @Composable
    fun PlanetSlider(name: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
        Text(
            name,
            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth()
        )
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }

    @Composable
    fun Controls() {
        ChoiceSwitch(
            options = listOf(
                Lang.t("Terra al centro", "Ground inside"),
                Lang.t("Cielo al centro", "Sky inside")
            ),
            selected = if (inverted) 1 else 0,
            onSelect = { inverted = it == 1 }
        )
        Spacer(Modifier.height(14.dp))
        PlanetSlider(Lang.t("Dimensione", "Size"), planetSize, SIZE_RANGE) { planetSize = it }
        PlanetSlider(Lang.t("Rotazione", "Rotation"), rotation, -180f..180f) { rotation = it }
        PlanetSlider(Lang.t("Compressione esterna", "Outer compression"), squash, 0f..1f) { squash = it }
    }

    // Esito e pulsanti, sempre visibili in basso.
    @Composable
    fun SaveArea() {
        val done = savedUri
        if (message.isNotEmpty()) {
            Text(
                message,
                color = if (done != null) AppTextSoft else AppHint,
                fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (done != null) {
                SecondaryButton(
                    Lang.t("Guarda", "View"),
                    onClick = { onOpen(done) },
                    modifier = Modifier.weight(1f)
                )
            }
            PrimaryButton(
                if (saving) Lang.t("Salvataggio…", "Saving…") else Lang.t("Salva", "Save"),
                onClick = { save() },
                modifier = Modifier.weight(1f),
                enabled = !saving && srcLow != null
            )
        }
    }

    val frame = Modifier.fillMaxSize().background(AppNight).blockTouches().safeDrawingPadding()

    if (failed) {
        Column(modifier = frame.padding(16.dp)) {
            Header()
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    Lang.t("Questa immagine non va bene", "This image will not work"),
                    color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    Lang.t(
                        "Serve una sfera completa, con proporzioni 2:1. Le sfere parziali vengono ritagliate e non bastano.",
                        "A full sphere with 2:1 proportions is needed. Partial spheres are cropped, so they are not enough."
                    ),
                    color = AppHint, fontSize = 16.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                PrimaryButton(
                    Lang.t("Scegli un'altra sfera", "Choose another sphere"),
                    onClick = onPickAnother,
                    modifier = Modifier.widthIn(max = 420.dp)
                )
            }
        }
    } else if (landscape) {
        // Orizzontale: pianeta a sinistra (quadrato, alto quanto lo schermo), comandi a destra.
        Row(
            modifier = frame.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            PlanetPicture(Modifier.fillMaxHeight().aspectRatio(1f))
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Header()
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) { Controls() }
                SaveArea()
            }
        }
    } else {
        Column(modifier = frame.padding(16.dp)) {
            Header()
            Spacer(Modifier.height(14.dp))
            PlanetPicture(Modifier.fillMaxWidth().aspectRatio(1f))
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) { Controls() }
            SaveArea()
        }
    }
}

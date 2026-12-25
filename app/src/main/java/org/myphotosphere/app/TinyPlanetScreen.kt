package org.myphotosphere.app

import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG_TP = "Fotosfera"

private data class PlanetParams(
    val size: Float,
    val squash: Float,
    val rotation: Float,
    val inverted: Boolean
)

@Composable
fun TinyPlanetScreen(sourceUri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var srcLow by remember { mutableStateOf<EquirectSource?>(null) }
    var srcHigh by remember { mutableStateOf<EquirectSource?>(null) }
    var failed by remember { mutableStateOf(false) }
    var size by remember { mutableFloatStateOf(0.45f) }
    var squash by remember { mutableFloatStateOf(0f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var inverted by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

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
            val p = PlanetParams(size, squash, rotation, inverted)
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

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Il pianeta (quadrato). In verticale occupa tutta la larghezza, in orizzontale tutta l'altezza.
    @Composable
    fun PlanetPicture(mod: Modifier) {
        val p = preview
        if (p != null) {
            Image(bitmap = p.asImageBitmap(), contentDescription = null, modifier = mod)
        } else {
            Box(modifier = mod, contentAlignment = Alignment.Center) {
                Text(Lang.t("Caricamento…", "Loading…"), color = Color.White)
            }
        }
    }

    // Cursori, interruttore, pulsanti e messaggi.
    @Composable
    fun Controls() {
        Text(Lang.t("Dimensione del pianeta", "Planet size"), color = Color.White, fontSize = 14.sp)
        Slider(value = size, onValueChange = { size = it }, valueRange = 0.25f..0.9f)

        Text(Lang.t("Compressione esterna", "Outer compression"), color = Color.White, fontSize = 14.sp)
        Slider(value = squash, onValueChange = { squash = it }, valueRange = 0f..1f)

        Text(Lang.t("Rotazione", "Rotation"), color = Color.White, fontSize = 14.sp)
        Slider(value = rotation, onValueChange = { rotation = it }, valueRange = -180f..180f)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = inverted, onCheckedChange = { inverted = it })
            Spacer(Modifier.width(12.dp))
            Text(
                Lang.t("Pianeta invertito (cielo al centro)", "Inverted planet (sky in the center)"),
                color = Color.White, fontSize = 14.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = onClose) { Text(Lang.t("Indietro", "Back")) }
            Button(
                enabled = !saving && srcLow != null,
                onClick = {
                    saving = true
                    message = Lang.t("Salvataggio in corso…", "Saving…")
                    val sz = size
                    val sq = squash
                    val rot = rotation
                    val inv = inverted
                    scope.launch {
                        val result = withContext(Dispatchers.Default) {
                            try {
                                // Sfera alla massima risoluzione possibile.
                                val big = try {
                                    TinyPlanet.loadSource(context, sourceUri, 8192)
                                } catch (e: OutOfMemoryError) {
                                    null
                                } ?: TinyPlanet.loadSource(context, sourceUri, 4096)
                                if (big == null) {
                                    Lang.t("Impossibile leggere la sfera.", "Could not read the sphere.")
                                } else {
                                    val bmp = TinyPlanet.render(big, 3000, sz, sq, rot, inv)
                                    PhotosphereWriter.saveBitmapJpeg(context, bmp, "PLANET", 92)
                                    bmp.recycle()
                                    Lang.t(
                                        "Salvato in ${PhotosphereWriter.GALLERY_DIR}",
                                        "Saved to ${PhotosphereWriter.GALLERY_DIR}"
                                    )
                                }
                            } catch (e: Throwable) {
                                Log.e(TAG_TP, "Salvataggio del pianeta fallito", e)
                                Lang.t("Errore: ${e.message}", "Error: ${e.message}")
                            }
                        }
                        message = result
                        saving = false
                    }
                }
            ) { Text(Lang.t("Salva", "Save")) }
        }
        if (message.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, textAlign = TextAlign.Center
            )
        }
    }

    val frame = Modifier
        .fillMaxSize()
        .background(Color(0xFF101010))
        .statusBarsPadding()
        .navigationBarsPadding()

    if (failed) {
        Column(
            modifier = frame.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Tiny Planet", color = Color.White, fontSize = 22.sp)
            Spacer(Modifier.height(12.dp))
            Text(
                Lang.t(
                    "Serve una sfera completa con proporzioni 2:1 (come quelle create da questa app).",
                    "A full sphere with 2:1 proportions is needed (like the ones created by this app)."
                ),
                color = Color(0xFFFFC107), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onClose) { Text(Lang.t("Indietro", "Back")) }
        }
    } else if (landscape) {
        // Orizzontale: pianeta a sinistra (quadrato, alto quanto lo schermo), comandi a destra.
        Row(
            modifier = frame.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlanetPicture(Modifier.fillMaxHeight().aspectRatio(1f))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Tiny Planet", color = Color.White, fontSize = 20.sp)
                Spacer(Modifier.height(8.dp))
                Controls()
            }
        }
    } else {
        Column(
            modifier = frame
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Tiny Planet", color = Color.White, fontSize = 22.sp)
            Spacer(Modifier.height(12.dp))
            PlanetPicture(Modifier.fillMaxWidth().aspectRatio(1f))
            Spacer(Modifier.height(12.dp))
            Controls()
        }
    }
}
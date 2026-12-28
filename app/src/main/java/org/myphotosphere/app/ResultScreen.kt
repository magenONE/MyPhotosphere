package org.myphotosphere.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.myphotosphere.app.ui.theme.AppAqua
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppPanel
import org.myphotosphere.app.ui.theme.AppTextSoft
import kotlin.math.roundToInt

// ---------- Attesa durante la cucitura ----------
@Composable
fun ProcessingScreen(progress: () -> Float) {
    val p = progress().coerceIn(0f, 1f)
    val phase = when {
        p < 0.45f -> Lang.t("Allineo gli scatti", "Aligning the shots")
        p < 0.95f -> Lang.t("Unisco le foto", "Joining the photos")
        else -> Lang.t("Salvo la sfera", "Saving the sphere")
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppNight)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(180.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val sw = 10.dp.toPx()
                val side = this.size.width - sw
                drawCircle(
                    color = Color.White.copy(alpha = 0.15f),
                    radius = side / 2f,
                    style = Stroke(width = sw)
                )
                drawArc(
                    color = AppAqua,
                    startAngle = -90f,
                    sweepAngle = 360f * p,
                    useCenter = false,
                    topLeft = Offset(sw / 2f, sw / 2f),
                    size = Size(side, side),
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
            }
            Text(
                "${(p * 100).roundToInt()}%",
                color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            phase,
            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            Lang.t(
                "Può volerci fino a un paio di minuti. Tieni l'app aperta.",
                "It can take up to a couple of minutes. Keep the app open."
            ),
            color = AppTextSoft, fontSize = 16.sp, textAlign = TextAlign.Center
        )
    }
}

// Versione ridotta della sfera, per mostrarla senza caricare in memoria l'immagine intera.
private fun loadPreview(context: Context, uri: Uri): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        Log.w("Fotosfera", "Anteprima della sfera non caricata", e)
        null
    }
}

// L'immagine della sfera, distesa. Toccandola si apre nell'app Foto.
@Composable
private fun SpherePreview(uri: Uri, onOpen: () -> Unit) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        bitmap = withContext(Dispatchers.IO) { loadPreview(context, uri) }
    }
    val bmp = bitmap
    // Le sfere parziali sono ritagliate: seguo le proporzioni vere dell'immagine.
    val ratio = if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height else 2f
    val shape =
        if (ratio >= 1.2f) Modifier.fillMaxWidth().aspectRatio(ratio)
        else Modifier.height(300.dp).aspectRatio(ratio)
    Box(modifier = shape.background(AppPanel)) {
        if (bmp != null) {
            Image(
                bitmap = remember(bmp) { bmp.asImageBitmap() },
                contentDescription = Lang.t("Guarda la sfera", "View the sphere"),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clickable(role = Role.Button, onClick = onOpen)
            )
        }
        Text(
            "360°",
            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
                .background(AppNight.copy(alpha = 0.85f), RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun ResultTitle(isError: Boolean, shots: Int) {
    Text(
        if (isError) Lang.t("Sfera non riuscita", "Sphere failed")
        else Lang.t("Sfera pronta", "Sphere ready"),
        color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(4.dp))
    Text(
        when {
            isError -> Lang.t(
                "Gli scatti sono ancora nel telefono: puoi riprovare senza rifare le foto.",
                "The shots are still on the phone: you can try again without retaking the photos."
            )
            shots > 1 -> Lang.t(
                "$shots foto unite e salvate in ${PhotosphereWriter.GALLERY_DIR}.",
                "$shots photos joined and saved to ${PhotosphereWriter.GALLERY_DIR}."
            )
            else -> Lang.t(
                "Salvata in ${PhotosphereWriter.GALLERY_DIR}.",
                "Saved to ${PhotosphereWriter.GALLERY_DIR}."
            )
        },
        color = AppTextSoft, fontSize = 16.sp
    )
}

// ---------- Risultato ----------
@Composable
fun ResultScreen(
    uri: Uri?,
    isError: Boolean,
    report: String,
    shots: Int,
    landscape: Boolean,
    onOpen: (Uri) -> Unit,
    onTinyPlanet: (Uri) -> Unit,
    onRetry: () -> Unit,
    onNew: () -> Unit
) {
    var showDetails by remember { mutableStateOf(false) }

    val actions: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isError) {
                PrimaryButton(Lang.t("Riprova", "Try again"), onClick = onRetry)
            } else if (uri != null) {
                PrimaryButton(Lang.t("Guarda la sfera", "View the sphere"), onClick = { onOpen(uri) })
                SecondaryButton(
                    Lang.t("Crea un Tiny Planet", "Create a Tiny Planet"),
                    onClick = { onTinyPlanet(uri) }
                )
            }
        }
    }
    val details: @Composable () -> Unit = {
        val open = showDetails || isError
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            if (!isError) {
                TextButton(onClick = { showDetails = !showDetails }) {
                    Text(
                        if (open) Lang.t("Nascondi dettagli tecnici", "Hide technical details")
                        else Lang.t("Dettagli tecnici", "Technical details"),
                        color = AppTextSoft, fontSize = 15.sp
                    )
                }
            }
            if (open) {
                // Tenendo premuto si può selezionare e copiare il testo.
                SelectionContainer {
                    Text(report, color = AppTextSoft, fontSize = 14.sp)
                }
            }
        }
    }

    if (landscape) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(AppNight)
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (uri != null) {
                Box(modifier = Modifier.weight(1.3f), contentAlignment = Alignment.Center) {
                    SpherePreview(uri, onOpen = { onOpen(uri) })
                }
            }
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                ResultTitle(isError, shots)
                Spacer(Modifier.height(16.dp))
                actions()
                Spacer(Modifier.height(10.dp))
                SecondaryButton(Lang.t("Nuova sfera", "New sphere"), onClick = onNew)
                details()
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize().background(AppNight).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 24.dp)
                ) { ResultTitle(isError, shots) }
                if (uri != null) {
                    SpherePreview(uri, onOpen = { onOpen(uri) })
                    Spacer(Modifier.height(24.dp))
                }
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    actions()
                    Spacer(Modifier.height(8.dp))
                    details()
                    Spacer(Modifier.height(16.dp))
                }
            }
            ShutterButton(description = Lang.t("Nuova sfera", "New sphere"), onClick = onNew)
            Text(
                Lang.t("Nuova sfera", "New sphere"),
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
            )
        }
    }
}

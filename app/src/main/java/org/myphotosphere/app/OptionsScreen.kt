package org.myphotosphere.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun LanguageRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onSelect() }.padding(vertical = 2.dp)
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, fontSize = 16.sp)
    }
}

@Composable
fun OptionsScreen(
    delayMs: Int,
    onDelayChange: (Int) -> Unit,
    canReprocess: Boolean,
    onReprocess: () -> Unit,
    onDeleteSession: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Options.languageMode(context)) }
    var keep by remember { mutableStateOf(Options.keepPartials(context)) }
    var saveLoc by remember { mutableStateOf(Options.saveLocation(context) && Gps.hasPermission(context)) }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result.values.any { it }
        saveLoc = ok
        Options.saveSaveLocation(context, ok)
        if (ok) Gps.refresh(context)
    }
    var hidden by remember { mutableStateOf(NoMedia.isActive(context)) }
    var hideMsg by remember { mutableStateOf("") }

    // Selettore di cartelle di Android: serve una sola volta, per poter creare il .nomedia.
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val ok = NoMedia.saveTree(context, uri)
            hidden = NoMedia.isActive(context)
            hideMsg = when {
                !ok -> Lang.t(
                    "Hai scelto una cartella diversa: scegli proprio la cartella Partials.",
                    "You picked a different folder: please pick the Partials folder itself."
                )
                hidden -> Lang.t("Fatto: le parziali ora sono nascoste.", "Done: the partial photos are now hidden.")
                else -> Lang.t(
                    "Cartella salvata, ma il file .nomedia non risulta creato.",
                    "Folder saved, but the .nomedia file could not be created."
                )
            }
        }
    }

    fun selectLanguage(m: String) {
        mode = m
        Options.saveLanguageMode(context, m)
        Lang.setMode(m)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101010))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(Lang.t("Opzioni", "Options"), color = Color.White, fontSize = 24.sp)
        Spacer(Modifier.height(20.dp))

        Text(Lang.t("Lingua", "Language"), color = Color.White, fontSize = 18.sp)
        LanguageRow(
            Lang.t("Lingua del sistema", "System language"),
            mode == Options.LANG_SYSTEM
        ) { selectLanguage(Options.LANG_SYSTEM) }
        LanguageRow("Italiano", mode == Options.LANG_IT) { selectLanguage(Options.LANG_IT) }
        LanguageRow("English", mode == Options.LANG_EN) { selectLanguage(Options.LANG_EN) }

        Spacer(Modifier.height(24.dp))
        Text(Lang.t("Posizione", "Location"), color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = saveLoc, onCheckedChange = { on ->
                if (!on) {
                    saveLoc = false
                    Options.saveSaveLocation(context, false)
                } else if (Gps.hasPermission(context)) {
                    saveLoc = true
                    Options.saveSaveLocation(context, true)
                    Gps.refresh(context)
                } else {
                    locationLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            })
            Spacer(Modifier.width(12.dp))
            Text(
                Lang.t("Salva la posizione nella sfera", "Save the location in the sphere"),
                color = Color.White, fontSize = 16.sp
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Scrive le coordinate del punto in cui inizi lo scatto nei dati della foto (EXIF), così Google Foto la mostra sulla mappa. " +
                        "Attenzione: se condividi il file, condividi anche la posizione. Resta tutto sul telefono.",
                "Writes the coordinates of where you start shooting into the photo data (EXIF), so Google Photos can show it on the map. " +
                        "Note: if you share the file you also share the location. Everything stays on the phone."
            ),
            color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp
        )

        Spacer(Modifier.height(24.dp))
        Text(Lang.t("Foto parziali", "Partial photos"), color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = keep, onCheckedChange = {
                keep = it
                Options.saveKeepPartials(context, it)
            })
            Spacer(Modifier.width(12.dp))
            Text(
                Lang.t("Conserva le foto parziali", "Keep the partial photos"),
                color = Color.White, fontSize = 16.sp
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Se attivo, dopo la cucitura le foto parziali vengono copiate in " +
                        "${PhotosphereWriter.GALLERY_DIR}/Partials. Se disattivo, vengono cancellate " +
                        "(e 'Rielabora l'ultima sessione' non è più disponibile).",
                "When on, after stitching the partial photos are copied to " +
                        "${PhotosphereWriter.GALLERY_DIR}/Partials. When off, they are deleted " +
                        "(and 'Reprocess last session' is no longer available)."
            ),
            color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp
        )

        Spacer(Modifier.height(16.dp))
        Text(
            if (hidden) Lang.t("Stato: nascoste dalla galleria ✓", "Status: hidden from the gallery ✓")
            else Lang.t("Stato: NON nascoste dalla galleria", "Status: NOT hidden from the gallery"),
            color = if (hidden) Color(0xFF4CAF50) else Color(0xFFFFC107),
            fontSize = 14.sp
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            NoMedia.prepareFolder()
            hideMsg = ""
            treeLauncher.launch(NoMedia.initialPickerUri())
        }) {
            Text(Lang.t("Nascondi le parziali dalla galleria…", "Hide the partial photos from the gallery…"))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Serve un permesso una tantum: nel selettore che si apre, controlla di essere nella cartella " +
                        "DCIM/MyPhotosphere/Partials e premi 'Usa questa cartella'.",
                "A one-time permission is needed: in the picker that opens, check that you are in the " +
                        "DCIM/MyPhotosphere/Partials folder and press 'Use this folder'."
            ),
            color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp
        )
        if (hideMsg.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(hideMsg, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
        }

        Spacer(Modifier.height(24.dp))
        Text(Lang.t("Ritardo dei cerchi", "Circle delay"), color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$delayMs ms", color = Color.White, fontSize = 16.sp)
            Button(onClick = { onDelayChange((delayMs - 10).coerceAtLeast(0)) }) { Text("−10") }
            Button(onClick = { onDelayChange((delayMs + 10).coerceAtMost(Calibration.MAX_DELAY_MS)) }) { Text("+10") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Compensa il ritardo dell'anteprima: se i cerchi restano indietro rispetto all'immagine, aumenta.",
                "Compensates the preview delay: if the circles lag behind the image, increase it."
            ),
            color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp
        )

        Spacer(Modifier.height(24.dp))
        Text(Lang.t("Strumenti", "Tools"), color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Button(enabled = canReprocess, onClick = onReprocess) {
            Text(Lang.t("Rielabora l'ultima sessione", "Reprocess last session"))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Rifà la cucitura con gli ultimi scatti conservati. Utile per provare le modifiche " +
                        "senza rifare le foto. Disponibile solo se le foto parziali sono conservate.",
                "Redoes the stitching with the latest kept shots. Useful to test changes without " +
                        "retaking the photos. Only available when the partial photos are kept."
            ),
            color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp
        )
        Spacer(Modifier.height(16.dp))
        Button(enabled = canReprocess, onClick = onDeleteSession) {
            Text(Lang.t("Elimina la sessione salvata nell'app", "Delete the session saved in the app"))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            Lang.t(
                "Libera spazio cancellando la copia privata degli ultimi scatti. Le foto parziali " +
                        "in DCIM non vengono toccate, ma non potrai più rielaborare quella sessione.",
                "Frees up space by deleting the private copy of the latest shots. The partial photos " +
                        "in DCIM are not touched, but you will no longer be able to reprocess that session."
            ),
            color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp
        )

        Spacer(Modifier.height(28.dp))
        Button(onClick = onClose) { Text(Lang.t("Chiudi", "Close")) }

        Spacer(Modifier.height(32.dp))
        Text(
            Lang.t(
                "Fatta da magen1 per i buoni vecchi fotografi di photosphere.",
                "Made by magen1 for the good old photosphere photographers."
            ),
            color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "MyPhotosphere 1.0 · © 2026 magen1 · " +
                    Lang.t(
                        "Software libero, licenza GNU GPL v3 o successiva. Chi la ridistribuisce, anche modificata, deve mantenere questa dicitura e rendere disponibile il codice sorgente.",
                        "Free software, GNU GPL v3 or later. Anyone who redistributes it, even modified, must keep this notice and make the source code available."
                    ),
            color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp
        )
        Spacer(Modifier.height(16.dp))
    }
}
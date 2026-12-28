package org.myphotosphere.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.myphotosphere.app.ui.theme.AppAqua
import org.myphotosphere.app.ui.theme.AppHint
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppOnAqua
import org.myphotosphere.app.ui.theme.AppPanel
import org.myphotosphere.app.ui.theme.AppPanelHigh
import org.myphotosphere.app.ui.theme.AppTextSoft

// ---------- Pezzi della schermata ----------

// Gruppo di opzioni: titolo e righe in un blocco arrotondato.
@Composable
private fun OptionGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        color = AppAqua, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content
    )
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun RowTexts(name: String, info: String, modifier: Modifier = Modifier, infoColor: Color = AppTextSoft) {
    Column(modifier = modifier) {
        Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(info, color = infoColor, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SwitchRow(name: String, info: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(AppPanel)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        RowTexts(name, info, Modifier.weight(1f))
        Spacer(Modifier.width(14.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ActionRow(
    name: String,
    info: String,
    enabled: Boolean = true,
    infoColor: Color = AppTextSoft,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(AppPanel)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .alpha(if (enabled) 1f else 0.45f)
    ) {
        RowTexts(name, info, Modifier.weight(1f), infoColor)
        Spacer(Modifier.width(14.dp))
        AppIconView(AppIcon.CHEVRON, size = 22.dp, color = AppTextSoft)
    }
}

@Composable
private fun RowScope.LanguageItem(label: String, selected: Boolean, onSelect: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(24.dp))
            .background(if (selected) AppAqua else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 48.dp)
    ) {
        Text(
            label,
            color = if (selected) AppOnAqua else Color.White,
            fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1
        )
    }
}

@Composable
private fun StepButton(sign: String, description: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppPanelHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
    ) {
        Text(sign, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

private fun appVersion(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
} catch (e: Exception) {
    ""
}

// ---------- Schermata ----------
@Composable
fun OptionsScreen(
    delayMs: Int,
    onDelayChange: (Int) -> Unit,
    canReprocess: Boolean,
    onReprocess: () -> Unit,
    onDeleteSession: () -> Unit,
    techInfo: String,
    onShowTutorial: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Options.languageMode(context)) }
    var keep by remember { mutableStateOf(Options.keepPartials(context)) }
    var sounds by remember { mutableStateOf(Options.shotSounds(context)) }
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
    var showHideDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showTrouble by remember { mutableStateOf(false) }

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
                hidden -> ""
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

    fun changeLocation(on: Boolean) {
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
    }

    Box(
        modifier = Modifier.fillMaxSize().background(AppNight).blockTouches().safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            SideButton(
                icon = AppIcon.BACK,
                description = Lang.t("Indietro", "Back"),
                onClick = onClose,
                size = 50.dp
            )
            Text(
                Lang.t("Opzioni", "Options"),
                color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 20.dp)
            )

            OptionGroup(Lang.t("Scatto", "Shooting")) {
                SwitchRow(
                    Lang.t("Suono dopo ogni scatto", "Sound after each shot"),
                    Lang.t(
                        "Un bip se è riuscito, due bassi se va rifatto. Segue il volume dei contenuti multimediali.",
                        "One beep if it is good, two low ones if it must be redone. It follows the media volume."
                    ),
                    checked = sounds
                ) {
                    sounds = it
                    Options.saveShotSounds(context, it)
                }
            }

            OptionGroup(Lang.t("Salvataggio", "Saving")) {
                SwitchRow(
                    Lang.t("Salva la posizione", "Save the location"),
                    Lang.t(
                        "Google Foto mostra la sfera sulla mappa. Se condividi il file, condividi anche il luogo.",
                        "Google Photos shows the sphere on the map. If you share the file, you also share the place."
                    ),
                    checked = saveLoc
                ) { changeLocation(it) }
                SwitchRow(
                    Lang.t("Conserva le foto parziali", "Keep the partial photos"),
                    Lang.t(
                        "Vengono copiate in ${PhotosphereWriter.GALLERY_DIR}/Partials e permettono di rielaborare la sfera.",
                        "They are copied to ${PhotosphereWriter.GALLERY_DIR}/Partials and let you reprocess the sphere."
                    ),
                    checked = keep
                ) {
                    keep = it
                    Options.saveKeepPartials(context, it)
                }
                ActionRow(
                    Lang.t("Nascondi le parziali", "Hide the partial photos"),
                    when {
                        hideMsg.isNotEmpty() -> hideMsg
                        hidden -> Lang.t("Ora non compaiono nella galleria", "They do not appear in the gallery now")
                        else -> Lang.t("Ora compaiono nella galleria", "They appear in the gallery now")
                    },
                    infoColor = if (hidden && hideMsg.isEmpty()) AppTextSoft else AppHint
                ) { showHideDialog = true }
            }

            OptionGroup(Lang.t("Aiuto", "Help")) {
                ActionRow(
                    Lang.t("Rivedi il tutorial", "Watch the tutorial again"),
                    Lang.t("Il gesto giusto e i consigli", "The right movement and some tips"),
                    onClick = onShowTutorial
                )
            }

            OptionGroup(Lang.t("Ultima sessione", "Last session")) {
                ActionRow(
                    Lang.t("Rielabora", "Reprocess"),
                    if (canReprocess) Lang.t("Rifà la cucitura con gli stessi scatti", "Stitches the same shots again")
                    else Lang.t("Nessuna sessione conservata", "No session kept"),
                    enabled = canReprocess,
                    onClick = onReprocess
                )
                ActionRow(
                    Lang.t("Elimina", "Delete"),
                    Lang.t("Libera spazio nel telefono", "Frees up space on the phone"),
                    enabled = canReprocess
                ) { showDeleteDialog = true }
            }

            Text(
                Lang.t("Lingua", "Language"),
                color = AppAqua, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AppPanel, RoundedCornerShape(28.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LanguageItem(Lang.t("Sistema", "System"), mode == Options.LANG_SYSTEM) {
                    selectLanguage(Options.LANG_SYSTEM)
                }
                LanguageItem("Italiano", mode == Options.LANG_IT) { selectLanguage(Options.LANG_IT) }
                LanguageItem("English", mode == Options.LANG_EN) { selectLanguage(Options.LANG_EN) }
            }
            Spacer(Modifier.height(24.dp))

            // Impostazioni da toccare solo se qualcosa non va: chiuse finché non servono.
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(AppPanel)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { showTrouble = !showTrouble }
                        .padding(horizontal = 18.dp, vertical = 18.dp)
                ) {
                    Text(
                        Lang.t("Risoluzione problemi", "Troubleshooting"),
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (showTrouble) Lang.t("Chiudi", "Close") else Lang.t("Apri", "Open"),
                        color = AppTextSoft, fontSize = 14.sp
                    )
                }
                if (showTrouble) {
                    Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                Lang.t("Ritardo dei cerchi", "Circle delay"),
                                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            StepButton("−", Lang.t("Diminuisci", "Decrease")) { onDelayChange(delayMs - 10) }
                            Text(
                                "$delayMs ms",
                                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(min = 72.dp)
                            )
                            StepButton("+", Lang.t("Aumenta", "Increase")) { onDelayChange(delayMs + 10) }
                        }
                        Text(
                            Lang.t(
                                "Di solito non serve toccarlo. Aumentalo solo se i cerchi restano indietro rispetto all'immagine.",
                                "Usually there is no need to touch it. Increase it only if the circles lag behind the image."
                            ),
                            color = AppHint, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)
                        )
                        if (delayMs != Calibration.DEFAULT_DELAY_MS) {
                            TextButton(onClick = { onDelayChange(Calibration.DEFAULT_DELAY_MS) }) {
                                Text(
                                    Lang.t(
                                        "Torna a ${Calibration.DEFAULT_DELAY_MS} ms",
                                        "Back to ${Calibration.DEFAULT_DELAY_MS} ms"
                                    )
                                )
                            }
                        }
                        Text(
                            Lang.t("Dati tecnici", "Technical data"),
                            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 18.dp)
                        )
                        SelectionContainer {
                            Text(
                                techInfo,
                                color = AppTextSoft, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(30.dp))
            Text(
                Lang.t(
                    "Fatta da magen1 per i buoni vecchi fotografi di photosphere.",
                    "Made by magen1 for the good old photosphere photographers."
                ),
                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Text(
                "MyPhotosphere ${appVersion(context)} · © 2026 magen1\n" +
                        Lang.t(
                            "Software libero, licenza GNU GPL v3 o successiva. Chi la ridistribuisce, anche modificata, deve mantenere questa dicitura e rendere disponibile il codice sorgente.",
                            "Free software, GNU GPL v3 or later. Anyone who redistributes it, even modified, must keep this notice and make the source code available."
                        ),
                color = AppTextSoft, fontSize = 14.sp,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 16.dp)
            )
        }
    }

    if (showHideDialog) {
        AlertDialog(
            onDismissRequest = { showHideDialog = false },
            title = { Text(Lang.t("Nascondi le parziali", "Hide the partial photos")) },
            text = {
                Text(
                    Lang.t(
                        "Serve un permesso, una volta sola. Nella schermata che si apre controlla di essere nella cartella " +
                                "DCIM/MyPhotosphere/Partials e premi \"Usa questa cartella\".",
                        "A permission is needed, just once. In the screen that opens, check that you are in the " +
                                "DCIM/MyPhotosphere/Partials folder and press \"Use this folder\"."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHideDialog = false
                    hideMsg = ""
                    NoMedia.prepareFolder()
                    treeLauncher.launch(NoMedia.initialPickerUri())
                }) { Text(Lang.t("Continua", "Continue")) }
            },
            dismissButton = {
                TextButton(onClick = { showHideDialog = false }) { Text(Lang.t("Annulla", "Cancel")) }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(Lang.t("Eliminare l'ultima sessione?", "Delete the last session?")) },
            text = {
                Text(
                    Lang.t(
                        "Si cancella la copia degli scatti dentro l'app e non potrai più rielaborarli. " +
                                "La sfera e le foto parziali in DCIM non vengono toccate.",
                        "The copy of the shots inside the app is deleted and you will no longer be able to reprocess them. " +
                                "The sphere and the partial photos in DCIM are not touched."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    onDeleteSession()
                }) { Text(Lang.t("Elimina", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text(Lang.t("Annulla", "Cancel")) }
            }
        )
    }
}

package org.myphotosphere.app

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.myphotosphere.app.ui.theme.AppAqua
import org.myphotosphere.app.ui.theme.AppGreen
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppOnAqua
import org.myphotosphere.app.ui.theme.AppPanel
import org.myphotosphere.app.ui.theme.AppPanelHigh
import org.myphotosphere.app.ui.theme.AppTextSoft

// Pezzi grafici comuni a tutte le schermate (pulsanti, etichette, icone).

enum class AppIcon { UNDO, CLOSE, SLIDERS, BACK, CHEVRON }

// Icone disegnate a mano su una griglia di 24 x 24, così non serve nessuna libreria in più.
@Composable
fun AppIconView(icon: AppIcon, size: Dp = 28.dp, color: Color = Color.White) {
    Canvas(modifier = Modifier.size(size)) {
        val u = this.size.width / 24f
        val stroke = Stroke(width = 2.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path()
        when (icon) {
            AppIcon.UNDO -> {
                path.moveTo(9f * u, 14f * u)
                path.lineTo(4f * u, 9f * u)
                path.lineTo(9f * u, 4f * u)
                path.moveTo(4f * u, 9f * u)
                path.lineTo(14f * u, 9f * u)
                path.arcTo(Rect(8f * u, 9f * u, 20f * u, 21f * u), -90f, 180f, false)
                path.lineTo(11f * u, 21f * u)
            }
            AppIcon.CLOSE -> {
                path.moveTo(6f * u, 6f * u)
                path.lineTo(18f * u, 18f * u)
                path.moveTo(18f * u, 6f * u)
                path.lineTo(6f * u, 18f * u)
            }
            AppIcon.BACK -> {
                path.moveTo(20f * u, 12f * u)
                path.lineTo(5f * u, 12f * u)
                path.moveTo(11f * u, 5f * u)
                path.lineTo(4f * u, 12f * u)
                path.lineTo(11f * u, 19f * u)
            }
            AppIcon.CHEVRON -> {
                path.moveTo(9f * u, 5f * u)
                path.lineTo(16f * u, 12f * u)
                path.lineTo(9f * u, 19f * u)
            }
            AppIcon.SLIDERS -> {
                path.moveTo(4f * u, 7f * u)
                path.lineTo(13f * u, 7f * u)
                path.moveTo(19f * u, 7f * u)
                path.lineTo(20f * u, 7f * u)
                path.moveTo(4f * u, 17f * u)
                path.lineTo(5f * u, 17f * u)
                path.moveTo(11f * u, 17f * u)
                path.lineTo(20f * u, 17f * u)
                drawCircle(color, radius = 2.6f * u, center = Offset(16f * u, 7f * u), style = stroke)
                drawCircle(color, radius = 2.6f * u, center = Offset(8f * u, 17f * u), style = stroke)
            }
        }
        drawPath(path, color, style = stroke)
    }
}

// Per le schermate che ne coprono un'altra: i tocchi non passano a quella sotto.
fun Modifier.blockTouches(): Modifier = this.pointerInput(Unit) { }

// Etichetta scura arrotondata, leggibile sopra qualsiasi immagine.
@Composable
fun InfoPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    fontSize: TextUnit = 15.sp
) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        modifier = modifier
            .background(AppNight.copy(alpha = 0.82f), RoundedCornerShape(24.dp))
            .padding(horizontal = 18.dp, vertical = 9.dp)
    )
}

// Contatore degli scatti: "12 di 28".
@Composable
fun ShotCounter(done: Int, total: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(AppNight.copy(alpha = 0.82f), RoundedCornerShape(28.dp))
            .padding(horizontal = 22.dp, vertical = 6.dp)
    ) {
        Text(
            "$done",
            color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.alignByBaseline()
        )
        Spacer(Modifier.width(6.dp))
        Text(
            Lang.t("di ", "of ") + "$total",
            color = AppTextSoft, fontSize = 18.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.alignByBaseline()
        )
    }
}

// Pulsante laterale quadrato e arrotondato, con una scritta facoltativa sotto.
@Composable
fun SideButton(
    icon: AppIcon,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    size: Dp = 62.dp
) {
    Column(
        modifier = modifier.alpha(if (enabled) 1f else 0.4f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(21.dp))
                .background(AppPanelHigh)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
        ) {
            AppIconView(icon)
        }
        if (label != null) ButtonLabel(label)
    }
}

@Composable
private fun ButtonLabel(text: String) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier.padding(top = 6.dp)
    )
}

// Otturatore: cerchio bianco pieno con un anello intorno.
@Composable
fun ShutterButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(88.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .border(4.dp, Color.White.copy(alpha = 0.45f), CircleShape)
            .padding(9.dp)
            .background(Color.White, CircleShape)
    )
}

// Pulsante "Termina": quadratino dentro il cerchio, con l'anello verde che si riempie scatto dopo scatto.
@Composable
fun FinishButton(
    progress: Float,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.alpha(if (enabled) 1f else 0.4f),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .size(90.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label }
        ) {
            val s = this.size.width
            val sw = 6.dp.toPx()
            val inset = sw / 2f + 1.dp.toPx()
            val arcSize = Size(s - inset * 2f, s - inset * 2f)
            drawCircle(
                color = Color.White.copy(alpha = 0.28f),
                radius = arcSize.width / 2f,
                style = Stroke(width = sw)
            )
            drawArc(
                color = AppGreen,
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            drawCircle(color = Color.White, radius = 34.dp.toPx())
            val q = 25.dp.toPx()
            drawRoundRect(
                color = AppNight,
                topLeft = Offset((s - q) / 2f, (s - q) / 2f),
                size = Size(q, q),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
            )
        }
        ButtonLabel(label)
    }
}

// Pulsanti grandi a tutta larghezza: principale (verde acqua) e secondario.
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(text, AppAqua, AppOnAqua, onClick, modifier, enabled)

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(text, AppPanelHigh, Color.White, onClick, modifier, enabled)

@Composable
private fun WideButton(
    text: String,
    background: Color,
    foreground: Color,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(30.dp))
            .background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(
            text = text, color = foreground, fontSize = 17.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
        )
    }
}

// Selettore "Sfera 360° | Tiny Planet". La sfera è sempre la modalità attiva della fotocamera:
// toccando Tiny Planet si sceglie una sfera già fatta dalla galleria.
@Composable
fun ModeSwitch(onTinyPlanet: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(AppPanel, RoundedCornerShape(28.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModeItem(Lang.t("Sfera 360°", "360° sphere"), selected = true, onClick = {})
        ModeItem("Tiny Planet", selected = false, onClick = onTinyPlanet)
    }
}

// Selettore generico tra poche voci, con lo stesso aspetto.
@Composable
fun ChoiceSwitch(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(AppPanel, RoundedCornerShape(28.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { i, text ->
            ModeItem(text, selected = i == selected, onClick = { onSelect(i) })
        }
    }
}

@Composable
private fun ModeItem(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (selected) AppAqua else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = 20.dp)
    ) {
        Text(
            text = text,
            color = if (selected) AppOnAqua else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

// Miniatura dell'ultima sfera salvata.
@Composable
fun LastSphereButton(
    thumb: Bitmap,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val image = remember(thumb) { thumb.asImageBitmap() }
    val shape = RoundedCornerShape(21.dp)
    Image(
        bitmap = image,
        contentDescription = description,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(62.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .border(2.dp, Color.White, shape)
    )
}

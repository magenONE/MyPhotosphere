package org.myphotosphere.app

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.myphotosphere.app.ui.theme.AppAqua
import org.myphotosphere.app.ui.theme.AppGold
import org.myphotosphere.app.ui.theme.AppGreen
import org.myphotosphere.app.ui.theme.AppGreenLight
import org.myphotosphere.app.ui.theme.AppNight
import org.myphotosphere.app.ui.theme.AppPanel
import org.myphotosphere.app.ui.theme.AppPanelHigh
import org.myphotosphere.app.ui.theme.AppRed
import org.myphotosphere.app.ui.theme.AppTextSoft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val PAGES = 6
private val WRONG_COLOR = Color(0xFFFF8285)
private val RIGHT_COLOR = Color(0xFF46D3AE)

// ---------- Lettura dei disegni ----------

private val ALPHABET_INDEX: IntArray by lazy {
    IntArray(128).also { t -> TUTORIAL_ALPHABET.forEachIndexed { i, c -> t[c.code] = i } }
}

// Due caratteri = una coordinata, in decimi, spostata di 500.
private fun decodePoints(s: String): FloatArray {
    val base = TUTORIAL_ALPHABET.length
    return FloatArray(s.length / 2) { i ->
        (ALPHABET_INDEX[s[2 * i].code] * base + ALPHABET_INDEX[s[2 * i + 1].code] - 500) / 10f
    }
}

// Tracciati scritti come testo (formato SVG): si leggono una volta sola.
private val svgCache = HashMap<String, Path>()
private fun svgPath(d: String): Path = svgCache.getOrPut(d) { PathParser().parsePathString(d).toPath() }

private fun DrawScope.svg(d: String, color: Long) = drawPath(svgPath(d), Color(color))

private fun DrawScope.svgLine(d: String, color: Color, width: Float, cap: StrokeCap = StrokeCap.Butt) =
    drawPath(svgPath(d), color, style = Stroke(width = width, cap = cap))

// Disegna usando le coordinate originali del disegno (x, y, w, h), adattate allo spazio disponibile.
// slice: riempie tutto lo spazio partendo dal basso, tagliando ciò che esce.
private fun DrawScope.inBox(
    x: Float, y: Float, w: Float, h: Float,
    slice: Boolean = false,
    block: DrawScope.() -> Unit
) {
    val sx = size.width / w
    val sy = size.height / h
    val s = if (slice) maxOf(sx, sy) else minOf(sx, sy)
    val left = (size.width - w * s) / 2f
    val top = if (slice) size.height - h * s else (size.height - h * s) / 2f
    withTransform({
        translate(left, top)
        scale(s, s, Offset.Zero)
        translate(-x, -y)
    }) { block() }
}

// ---------- Logo ----------
@Composable
private fun LogoPart(contours: List<String>, w: Float, h: Float, modifier: Modifier) {
    val path = remember(contours) {
        Path().apply {
            fillType = PathFillType.EvenOdd
            for (c in contours) {
                val p = decodePoints(c)
                moveTo(p[0], p[1])
                for (i in 1 until p.size / 2) lineTo(p[2 * i], p[2 * i + 1])
                close()
            }
        }
    }
    Canvas(modifier = modifier) { inBox(0f, 0f, w, h) { drawPath(path, Color.White) } }
}

// ---------- 1. La sfera ----------
@Composable
private fun HeroArt(modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF4F7795), Color(0xFF1D3A60), Color(0xFF0B1F42))))
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.widthIn(max = 290.dp).semantics { contentDescription = "MyPhotosphere" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            LogoPart(LOGO_EMBLEM, 163f, 142f, Modifier.size(width = 58.dp, height = 51.dp))
            Spacer(Modifier.width(12.dp))
            LogoPart(LOGO_WORDMARK, 465f, 63f, Modifier.weight(1f).aspectRatio(465f / 63f))
        }
        Canvas(modifier = Modifier.weight(1f).fillMaxWidth()) {
            inBox(28f, 40f, 284f, 304f) { drawSphere() }
        }
    }
}

private fun DrawScope.drawSphere() {
    val c = Offset(170f, 176f)
    val square = Offset(40f, 46f)
    val side = Size(260f, 260f)
    drawOval(Color(0xFF081734), topLeft = Offset(74f, 319f), size = Size(192f, 22f))
    val ball = Path().apply { addOval(Rect(c.x - 128f, c.y - 128f, c.x + 128f, c.y + 128f)) }
    clipPath(ball) {
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFF4F9FE0), 0.6f to Color(0xFFCFEAF7), 1f to Color(0xFFCFEAF7),
                startY = 46f, endY = 306f
            ),
            topLeft = square, size = side
        )
        drawCircle(Color(0xFFFFD978), radius = 19f, center = Offset(118f, 112f))
        svg("M190 118q8-17 24-9 9-15 24-2 16 0 14 13h-62z", 0xFFFFFFFF)
        svg("M40 206q40-52 76-18 32-54 78-6 40-38 108 14v110H40z", 0xFF8AA9D6)
        svg("M40 226q60-40 128-10 60-26 134 6v90H40z", 0xFF5FA77C)
        svg("M40 256q90-32 150-6 60-14 112 0v60H40z", 0xFF3B8261)
        svgLine("M96 246v-22M236 252v-26", Color(0xFF5A4334), 6f)
        drawCircle(Color(0xFF2A6B50), radius = 19f, center = Offset(96f, 212f))
        drawCircle(Color(0xFF2A6B50), radius = 23f, center = Offset(236f, 212f))
        val line = Color.White.copy(alpha = 0.6f)
        val thin = Stroke(width = 1.5f)
        drawOval(line, topLeft = Offset(124f, 48f), size = Size(92f, 256f), style = thin)
        drawOval(line, topLeft = Offset(74f, 48f), size = Size(192f, 256f), style = thin)
        svgLine("M42 176q128 34 256 0M62 108q108 28 216 0M62 244q108 28 216 0", line, 1.5f)
        drawRect(
            Brush.radialGradient(
                0f to Color(0x0016204A), 0.55f to Color(0x0016204A), 1f to Color(0x9916204A),
                center = Offset(133.6f, 124f), radius = 195f
            ),
            topLeft = square, size = side
        )
    }
    val edge = Stroke(width = 3f)
    for ((p, r) in listOf(Offset(124f, 191f) to 9f, Offset(216f, 191f) to 9f, Offset(135f, 120f) to 8f)) {
        drawCircle(AppGold, radius = r, center = p)
        drawCircle(Color.White, radius = r, center = p, style = edge)
    }
    for (p in listOf(Offset(205f, 120f), Offset(135f, 256f), Offset(205f, 256f))) {
        drawCircle(Color.White, radius = 8f, center = p, style = edge)
    }
}

// ---------- 2 e 3. La persona che gira ----------
@Composable
private fun FigureArt(shapes: List<FigureShape>, background: Color, description: String, modifier: Modifier) {
    val decoded = remember(shapes) { shapes.map { decodePoints(it.points) } }
    val path = remember { Path() }
    val time by rememberInfiniteTransition(label = "figura").animateFloat(
        initialValue = 0f,
        targetValue = 60f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 10_000, easing = LinearEasing)),
        label = "tempo"
    )
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(background)
            .semantics { contentDescription = description }
    ) {
        val s = minOf(size.width, size.height) / 600f
        val ox = (size.width - 600f * s) / 2f
        val oy = (size.height - 600f * s) / 2f
        val frame = time.toInt().coerceIn(0, 59)
        val u = (time - frame).coerceIn(0f, 1f)
        val phase = time / 60f
        val behind = phase >= 0.116667f && phase < 0.616667f

        shapes.forEachIndexed { k, shape ->
            if (shape.visible == 1 && !behind) return@forEachIndexed
            if (shape.visible == 2 && behind) return@forEachIndexed
            var alpha = shape.alpha
            if (shape.fade.isNotEmpty()) {
                val a = (shape.fade[frame] - '0') / 5f
                val b = (shape.fade[frame + 1] - '0') / 5f
                alpha *= a + (b - a) * u
            }
            if (alpha <= 0f) return@forEachIndexed

            val pts = decoded[k]
            val animated = pts.size / 2 > shape.count
            val from = if (animated) frame * shape.count * 2 else 0
            val to = if (animated) from + shape.count * 2 else 0
            path.reset()
            for (i in 0 until shape.count) {
                val x = pts[from + 2 * i] + (pts[to + 2 * i] - pts[from + 2 * i]) * u
                val y = pts[from + 2 * i + 1] + (pts[to + 2 * i + 1] - pts[from + 2 * i + 1]) * u
                if (i == 0) path.moveTo(ox + x * s, oy + y * s) else path.lineTo(ox + x * s, oy + y * s)
            }
            if (shape.closed) path.close()
            if (shape.fill != 0L) drawPath(path, Color(shape.fill), alpha = alpha)
            if (shape.stroke != 0L) {
                drawPath(
                    path, Color(shape.stroke), alpha = alpha,
                    style = Stroke(
                        width = shape.width * s,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = if (shape.dashOn > 0f)
                            PathEffect.dashPathEffect(floatArrayOf(shape.dashOn * s, shape.dashOff * s))
                        else null
                    )
                )
            }
        }
    }
}

// ---------- 4. Mirino di prova ----------
// Un paesaggio finto misurato in gradi. Lo scatto segue le stesse regole dell'app:
// entro 5° dal cerchio, movimento lento, fermo per 0,6 secondi.
private val DEMO_TARGETS = listOf(0f to 0f, 38f to 0f, 76f to 0f, 76f to 40f)

private class ViewfinderDemo {
    var yaw = -16f
    var pitch = 9f
    var roll = 0f
    var hold = 0f
    var flash = 0f
    private var velocity = 0f
    private var travel = 0f
    private var speed = 0f

    var done by mutableIntStateOf(0)
    var holding by mutableStateOf(false)
    var tick by mutableIntStateOf(0)

    fun drag(dx: Float, dy: Float) {
        yaw = (yaw + dx).coerceIn(-40f, 112f)
        pitch = (pitch + dy).coerceIn(-22f, 58f)
        velocity += dx
        travel += hypot(dx, dy)
    }

    fun undo() {
        if (done == 0) return
        done--
        hold = 0f
        yaw = DEMO_TARGETS[done].first - 14f
        pitch = DEMO_TARGETS[done].second + 7f
    }

    fun step(dt: Float) {
        val v = velocity
        val moved = travel
        velocity = 0f
        travel = 0f
        speed = 0.8f * speed + 0.2f * moved / maxOf(dt, 0.004f)
        roll += ((-v * 5f).coerceIn(-9f, 9f) - roll) * minOf(1f, dt * 3f)
        flash = maxOf(0f, flash - dt * 3f)
        if (done < DEMO_TARGETS.size) {
            val (a, p) = DEMO_TARGETS[done]
            val d = hypot(a - yaw, p - pitch)
            if (d < 4f && abs(v) < 0.4f) {
                yaw += (a - yaw) * dt * 5f
                pitch += (p - pitch) * dt * 5f
            }
            if (d < 5f && speed < 15f) {
                hold += dt / 0.6f
                if (hold >= 1f) {
                    hold = 0f
                    flash = 0.8f
                    done++
                }
            } else {
                hold = 0f
            }
        }
        holding = hold > 0f
        tick++
    }
}

private fun wave(a: Float, k: Float, q: Float): Float = sin(a * k * PI.toFloat() / 180f + q)

private fun DrawScope.demoScene(yaw: Float, pitch: Float, s: Float) {
    val w = size.width
    val h = size.height
    fun px(a: Float) = w / 2f + (a - yaw) * s
    fun py(p: Float) = h / 2f - (p - pitch) * s
    // Margine: la scena si inclina, quindi disegno anche un po' fuori dai bordi.
    val m = w * 0.25f

    fun hill(color: Color, height: (Float) -> Float) {
        val path = Path()
        path.moveTo(-m, h + m)
        var x = -m
        while (x <= w + m) {
            path.lineTo(x, py(height(yaw + (x - w / 2f) / s)))
            x += w / 60f
        }
        path.lineTo(w + m, h + m)
        path.close()
        drawPath(path, color)
    }

    drawRect(
        Brush.verticalGradient(listOf(Color(0xFF2F7FCB), Color(0xFFD6EEFA)), startY = py(60f), endY = py(-4f)),
        topLeft = Offset(-m, -m), size = Size(w + 2 * m, h + 2 * m)
    )
    drawCircle(Color(0xFFFFE08A), radius = 3.4f * s, center = Offset(px(22f), py(27f)))
    for ((a, p, k) in listOf(
        Triple(-14f, 22f, 1f), Triple(52f, 18f, 1.2f), Triple(84f, 33f, 1.1f),
        Triple(66f, 47f, 1.4f), Triple(100f, 20f, 1f), Triple(2f, 42f, 1.2f)
    )) {
        for ((dx, dy, r) in listOf(Triple(-4f, 0f, 2.2f), Triple(0f, 1.2f, 3.2f), Triple(4f, 0f, 2.4f))) {
            drawCircle(Color.White, radius = r * k * s, center = Offset(px(a + dx * k), py(p + dy * k)))
        }
    }
    hill(Color(0xFF93B2DC)) { 4f + 3f * wave(it, 5f, 0f) + 1.6f * wave(it, 13f, 1f) }
    for ((a, bw, bh) in listOf(
        Triple(-9f, 3f, 7f), Triple(-5f, 4f, 10f), Triple(0f, 3f, 6f), Triple(44f, 4f, 9f),
        Triple(49f, 3f, 12f), Triple(53f, 4f, 7f), Triple(90f, 5f, 8f)
    )) {
        drawRect(Color(0xFF6478AD), topLeft = Offset(px(a), py(bh)), size = Size(bw * s, (bh + 4f) * s))
        var y = bh - 1.4f
        while (y > 1f) {
            var x = 0.7f
            while (x < bw - 0.8f) {
                drawRect(Color(0xFFFFE9B0), topLeft = Offset(px(a + x), py(y)), size = Size(0.6f * s, 0.9f * s))
                x += 1.3f
            }
            y -= 2f
        }
    }
    hill(Color(0xFF6DB287)) { -1f + 1.6f * wave(it, 6f, 2f) }
    for ((a, r) in listOf(
        -24f to 2.6f, 10f to 3f, 17f to 2.2f, 33f to 3.2f, 64f to 2.6f, 71f to 3.4f, 98f to 3f
    )) {
        drawRect(Color(0xFF5A4334), topLeft = Offset(px(a - 0.35f), py(1f)), size = Size(0.7f * s, 6f * s))
        drawCircle(Color(0xFF2A6B50), radius = r * s, center = Offset(px(a), py(2.6f)))
        drawCircle(Color(0xFF3F8A69), radius = r * 0.6f * s, center = Offset(px(a - 0.6f), py(3.3f)))
    }
    hill(Color(0xFF3B8261)) { -7f + 1.2f * wave(it, 7f, 4f) }
    hill(Color(0xFF2F6D52)) { -16f + 1.4f * wave(it, 5f, 1f) }
}

@Composable
private fun ViewfinderArt(demo: ViewfinderDemo, active: Boolean, modifier: Modifier) {
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                last = now
                demo.step(dt)
            }
        }
    }
    val degrees by remember { derivedStateOf { demo.tick; abs(demo.roll).roundToInt() } }
    val levelTint = when {
        degrees <= 3 -> AppGreenLight
        degrees <= 8 -> AppGold
        else -> AppRed
    }
    Box(modifier = modifier.clip(RoundedCornerShape(28.dp)).background(AppPanel)) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = Lang.t("Mirino di prova: trascina l'immagine", "Practice viewfinder: drag the picture")
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, amount ->
                        change.consume()
                        val s = this.size.width / 56f
                        demo.drag(-amount.x / s, amount.y / s)
                    }
                }
        ) {
            demo.tick   // si ridisegna a ogni passo
            val s = size.width / 56f
            val cx = size.width / 2f
            val cy = size.height / 2f
            val centre = Offset(cx, cy)
            fun px(a: Float) = cx + (a - demo.yaw) * s
            fun py(p: Float) = cy - (p - demo.pitch) * s

            withTransform({ rotate(demo.roll, centre) }) {
                demoScene(demo.yaw, demo.pitch, s)
                DEMO_TARGETS.forEachIndexed { i, (a, p) ->
                    val c = Offset(px(a), py(p))
                    when {
                        i < demo.done -> {
                            drawRect(
                                Color.White.copy(alpha = 0.7f),
                                topLeft = Offset(c.x - 20f * s, c.y - 20f * s), size = Size(40f * s, 40f * s),
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
                                )
                            )
                            drawCircle(AppGreen, radius = 9.dp.toPx(), center = c)
                        }
                        i == demo.done -> {
                            drawCircle(AppGold, radius = 15.dp.toPx(), center = c)
                            drawCircle(Color.White, radius = 15.dp.toPx(), center = c, style = Stroke(width = 3.dp.toPx()))
                        }
                        else -> drawCircle(
                            Color.White, radius = 9.dp.toPx(), center = c, style = Stroke(width = 3.dp.toPx())
                        )
                    }
                }
            }

            // Mirino, anello di attesa e livella
            val ring = 26.dp.toPx()
            drawCircle(Color.White, radius = ring, center = centre, style = Stroke(width = 4.dp.toPx()))
            if (demo.hold > 0f) {
                drawArc(
                    color = AppGreen, startAngle = -90f, sweepAngle = 360f * demo.hold, useCenter = false,
                    topLeft = Offset(cx - ring, cy - ring), size = Size(ring * 2f, ring * 2f),
                    style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            withTransform({ rotate(demo.roll, centre) }) {
                val a = 40.dp.toPx()
                val b = 76.dp.toPx()
                for ((color, width) in listOf(AppNight.copy(alpha = 0.75f) to 9.dp.toPx(), levelTint to 5.dp.toPx())) {
                    drawLine(color, Offset(cx - b, cy), Offset(cx - a, cy), strokeWidth = width, cap = StrokeCap.Round)
                    drawLine(color, Offset(cx + a, cy), Offset(cx + b, cy), strokeWidth = width, cap = StrokeCap.Round)
                }
            }

            // Freccia, se il prossimo cerchio è fuori
            val next = DEMO_TARGETS.getOrNull(demo.done)
            if (next != null) {
                val dx = px(next.first) - cx
                val dy = py(next.second) - cy
                if (abs(dx) > cx - 20.dp.toPx() || abs(dy) > cy - 20.dp.toPx()) {
                    val angle = atan2(dy, dx)
                    val ux = cos(angle)
                    val uy = sin(angle)
                    val near = 92.dp.toPx()
                    val tip = 114.dp.toPx()
                    val half = 14.dp.toPx()
                    val arrow = Path().apply {
                        moveTo(cx + ux * tip, cy + uy * tip)
                        lineTo(cx + ux * near - uy * half, cy + uy * near + ux * half)
                        lineTo(cx + ux * near + uy * half, cy + uy * near - ux * half)
                        close()
                    }
                    drawPath(arrow, AppGold)
                    drawPath(arrow, Color.White, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
                }
            }
            if (demo.flash > 0f) drawRect(Color.White.copy(alpha = demo.flash))
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = 55.dp)
                .background(AppNight.copy(alpha = 0.86f), RoundedCornerShape(16.dp))
                .defaultMinSize(minWidth = 60.dp, minHeight = 32.dp)
        ) {
            Text("$degrees°", color = levelTint, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        InfoPill(
            text = when {
                demo.done >= DEMO_TARGETS.size -> Lang.t(
                    "Fatto! Alla fine l'app unisce tutto da sola",
                    "Done! At the end the app joins everything by itself"
                )
                demo.holding -> Lang.t("Fermo così…", "Hold still…")
                else -> Lang.t("Segui il cerchio", "Follow the circle") + " · ${demo.done + 1}/${DEMO_TARGETS.size}"
            },
            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp)
        )
        if (demo.done > 0) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (i in 0 until demo.done) {
                    val (a, p) = DEMO_TARGETS[i]
                    Canvas(
                        modifier = Modifier
                            .size(width = 38.dp, height = 50.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(2.dp, Color.White, RoundedCornerShape(8.dp))
                    ) { demoScene(a, p, size.width / 40f) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { demo.undo() },
                    modifier = Modifier.background(AppNight.copy(alpha = 0.86f), RoundedCornerShape(24.dp))
                ) {
                    Text(
                        Lang.t("Rifai ultimo", "Retake last"),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

// ---------- 5. Spazio aperto / muri vicini ----------
@Composable
private fun PlacesArt(modifier: Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlaceCard(Lang.t("Spazio aperto", "Open space"), Color(0xFF0D7F61), Modifier.weight(1f)) {
            drawRect(Color(0xFFA9D8F2), topLeft = Offset(-200f, -400f), size = Size(560f, 580f))
            drawCircle(Color(0xFFFFD978), radius = 14f, center = Offset(122f, 34f))
            svg("M-60 104q50-34 90-8 50-30 100 0 40-16 90 6v80H-60z", 0xFF8AA9D6)
            svg("M20 112V92h14v20zM40 112V80h16v32zM108 112V88h18v24z", 0xFF6478AD)
            svg("M-60 118q120-18 280 0v70H-60z", 0xFF5FA77C)
            svg("M-60 142q140-20 280 4v50H-60z", 0xFF3B8261)
            svgLine("M78 118v-10M134 120v-12", Color(0xFF5A4334), 3f)
            drawCircle(Color(0xFF2A6B50), radius = 9f, center = Offset(78f, 102f))
            drawCircle(Color(0xFF2A6B50), radius = 10f, center = Offset(134f, 102f))
        }
        PlaceCard(Lang.t("Muri vicini", "Walls close by"), Color(0xFFC4262C), Modifier.weight(1f)) {
            drawRect(Color(0xFFA65F4C), topLeft = Offset(-200f, -400f), size = Size(560f, 580f))
            val mortar = Color(0xFFD9A493)
            for (row in -12..4) {
                val y = row * 36f
                drawLine(mortar, Offset(-200f, y + 1f), Offset(360f, y + 1f), strokeWidth = 3f)
                drawLine(mortar, Offset(-200f, y + 19f), Offset(360f, y + 19f), strokeWidth = 3f)
                for (col in -4..6) {
                    val x = col * 56f
                    drawLine(mortar, Offset(x + 14f, y + 1f), Offset(x + 14f, y + 19f), strokeWidth = 3f)
                    drawLine(mortar, Offset(x + 42f, y + 19f), Offset(x + 42f, y + 36f), strokeWidth = 3f)
                }
            }
            drawRect(Color(0xFF6D5A58), topLeft = Offset(-200f, 142f), size = Size(560f, 60f))
            drawRect(Color(0xFF544442), topLeft = Offset(-200f, 142f), size = Size(560f, 7f))
        }
    }
}

@Composable
private fun PlaceCard(label: String, color: Color, modifier: Modifier, draw: DrawScope.() -> Unit) {
    Column(modifier = modifier.fillMaxHeight().clip(RoundedCornerShape(24.dp)).background(color)) {
        Canvas(modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp))) {
            inBox(0f, 0f, 160f, 170f, slice = true) { draw() }
        }
        Text(
            label,
            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
        )
    }
}

// ---------- 6. Pronto ----------
@Composable
private fun ReadyArt(modifier: Modifier) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(28.dp)).background(Color(0xFF15303D))) {
        inBox(0f, 0f, 340f, 200f) {
            drawRoundRect(
                Color(0xFF2F3B6B), topLeft = Offset(62f, 42f), size = Size(216f, 116f),
                cornerRadius = CornerRadius(18f, 18f)
            )
            drawRoundRect(
                Color(0xFFA9D8F2), topLeft = Offset(70f, 50f), size = Size(200f, 100f),
                cornerRadius = CornerRadius(11f, 11f)
            )
            svg("M70 118q50-34 92-8 50-26 108 4v25a11 11 0 0 1-11 11H81a11 11 0 0 1-11-11z", 0xFF5FA77C)
            val c = Offset(170f, 100f)
            drawCircle(Color.White, radius = 27f, center = c, style = Stroke(width = 5f))
            drawCircle(AppGold, radius = 15f, center = c)
            svgLine("M95 100h34M211 100h34", AppGreenLight, 4f, StrokeCap.Round)
        }
    }
}

// ---------- Testi ----------
@Composable
private fun PageTitle(text: String, color: Color = Color.White) {
    Text(text, color = color, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun PageBody(text: String) {
    Text(text, color = AppTextSoft, fontSize = 16.sp, lineHeight = 23.sp)
}

@Composable
private fun Tip(title: String, text: String) {
    Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Text(text, color = AppTextSoft, fontSize = 15.sp, lineHeight = 21.sp)
    Spacer(Modifier.height(9.dp))
}

@Composable
private fun PermissionRow(name: String, info: String, action: @Composable () -> Unit) {
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(info, color = AppTextSoft, fontSize = 15.sp, lineHeight = 21.sp)
        }
        Spacer(Modifier.width(12.dp))
        action()
    }
}

// Disegno sopra e testo sotto; in orizzontale, disegno a sinistra e testo a destra.
@Composable
private fun TutorialPage(art: @Composable (Modifier) -> Unit, text: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val maxText = maxHeight * 0.62f
        if (maxWidth > maxHeight) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                art(Modifier.weight(1f).fillMaxHeight())
                Column(
                    modifier = Modifier.weight(1f).padding(start = 22.dp).verticalScroll(rememberScrollState()),
                    content = text
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                art(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxText)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 10.dp),
                    content = text
                )
            }
        }
    }
}

// ---------- Schermata ----------
// review = true quando il tutorial si riapre dalle Opzioni.
@Composable
fun TutorialScreen(
    review: Boolean,
    hasCamera: Boolean,
    onCameraResult: (Boolean) -> Unit,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { PAGES }
    val page = pager.currentPage
    val demo = remember { ViewfinderDemo() }
    var startAfterPermission by remember { mutableStateOf(false) }
    var saveLoc by remember { mutableStateOf(Options.saveLocation(context) && Gps.hasPermission(context)) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onCameraResult(granted)
        if (startAfterPermission) onFinish()
        startAfterPermission = false
    }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result.values.any { it }
        saveLoc = ok
        Options.saveSaveLocation(context, ok)
        if (ok) Gps.refresh(context)
    }

    fun goTo(i: Int) {
        scope.launch { pager.animateScrollToPage(i.coerceIn(0, PAGES - 1)) }
    }

    fun changeLocation(on: Boolean) {
        if (!on || Gps.hasPermission(context)) {
            saveLoc = on
            Options.saveSaveLocation(context, on)
            if (on) Gps.refresh(context)
        } else {
            locationLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    // "Indietro" torna alla pagina prima; dalla prima pagina chiude solo se il tutorial è stato riaperto.
    BackHandler(enabled = page > 0 || review) {
        if (page > 0) goTo(page - 1) else onFinish()
    }

    Column(modifier = Modifier.fillMaxSize().background(AppNight).blockTouches().safeDrawingPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (review) {
                TextButton(onClick = onFinish) {
                    Text(Lang.t("Chiudi", "Close"), color = AppTextSoft, fontSize = 15.sp)
                }
            } else if (page < PAGES - 1) {
                TextButton(onClick = { goTo(PAGES - 1) }) {
                    Text(Lang.t("Salta", "Skip"), color = AppTextSoft, fontSize = 15.sp)
                }
            }
        }

        HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth()) { index ->
            when (index) {
                0 -> TutorialPage(art = { HeroArt(it) }) {
                    PageTitle(Lang.t("Tutto quello che hai intorno, in una foto", "Everything around you, in one photo"))
                    PageBody(
                        Lang.t(
                            "Scatti una serie di foto seguendo i cerchi. Il telefono le unisce in una sfera a 360° da trascinare e ruotare.",
                            "Take a series of photos by following the circles. Your phone joins them into a 360° sphere you can drag and rotate."
                        )
                    )
                }
                1 -> TutorialPage(art = {
                    FigureArt(
                        FIGURE_WRONG, Color(0xFF33202A),
                        Lang.t(
                            "Sbagliato: girare su te stesso con il telefono in mano",
                            "Wrong: spinning on the spot with the phone in your hands"
                        ), it
                    )
                }) {
                    PageTitle(Lang.t("Non girare su te stesso", "Don't spin on the spot"), WRONG_COLOR)
                    PageBody(
                        Lang.t(
                            "Con le braccia tese il telefono si sposta in cerchio. Gli oggetti vicini si sdoppiano e le giunzioni si vedono.",
                            "With your arms out, the phone travels in a circle. Nearby objects double up and the seams show."
                        )
                    )
                }
                2 -> TutorialPage(art = {
                    FigureArt(
                        FIGURE_RIGHT, Color(0xFF16302D),
                        Lang.t(
                            "Corretto: girare intorno al telefono, che resta fermo sul punto a terra",
                            "Right: stepping around the phone, which stays above the spot on the ground"
                        ), it
                    )
                }) {
                    PageTitle(Lang.t("Gira intorno al telefono", "Move around the phone"), RIGHT_COLOR)
                    PageBody(
                        Lang.t(
                            "Scegli un punto a terra (una macchia, un tombino) e tieni la fotocamera ferma lì sopra. Ruota il telefono sul posto e spostati tu, a piccoli passi.",
                            "Pick a spot on the ground (a stain, a manhole cover) and keep the camera still above it. Turn the phone in place and step around it yourself."
                        )
                    )
                }
                3 -> TutorialPage(art = { ViewfinderArt(demo, active = page == 3, modifier = it) }) {
                    PageTitle(Lang.t("Porta il cerchio nel mirino", "Bring the circle into the ring"))
                    PageBody(
                        Lang.t(
                            "Prova: trascina l'immagine, poi resta fermo: lo scatto parte da solo. Se la livella è gialla o rossa, raddrizza il telefono.",
                            "Try it: drag the picture, then hold still: the shot fires by itself. If the level is yellow or red, straighten the phone."
                        )
                    )
                }
                4 -> TutorialPage(art = { PlacesArt(it) }) {
                    PageTitle(
                        Lang.t("La prima sfera calibra la fotocamera", "Your first sphere calibrates the camera")
                    )
                    Tip(
                        Lang.t("Vai all'aperto", "Go outdoors"),
                        Lang.t(
                            "Servono edifici o alberi lontani e ben visibili.",
                            "You need distant, clearly visible buildings or trees."
                        )
                    )
                    Tip(
                        Lang.t("Attento a cielo e terra", "Watch the sky and the ground"),
                        Lang.t(
                            "Lì lo schermo si vede male. Se una miniatura è storta, rifai lo scatto.",
                            "The screen is hard to see there. If a thumbnail looks wrong, redo the shot."
                        )
                    )
                    Tip(
                        Lang.t("Aspetta che passino", "Let them pass"),
                        Lang.t(
                            "Persone, auto e foglie in movimento possono sdoppiarsi.",
                            "Moving people, cars and leaves can appear twice."
                        )
                    )
                }
                else -> TutorialPage(art = { ReadyArt(it) }) {
                    PageTitle(Lang.t("Pronto per la prima sfera", "Ready for your first sphere"))
                    PageBody(
                        Lang.t(
                            "Meglio con il telefono in orizzontale. Funziona tutto sul telefono: niente rete, pubblicità o tracciamento.",
                            "Best with the phone held sideways. Everything runs on your phone: no network, ads or tracking."
                        )
                    )
                    PermissionRow(
                        Lang.t("Fotocamera", "Camera"),
                        Lang.t("Necessaria per scattare", "Needed to take photos")
                    ) {
                        if (hasCamera) {
                            Text(
                                Lang.t("Consentita", "Allowed"),
                                color = RIGHT_COLOR, fontSize = 15.sp, fontWeight = FontWeight.Bold
                            )
                        } else {
                            TextButton(
                                onClick = { cameraLauncher.launch(Manifest.permission.CAMERA) },
                                modifier = Modifier.border(2.dp, AppAqua, RoundedCornerShape(24.dp))
                            ) {
                                Text(
                                    Lang.t("Consenti", "Allow"),
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    PermissionRow(
                        Lang.t("Posizione", "Location"),
                        Lang.t(
                            "Facoltativa. Chi riceve il file vede anche il luogo.",
                            "Optional. Anyone you send the file to can see the place too."
                        )
                    ) {
                        Switch(
                            checked = saveLoc,
                            onCheckedChange = { changeLocation(it) },
                            modifier = Modifier.semantics { contentDescription = Lang.t("Posizione", "Location") }
                        )
                    }
                }
            }
        }

        // Indietro, puntini, avanti
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (page > 0) {
                    TextButton(onClick = { goTo(page - 1) }) {
                        Text(
                            Lang.t("Indietro", "Back"),
                            color = AppTextSoft, fontSize = 16.sp, fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 0 until PAGES) {
                    Box(
                        Modifier
                            .size(width = if (i == page) 22.dp else 7.dp, height = 7.dp)
                            .background(if (i == page) AppAqua else AppPanelHigh, RoundedCornerShape(4.dp))
                    )
                }
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                PrimaryButton(
                    text = when {
                        page < PAGES - 1 -> Lang.t("Avanti", "Next")
                        review -> Lang.t("Fine", "Done")
                        else -> Lang.t("Inizia", "Start")
                    },
                    onClick = {
                        when {
                            page < PAGES - 1 -> goTo(page + 1)
                            hasCamera -> onFinish()
                            else -> {
                                startAfterPermission = true
                                cameraLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                    },
                    modifier = Modifier.widthIn(max = 116.dp)
                )
            }
        }
    }
}

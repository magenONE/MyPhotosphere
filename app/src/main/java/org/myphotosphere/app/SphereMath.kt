package org.myphotosphere.app

import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

// Una direzione nello spazio: x = Est, y = Nord, z = Su.
class Vec3(val x: Float, val y: Float, val z: Float) {
    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
}

// Un bersaglio sulla sfera.
class Target(
    val id: Int,
    val yawDeg: Float,     // angolo orizzontale rispetto alla direzione di partenza
    val pitchDeg: Float,   // altezza: 0 = orizzonte, +90 = zenit, -90 = nadir
    val direction: Vec3
)

fun angleBetweenDeg(a: Vec3, b: Vec3): Float {
    val d = a.dot(b).coerceIn(-1f, 1f)
    return Math.toDegrees(acos(d.toDouble())).toFloat()
}

fun directionFromAngles(yawDeg: Float, pitchDeg: Float): Vec3 {
    val y = Math.toRadians(yawDeg.toDouble())
    val p = Math.toRadians(pitchDeg.toDouble())
    return Vec3(
        (cos(p) * sin(y)).toFloat(),
        (cos(p) * cos(y)).toFloat(),
        sin(p).toFloat()
    )
}

// Costruisce la griglia di bersagli.
// horizontalFovDeg / verticalFovDeg: campo visivo del telefono tenuto in verticale.
// overlap: quanta parte di ogni foto si sovrappone alla vicina (0.40 = 40%).
fun buildTargets(
    horizontalFovDeg: Float,
    verticalFovDeg: Float,
    startYawDeg: Float,
    overlap: Float = 0.40f
): List<Target> {
    val result = mutableListOf<Target>()
    var id = 0

    val pitchStep = verticalFovDeg * (1f - overlap)
    val upper = mutableListOf<Float>()
    var k = 1
    while (k * pitchStep < 90f - pitchStep * 0.5f) {
        upper.add(k * pitchStep)
        k++
    }
    // L'ultimo anello deve arrivare abbastanza in alto da sovrapporsi allo scatto allo zenit
    // (che copre solo il lato corto della foto), altrimenti restano fessure nere ai bordi.
    val minHalf = minOf(horizontalFovDeg, verticalFovDeg) / 2f
    val required = 95f - minHalf - verticalFovDeg / 2f
    if (required > 0f) {
        if (upper.isEmpty()) {
            upper.add(minOf(required, verticalFovDeg - 10f))
        } else if (upper.last() < required) {
            val prev = if (upper.size > 1) upper[upper.size - 2] else 0f
            upper[upper.size - 1] = minOf(required, prev + verticalFovDeg - 10f)
            if (upper.last() < required) upper.add(required)
        }
    }
    val pitches = mutableListOf(0f)
    for (p in upper) {
        pitches.add(p)
        pitches.add(-p)
    }

    for (pitch in pitches) {
        // Più si sale verso l'alto/basso, meno scatti servono per fare il giro.
        val cosP = cos(Math.toRadians(pitch.toDouble())).toFloat().coerceAtLeast(0.2f)
        val yawStep = horizontalFovDeg * (1f - overlap) / cosP
        val count = ceil(360f / yawStep).toInt().coerceAtLeast(3)
        for (i in 0 until count) {
            val yaw = i * 360f / count
            result.add(Target(id++, yaw, pitch, directionFromAngles(startYawDeg + yaw, pitch)))
        }
    }

    result.add(Target(id++, 0f, 90f, directionFromAngles(startYawDeg, 90f)))
    result.add(Target(id++, 0f, -90f, directionFromAngles(startYawDeg, -90f)))
    return result
}
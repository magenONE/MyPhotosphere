package org.myphotosphere.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlin.math.atan

data class FovInfo(
    val horizontalDeg: Float,   // telefono in verticale: lato corto dell'immagine
    val verticalDeg: Float,     // telefono in verticale: lato lungo dell'immagine
    val focalLengthMm: Float,
    val cameraId: String,
    val isFallback: Boolean
)

fun readPortraitFov(context: Context): FovInfo {
    val fallback = FovInfo(55f, 72f, 0f, "?", true)
    try {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        for (id in manager.cameraIdList) {
            val ch = manager.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: continue
            val size = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: continue

            var long = maxOf(size.width, size.height)
            var short = minOf(size.width, size.height)

            // Le foto sono 4:3: se il sensore ha un'altra proporzione, la ritagliamo.
            val target = 4f / 3f
            val ratio = long / short
            if (ratio > target) long = short * target
            else if (ratio < target) short = long / target

            val hf = Math.toDegrees(2.0 * atan((short / (2f * focal)).toDouble())).toFloat()
            val vf = Math.toDegrees(2.0 * atan((long / (2f * focal)).toDouble())).toFloat()
            return FovInfo(hf, vf, focal, id, false)
        }
    } catch (e: Exception) {
        // si usa il valore di riserva
    }
    return fallback
}
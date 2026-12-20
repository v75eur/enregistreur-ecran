package com.v75eur.rec

import android.content.Context
import android.hardware.Camera
import android.view.Surface
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.min

/** Ouverture de la caméra (ancienne API, simple et fiable) et calcul des orientations. */
@Suppress("DEPRECATION")
class Cam(private val c: Context, private val avant: Boolean, private val cible: Int) {
    var camera: Camera? = null
    var info = Camera.CameraInfo()
    var preview: Camera.Size? = null
    var video: Camera.Size? = null
    var deg = 0

    fun ouvrir(): String? {
        try {
            var id = -1
            for (i in 0 until Camera.getNumberOfCameras()) {
                val ci = Camera.CameraInfo()
                Camera.getCameraInfo(i, ci)
                val estAvant = ci.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                if (estAvant == avant) { id = i; info = ci; break }
            }
            if (id < 0) return "caméra introuvable"
            val cam = Camera.open(id)
            camera = cam
            val p = cam.parameters
            val vs = p.supportedVideoSizes ?: p.supportedPreviewSizes
            val v = vs.minWithOrNull(compareBy<Camera.Size>({ abs(min(it.width, it.height) - cible) }, { -it.width * it.height }))!!
            val ratio = v.width.toDouble() / v.height
            val pv = p.supportedPreviewSizes.minWithOrNull(
                compareBy<Camera.Size>({ (abs(it.width.toDouble() / it.height - ratio) * 100).toInt() }, { abs(it.width * it.height - v.width * v.height) })
            )!!
            p.setPreviewSize(pv.width, pv.height)
            val fm = p.supportedFocusModes
            if (fm != null && fm.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO
            cam.parameters = p
            preview = pv
            video = v
            deg = degres()
            cam.setDisplayOrientation(orientAff())
            return null
        } catch (e: Exception) {
            fermer()
            return "caméra : " + e.message
        }
    }

    private fun degres(): Int {
        val r = (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        return when (r) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
    }

    private fun front() = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT

    private fun orientAff(): Int =
        if (front()) (360 - (info.orientation + deg) % 360) % 360 else (info.orientation - deg + 360) % 360

    fun orientVideo(): Int =
        if (front()) (info.orientation + deg) % 360 else (info.orientation - deg + 360) % 360

    fun fermer() {
        try { camera?.stopPreview() } catch (e: Exception) {}
        try { camera?.release() } catch (e: Exception) {}
        camera = null
    }
}

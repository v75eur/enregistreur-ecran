package com.v75eur.rec

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Caméra moderne (Camera2) : l'aperçu reste affiché en continu, même pendant
 * l'enregistrement, et ne disparaît jamais tant qu'on n'appelle pas fermer().
 */
class Cam(private val c: Context, private val avant: Boolean, private val cibleCourt: Int) {
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var idCamera = ""
    var deg = 0
        private set
    var orientationCapteur = 0
        private set
    var tailleApercu: Size? = null
        private set
    var tailleVideo: Size? = null
        private set
    @Volatile var ouverte = false
        private set
    @Volatile var erreur = ""
        private set

    private fun degresEcran(): Int {
        val r = (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        return when (r) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
    }

    /** Ouvre la caméra de façon synchrone (attend jusqu'à 4 s), pour un usage simple et sûr. */
    fun ouvrir(): Boolean {
        val mgr = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            var choisi: String? = null
            var carac: CameraCharacteristics? = null
            for (id in mgr.cameraIdList) {
                val ch = mgr.getCameraCharacteristics(id)
                val face = ch.get(CameraCharacteristics.LENS_FACING)
                val estAvant = face == CameraCharacteristics.LENS_FACING_FRONT
                if (estAvant == avant) { choisi = id; carac = ch; break }
            }
            if (choisi == null || carac == null) { erreur = "caméra introuvable"; return false }
            idCamera = choisi
            orientationCapteur = carac.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            deg = degresEcran()

            val map = carac.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val taillesTexture = map?.getOutputSizes(SurfaceTexture::class.java) ?: arrayOf(Size(640, 480))
            val taillesVideo = map?.getOutputSizes(MediaRecorder::class.java) ?: taillesTexture
            tailleApercu = taillesTexture.minByOrNull { abs(minOf(it.width, it.height) - cibleCourt) } ?: taillesTexture[0]
            tailleVideo = taillesVideo.minByOrNull { abs(minOf(it.width, it.height) - cibleCourt) } ?: taillesVideo[0]

            val ht = HandlerThread("cam-" + idCamera)
            ht.start()
            thread = ht
            handler = Handler(ht.looper)

            val verrou = CountDownLatch(1)
            if (c.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                erreur = "permission caméra manquante"
                return false
            }
            mgr.openCamera(idCamera, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { device = d; ouverte = true; verrou.countDown() }
                override fun onDisconnected(d: CameraDevice) { try { d.close() } catch (e: Exception) {}; device = null; ouverte = false }
                override fun onError(d: CameraDevice, err: Int) { erreur = "erreur caméra (" + err + ")"; try { d.close() } catch (e: Exception) {}; device = null; ouverte = false; verrou.countDown() }
            }, handler)
            val ok = verrou.await(4, TimeUnit.SECONDS)
            if (!ok || device == null) { if (erreur.isEmpty()) erreur = "délai d'ouverture dépassé"; return false }
            return true
        } catch (e: SecurityException) {
            erreur = "permission caméra refusée"
            return false
        } catch (e: Exception) {
            erreur = "caméra : " + (e.message ?: "erreur inconnue")
            return false
        }
    }

    /** Démarre une session avec un ou deux flux (aperçu seul, ou aperçu + enregistrement). Reste active jusqu'à fermer(). */
    fun demarrerSession(surfaces: List<Surface>, surfaceVideoPourRepeat: Surface?): Boolean {
        val dev = device ?: return false
        try {
            val verrou = CountDownLatch(1)
            var ok = false
            dev.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        val req = dev.createCaptureRequest(if (surfaceVideoPourRepeat != null) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
                        for (sf in surfaces) req.addTarget(sf)
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        s.setRepeatingRequest(req.build(), null, handler)
                        ok = true
                    } catch (e: Exception) {
                        erreur = "session : " + e.message
                    }
                    verrou.countDown()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { erreur = "configuration de session impossible"; verrou.countDown() }
            }, handler)
            verrou.await(4, TimeUnit.SECONDS)
            return ok
        } catch (e: Exception) {
            erreur = "session : " + e.message
            return false
        }
    }

    fun orientationVideo(): Int {
        val signe = if (avant) 1 else -1
        return ((orientationCapteur - signe * deg) % 360 + 360) % 360
    }

    fun fermer() {
        ouverte = false
        try { session?.close() } catch (e: Exception) {}
        session = null
        try { device?.close() } catch (e: Exception) {}
        device = null
        try { thread?.quitSafely() } catch (e: Exception) {}
        thread = null
        handler = null
    }
}

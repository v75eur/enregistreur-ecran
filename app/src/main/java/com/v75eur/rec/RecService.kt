package com.v75eur.rec

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class RecService : Service() {
    companion object {
        const val CH = "rec"
        const val NID = 1
        const val A_START = "com.v75eur.rec.START"
        const val A_STOP = "com.v75eur.rec.STOP"
        const val A_PAUSE = "com.v75eur.rec.PAUSE"
        const val A_RESUME = "com.v75eur.rec.RESUME"
        @Volatile var etat = 0          // 0 arrêté, 1 compte à rebours, 2 enregistre, 3 pause
        @Volatile var message = ""
        @Volatile var t0 = 0L
        @Volatile var tPause = 0L
        @Volatile var pauseTotal = 0L

        fun ecoule(): Long {
            if (etat == 0) return 0L
            val fin = if (etat == 3) tPause else System.currentTimeMillis()
            return max(0L, fin - t0 - pauseTotal)
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var vd: VirtualDisplay? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var fichier: File? = null
    private var nomFichier = ""
    private var code = 0
    private var data: Intent? = null
    private var restant = 0
    private var termine = false
    private var micActif = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            A_START -> demarrer(intent)
            A_STOP -> arreter()
            A_PAUSE -> pause(true)
            A_RESUME -> pause(false)
            else -> if (etat == 0) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun act(a: String): PendingIntent =
        PendingIntent.getService(this, a.hashCode(), Intent(this, RecService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun construire(texte: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val ouvrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        b.setContentTitle("Enregistreur d'écran")
        b.setContentText(texte)
        b.setSmallIcon(android.R.drawable.ic_menu_camera)
        b.setOngoing(true)
        b.setContentIntent(ouvrir)
        if (etat == 2) {
            b.setUsesChronometer(true)
            b.setWhen(System.currentTimeMillis() - ecoule())
            b.addAction(android.R.drawable.ic_media_pause, "Pause", act(A_PAUSE))
        }
        if (etat == 3) b.addAction(android.R.drawable.ic_media_play, "Reprendre", act(A_RESUME))
        if (etat != 0) b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Arrêter", act(A_STOP))
        return b.build()
    }

    private fun notifier(texte: String) {
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NID, construire(texte))
        } catch (e: Exception) {
        }
    }

    private fun premierPlan(texte: String) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CH, "Enregistrement", NotificationManager.IMPORTANCE_LOW))
        }
        val n = construire(texte)
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (Build.VERSION.SDK_INT >= 30 && micActif) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NID, n, type)
        } else {
            startForeground(NID, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun demarrer(intent: Intent) {
        if (etat != 0) return
        termine = false
        message = ""
        code = intent.getIntExtra("code", 0)
        data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java) else intent.getParcelableExtra("data")
        micActif = Cfg.get(this, "audio", 1) == 1 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        try {
            premierPlan("Préparation...")
        } catch (e: Exception) {
            message = "Impossible de démarrer : " + e.message
            stopSelf()
            return
        }
        if (data == null) {
            message = "Autorisation d'écran manquante"
            stopSelf()
            return
        }
        etat = 1
        pauseTotal = 0L
        restant = Opt.CD[Cfg.get(this, "cd", 1)]
        compte()
    }

    private fun compte() {
        if (etat != 1) return
        if (restant <= 0) { lancer(); return }
        notifier("Début dans " + restant + " s...")
        restant--
        h.postDelayed({ compte() }, 1000)
    }

    @Suppress("DEPRECATION")
    private fun tailleEcran(): DisplayMetrics {
        val dm = DisplayMetrics()
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun r16(v: Double): Int = max(16, (v / 16.0).roundToInt() * 16)

    private fun ouvrirSortie(): ParcelFileDescriptor {
        nomFichier = "Enregistrement_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.Video.Media.DISPLAY_NAME, nomFichier)
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Enregistreur")
            v.put(MediaStore.Video.Media.IS_PENDING, 1)
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: throw Exception("galerie inaccessible")
            uri = u
            return contentResolver.openFileDescriptor(u, "rw") ?: throw Exception("fichier inaccessible")
        }
        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: throw Exception("stockage indisponible")
        dir.mkdirs()
        val f = File(dir, nomFichier)
        fichier = f
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
    }

    @Suppress("DEPRECATION")
    private fun lancer() {
        try {
            val dm = tailleEcran()
            val cw = dm.widthPixels
            val chh = dm.heightPixels
            val ori = Cfg.get(this, "ori", 0)
            val portrait = when (ori) { 1 -> true; 2 -> false; else -> chh >= cw }
            val court = min(Opt.RES[Cfg.get(this, "res", 1)], min(cw, chh))
            val ratio = max(cw, chh).toDouble() / min(cw, chh).toDouble()
            val sh = r16(court.toDouble())
            val lg = r16(court * ratio)
            val w = if (portrait) sh else lg
            val hh = if (portrait) lg else sh
            val fps = Opt.FPS[Cfg.get(this, "fps", 1)]
            val debit = Opt.DEBIT[Cfg.get(this, "debit", 2)] * 1000000

            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mpm.getMediaProjection(code, data!!)
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { h.post { if (etat != 0) arreter() } }
            }, h)
            projection = p

            pfd = ouvrirSortie()
            val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            if (micActif) mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (micActif) {
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(128000)
                mr.setAudioSamplingRate(44100)
            }
            mr.setVideoSize(w, hh)
            mr.setVideoFrameRate(fps)
            mr.setVideoEncodingBitRate(debit)
            mr.setOutputFile(pfd!!.fileDescriptor)
            mr.prepare()
            recorder = mr

            vd = p.createVirtualDisplay("rec", w, hh, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mr.surface, null, null)
            mr.start()
            t0 = System.currentTimeMillis()
            pauseTotal = 0L
            etat = 2
            notifier("Enregistrement en cours · " + w + "x" + hh + " · " + fps + " i/s" + (if (micActif) " · micro" else ""))
        } catch (e: Exception) {
            message = "Échec du démarrage : " + e.message
            etat = 2
            termine = false
            nettoyerEchec()
        }
    }

    private fun nettoyerEchec() {
        etat = 0
        termine = true
        h.removeCallbacksAndMessages(null)
        try { recorder?.release() } catch (e: Exception) {}
        recorder = null
        try { vd?.release() } catch (e: Exception) {}
        vd = null
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        try { pfd?.close() } catch (e: Exception) {}
        pfd = null
        try {
            val u = uri
            if (u != null) contentResolver.delete(u, null, null)
            fichier?.delete()
        } catch (e: Exception) {}
        uri = null
        fichier = null
        stopForeground(true)
        stopSelf()
    }

    private fun pause(p: Boolean) {
        if (etat != 2 && etat != 3) return
        try {
            if (p && etat == 2) {
                recorder?.pause()
                tPause = System.currentTimeMillis()
                etat = 3
            } else if (!p && etat == 3) {
                recorder?.resume()
                pauseTotal += System.currentTimeMillis() - tPause
                etat = 2
            }
        } catch (e: Exception) {
            message = "Pause impossible : " + e.message
        }
        notifier(if (etat == 3) "En pause" else "Enregistrement en cours")
    }

    private fun arreter() {
        if (termine) return
        val avant = etat
        if (avant == 0) { stopSelf(); return }
        termine = true
        etat = 0
        h.removeCallbacksAndMessages(null)
        var ok = avant == 2 || avant == 3
        val r = recorder
        if (r != null) {
            try { r.stop() } catch (e: RuntimeException) { ok = false }
            try { r.release() } catch (e: Exception) {}
        }
        recorder = null
        try { vd?.release() } catch (e: Exception) {}
        vd = null
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        try { pfd?.close() } catch (e: Exception) {}
        pfd = null
        val u = uri
        val f = fichier
        try {
            if (u != null) {
                if (ok) {
                    val v = ContentValues()
                    v.put(MediaStore.Video.Media.IS_PENDING, 0)
                    contentResolver.update(u, v, null, null)
                } else {
                    contentResolver.delete(u, null, null)
                }
            } else if (f != null && !ok) {
                f.delete()
            }
        } catch (e: Exception) {
        }
        uri = null
        fichier = null
        message = if (ok) "✅ Sauvegardé : " + nomFichier else "Enregistrement trop court, non conservé."
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (etat != 0) {
            etat = 0
            try { recorder?.release() } catch (e: Exception) {}
            try { vd?.release() } catch (e: Exception) {}
            try { projection?.stop() } catch (e: Exception) {}
            try { pfd?.close() } catch (e: Exception) {}
        }
        super.onDestroy()
    }
}

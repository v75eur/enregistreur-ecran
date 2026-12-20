package com.v75eur.rec

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import android.speech.SpeechRecognizer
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
        @Volatile var etat = 0          // 0 arrêté, 1 préparation, 2 enregistre, 3 pause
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
    private var sortie: Sortie? = null
    private var videoTmp: File? = null
    private var audioTmp: File? = null
    private var audio: AudioEngine? = null
    private var calques: Calques? = null
    private var plus: CalquesPlus? = null
    private var transcript: Transcript? = null
    private var dernierNiveau = 0f
    private var mode = 0
    private var code = 0
    private var data: Intent? = null
    private var restant = 0
    private var termine = false
    private var micOn = false
    private var intOn = false
    private var bulleOn = false
    private var travaux = 0
    private var nomSortie = ""

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            A_START -> demarrer(intent)
            A_STOP -> arreter()
            A_PAUSE -> pause(true)
            A_RESUME -> pause(false)
            "com.v75eur.rec.MARQUER" -> if (etat == 2 || etat == 3) { Marqueurs.ajouter(ecoule()); info("⭐ Marqueur noté : " + String.format("%02d:%02d", ecoule()/1000/60, ecoule()/1000%60)) }
            "com.v75eur.rec.TEXTE" -> {
                val txt = intent.getStringExtra("texte") ?: ""
                val col = intent.getIntExtra("couleur", 0)
                val duree = intent.getLongExtra("duree", 3000)
                if (txt.isNotBlank()) plus?.texteAnime(txt, Opt.COULEURS[col.coerceIn(0, Opt.COULEURS.size - 1)], duree)
            }
            else -> if (etat == 0 && travaux == 0) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun info(t: String) { Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show() }

    private fun act(a: String): PendingIntent =
        PendingIntent.getService(this, a.hashCode(), Intent(this, RecService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun construire(texte: String): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        val ouvrir = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        b.setContentTitle("Enregistreur")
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
        try { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NID, construire(texte)) } catch (e: Exception) {}
    }

    private fun premierPlan(texte: String) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CH, "Enregistrement", NotificationManager.IMPORTANCE_LOW))
        }
        val n = construire(texte)
        if (Build.VERSION.SDK_INT >= 29) {
            var type = if (mode == 0) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            if (Build.VERSION.SDK_INT >= 30) {
                if (micOn || intOn) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (mode == 1 || bulleOn) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (Cfg.get(this, "trans", 0) == 1) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (type == 0) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
            startForeground(NID, n, type)
        } else {
            startForeground(NID, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun demarrer(i: Intent) {
        if (etat != 0) return
        termine = false
        message = ""
        mode = i.getIntExtra("mode", 0)
        code = i.getIntExtra("code", 0)
        data = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra("data", Intent::class.java) else i.getParcelableExtra("data")
        val son = Cfg.get(this, "audio", 1)
        val pm = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val pc = checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val ov = Settings.canDrawOverlays(this)
        micOn = pm && (if (mode == 1) son != 0 else (son == 1 || son == 3))
        intOn = mode == 0 && pm && Build.VERSION.SDK_INT >= 29 && (son == 2 || son == 3)
        bulleOn = mode == 0 && pc && ov && (i.getBooleanExtra("bulle", false) || Cfg.get(this, "bulle", 0) == 1)
        try {
            premierPlan("Préparation...")
        } catch (e: Exception) {
            message = "Impossible de démarrer : " + e.message
            nettoyerEchec()
            return
        }
        if (mode == 0 && data == null) { message = "Autorisation d'écran manquante"; nettoyerEchec(); return }
        if (mode == 1 && (!pc || !ov)) { message = "Caméra ou « afficher par-dessus les autres applis » non autorisés"; nettoyerEchec(); return }
        if ((son == 2 || son == 3) && Build.VERSION.SDK_INT < 29) info("Son interne indisponible avant Android 10")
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

    private fun lancer() {
        try {
            if (mode == 1) lancerCam() else lancerEcran()
        } catch (e: Exception) {
            message = "Échec du démarrage : " + e.message
            nettoyerEchec()
        }
    }

    @Suppress("DEPRECATION")
    private fun tailleEcran(): DisplayMetrics {
        val dm = DisplayMetrics()
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun r16(v: Double): Int = max(16, (v / 16.0).roundToInt() * 16)

    private fun ouvrirCalques(cb: ((Cam, SurfaceTexture) -> Unit)?) {
        if (!Settings.canDrawOverlays(this)) return
        val c = Calques(this)
        calques = c
        val dm = resources.displayMetrics
        val dens = dm.density
        val prompt = Cfg.get(this, "prompt", 0) == 1 && Cfg.getStr(this, "ptxt", "").isNotBlank()
        if (mode == 0) {
            val fil = Cfg.getStr(this, "fil", "").trim()
            if (fil.isNotEmpty()) c.filigrane(fil)
            c.dessin()
        }
        if (prompt) c.prompteur(Cfg.getStr(this, "ptxt", ""), Cfg.get(this, "pvit", 3) + 1)
        val avant = Cfg.get(this, "bcam", 0) == 0
        if (mode == 1) {
            val err = c.bulle((dm.widthPixels * 0.7).toInt(), false, avant, Opt.RES[Cfg.get(this, "res", 1)], (dm.widthPixels * 0.15).toInt(), (120 * dens).toInt(), true, null, null)
            if (err != null) throw Exception(err)
        } else if (bulleOn) {
            val tp = (Opt.TAILLE[Cfg.get(this, "btaille", 1)] * dens).toInt()
            val err = c.bulle(tp, Cfg.get(this, "bforme", 0) == 0, avant, 480, (12 * dens).toInt(), (80 * dens).toInt(), true, null, null)
            if (err != null) info("Bulle caméra : " + err)
        }
        if (Cfg.get(this, "flot", 1) == 1 || mode == 1) {
            c.panneau({ basculerPause() }, { arreter() }, mode == 0, prompt, mode == 0 && bulleOn,
                { if (etat == 2 || etat == 3) { Marqueurs.ajouter(ecoule()); } },
                { plus?.texteAnime("...", Opt.COULEURS[0], 3000) })
        }
        val cp = CalquesPlus(this)
        plus = cp
        if (Cfg.get(this, "live", 0) == 1) cp.badgeLive()
        if (Cfg.get(this, "vu", 0) == 1) cp.vuMetre { dernierNiveau }
        val tr = Cfg.get(this, "trans", 0) == 1
        if (tr) {
            cp.sousTitres(Cfg.get(this, "tradOn", 0) == 1)
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val t = Transcript(this) { texte, fini -> h.post { surTexte(texte, fini) } }
                if (t.demarrer()) transcript = t else info("Transcription indisponible : " + t.erreur)
            } else info("Transcription : permission micro manquante")
        }
        Marqueurs.reset()
        val intro = Cfg.getStr(this, "introTxt", "").trim()
        if (intro.isNotEmpty()) cp.texteAnime(intro, Opt.COULEURS[Cfg.get(this, "introCol", 0)], 3000)
    }

    private var dernierePhrase = ""
    private fun surTexte(texte: String, fini: Boolean) {
        plus?.texteSousTitre(texte)
        if (fini && texte.isNotBlank()) {
            dernierePhrase = texte
            try { File(filesDir, "dernieres_phrases.txt").appendText(texte + "\n") } catch (e: Exception) {}
        }
    }

    private fun basculerPause() {
        if (etat == 2) pause(true) else if (etat == 3) pause(false)
    }

    @Suppress("DEPRECATION")
    private fun lancerEcran() {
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

        nomSortie = Stock.nomHoro("Enregistrement", "mp4")
        sortie = Stock.creer(this, nomSortie)
        val vt = File(cacheDir, "v_" + System.currentTimeMillis() + ".mp4")
        videoTmp = vt
        val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        mr.setVideoSize(w, hh)
        mr.setVideoFrameRate(fps)
        mr.setVideoEncodingBitRate(debit)
        mr.setOutputFile(vt.absolutePath)
        mr.prepare()
        recorder = mr

        ouvrirCalques(null)
        vd = p.createVirtualDisplay("rec", w, hh, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mr.surface, null, null)

        if (micOn || intOn) {
            val af = File(cacheDir, "a_" + System.currentTimeMillis() + ".m4a")
            val ae = AudioEngine(p, micOn, intOn, af)
            if (ae.demarrer()) {
                audio = ae
                audioTmp = af
            } else {
                info("Son indisponible : la vidéo sera sans son." + (if (ae.erreur.isNotBlank()) " (" + ae.erreur.trim() + ")" else ""))
            }
        }
        mr.start()
        t0 = System.currentTimeMillis()
        pauseTotal = 0L
        etat = 2
        notifier("Enregistrement · " + w + "x" + hh + " · " + fps + " i/s")
    }

    private fun lancerCam() {
        notifier("Ouverture de la caméra...")
        val dm = resources.displayMetrics
        val avant = Cfg.get(this, "bcam", 0) == 0
        val cm = Cam(this, avant, Opt.RES[Cfg.get(this, "res", 1)])
        if (!cm.ouvrir()) { message = "Échec caméra : " + cm.erreur; nettoyerEchec(); return }
        val v = cm.tailleVideo ?: run { message = "Taille vidéo inconnue"; nettoyerEchec(); return }
        val mr = preparerRecorderCam(v, cm.orientationVideo())
        if (mr == null) { cm.fermer(); nettoyerEchec(); return }
        recorder = mr
        ouvrirCalquesAvecCamera(cm, mr.surface)
    }

    /** Variante d'ouvrirCalques() pour le mode caméra seule : branche l'aperçu ET l'enregistrement sur la même session Camera2. */
    private fun ouvrirCalquesAvecCamera(cm: Cam, surfaceVideo: Surface) {
        if (!Settings.canDrawOverlays(this)) { message = "Autorisation d'affichage par-dessus manquante"; nettoyerEchec(); return }
        val c = Calques(this)
        calques = c
        val dm = resources.displayMetrics
        val err = c.bulle((dm.widthPixels * 0.7).toInt(), false, Cfg.get(this, "bcam", 0) == 0, Opt.RES[Cfg.get(this, "res", 1)],
            (dm.widthPixels * 0.15).toInt(), (120 * dm.density).toInt(), true, surfaceVideo) { camPrete ->
            h.post {
                if (etat != 1) return@post
                val r = recorder ?: return@post
                try {
                    r.start()
                    t0 = System.currentTimeMillis()
                    pauseTotal = 0L
                    etat = 2
                    notifier("Caméra en cours")
                } catch (e: Exception) {
                    message = "Échec démarrage enregistrement : " + e.message
                    nettoyerEchec()
                }
            }
        }
        if (err != null) { message = "Échec caméra : " + err; nettoyerEchec(); return }
        if (Cfg.get(this, "flot", 1) == 1) {
            c.panneau({ basculerPause() }, { arreter() }, false, false, false,
                { if (etat == 2 || etat == 3) Marqueurs.ajouter(ecoule()) },
                { plus?.texteAnime("...", Opt.COULEURS[0], 3000) })
        }
        val cp = CalquesPlus(this)
        plus = cp
        if (Cfg.get(this, "live", 0) == 1) cp.badgeLive()
        Marqueurs.reset()
    }

    /**
     * Prépare le MediaRecorder AVANT d'ouvrir la session Camera2 : Camera2 exige la surface
     * d'enregistrement dès la création de session pour que l'aperçu et l'enregistrement
     * cohabitent sans jamais couper l'un ou l'autre.
     */
    private fun preparerRecorderCam(v: android.util.Size, orientation: Int): MediaRecorder? {
        return try {
            val mr = MediaRecorder()
            if (micOn) mr.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (micOn) {
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(128000)
                mr.setAudioSamplingRate(44100)
            }
            mr.setVideoSize(v.width, v.height)
            mr.setVideoFrameRate(min(30, Opt.FPS[Cfg.get(this, "fps", 1)]))
            mr.setVideoEncodingBitRate(Opt.DEBIT[Cfg.get(this, "debit", 2)] * 1000000)
            mr.setOrientationHint(orientation)
            nomSortie = Stock.nomHoro("Camera", "mp4")
            val s = Stock.creer(this, nomSortie)
            sortie = s
            s.appliquer(mr)
            mr.prepare()
            mr
        } catch (e: Exception) {
            message = "Échec préparation caméra : " + e.message
            null
        }
    }

    private fun demarrerCam(cm: Cam) {
        if (etat != 1 || recorder != null) return
        try {
            val v = cm.tailleVideo ?: throw Exception("taille vidéo inconnue")
            val mr = preparerRecorderCam(v, cm.orientationVideo()) ?: throw Exception("préparation impossible")
            recorder = mr
            mr.start()
            t0 = System.currentTimeMillis()
            pauseTotal = 0L
            etat = 2
            notifier("Caméra en cours · " + v.width + "x" + v.height)
        } catch (e: Exception) {
            message = "Échec caméra : " + e.message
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
        try { audio?.arreter() } catch (e: Exception) {}
        audio = null
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        try { calques?.retirerTout() } catch (e: Exception) {}
        calques = null
        try { plus?.retirerTout() } catch (e: Exception) {}
        plus = null
        try { transcript?.arreter() } catch (e: Exception) {}
        transcript = null
        val s = sortie
        if (s != null) Stock.finir(this, s, false)
        sortie = null
        videoTmp?.delete(); videoTmp = null
        audioTmp?.delete(); audioTmp = null
        stopForeground(true)
        if (travaux == 0) stopSelf()
    }

    private fun pause(p: Boolean) {
        if (etat != 2 && etat != 3) return
        try {
            if (p && etat == 2) {
                recorder?.pause()
                audio?.pause = true
                tPause = System.currentTimeMillis()
                etat = 3
            } else if (!p && etat == 3) {
                recorder?.resume()
                audio?.pause = false
                pauseTotal += System.currentTimeMillis() - tPause
                etat = 2
            }
        } catch (e: Exception) {
            message = "Pause impossible : " + e.message
        }
        calques?.majPause(etat == 3)
        notifier(if (etat == 3) "En pause" else "Enregistrement en cours")
    }

    private fun arreter() {
        if (termine) return
        val avant = etat
        if (avant == 0) { if (travaux == 0) stopSelf(); return }
        termine = true
        etat = 0
        h.removeCallbacksAndMessages(null)
        var ok = avant == 2 || avant == 3
        val r = recorder
        if (r != null) {
            try { r.stop() } catch (e: RuntimeException) { ok = false }
            try { r.release() } catch (e: Exception) {}
        } else {
            ok = false
        }
        recorder = null
        try { vd?.release() } catch (e: Exception) {}
        vd = null
        val ae = audio
        audio = null
        try { ae?.arreter() } catch (e: Exception) {}
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        val outro = Cfg.getStr(this, "outroTxt", "").trim()
        if (outro.isNotEmpty()) { plus?.texteAnime(outro, Opt.COULEURS[Cfg.get(this, "outroCol", 0)], 2500) }
        try { transcript?.arreter() } catch (e: Exception) {}
        transcript = null
        h.postDelayed({
            try { calques?.retirerTout() } catch (e: Exception) {}
            calques = null
            try { plus?.retirerTout() } catch (e: Exception) {}
            plus = null
        }, if (outro.isNotEmpty()) 2600 else 0)
        val s = sortie
        sortie = null
        val vt = videoTmp
        val at = audioTmp
        videoTmp = null
        audioTmp = null

        if (s == null) { stopForeground(true); if (travaux == 0) stopSelf(); return }
        if (mode == 1 || vt == null) {
            Stock.finir(this, s, ok)
            message = if (ok) "✅ Sauvegardé : " + nomSortie else "Enregistrement trop court, non conservé."
            vt?.delete(); at?.delete()
            stopForeground(true)
            if (travaux == 0) stopSelf()
            return
        }
        if (!ok) {
            Stock.finir(this, s, false)
            vt.delete(); at?.delete()
            message = "Enregistrement trop court, non conservé."
            stopForeground(true)
            if (travaux == 0) stopSelf()
            return
        }
        message = "Finalisation..."
        notifier("Finalisation de la vidéo...")
        travaux++
        val nom = nomSortie
        Thread {
            var res = false
            var err = ""
            try {
                Stock.fusionner(vt, if (ae != null) at else null, s)
                res = true
            } catch (e: Exception) {
                err = e.message ?: "erreur"
            }
            vt.delete()
            at?.delete()
            h.post {
                Stock.finir(this, s, res)
                message = if (res) "✅ Sauvegardé : " + nom else "Échec de l'enregistrement : " + err
                travaux--
                if (etat == 0 && travaux == 0) {
                    stopForeground(true)
                    stopSelf()
                }
            }
        }.start()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (etat != 0) {
            etat = 0
            try { recorder?.release() } catch (e: Exception) {}
            try { vd?.release() } catch (e: Exception) {}
            try { audio?.arreter() } catch (e: Exception) {}
            try { projection?.stop() } catch (e: Exception) {}
            try { calques?.retirerTout() } catch (e: Exception) {}
            try { plus?.retirerTout() } catch (e: Exception) {}
            try { transcript?.arreter() } catch (e: Exception) {}
        }
        super.onDestroy()
    }
}

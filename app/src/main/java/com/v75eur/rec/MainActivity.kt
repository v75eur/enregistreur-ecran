package com.v75eur.rec

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    private lateinit var bRec: Button
    private lateinit var bPause: Button
    private lateinit var etat: TextView
    private lateinit var eFil: EditText
    private lateinit var ePro: EditText
    private lateinit var eIntro: EditText
    private lateinit var eOutro: EditText
    private var modeEnCours = 0
    private var videoAJouer: Uri? = null
    private val h = Handler(Looper.getMainLooper())
    private val boucle = object : Runnable {
        override fun run() {
            maj()
            h.postDelayed(this, 500)
        }
    }

    private class Item(val uri: Uri?, val nom: String, val info: String)

    private fun ok(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun lp() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun texte(col: LinearLayout, txt: String, taille: Float): TextView {
        val t = TextView(this)
        t.text = txt
        t.textSize = taille
        val p = lp()
        p.topMargin = (8 * resources.displayMetrics.density).toInt()
        col.addView(t, p)
        return t
    }

    private fun bouton(col: LinearLayout, txt: String, couleur: String, f: () -> Unit): Button {
        val b = Button(this)
        b.text = txt
        b.setTextColor(Color.WHITE)
        b.setBackgroundColor(Color.parseColor(couleur))
        b.setOnClickListener { f() }
        val p = lp()
        p.topMargin = (8 * resources.displayMetrics.density).toInt()
        col.addView(b, p)
        return b
    }

    private fun choix(col: LinearLayout, titre: String, opts: List<String>, cle: String, def: Int) {
        texte(col, titre, 14f)
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, opts)
        s.setSelection(Cfg.get(this, cle, def))
        s.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { Cfg.set(this@MainActivity, cle, pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        col.addView(s, lp())
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val sv = ScrollView(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        col.setPadding(pad, pad * 2, pad, pad)
        sv.addView(col)

        texte(col, "🎬 Enregistreur", 22f)
        bRec = bouton(col, "⏺ Enregistrer l'écran", "#dc2626") { preparer(0, null) }
        bouton(col, "🎥 Caméra seule (je parle)", "#7c3aed") { preparer(1, null) }
        bouton(col, "🎞 Vidéo de la galerie + moi", "#1d4ed8") { choisirVideo() }
        bPause = bouton(col, "⏸ Pause", "#374151") { pause() }
        etat = texte(col, "", 15f)
        bouton(col, "📂 Mes enregistrements", "#0f766e") { liste() }
        bouton(col, "⭐ Marqueurs du dernier enregistrement", "#374151") { toast(Marqueurs.texte()) }

        texte(col, "⚙️ Vidéo", 18f)
        choix(col, "Résolution", Opt.RES_TXT, "res", 1)
        choix(col, "Images par seconde", Opt.FPS_TXT, "fps", 1)
        choix(col, "Qualité (débit vidéo)", Opt.DEBIT_TXT, "debit", 2)
        choix(col, "Orientation", Opt.ORI_TXT, "ori", 0)
        choix(col, "Compte à rebours", Opt.CD_TXT, "cd", 1)

        texte(col, "🔊 Son", 18f)
        choix(col, "Source du son", Opt.AUDIO_TXT, "audio", 1)

        texte(col, "🙂 Bulle caméra (ton visage)", 18f)
        choix(col, "Afficher la bulle pendant l'enregistrement d'écran", Opt.OUINON, "bulle", 0)
        choix(col, "Taille", Opt.TAILLE_TXT, "btaille", 1)
        choix(col, "Forme", Opt.FORME_TXT, "bforme", 0)
        choix(col, "Caméra", Opt.CAM_TXT, "bcam", 0)

        texte(col, "🎙 Direct et sous-titres", 18f)
        choix(col, "Badge LIVE clignotant", Opt.OUINON, "live", 0)
        choix(col, "Indicateur de niveau sonore", Opt.OUINON, "vu", 0)
        choix(col, "Transcription en direct (texte de ta voix, besoin d'internet)", Opt.OUINON, "trans", 0)
        texte(col, "⭐ Pendant l'enregistrement : le panneau flottant aura un bouton pour noter un moment fort, et un pour afficher un texte animé.", 12f)

        texte(col, "🎬 Intro / Outro automatiques", 18f)
        texte(col, "Texte au début (vide = aucun) :", 14f)
        eIntro = EditText(this)
        eIntro.setText(Cfg.getStr(this, "introTxt", ""))
        eIntro.setSingleLine(true)
        col.addView(eIntro, lp())
        texte(col, "Texte à la fin (vide = aucun) :", 14f)
        eOutro = EditText(this)
        eOutro.setText(Cfg.getStr(this, "outroTxt", ""))
        eOutro.setSingleLine(true)
        col.addView(eOutro, lp())

        texte(col, "🧰 Outils", 18f)
        choix(col, "Panneau flottant (pause, arrêt, dessin)", Opt.OUINON, "flot", 1)
        choix(col, "Téléprompteur", Opt.OUINON, "prompt", 0)
        choix(col, "Vitesse du téléprompteur", Opt.VIT_TXT, "pvit", 3)
        texte(col, "Texte du téléprompteur :", 14f)
        ePro = EditText(this)
        ePro.setText(Cfg.getStr(this, "ptxt", ""))
        ePro.minLines = 3
        ePro.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        col.addView(ePro, lp())
        texte(col, "Filigrane (texte en bas à droite, vide = aucun) :", 14f)
        eFil = EditText(this)
        eFil.setText(Cfg.getStr(this, "fil", ""))
        eFil.setSingleLine(true)
        col.addView(eFil, lp())
        texte(col, "Les vidéos sont dans la galerie (Films/Enregistreur). Le panneau flottant, le filigrane et le dessin apparaissent dans la vidéo d'écran. Le téléprompteur est surtout utile en mode caméra seule.", 12f)
        setContentView(sv)
    }

    override fun onResume() { super.onResume(); h.post(boucle) }
    override fun onPause() { sauverTextes(); h.removeCallbacks(boucle); super.onPause() }

    private fun sauverTextes() {
        Cfg.setStr(this, "ptxt", ePro.text.toString())
        Cfg.setStr(this, "fil", eFil.text.toString())
        Cfg.setStr(this, "introTxt", eIntro.text.toString())
        Cfg.setStr(this, "outroTxt", eOutro.text.toString())
    }

    private fun envoyer(action: String) {
        try { startService(Intent(this, RecService::class.java).setAction(action)) } catch (e: Exception) { toast("Action impossible : " + e.message) }
    }

    private fun choisirVideo() {
        if (RecService.etat != 0) { toast("Arrête d'abord l'enregistrement en cours."); return }
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "video/*"
        i.addCategory(Intent.CATEGORY_OPENABLE)
        try { startActivityForResult(Intent.createChooser(i, "Choisir une vidéo"), 3) } catch (e: Exception) { toast("Aucune appli pour choisir une vidéo") }
    }

    private fun preparer(mode: Int, vid: Uri?) {
        if (RecService.etat != 0) { envoyer(RecService.A_STOP); return }
        sauverTextes()
        modeEnCours = mode
        videoAJouer = vid
        val besoin = ArrayList<String>()
        val son = Cfg.get(this, "audio", 1)
        if ((son != 0 || Cfg.get(this, "trans", 0) == 1) && !ok(Manifest.permission.RECORD_AUDIO)) besoin.add(Manifest.permission.RECORD_AUDIO)
        val bulle = mode == 1 || vid != null || Cfg.get(this, "bulle", 0) == 1
        if (bulle && !ok(Manifest.permission.CAMERA)) besoin.add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33 && !ok(Manifest.permission.POST_NOTIFICATIONS)) besoin.add(Manifest.permission.POST_NOTIFICATIONS)
        if (besoin.isEmpty()) suite() else requestPermissions(besoin.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc != 1) return
        if (Cfg.get(this, "audio", 1) != 0 && !ok(Manifest.permission.RECORD_AUDIO)) toast("Micro refusé : pas de son.")
        if ((modeEnCours == 1) && !ok(Manifest.permission.CAMERA)) { toast("La caméra est nécessaire pour ce mode."); return }
        suite()
    }

    private fun suite() {
        val besoinOverlay = modeEnCours == 1 || videoAJouer != null || Cfg.get(this, "bulle", 0) == 1 ||
            Cfg.get(this, "flot", 1) == 1 || Cfg.getStr(this, "fil", "").isNotBlank() || Cfg.get(this, "prompt", 0) == 1 ||
            Cfg.get(this, "live", 0) == 1 || Cfg.get(this, "vu", 0) == 1 || Cfg.get(this, "trans", 0) == 1
        if (besoinOverlay && !Settings.canDrawOverlays(this)) {
            toast("Autorise « Afficher par-dessus les autres applis » pour Enregistreur, puis reviens et relance.")
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))) } catch (e: Exception) {}
            return
        }
        if (modeEnCours == 1) {
            val i = Intent(this, RecService::class.java).setAction(RecService.A_START)
            i.putExtra("mode", 1)
            lancerService(i)
            moveTaskToBack(true)
        } else {
            try {
                val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(m.createScreenCaptureIntent(), 2)
            } catch (e: Exception) {
                toast("Capture d'écran impossible : " + e.message)
            }
        }
    }

    private fun lancerService(i: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {
            toast("Impossible de démarrer : " + e.message)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
        if (rc == 3) {
            val u = data?.data
            if (res == RESULT_OK && u != null) preparer(0, u)
            return
        }
        if (rc != 2) return
        if (res != RESULT_OK || data == null) { toast("Autorisation refusée."); return }
        val i = Intent(this, RecService::class.java).setAction(RecService.A_START)
        i.putExtra("code", res)
        i.putExtra("data", data)
        i.putExtra("mode", 0)
        i.putExtra("bulle", videoAJouer != null)
        lancerService(i)
        val v = videoAJouer
        if (v != null) {
            val pi = Intent(this, PlayerActivity::class.java)
            pi.data = v
            pi.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            pi.putExtra("delai", Opt.CD[Cfg.get(this, "cd", 1)] + 2)
            startActivity(pi)
        } else {
            moveTaskToBack(true)
        }
    }

    private fun pause() {
        if (RecService.etat == 2) envoyer(RecService.A_PAUSE)
        else if (RecService.etat == 3) envoyer(RecService.A_RESUME)
    }

    private fun fmt(ms: Long): String {
        val n = ms / 1000
        return String.format("%02d:%02d", n / 60, n % 60)
    }

    private fun maj() {
        val e = RecService.etat
        bRec.text = if (e == 0) "⏺ Enregistrer l'écran" else "⏹ Arrêter"
        bPause.text = if (e == 3) "▶ Reprendre" else "⏸ Pause"
        bPause.isEnabled = e == 2 || e == 3
        etat.text = when (e) {
            1 -> "Préparation..."
            2 -> "🔴 Enregistrement : " + fmt(RecService.ecoule())
            3 -> "⏸ En pause : " + fmt(RecService.ecoule())
            else -> if (RecService.message.isEmpty()) "Prêt." else RecService.message
        }
    }

    private fun lister(): List<Item> {
        val out = ArrayList<Item>()
        if (Build.VERSION.SDK_INT >= 29) {
            val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val cur = contentResolver.query(
                base,
                arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE),
                MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?", arrayOf("Movies/Enregistreur%"),
                MediaStore.Video.Media.DATE_ADDED + " DESC"
            )
            cur?.use {
                while (it.moveToNext()) {
                    val id = it.getLong(0)
                    val nom = it.getString(1) ?: "?"
                    val info = fmt(it.getLong(2)) + " · " + (it.getLong(3) / 1048576) + " Mo"
                    out.add(Item(ContentUris.withAppendedId(base, id), nom, info))
                }
            }
        } else {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            dir?.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { out.add(Item(null, it.name, it.absolutePath)) }
        }
        return out
    }

    private fun liste() {
        val l = try { lister() } catch (e: Exception) { toast("Lecture impossible : " + e.message); return }
        if (l.isEmpty()) { toast("Aucun enregistrement pour le moment."); return }
        val noms = l.map { it.nom + "\n" + it.info }.toTypedArray<CharSequence>()
        AlertDialog.Builder(this).setTitle("📂 Enregistrements").setItems(noms) { _, i -> actions(l[i]) }.setNegativeButton("Fermer", null).show()
    }

    private fun actions(it: Item) {
        val u = it.uri
        if (u == null) { toast("Fichier : " + it.info); return }
        AlertDialog.Builder(this).setTitle(it.nom)
            .setItems(arrayOf<CharSequence>("▶ Lire", "📤 Partager", "✂️ Découper", "🖼 Extraire une image", "🗑 Supprimer")) { _, i ->
                try {
                    when (i) {
                        0 -> startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        1 -> {
                            val s = Intent(Intent.ACTION_SEND)
                            s.type = "video/mp4"
                            s.putExtra(Intent.EXTRA_STREAM, u)
                            s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            startActivity(Intent.createChooser(s, "Partager"))
                        }
                        2 -> decouper(u)
                        3 -> image(u)
                        4 -> AlertDialog.Builder(this).setMessage("Supprimer cet enregistrement ?")
                            .setPositiveButton("Oui") { _, _ ->
                                try { contentResolver.delete(u, null, null); toast("Supprimé") } catch (e: Exception) { toast("Suppression impossible : " + e.message) }
                            }.setNegativeButton("Non", null).show()
                    }
                } catch (e: Exception) {
                    toast("Impossible : " + e.message)
                }
            }.setNegativeButton("Fermer", null).show()
    }

    private fun decouper(u: Uri) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val q = (16 * resources.displayMetrics.density).toInt()
        col.setPadding(q, q, q, q)
        val a = EditText(this)
        a.hint = "Début en secondes (ex. 0)"
        a.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val b = EditText(this)
        b.hint = "Fin en secondes (ex. 30)"
        b.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        col.addView(a, lp())
        col.addView(b, lp())
        AlertDialog.Builder(this).setTitle("✂️ Découper").setView(col)
            .setPositiveButton("Découper") { _, _ ->
                val d = a.text.toString().toDoubleOrNull() ?: 0.0
                val f = b.text.toString().toDoubleOrNull()
                if (f == null || f <= d) { toast("Fin invalide"); return@setPositiveButton }
                toast("Découpe en cours...")
                Thread {
                    val r = try { Stock.decouper(this, u, d, f) } catch (e: Exception) { "Échec : " + e.message }
                    runOnUiThread { toast(r) }
                }.start()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun image(u: Uri) {
        val e = EditText(this)
        e.hint = "Seconde (ex. 3)"
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        AlertDialog.Builder(this).setTitle("🖼 Extraire une image").setView(e)
            .setPositiveButton("Extraire") { _, _ ->
                val s = e.text.toString().toDoubleOrNull() ?: 0.0
                Thread {
                    val r = try { sauverImage(u, s) } catch (x: Exception) { "Échec : " + x.message }
                    runOnUiThread { toast(r) }
                }.start()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun sauverImage(u: Uri, s: Double): String {
        val m = MediaMetadataRetriever()
        val bm = try {
            m.setDataSource(this, u)
            m.getFrameAtTime((s * 1000000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
        } finally {
            try { m.release() } catch (e: Exception) {}
        } ?: return "Image introuvable à cet instant"
        val nom = Stock.nomHoro("Image", "jpg")
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.Images.Media.DISPLAY_NAME, nom)
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Enregistreur")
            val iu = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return "Galerie inaccessible"
            contentResolver.openOutputStream(iu)?.use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            return "🖼 Image enregistrée dans Pictures/Enregistreur"
        }
        val dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return "Stockage indisponible"
        dir.mkdirs()
        val f = File(dir, nom)
        FileOutputStream(f).use { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        return "Image : " + f.absolutePath
    }
}

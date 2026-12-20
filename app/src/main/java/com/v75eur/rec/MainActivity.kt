package com.v75eur.rec

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var bRec: Button
    private lateinit var bPause: Button
    private lateinit var etat: TextView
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

        texte(col, "🎬 Enregistreur d'écran", 22f)
        bRec = bouton(col, "⏺ Démarrer l'enregistrement", "#dc2626") { cliquer() }
        bPause = bouton(col, "⏸ Pause", "#374151") { pause() }
        etat = texte(col, "", 15f)
        bouton(col, "📂 Mes enregistrements", "#0f766e") { liste() }

        texte(col, "⚙️ Réglages", 18f)
        choix(col, "Résolution", Opt.RES_TXT, "res", 1)
        choix(col, "Images par seconde", Opt.FPS_TXT, "fps", 1)
        choix(col, "Qualité (débit vidéo)", Opt.DEBIT_TXT, "debit", 2)
        choix(col, "Orientation", Opt.ORI_TXT, "ori", 0)
        choix(col, "Son", Opt.AUDIO_TXT, "audio", 1)
        choix(col, "Compte à rebours", Opt.CD_TXT, "cd", 1)
        texte(col, "Les vidéos sont enregistrées dans la galerie (dossier Films/Enregistreur). Le son interne du téléphone arrive dans la prochaine version.", 12f)
        setContentView(sv)
    }

    override fun onResume() { super.onResume(); h.post(boucle) }
    override fun onPause() { h.removeCallbacks(boucle); super.onPause() }

    private fun envoyer(action: String) {
        try {
            startService(Intent(this, RecService::class.java).setAction(action))
        } catch (e: Exception) {
            toast("Action impossible : " + e.message)
        }
    }

    private fun cliquer() {
        if (RecService.etat != 0) { envoyer(RecService.A_STOP); return }
        val besoin = ArrayList<String>()
        if (Cfg.get(this, "audio", 1) == 1 && !ok(Manifest.permission.RECORD_AUDIO)) besoin.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !ok(Manifest.permission.POST_NOTIFICATIONS)) besoin.add(Manifest.permission.POST_NOTIFICATIONS)
        if (besoin.isEmpty()) capture() else requestPermissions(besoin.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc == 1) {
            if (Cfg.get(this, "audio", 1) == 1 && !ok(Manifest.permission.RECORD_AUDIO)) toast("Micro refusé : l'enregistrement se fera sans son.")
            capture()
        }
    }

    private fun capture() {
        try {
            val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(m.createScreenCaptureIntent(), 2)
        } catch (e: Exception) {
            toast("Capture d'écran impossible : " + e.message)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
        if (rc != 2) return
        if (res != RESULT_OK || data == null) { toast("Autorisation refusée."); return }
        val i = Intent(this, RecService::class.java).setAction(RecService.A_START)
        i.putExtra("code", res)
        i.putExtra("data", data)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            moveTaskToBack(true)
        } catch (e: Exception) {
            toast("Impossible de démarrer : " + e.message)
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
        bRec.text = if (e == 0) "⏺ Démarrer l'enregistrement" else "⏹ Arrêter"
        bPause.text = if (e == 3) "▶ Reprendre" else "⏸ Pause"
        bPause.isEnabled = e == 2 || e == 3
        etat.text = when (e) {
            1 -> "Compte à rebours..."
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
            dir?.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
                out.add(Item(null, it.name, it.absolutePath))
            }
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
            .setItems(arrayOf<CharSequence>("▶ Lire", "📤 Partager", "🗑 Supprimer")) { _, i ->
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
                        2 -> AlertDialog.Builder(this).setMessage("Supprimer cet enregistrement ?")
                            .setPositiveButton("Oui") { _, _ ->
                                try { contentResolver.delete(u, null, null); toast("Supprimé") } catch (e: Exception) { toast("Suppression impossible : " + e.message) }
                            }.setNegativeButton("Non", null).show()
                    }
                } catch (e: Exception) {
                    toast("Impossible : " + e.message)
                }
            }.setNegativeButton("Fermer", null).show()
    }
}

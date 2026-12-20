package com.v75eur.rec

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max

class DessinVue(c: Context) : View(c) {
    private val traits = ArrayList<Pair<Path, Paint>>()
    private var cur: Path? = null
    private val couleurs = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.WHITE, Color.BLACK)
    private var ic = 0

    fun couleurSuivante() { ic = (ic + 1) % couleurs.size }
    fun effacer() { traits.clear(); invalidate() }

    override fun onDraw(cv: Canvas) {
        for (t in traits) cv.drawPath(t.first, t.second)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                val p = Path()
                p.moveTo(e.x, e.y)
                val pt = Paint(Paint.ANTI_ALIAS_FLAG)
                pt.color = couleurs[ic]
                pt.style = Paint.Style.STROKE
                pt.strokeWidth = 10f
                pt.strokeCap = Paint.Cap.ROUND
                pt.strokeJoin = Paint.Join.ROUND
                traits.add(Pair(p, pt))
                cur = p
            }
            MotionEvent.ACTION_MOVE -> { cur?.lineTo(e.x, e.y) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cur = null }
        }
        invalidate()
        return true
    }
}

/** Tout ce qui s'affiche par-dessus les autres applis : bulle caméra, panneau, dessin, téléprompteur, filigrane. */
class Calques(private val c: Context) {
    private val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h = Handler(Looper.getMainLooper())
    private val d = c.resources.displayMetrics.density
    private val vues = ArrayList<View>()
    private var cam: Cam? = null
    private var dessin: DessinVue? = null
    private var dessinLp: WindowManager.LayoutParams? = null
    private var dessinActif = false
    private var prompt: View? = null
    private var bulleV: View? = null
    private var btnPause: TextView? = null
    private val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

    private fun params(w: Int, hh: Int, tactile: Boolean): WindowManager.LayoutParams {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!tactile) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val p = WindowManager.LayoutParams(w, hh, type, f, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        return p
    }

    private fun ajouter(v: View, p: WindowManager.LayoutParams) {
        wm.addView(v, p)
        vues.add(v)
    }

    private fun drag(p: WindowManager.LayoutParams, v: View): View.OnTouchListener {
        var sx = 0f
        var sy = 0f
        var ox = 0
        var oy = 0
        return View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y }
                MotionEvent.ACTION_MOVE -> {
                    p.x = ox + (e.rawX - sx).toInt()
                    p.y = oy + (e.rawY - sy).toInt()
                    try { wm.updateViewLayout(v, p) } catch (x: Exception) {}
                }
            }
            true
        }
    }

    /** Bulle caméra. Renvoie un message d'erreur ou null. */
    fun bulle(taille: Int, ronde: Boolean, avant: Boolean, cible: Int, x: Int, y: Int, deplacable: Boolean, onPret: ((Cam, SurfaceTexture) -> Unit)?): String? {
        val cm = Cam(c, avant, cible)
        val err = cm.ouvrir()
        if (err != null) return err
        cam = cm
        val pv = cm.preview ?: return "aperçu indisponible"
        val portrait = cm.deg == 0 || cm.deg == 180
        val asp = if (portrait) pv.height.toDouble() / pv.width else pv.width.toDouble() / pv.height
        val tw: Int
        val th: Int
        if (asp <= 1.0) { tw = taille; th = (taille / asp).toInt() } else { th = taille; tw = (taille * asp).toInt() }
        val fl = FrameLayout(c)
        fl.setBackgroundColor(Color.BLACK)
        val tv = TextureView(c)
        fl.addView(tv, FrameLayout.LayoutParams(tw, th, Gravity.CENTER))
        fl.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                if (ronde) o.setOval(0, 0, v.width, v.height) else o.setRoundRect(0, 0, v.width, v.height, 16 * d)
            }
        }
        fl.clipToOutline = true
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, hh: Int) {
                try {
                    val k = cm.camera ?: return
                    k.setPreviewTexture(st)
                    k.startPreview()
                    onPret?.invoke(cm, st)
                } catch (e: Exception) {
                }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, hh: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        val p = params(taille, taille, true)
        p.x = x
        p.y = y
        if (deplacable) fl.setOnTouchListener(drag(p, fl))
        ajouter(fl, p)
        bulleV = fl
        return null
    }

    private fun bt(col: LinearLayout, txt: String, f: () -> Unit): TextView {
        val t = TextView(c)
        t.text = txt
        t.textSize = 20f
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.minWidth = (44 * d).toInt()
        val q = (8 * d).toInt()
        t.setPadding(q, q, q, q)
        t.setOnClickListener { f() }
        col.addView(t)
        return t
    }

    fun panneau(onPause: () -> Unit, onStop: () -> Unit, avecDessin: Boolean, avecPrompt: Boolean, avecBulle: Boolean) {
        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(Color.argb(170, 17, 17, 17))
        val poignee = bt(col, "≡") {}
        btnPause = bt(col, "⏸") { onPause() }
        bt(col, "⏹") { onStop() }
        if (avecDessin) {
            bt(col, "✏️") { basculerDessin() }
            bt(col, "🎨") { dessin?.couleurSuivante() }
            bt(col, "🧽") { dessin?.effacer() }
        }
        if (avecPrompt) bt(col, "📜") { val v = prompt; if (v != null) v.visibility = if (v.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        if (avecBulle) bt(col, "🙂") { val v = bulleV; if (v != null) v.visibility = if (v.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        p.x = (8 * d).toInt()
        p.y = (200 * d).toInt()
        poignee.setOnTouchListener(drag(p, col))
        ajouter(col, p)
    }

    fun majPause(enPause: Boolean) { btnPause?.text = if (enPause) "▶" else "⏸" }

    fun dessin() {
        val dv = DessinVue(c)
        val p = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, false)
        dessin = dv
        dessinLp = p
        ajouter(dv, p)
    }

    private fun basculerDessin() {
        val dv = dessin ?: return
        val p = dessinLp ?: return
        dessinActif = !dessinActif
        p.flags = if (dessinActif) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(dv, p) } catch (e: Exception) {}
    }

    fun prompteur(texte: String, vitesse: Int) {
        val sv = ScrollView(c)
        sv.setBackgroundColor(Color.argb(150, 0, 0, 0))
        val t = TextView(c)
        t.text = "\n\n" + texte + "\n\n\n\n\n\n\n\n\n\n"
        t.textSize = 28f
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER_HORIZONTAL
        val q = (16 * d).toInt()
        t.setPadding(q, q, q, q)
        sv.addView(t)
        val dm = c.resources.displayMetrics
        ajouter(sv, params(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.4).toInt(), false))
        prompt = sv
        val pas = max(1, (vitesse * d * 0.4f).toInt())
        val r = object : Runnable {
            override fun run() {
                sv.scrollBy(0, pas)
                h.postDelayed(this, 60)
            }
        }
        h.postDelayed(r, 60)
    }

    fun filigrane(texte: String) {
        val t = TextView(c)
        t.text = texte
        t.textSize = 16f
        t.setTextColor(Color.argb(190, 255, 255, 255))
        t.setShadowLayer(4f, 1f, 1f, Color.BLACK)
        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        p.gravity = Gravity.BOTTOM or Gravity.END
        p.x = (12 * d).toInt()
        p.y = (30 * d).toInt()
        ajouter(t, p)
    }

    fun retirerTout() {
        h.removeCallbacksAndMessages(null)
        for (v in vues) { try { wm.removeView(v) } catch (e: Exception) {} }
        vues.clear()
        cam?.fermer()
        cam = null
        dessin = null
        prompt = null
        bulleV = null
        btnPause = null
    }
}

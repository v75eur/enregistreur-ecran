package com.v75eur.rec

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView

/** Lit une vidéo de la galerie en plein écran pendant que l'écran est enregistré. */
class PlayerActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val u = intent.data
        if (u == null) { finish(); return }
        val delai = intent.getIntExtra("delai", 2)
        val vv = VideoView(this)
        val mc = MediaController(this)
        mc.setAnchorView(vv)
        vv.setMediaController(mc)
        val fl = FrameLayout(this)
        fl.setBackgroundColor(Color.BLACK)
        fl.addView(vv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        vv.setVideoURI(u)
        vv.setOnPreparedListener { mp -> vv.postDelayed({ mp.start() }, delai * 1000L) }
        vv.setOnCompletionListener { finish() }
        setContentView(fl)
    }
}

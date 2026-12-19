package com.v75eur.rec

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val t = TextView(this)
        t.text = "🎬 Enregistreur d'écran\n\nSquelette OK : la compilation fonctionne."
        t.textSize = 20f
        t.setPadding(48, 160, 48, 48)
        setContentView(t)
    }
}

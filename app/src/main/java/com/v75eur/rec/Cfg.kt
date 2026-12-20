package com.v75eur.rec

import android.content.Context

object Opt {
    val RES = intArrayOf(480, 720, 1080)
    val RES_TXT = listOf("480p (léger)", "720p (recommandé)", "1080p (lourd)")
    val FPS = intArrayOf(24, 30, 60)
    val FPS_TXT = listOf("24 images/s", "30 images/s", "60 images/s")
    val DEBIT = intArrayOf(1, 2, 4, 6, 8, 12)
    val DEBIT_TXT = listOf("1 Mb/s (petit fichier)", "2 Mb/s", "4 Mb/s (recommandé)", "6 Mb/s", "8 Mb/s", "12 Mb/s (haute qualité)")
    val ORI_TXT = listOf("Auto (comme l'écran)", "Portrait", "Paysage")
    val AUDIO_TXT = listOf("Aucun son", "Micro")
    val CD = intArrayOf(0, 3, 5, 10)
    val CD_TXT = listOf("Aucun", "3 secondes", "5 secondes", "10 secondes")
}

object Cfg {
    private fun p(c: Context) = c.getSharedPreferences("rec", Context.MODE_PRIVATE)
    fun get(c: Context, k: String, d: Int): Int = p(c).getInt(k, d)
    fun set(c: Context, k: String, v: Int) { p(c).edit().putInt(k, v).apply() }
}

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
    val AUDIO_TXT = listOf("Aucun son", "Micro", "Son interne (Android 10+)", "Micro + son interne (Android 10+)")
    val CD = intArrayOf(0, 3, 5, 10)
    val CD_TXT = listOf("Aucun", "3 secondes", "5 secondes", "10 secondes")
    val OUINON = listOf("Non", "Oui")
    val TAILLE = intArrayOf(90, 130, 180)
    val TAILLE_TXT = listOf("Petite", "Moyenne", "Grande")
    val FORME_TXT = listOf("Ronde", "Carrée")
    val CAM_TXT = listOf("Caméra avant", "Caméra arrière")
    val VIT_TXT = listOf("1 (lent)", "2", "3", "4", "5", "6", "7", "8", "9", "10 (rapide)")
    val COULEURS_TXT = listOf("Blanc", "Jaune", "Rouge", "Vert", "Cyan")
    val COULEURS = intArrayOf(android.graphics.Color.WHITE, android.graphics.Color.YELLOW, android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.CYAN)
    val DUREE_TXT = listOf("2 s", "3 s", "4 s", "5 s", "7 s")
    val DUREE = longArrayOf(2000, 3000, 4000, 5000, 7000)
}

object Cfg {
    private fun p(c: Context) = c.getSharedPreferences("rec", Context.MODE_PRIVATE)
    fun get(c: Context, k: String, d: Int): Int = p(c).getInt(k, d)
    fun set(c: Context, k: String, v: Int) { p(c).edit().putInt(k, v).apply() }
    fun getStr(c: Context, k: String, d: String): String = p(c).getString(k, d) ?: d
    fun setStr(c: Context, k: String, v: String) { p(c).edit().putString(k, v).apply() }
}

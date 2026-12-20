package com.v75eur.rec

import android.content.Context

/** Liste des moments forts notés pendant l'enregistrement (temps en ms depuis le départ). */
object Marqueurs {
    private val l = ArrayList<Long>()
    fun reset() { l.clear() }
    fun ajouter(ms: Long) { l.add(ms) }
    fun liste(): List<Long> = l.toList()
    fun texte(): String {
        if (l.isEmpty()) return "Aucun marqueur."
        return l.mapIndexed { i, t -> val s = t / 1000; (i + 1).toString() + ". " + String.format("%02d:%02d", s / 60, s % 60) }.joinToString("\n")
    }
}

package com.v75eur.rec

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/** Transcription continue : relance le moteur Android toutes les fois qu'il s'arrête. */
class Transcript(private val c: Context, private val onTexte: (String, Boolean) -> Unit) {
    private var sr: SpeechRecognizer? = null
    private val h = Handler(Looper.getMainLooper())
    @Volatile var actif = false
        private set
    @Volatile var erreur = ""

    private fun intentEcoute(): Intent {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("fr", "FR").toString())
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        return i
    }

    fun demarrer(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { erreur = "reconnaissance vocale indisponible sur ce téléphone"; return false }
        actif = true
        relancer()
        return true
    }

    private fun relancer() {
        if (!actif) return
        try { sr?.destroy() } catch (e: Exception) {}
        val r = SpeechRecognizer.createSpeechRecognizer(c)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle) {
                val l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!l.isNullOrEmpty()) onTexte(l[0], true)
                h.postDelayed({ relancer() }, 200)
            }
            override fun onPartialResults(b: Bundle) {
                val l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!l.isNullOrEmpty()) onTexte(l[0], false)
            }
            override fun onError(code: Int) {
                h.postDelayed({ relancer() }, 400)
            }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        sr = r
        try { r.startListening(intentEcoute()) } catch (e: Exception) { h.postDelayed({ relancer() }, 500) }
    }

    fun arreter() {
        actif = false
        h.removeCallbacksAndMessages(null)
        try { sr?.stopListening() } catch (e: Exception) {}
        try { sr?.destroy() } catch (e: Exception) {}
        sr = null
    }
}

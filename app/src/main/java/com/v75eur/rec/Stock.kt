package com.v75eur.rec

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.HashMap
import java.util.Locale

class Sortie(val nom: String, val uri: Uri?, val fichier: File?, val pfd: ParcelFileDescriptor?) {
    fun appliquer(mr: MediaRecorder) {
        val p = pfd
        if (p != null) mr.setOutputFile(p.fileDescriptor) else mr.setOutputFile(fichier!!.absolutePath)
    }
    fun muxer(): MediaMuxer {
        val p = pfd
        return if (p != null) MediaMuxer(p.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        else MediaMuxer(fichier!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }
    fun flux(): OutputStream {
        val p = pfd
        return if (p != null) ParcelFileDescriptor.AutoCloseOutputStream(p) else FileOutputStream(fichier!!)
    }
}

object Stock {
    fun nomHoro(prefixe: String, ext: String): String =
        prefixe + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + ext

    fun creer(c: Context, nom: String): Sortie {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.Video.Media.DISPLAY_NAME, nom)
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Enregistreur")
            v.put(MediaStore.Video.Media.IS_PENDING, 1)
            val u = c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: throw Exception("galerie inaccessible")
            val p = c.contentResolver.openFileDescriptor(u, "rw") ?: throw Exception("fichier inaccessible")
            return Sortie(nom, u, null, p)
        }
        val dir = c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: throw Exception("stockage indisponible")
        dir.mkdirs()
        return Sortie(nom, null, File(dir, nom), null)
    }

    fun finir(c: Context, s: Sortie, ok: Boolean) {
        try { s.pfd?.close() } catch (e: Exception) {}
        try {
            val u = s.uri
            if (u != null) {
                if (ok) {
                    val v = ContentValues()
                    v.put(MediaStore.Video.Media.IS_PENDING, 0)
                    c.contentResolver.update(u, v, null, null)
                } else {
                    c.contentResolver.delete(u, null, null)
                }
            } else if (!ok) {
                s.fichier?.delete()
            }
        } catch (e: Exception) {
        }
    }

    private fun piste(ex: MediaExtractor, prefixe: String): Int {
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (m.startsWith(prefixe)) return i
        }
        return -1
    }

    private fun copier(ex: MediaExtractor, piste: Int, mux: MediaMuxer, cible: Int) {
        ex.selectTrack(piste)
        ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        val buf = ByteBuffer.allocate(4 shl 20)
        val bi = MediaCodec.BufferInfo()
        while (true) {
            val n = ex.readSampleData(buf, 0)
            if (n < 0) break
            bi.offset = 0
            bi.size = n
            bi.presentationTimeUs = ex.sampleTime
            bi.flags = ex.sampleFlags
            mux.writeSampleData(cible, buf, bi)
            ex.advance()
        }
    }

    /** Fusionne la vidéo (sans son) et la piste audio dans le fichier final. */
    fun fusionner(video: File, audio: File?, s: Sortie) {
        if (audio == null || !audio.exists() || audio.length() < 2000) {
            val o = s.flux()
            FileInputStream(video).use { i -> o.use { out -> i.copyTo(out) } }
            return
        }
        val mux = s.muxer()
        val ev = MediaExtractor()
        val ea = MediaExtractor()
        try {
            ev.setDataSource(video.absolutePath)
            ea.setDataSource(audio.absolutePath)
            val pv = piste(ev, "video/")
            val pa = piste(ea, "audio/")
            if (pv < 0) throw Exception("piste vidéo absente")
            val mv = mux.addTrack(ev.getTrackFormat(pv))
            val ma = if (pa >= 0) mux.addTrack(ea.getTrackFormat(pa)) else -1
            mux.start()
            copier(ev, pv, mux, mv)
            if (ma >= 0) copier(ea, pa, mux, ma)
            mux.stop()
        } finally {
            try { ev.release() } catch (e: Exception) {}
            try { ea.release() } catch (e: Exception) {}
            try { mux.release() } catch (e: Exception) {}
        }
    }

    /** Découpe une vidéo entre deux instants (en secondes). Renvoie un message. */
    fun decouper(c: Context, src: Uri, debutS: Double, finS: Double): String {
        val ex = MediaExtractor()
        var s: Sortie? = null
        var ok = false
        var err = ""
        var mux: MediaMuxer? = null
        try {
            ex.setDataSource(c, src, null)
            s = creer(c, nomHoro("Decoupe", "mp4"))
            mux = s.muxer()
            val map = HashMap<Int, Int>()
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("video/") || m.startsWith("audio/")) {
                    map[i] = mux.addTrack(f)
                    ex.selectTrack(i)
                }
            }
            if (map.isEmpty()) throw Exception("aucune piste")
            mux.start()
            ex.seekTo((debutS * 1000000).toLong(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val finUs = (finS * 1000000).toLong()
            var base = -1L
            val buf = ByteBuffer.allocate(4 shl 20)
            val bi = MediaCodec.BufferInfo()
            while (true) {
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val t = ex.sampleTime
                if (t > finUs) break
                val pi = ex.sampleTrackIndex
                if (base < 0) base = t
                if (t >= base) {
                    bi.offset = 0
                    bi.size = n
                    bi.presentationTimeUs = t - base
                    bi.flags = ex.sampleFlags
                    mux.writeSampleData(map[pi]!!, buf, bi)
                }
                ex.advance()
            }
            mux.stop()
            ok = true
        } catch (e: Exception) {
            err = e.message ?: "erreur"
        } finally {
            try { ex.release() } catch (e: Exception) {}
            try { mux?.release() } catch (e: Exception) {}
            if (s != null) finir(c, s, ok)
        }
        return if (ok) "✂️ Découpe enregistrée dans Films/Enregistreur" else "Échec de la découpe : " + err
    }
}

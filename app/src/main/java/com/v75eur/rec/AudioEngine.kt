package com.v75eur.rec

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import java.io.File
import java.nio.ByteOrder
import kotlin.math.max

/** Micro et/ou son interne, mixés en mono 44,1 kHz et encodés en AAC (fichier .m4a). */
class AudioEngine(
    private val proj: MediaProjection?,
    private val mic: Boolean,
    private val interne: Boolean,
    private val sortie: File
) {
    @Volatile var pause = false
    @Volatile private var actif = false
    @Volatile var erreur = ""
    private var micRec: AudioRecord? = null
    private var intRec: AudioRecord? = null
    private var th: Thread? = null
    private var enc: MediaCodec? = null
    private var mux: MediaMuxer? = null
    private var piste = -1
    private var mstart = false
    private val bi = MediaCodec.BufferInfo()
    private val SR = 44100
    private val N = 2048

    @SuppressLint("MissingPermission")
    fun demarrer(): Boolean {
        try {
            val minB = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val tb = max(minB, N * 2) * 4
            if (mic) {
                try {
                    val r = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, tb)
                    if (r.state == AudioRecord.STATE_INITIALIZED) micRec = r else r.release()
                } catch (e: Exception) {
                    erreur = "micro : " + e.message
                }
            }
            if (interne && proj != null && Build.VERSION.SDK_INT >= 29) {
                try {
                    val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                    val fmt = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SR)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                    val r = AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg).setAudioFormat(fmt).setBufferSizeInBytes(tb).build()
                    if (r.state == AudioRecord.STATE_INITIALIZED) intRec = r else r.release()
                } catch (e: Exception) {
                    erreur += " son interne : " + e.message
                }
            }
            if (micRec == null && intRec == null) return false

            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SR, 1)
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, N * 4)
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            e.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            e.start()
            enc = e
            mux = MediaMuxer(sortie.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            micRec?.startRecording()
            intRec?.startRecording()
            actif = true
            val t = Thread { boucle() }
            th = t
            t.start()
            return true
        } catch (e: Exception) {
            erreur += " " + e.message
            liberer()
            return false
        }
    }

    fun arreter() {
        actif = false
        try { th?.join(6000) } catch (e: Exception) {}
    }

    private fun lire(r: AudioRecord, a: ShortArray): Int {
        var off = 0
        while (off < N) {
            val n = r.read(a, off, N - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun boucle() {
        val a = ShortArray(N)
        val b = ShortArray(N)
        val m = ShortArray(N)
        var total = 0L
        try {
            while (actif) {
                var nm = 0
                var ni = 0
                val mr = micRec
                val ir = intRec
                if (mr != null) nm = lire(mr, a)
                if (ir != null) ni = lire(ir, b)
                val n = max(nm, ni)
                if (n <= 0) { Thread.sleep(20); continue }
                if (pause) continue
                for (i in 0 until n) {
                    var s = 0
                    if (i < nm) s += a[i].toInt()
                    if (i < ni) s += b[i].toInt()
                    m[i] = s.coerceIn(-32768, 32767).toShort()
                }
                envoyer(m, n, total)
                total += n
            }
        } catch (e: Exception) {
            erreur += " boucle : " + e.message
        }
        fin(total)
    }

    private fun envoyer(m: ShortArray, n: Int, total: Long) {
        val e = enc ?: return
        for (essai in 0 until 50) {
            drain(false)
            val i = e.dequeueInputBuffer(10000)
            if (i >= 0) {
                val buf = e.getInputBuffer(i) ?: return
                buf.clear()
                buf.order(ByteOrder.LITTLE_ENDIAN)
                buf.asShortBuffer().put(m, 0, n)
                e.queueInputBuffer(i, 0, n * 2, total * 1000000L / SR, 0)
                return
            }
        }
    }

    private fun drain(fin: Boolean) {
        val e = enc ?: return
        val mx = mux ?: return
        var attentes = 0
        while (true) {
            val i = e.dequeueOutputBuffer(bi, if (fin) 10000L else 0L)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!fin) return
                attentes++
                if (attentes > 200) return
            } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                piste = mx.addTrack(e.outputFormat)
                mx.start()
                mstart = true
            } else if (i >= 0) {
                val ob = e.getOutputBuffer(i)
                if ((bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bi.size = 0
                if (bi.size > 0 && mstart && ob != null) {
                    ob.position(bi.offset)
                    ob.limit(bi.offset + bi.size)
                    mx.writeSampleData(piste, ob, bi)
                }
                e.releaseOutputBuffer(i, false)
                if ((bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
            }
        }
    }

    private fun fin(total: Long) {
        try {
            val e = enc
            if (e != null) {
                for (t in 0 until 50) {
                    val i = e.dequeueInputBuffer(20000)
                    if (i >= 0) {
                        e.queueInputBuffer(i, 0, 0, total * 1000000L / SR, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        break
                    } else {
                        drain(false)
                    }
                }
                drain(true)
            }
        } catch (e: Exception) {
            erreur += " fin : " + e.message
        }
        liberer()
    }

    private fun liberer() {
        try { micRec?.stop() } catch (e: Exception) {}
        try { micRec?.release() } catch (e: Exception) {}
        try { intRec?.stop() } catch (e: Exception) {}
        try { intRec?.release() } catch (e: Exception) {}
        micRec = null
        intRec = null
        try { enc?.stop() } catch (e: Exception) {}
        try { enc?.release() } catch (e: Exception) {}
        enc = null
        try { if (mstart) mux?.stop() } catch (e: Exception) {}
        try { mux?.release() } catch (e: Exception) {}
        mux = null
    }
}

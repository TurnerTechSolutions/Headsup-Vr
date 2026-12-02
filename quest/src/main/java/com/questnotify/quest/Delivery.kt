package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Decides how each incoming notification reaches you, according to the Pop-ups tab:
 * floating card, headset notification, chime, read aloud. Any combination.
 */
object Alerter {
    private val arrivalListeners = CopyOnWriteArrayList<(FeedStore.Item) -> Unit>()

    /** The panel listens here to show an in-panel banner when floating pop-ups are unavailable. */
    fun addArrivalListener(l: (FeedStore.Item) -> Unit) { arrivalListeners.add(l) }
    fun removeArrivalListener(l: (FeedStore.Item) -> Unit) { arrivalListeners.remove(l) }

    fun deliver(c: Context, item: FeedStore.Item) {
        val cfg = ConfigStore.get(c)
        if (cfg.overlay) PopupOverlay.show(c, item)
        if (cfg.systemAlert) Alerts.show(c, item)
        if (cfg.chime) Chime.play(cfg.volume, cfg.audioAsMedia)
        if (cfg.speak) Speaker.say(c, item, cfg)
        arrivalListeners.forEach { it(item) }
    }

    fun withdraw(c: Context, key: String) {
        Alerts.cancel(c, key)
    }
}

/** A short two-note chime, synthesised in code so it sounds the same on every headset. */
object Chime {
    private const val RATE = 44_100
    private val pcm: ShortArray by lazy { synthesize() }

    fun play(volumePercent: Int, asMedia: Boolean) {
        if (volumePercent <= 0) return
        Thread({
            var track: AudioTrack? = null
            try {
                val t = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes(asMedia))
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track = t
                t.write(pcm, 0, pcm.size)
                t.setVolume(volumePercent / 100f)
                t.play()
                Thread.sleep(pcm.size * 1000L / RATE + 100)
            } catch (e: Exception) {
                Log.w("Chime", "Couldn't play chime", e)
            } finally {
                track?.release()
            }
        }, "QN-chime").start()
    }

    fun audioAttributes(asMedia: Boolean): AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (asMedia) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun synthesize(): ShortArray {
        // Two soft bell-like notes (B5 then E6) with quick attack and exponential decay.
        val notes = listOf(987.77 to 0.0, 1318.51 to 0.14)
        val length = (RATE * 0.62).toInt()
        val out = DoubleArray(length)
        for ((freq, start) in notes) {
            val offset = (start * RATE).toInt()
            for (i in 0 until length - offset) {
                val t = i.toDouble() / RATE
                val attack = (t / 0.006).coerceAtMost(1.0)
                val env = attack * exp(-t * 7.0)
                val tone = sin(2 * PI * freq * t) + 0.25 * sin(2 * PI * freq * 2 * t)
                out[offset + i] += tone * env
            }
        }
        val peak = out.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-6)
        return ShortArray(length) { i -> (out[i] / peak * 0.8 * Short.MAX_VALUE).toInt().toShort() }
    }
}

/** Reads notifications aloud with the headset's text-to-speech engine, if it has one. */
object Speaker {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private val pending = ArrayList<String>()

    enum class State { NOT_STARTED, STARTING, READY, UNAVAILABLE }
    @Volatile var state = State.NOT_STARTED
        private set

    /** Start the engine early so the first notification isn't delayed. */
    fun warmUp(c: Context) {
        val app = c.applicationContext
        main.post { ensure(app) }
    }

    fun say(c: Context, item: FeedStore.Item, cfg: Config) {
        val parts = mutableListOf(item.app)
        if (item.title.isNotBlank()) parts.add(item.title)
        if (cfg.speakBody && item.text.isNotBlank()) parts.add(item.text.take(300))
        val phrase = parts.joinToString(". ")
        val app = c.applicationContext
        main.post {
            ensure(app)
            when (state) {
                State.READY -> speak(phrase, cfg)
                State.STARTING -> if (pending.size < 5) pending.add(phrase)
                else -> {}
            }
        }
    }

    private fun ensure(c: Context) {
        if (tts != null) return
        state = State.STARTING
        tts = TextToSpeech(c) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    state = State.READY
                    val cfg = ConfigStore.get(c)
                    pending.forEach { speak(it, cfg) }
                } else {
                    state = State.UNAVAILABLE
                    tts = null
                }
                pending.clear()
            }
        }
    }

    private fun speak(phrase: String, cfg: Config) {
        val engine = tts ?: return
        engine.setAudioAttributes(Chime.audioAttributes(cfg.audioAsMedia))
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, cfg.volume / 100f) }
        if (cfg.chime) engine.playSilentUtterance(650, TextToSpeech.QUEUE_ADD, null) // let the chime finish
        engine.speak(phrase, TextToSpeech.QUEUE_ADD, params, "qn-${System.nanoTime()}")
    }
}

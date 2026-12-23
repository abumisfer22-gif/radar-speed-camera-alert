package app.radar.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Plays an alert so it is heard over music: asks other apps to pause (or lower) their audio,
 * raises the volume for the alert, beeps, speaks, then gives everything back.
 */
class AlertAudio(ctx: Context) : TextToSpeech.OnInitListener {
    private val app = ctx.applicationContext
    private val prefs = app.getSharedPreferences("radar", Context.MODE_PRIVATE)
    private val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var tts: TextToSpeech? = TextToSpeech(app, this)
    private var ttsReady = false
    private var tone: ToneGenerator? = null
    private var focus: AudioFocusRequest? = null
    private var savedVolume = -1
    private var raisedTo = -1
    private val finish = Runnable { release() }
    // keeps the phone awake for the few seconds of the alert while the screen is locked
    private val wake = (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
        .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "radar:alert").apply { setReferenceCounted(false) }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        val r = t.setLanguage(Locale("ar", "SA"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale("ar"))
        t.setAudioAttributes(attrs)
        t.setSpeechRate(0.95f)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.removeCallbacks(finish); main.postDelayed(finish, 600) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.removeCallbacks(finish); main.postDelayed(finish, 300) }
        })
        ttsReady = true
    }

    /** Beeps [beeps] times, then says [text] (null = beep only). */
    fun alert(text: String?, beeps: Int = 1) {
        val voice = text != null && prefs.getBoolean("voice", true) && ttsReady
        val beep = beeps > 0 && prefs.getBoolean("beep", true)
        if (!voice && !beep) return
        main.removeCallbacks(finish)
        wake.acquire(15000)
        grab()
        // give the music player a moment to pause or lower itself
        main.postDelayed({
            var wait = 0L
            if (beep) {
                if (tone == null) tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 100) } catch (e: Exception) { null }
                repeat(beeps) { i -> main.postDelayed({ tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 350) }, i * 450L) }
                wait = beeps * 450L + 150
            }
            main.postDelayed({
                if (voice) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f)
                }, "radar")
                else main.postDelayed(finish, 300)
            }, wait)
            main.postDelayed(finish, wait + 12000)   // safety net if the voice never reports back
        }, if (focus != null) 350 else 0)
    }

    private fun grab() {
        if (focus == null) {
            val mode = if (prefs.getBoolean("pauseMusic", true)) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                       else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            val req = AudioFocusRequest.Builder(mode).setAudioAttributes(attrs).build()
            if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = req
        }
        if (raisedTo < 0 && prefs.getBoolean("boost", true)) {
            try {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val target = (max * prefs.getInt("boostLevel", 90) / 100).coerceAtLeast(1)
                if (cur < target) { savedVolume = cur; raisedTo = target; am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
            } catch (e: Exception) { }
        }
    }

    private fun release() {
        // put the volume back, unless you changed it yourself during the alert
        if (raisedTo >= 0) {
            try { if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == raisedTo) am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0) } catch (e: Exception) { }
            raisedTo = -1; savedVolume = -1
        }
        focus?.let { am.abandonAudioFocusRequest(it) }; focus = null
        if (wake.isHeld) wake.release()
    }

    fun shutdown() {
        main.removeCallbacksAndMessages(null)
        release()
        tts?.shutdown(); tts = null
        tone?.release(); tone = null
    }
}

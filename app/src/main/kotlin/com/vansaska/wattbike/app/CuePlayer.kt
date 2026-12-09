package com.vansaska.wattbike.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.vansaska.wattbike.core.Cue
import java.util.Locale

/**
 * Speaks ride cues. Uses a recorded clip from res/raw/cue_<name> if the app has one,
 * otherwise the phone's text-to-speech. Music is ducked while a cue plays so it cuts through.
 */
class CuePlayer(private val context: Context) {
    private val tag = "CuePlayer"
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()

    private var ttsReady = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) setUpTts()
    }

    private var player: MediaPlayer? = null

    private fun setUpTts() {
        tts.setAudioAttributes(attrs)
        tts.language = Locale.UK
        tts.setSpeechRate(1.05f)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { audio.abandonAudioFocusRequest(focus) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { audio.abandonAudioFocusRequest(focus) }
        })
    }

    @SuppressLint("DiscouragedApi")
    private fun raw(name: String): Int = context.resources.getIdentifier(name, "raw", context.packageName)

    private fun key(cue: Cue) = cue.name.lowercase(Locale.ROOT)

    // Chimes and beeps are loaded up front so they start the instant they're asked for
    // (MediaPlayer takes a noticeable moment to open a file each time).
    private val pool = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attrs).build()
    private val loaded = mutableMapOf<String, Int>()

    init {
        for (style in listOf("chime", "beep")) for (cue in Cue.entries) {
            val id = raw(style + "_" + key(cue))
            if (id != 0) loaded[style + "_" + key(cue)] = pool.load(context, id, 1)
        }
    }

    /** Plays the cue's sound ("chime", "beep" or "none") and/or its spoken phrase, sound first. */
    fun play(cue: Cue, sound: String, voice: Boolean) {
        val soundId = if (sound == "chime" || sound == "beep") loaded[sound + "_" + key(cue)] else null
        if (soundId != null) {
            pool.play(soundId, 1f, 1f, 1, 0, 1f)
            if (voice) handler.postDelayed({ audio.requestAudioFocus(focus); speak(cue) }, 700)
            return
        }
        if (voice) { audio.requestAudioFocus(focus); speak(cue) }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun speak(cue: Cue) {
        // A recorded voice clip (res/raw/cue_<name>) wins over the phone's text-to-speech.
        if (playClip(raw("cue_" + key(cue))) { audio.abandonAudioFocusRequest(focus) }) return
        if (ttsReady) {
            tts.speak(cue.phrase, TextToSpeech.QUEUE_FLUSH, null, cue.name)
        } else {
            Log.w(tag, "Text-to-speech not ready for $cue")
            audio.abandonAudioFocusRequest(focus)
        }
    }

    private fun playClip(id: Int, then: () -> Unit): Boolean {
        if (id == 0) return false
        player?.release()
        val p = MediaPlayer.create(context, id, attrs, audio.generateAudioSessionId()) ?: return false
        player = p
        p.setOnCompletionListener {
            it.release()
            if (player === it) player = null
            then()
        }
        p.start()
        return true
    }

    fun shutdown() {
        pool.release()
        player?.release()
        tts.shutdown()
    }
}

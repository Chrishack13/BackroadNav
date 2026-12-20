package gr.chrishack.backroadnav.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import gr.chrishack.backroadnav.model.VoiceLanguage
import java.util.Locale
import java.util.UUID

/**
 * Turn-by-turn TTS Voice Guidance that uses `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`
 * so MySpoti music smoothly ducks volume during turn instructions instead of pausing!
 */
class VoiceGuidanceManager(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var tts: TextToSpeech? = null
    private var ready = false
    private var currentLanguage = VoiceLanguage.GREEK
    var muted: Boolean = false

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    )
        .setAudioAttributes(audioAttributes)
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener { }
        .build()

    init {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    tts?.setAudioAttributes(audioAttributes)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            abandonFocus()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            abandonFocus()
                        }
                    })
                    applyLanguage(currentLanguage)
                }
            }
        }
    }

    fun setLanguage(lang: VoiceLanguage) {
        currentLanguage = lang
        if (ready) applyLanguage(lang)
    }

    private fun applyLanguage(lang: VoiceLanguage) {
        val engine = tts ?: return
        val desired = if (lang == VoiceLanguage.GREEK) Locale("el", "GR") else Locale.US
        val res = engine.setLanguage(desired)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }
    }

    fun speak(text: String, flush: Boolean = true) {
        if (muted || !ready || text.isBlank()) return
        val engine = tts ?: return
        runCatching {
            audioManager.requestAudioFocus(focusRequest)
            val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(text, queueMode, null, UUID.randomUUID().toString())
        }
    }

    private fun abandonFocus() {
        runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
    }

    fun release() {
        abandonFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }
}

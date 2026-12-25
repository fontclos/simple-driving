package com.simpledriving.app.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * Calm spoken turn-by-turn TTS engine (Italian & English) that properly ducks podcasts/music
 * over car Bluetooth / Android Auto using AudioFocusRequest.
 */
class CalmVoiceGuidance(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var currentLocale = "it"
    var isMuted: Boolean = false

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    ).setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    ).build()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                isReady = true
                applyLanguage(currentLocale)
                tts?.setSpeechRate(0.96f) // Slightly unhurried, calm delivery
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        audioManager.abandonAudioFocusRequest(focusRequest)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        audioManager.abandonAudioFocusRequest(focusRequest)
                    }
                })
            }
        }
    }

    fun setLanguage(localeCode: String) {
        currentLocale = if (localeCode == "en") "en" else "it"
        if (isReady) applyLanguage(currentLocale)
    }

    private fun applyLanguage(localeCode: String) {
        val target = if (localeCode == "en") Locale.US else Locale.ITALIAN
        tts?.language = target
    }

    fun speak(phrase: String) {
        if (isMuted || !isReady || phrase.isBlank()) return
        audioManager.requestAudioFocus(focusRequest)
        val id = "sd_${UUID.randomUUID()}"
        tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stopSpeaking() {
        tts?.stop()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun shutdown() {
        stopSpeaking()
        tts?.shutdown()
        tts = null
        isReady = false
    }
}

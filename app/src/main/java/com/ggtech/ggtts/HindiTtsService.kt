package com.ggtech.ggtts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class HindiTtsService : TextToSpeechService() {

    @Volatile
    private var isStopped = false

    @Volatile
    private var currentLang = "hin"

    @Volatile
    private var currentCountry = "IND"

    override fun onCreate() {
        super.onCreate()
        Log.d("GGTTS_SVC", "Service onCreate")
        Thread {
            try {
                TtsEngineHolder.getInstance(this)
                Log.d("GGTTS_SVC", "Engine preloaded in service")
            } catch (e: Exception) {
                Log.e("GGTTS_SVC", "Preload error: ${e.message}")
            }
        }.start()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val code = lang?.lowercase() ?: ""
        Log.d("GGTTS_SVC", "onIsLanguageAvailable: $lang-$country")
        return when {
            code.isEmpty() || code == "hin" || code == "hi" || code == "eng" || code == "en" ->
                TextToSpeech.LANG_COUNTRY_AVAILABLE
            else -> TextToSpeech.LANG_AVAILABLE
        }
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        Log.d("GGTTS_SVC", "onLoadLanguage: $lang-$country")
        if (!lang.isNullOrBlank()) currentLang = lang
        if (!country.isNullOrBlank()) currentCountry = country
        return onIsLanguageAvailable(lang, country, variant)
    }

    override fun onGetLanguage(): Array<String> = arrayOf(currentLang, currentCountry, "")

    override fun onGetVoices(): List<Voice> {
        return listOf(
            Voice("ggtts-hi-IN", Locale("hi", "IN"), Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()),
            Voice("ggtts-en-IN", Locale("en", "IN"), Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()),
            Voice("ggtts-en-US", Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet())
        )
    }

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String {
        val code = lang?.lowercase() ?: ""
        return if (code == "eng" || code == "en") "ggtts-en-IN" else "ggtts-hi-IN"
    }

    override fun onIsValidVoiceName(voiceName: String?): Int {
        return TextToSpeech.SUCCESS
    }

    override fun onLoadVoice(voiceName: String?): Int {
        Log.d("GGTTS_SVC", "onLoadVoice: $voiceName")
        return TextToSpeech.SUCCESS
    }

    override fun onStop() {
        Log.d("GGTTS_SVC", "onStop called")
        isStopped = true
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return

        val rawText = request.charSequenceText?.toString()?.trim() ?: ""
        Log.d("GGTTS_SVC", "onSynthesizeText len=${rawText.length} rate=${request.speechRate} lang=${request.language}")

        if (rawText.isEmpty()) {
            callback.done()
            return
        }

        isStopped = false
        val engine = try {
            TtsEngineHolder.getInstance(this)
        } catch (e: Exception) {
            Log.e("GGTTS_SVC", "Engine load failed: ${e.message}")
            callback.error()
            return
        }

        val cleanedText = rawText
            .replace(Regex("[*_`~#|•→←↑↓\\[\\]{}<>=]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { rawText }

        val rawRate = request.speechRate
        val speed = if (rawRate <= 0) 1.0f else (rawRate / 100f).coerceIn(0.5f, 2.0f)
        val sampleRate = engine.sampleRate()

        val startRes = callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)
        Log.d("GGTTS_SVC", "callback.start($sampleRate) -> $startRes")

        val sentences = cleanedText
            .split(Regex("(?<=[।.!?\\n])"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        var totalSamples = 0
        for (sentence in sentences) {
            if (isStopped) break
            val audio = try {
                engine.generate(text = sentence, sid = 0, speed = speed)
            } catch (e: Exception) {
                Log.e("GGTTS_SVC", "Generate error: ${e.message}")
                continue
            }
            if (audio.samples.isEmpty()) continue

            totalSamples += audio.samples.size
            val pcmBytes = floatToPcm16(audio.samples)
            val maxBuffer = (callback.maxBufferSize and -2).coerceAtLeast(1024)
            var offset = 0
            while (offset < pcmBytes.size && !isStopped) {
                val len = minOf(maxBuffer, pcmBytes.size - offset)
                val res = callback.audioAvailable(pcmBytes, offset, len)
                if (res == TextToSpeech.ERROR) {
                    Log.e("GGTTS_SVC", "audioAvailable returned ERROR")
                    break
                }
                offset += len
            }
        }

        Log.d("GGTTS_SVC", "Synthesis finished: totalSamples=$totalSamples stopped=$isStopped")
        callback.done()
    }

    private fun floatToPcm16(samples: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) {
            val clamped = sample.coerceIn(-1.0f, 1.0f)
            buffer.putShort((clamped * 32767f).toInt().toShort())
        }
        return buffer.array()
    }
}

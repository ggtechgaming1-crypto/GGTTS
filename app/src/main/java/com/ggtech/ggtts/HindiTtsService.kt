package com.ggtech.ggtts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import com.k2fsa.sherpa.onnx.GenerationConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HindiTtsService : TextToSpeechService() {

    @Volatile
    private var isStopped = false

    @Volatile
    private var currentLang = "hin"

    @Volatile
    private var currentCountry = "IND"

    override fun onCreate() {
        super.onCreate()
        Thread {
            try {
                TtsEngineHolder.getInstance(this)
            } catch (_: Throwable) {
            }
        }.start()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val l = lang?.lowercase() ?: ""
        val c = country?.uppercase() ?: ""
        return when (l) {
            "hin", "hi" -> {
                if (c.isEmpty() || c == "IND" || c == "IN") {
                    TextToSpeech.LANG_COUNTRY_AVAILABLE
                } else {
                    TextToSpeech.LANG_AVAILABLE
                }
            }
            "eng", "en" -> {
                if (c.isEmpty() || c == "IND" || c == "IN" || c == "USA" || c == "US") {
                    TextToSpeech.LANG_COUNTRY_AVAILABLE
                } else {
                    TextToSpeech.LANG_AVAILABLE
                }
            }
            else -> TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        val status = onIsLanguageAvailable(lang, country, variant)
        if (status >= TextToSpeech.LANG_AVAILABLE) {
            if (!lang.isNullOrBlank()) currentLang = lang
            if (!country.isNullOrBlank()) currentCountry = country
        }
        return status
    }

    override fun onGetLanguage(): Array<String> = arrayOf(currentLang, currentCountry, "")

    override fun onStop() {
        isStopped = true
    }

    @Suppress("DEPRECATION")
    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return

        val rawText = (request.charSequenceText?.toString() ?: request.text ?: "").trim()
        if (rawText.isEmpty()) {
            callback.done()
            return
        }

        isStopped = false
        try {
            onLoadLanguage(request.language, request.country, request.variant)
            val engine = TtsEngineHolder.getInstance(this)
            val sampleRate = engine.sampleRate()
            val startRes = callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)
            if (startRes != TextToSpeech.SUCCESS) {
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
            val maxSpeakers = engine.numSpeakers().coerceAtLeast(1)
            val sid = TtsSettings.getSpeakerId(this).coerceIn(0, maxSpeakers - 1)
            val numSteps = TtsSettings.getNumSteps(this)

            val genConfig = GenerationConfig(
                sid = sid,
                numSteps = numSteps,
                speed = speed,
                extra = mapOf("lang" to "hi")
            )

            val sentences = cleanedText
                .split(Regex("(?<=[।.!?\\n])"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            for (sentence in sentences) {
                if (isStopped) break
                var streamedInCallback = false
                val audio = engine.generateWithConfigAndCallback(
                    text = sentence,
                    config = genConfig,
                    callback = { samples ->
                        if (isStopped) {
                            0
                        } else {
                            if (samples.isNotEmpty()) {
                                streamedInCallback = true
                                val ok = writeSamples(samples, callback)
                                if (!ok) return@generateWithConfigAndCallback 0
                            }
                            if (isStopped) 0 else 1
                        }
                    }
                )
                if (!streamedInCallback && !isStopped && audio.samples.isNotEmpty()) {
                    writeSamples(audio.samples, callback)
                }
            }

            callback.done()
        } catch (_: Throwable) {
            try {
                callback.error()
            } catch (_: Throwable) {
            }
        }
    }

    private fun writeSamples(samples: FloatArray, callback: SynthesisCallback): Boolean {
        val pcmBytes = floatToPcm16(samples)
        val maxBuf = (callback.maxBufferSize and -2).coerceAtLeast(1024)
        var offset = 0
        while (offset < pcmBytes.size && !isStopped) {
            val len = minOf(maxBuf, pcmBytes.size - offset)
            val res = callback.audioAvailable(pcmBytes, offset, len)
            if (res != TextToSpeech.SUCCESS) return false
            offset += len
        }
        return !isStopped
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

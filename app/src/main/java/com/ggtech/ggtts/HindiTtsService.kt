package com.ggtech.ggtts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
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
        ServiceTrace.log(this, "SVC onCreate")
        Thread {
            try {
                TtsEngineHolder.getInstance(this)
                ServiceTrace.log(this, "SVC preload OK")
            } catch (t: Throwable) {
                ServiceTrace.log(this, "SVC preload ERR: ${t.message}")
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
        ServiceTrace.log(this, "SVC onLoadLanguage($lang-$country) -> $status")
        return status
    }

    override fun onGetLanguage(): Array<String> = arrayOf(currentLang, currentCountry, "")

    override fun onStop() {
        ServiceTrace.log(this, "SVC onStop")
        isStopped = true
    }

    @Suppress("DEPRECATION")
    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return

        val rawText = (request.charSequenceText?.toString() ?: request.text ?: "").trim()
        ServiceTrace.log(
            this,
            "SVC synth len=${rawText.length} lang=${request.language}-${request.country} rate=${request.speechRate} pitch=${request.pitch}"
        )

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
            ServiceTrace.log(this, "SVC start($sampleRate, PCM16, 1) -> $startRes")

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

            val sentences = cleanedText
                .split(Regex("(?<=[।.!?\\n])"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            var totalBytes = 0
            for (sentence in sentences) {
                if (isStopped) break
                val audio = engine.generate(text = sentence, sid = 0, speed = speed)
                if (audio.samples.isEmpty()) {
                    ServiceTrace.log(this, "SVC empty chunk for len=${sentence.length}")
                    continue
                }
                val pcmBytes = floatToPcm16(audio.samples)
                val maxBuf = (callback.maxBufferSize and -2).coerceAtLeast(1024)
                var offset = 0
                while (offset < pcmBytes.size && !isStopped) {
                    val len = minOf(maxBuf, pcmBytes.size - offset)
                    val writeRes = callback.audioAvailable(pcmBytes, offset, len)
                    if (writeRes != TextToSpeech.SUCCESS) {
                        ServiceTrace.log(this, "SVC audioAvailable ERR=$writeRes at offset=$offset")
                        break
                    }
                    totalBytes += len
                    offset += len
                }
            }

            val doneRes = callback.done()
            ServiceTrace.log(this, "SVC done=$doneRes bytes=$totalBytes stopped=$isStopped")
        } catch (t: Throwable) {
            ServiceTrace.log(this, "SVC EXCEPTION: ${t.javaClass.simpleName}: ${t.message}")
            try {
                callback.error()
            } catch (_: Throwable) {
            }
        }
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

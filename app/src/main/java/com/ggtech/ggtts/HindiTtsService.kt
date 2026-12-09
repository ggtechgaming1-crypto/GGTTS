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
                val eng = TtsEngineHolder.getInstance(this)
                ServiceTrace.log(this, "SVC preload OK rate=${eng.sampleRate()} spk=${eng.numSpeakers()}")
            } catch (t: Throwable) {
                ServiceTrace.log(this, "SVC preload ERR: ${t.javaClass.simpleName}: ${t.message}")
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
        val preview = rawText.take(30).replace("\n", " ")
        ServiceTrace.log(
            this,
            "SVC synth len=${rawText.length} lang=${request.language}-${request.country} rate=${request.speechRate} pitch=${request.pitch} txt=\"$preview\""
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
            ServiceTrace.log(this, "SVC start($sampleRate, PCM16, 1) -> $startRes maxBuf=${callback.maxBufferSize}")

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
            val speed = if (rawRate <= 0) 1.0f else (rawRate / 100f).coerceIn(0.6f, 1.8f)
            val sid = TtsSettings.getSpeakerId(this)
            val numSteps = TtsSettings.getNumSteps(this)

            val sentences = cleanedText
                .split(Regex("(?<=[।.!?\\n])"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            var totalBytes = 0
            for (sentence in sentences) {
                if (isStopped) break
                val detectedLang = if (sentence.any { it in '\u0900'..'\u097F' }) "hi" else "en"
                var (samples, _) = TtsEngineHolder.generateSamples(
                    context = this,
                    text = sentence,
                    sid = sid,
                    numSteps = numSteps,
                    speed = speed,
                    lang = detectedLang,
                    shouldStop = { isStopped }
                )
                if (samples.isEmpty() && !isStopped && detectedLang != "hi") {
                    samples = TtsEngineHolder.generateSamples(
                        context = this,
                        text = sentence,
                        sid = sid,
                        numSteps = numSteps,
                        speed = speed,
                        lang = "hi",
                        shouldStop = { isStopped }
                    ).first
                }

                ServiceTrace.log(this, "SVC gen lang=$detectedLang sid=$sid steps=$numSteps samples=${samples.size}")
                if (samples.isEmpty() || isStopped) continue

                val written = writeSamples(samples, callback)
                if (written < 0) break
                totalBytes += written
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

    private fun writeSamples(samples: FloatArray, callback: SynthesisCallback): Int {
        val pcmBytes = floatToPcm16(samples)
        val maxBuf = (callback.maxBufferSize and -2).coerceAtLeast(1024)
        var offset = 0
        while (offset < pcmBytes.size && !isStopped) {
            val len = minOf(maxBuf, pcmBytes.size - offset)
            val res = callback.audioAvailable(pcmBytes, offset, len)
            if (res != TextToSpeech.SUCCESS) {
                ServiceTrace.log(this, "SVC audioAvailable ERR=$res at offset=$offset/${pcmBytes.size}")
                return -1
            }
            offset += len
        }
        return offset
    }

    private fun floatToPcm16(samples: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) {
            val safe = if (sample.isFinite()) sample.coerceIn(-1.0f, 1.0f) else 0f
            buffer.putShort((safe * 32767f).toInt().toShort())
        }
        return buffer.array()
    }
}

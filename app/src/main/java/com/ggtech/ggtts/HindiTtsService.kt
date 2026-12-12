package com.ggtech.ggtts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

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
        val safeText = TtsEngineHolder.cleanTextForTts(rawText)
        if (safeText.isEmpty()) {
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

            val rawRate = request.speechRate
            val speed = if (rawRate <= 0) 1.0f else (rawRate / 100f).coerceIn(0.6f, 1.8f)
            val sid = TtsSettings.getSpeakerId(this)
            val numSteps = TtsSettings.getNumSteps(this)
            val chunks = TtsEngineHolder.splitFastChunks(safeText)

            val queue = ArrayBlockingQueue<FloatArray>(3)
            val producerDone = AtomicBoolean(false)

            val producer = thread(start = true, name = "GGTTS-Prefetch") {
                try {
                    for (chunk in chunks) {
                        if (isStopped) break
                        val lang = if (chunk.any { it in '\u0900'..'\u097F' }) "hi" else "en"
                        val t0 = System.currentTimeMillis()
                        val (samples, _) = TtsEngineHolder.generateSingleChunk(
                            context = this,
                            chunk = chunk,
                            sid = sid,
                            numSteps = numSteps,
                            speed = speed,
                            lang = lang,
                            shouldStop = { isStopped }
                        )
                        val dt = System.currentTimeMillis() - t0
                        ServiceTrace.log(this, "SVC chunk len=${chunk.length} ms=$dt samples=${samples.size}")
                        if (samples.isNotEmpty() && !isStopped) {
                            while (!isStopped) {
                                if (queue.offer(samples, 100, TimeUnit.MILLISECONDS)) break
                            }
                        }
                    }
                } catch (t: Throwable) {
                    ServiceTrace.log(this, "SVC producer ERR: ${t.message}")
                } finally {
                    producerDone.set(true)
                }
            }

            var totalBytes = 0
            while (!isStopped) {
                val samples = queue.poll(100, TimeUnit.MILLISECONDS)
                if (samples != null) {
                    val written = writeSamples(samples, callback)
                    if (written < 0) {
                        isStopped = true
                        break
                    }
                    totalBytes += written
                } else if (producerDone.get() && queue.isEmpty()) {
                    break
                }
            }

            producer.join(500)
            val doneRes = callback.done()
            ServiceTrace.log(this, "SVC done=$doneRes bytes=$totalBytes steps=$numSteps chunks=${chunks.size}")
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

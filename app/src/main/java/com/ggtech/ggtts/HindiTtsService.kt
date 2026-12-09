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

    override fun onCreate() {
        super.onCreate()
        Thread {
            try {
                TtsEngineHolder.getInstance(this)
            } catch (_: Exception) {
            }
        }.start()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val code = lang?.lowercase() ?: ""
        return if (code == "hin" || code == "hi") {
            TextToSpeech.LANG_COUNTRY_AVAILABLE
        } else {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        return onIsLanguageAvailable(lang, country, variant)
    }

    override fun onGetLanguage(): Array<String> = arrayOf("hin", "IND", "")

    override fun onStop() {
        isStopped = true
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        val rawText = request?.charSequenceText?.toString()?.trim() ?: return
        if (rawText.isEmpty() || callback == null) {
            callback?.done()
            return
        }

        isStopped = false
        val engine = try {
            TtsEngineHolder.getInstance(this)
        } catch (e: Exception) {
            callback.error()
            return
        }

        val speed = ((request.speechRate ?: 100) / 100f).coerceIn(0.5f, 2.0f)
        val sampleRate = engine.sampleRate()
        callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1)

        // Sentence-by-sentence split for fast response
        val sentences = rawText.split(Regex("(?<=[।.!?\\n])")).map { it.trim() }.filter { it.isNotEmpty() }

        for (sentence in sentences) {
            if (isStopped) break
            val audio = engine.generate(text = sentence, sid = 0, speed = speed)
            val pcmBytes = floatToPcm16(audio.samples)
            val maxBuffer = callback.maxBufferSize
            var offset = 0
            while (offset < pcmBytes.size && !isStopped) {
                val len = minOf(maxBuffer, pcmBytes.size - offset)
                callback.audioAvailable(pcmBytes, offset, len)
                offset += len
            }
        }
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

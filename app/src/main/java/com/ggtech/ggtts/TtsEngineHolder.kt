package com.ggtech.ggtts

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

object TtsEngineHolder {
    @Volatile
    private var tts: OfflineTts? = null
    private val initLock = Any()
    private val genLock = Any()

    fun getInstance(context: Context): OfflineTts {
        tts?.let { return it }
        synchronized(initLock) {
            tts?.let { return it }
            val appCtx = context.applicationContext
            val modelDir = ensureModelCopied(appCtx)

            val durationPredictor = findFile(modelDir, "duration_predictor", ".onnx")
            val textEncoder = findFile(modelDir, "text_encoder", ".onnx")
            val vectorEstimator = findFile(modelDir, "vector_estimator", ".onnx")
            val vocoder = findFile(modelDir, "vocoder", ".onnx")
            val ttsJson = File(modelDir, "tts.json")
            val unicodeIndexer = File(modelDir, "unicode_indexer.bin")
            val voiceStyle = File(modelDir, "voice.bin")

            val supertonicConfig = OfflineTtsSupertonicModelConfig(
                durationPredictor = durationPredictor.absolutePath,
                textEncoder = textEncoder.absolutePath,
                vectorEstimator = vectorEstimator.absolutePath,
                vocoder = vocoder.absolutePath,
                ttsJson = ttsJson.absolutePath,
                unicodeIndexer = unicodeIndexer.absolutePath,
                voiceStyle = voiceStyle.absolutePath
            )

            val modelConfig = OfflineTtsModelConfig(
                supertonic = supertonicConfig,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )

            val config = OfflineTtsConfig(model = modelConfig)
            val instance = OfflineTts(assetManager = null, config = config)
            tts = instance
            return instance
        }
    }

    fun cleanTextForTts(rawText: String): String {
        val cleaned = rawText
            .replace(Regex("[*_`~#|•→←↑↓\\[\\]{}<>=/\\\\^@\$%&+()\"'“”‘’]+"), " ")
            .replace(Regex("[,;:—–-]+"), ", ")
            .replace(Regex("(,\\s*){2,}"), ", ")
            .replace(Regex("\\s+,"), ",")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim(',', '.', ';', ':', ' ')
        val hasSpeakableChar = cleaned.any { it.isLetterOrDigit() }
        return if (hasSpeakableChar) cleaned else ""
    }

    private fun compressLongSilence(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.isEmpty()) return samples
        val threshold = 0.008f
        val maxInternalSilence = (sampleRate * 0.35f).toInt().coerceAtLeast(1)
        val edgePadding = (sampleRate * 0.08f).toInt().coerceAtLeast(0)

        var firstSound = -1
        var lastSound = -1
        for (i in samples.indices) {
            if (abs(samples[i]) >= threshold) {
                if (firstSound == -1) firstSound = i
                lastSound = i
            }
        }
        if (firstSound == -1) return FloatArray(0)

        val start = (firstSound - edgePadding).coerceAtLeast(0)
        val end = (lastSound + edgePadding).coerceAtMost(samples.lastIndex)
        val out = FloatArray(end - start + 1)
        var outIdx = 0
        var silentRun = 0

        for (i in start..end) {
            val s = samples[i]
            if (abs(s) < threshold) {
                silentRun++
                if (silentRun <= maxInternalSilence) {
                    out[outIdx++] = s
                }
            } else {
                silentRun = 0
                out[outIdx++] = s
            }
        }
        return out.copyOf(outIdx)
    }

    fun generateSamples(
        context: Context,
        text: String,
        sid: Int,
        numSteps: Int,
        speed: Float,
        lang: String,
        shouldStop: () -> Boolean = { false }
    ): Pair<FloatArray, Int> {
        val engine = getInstance(context)
        val rate = engine.sampleRate()
        val safeText = cleanTextForTts(text)
        if (safeText.isEmpty()) return Pair(FloatArray(0), rate)

        val maxSpeakers = engine.numSpeakers().coerceAtLeast(1)
        val safeSid = sid.coerceIn(0, maxSpeakers - 1)
        val genConfig = GenerationConfig(
            sid = safeSid,
            numSteps = numSteps.coerceIn(2, 20),
            speed = speed.coerceIn(0.6f, 1.8f),
            extra = mapOf("lang" to lang)
        )
        synchronized(genLock) {
            val audio = engine.generateWithConfigAndCallback(
                text = safeText,
                config = genConfig,
                callback = { if (shouldStop()) 0 else 1 }
            )
            val trimmed = compressLongSilence(audio.samples, rate)
            return Pair(trimmed, rate)
        }
    }

    private fun findFile(dir: File, prefix: String, suffix: String): File {
        return dir.listFiles()?.firstOrNull {
            it.name.startsWith(prefix) && it.name.endsWith(suffix)
        } ?: throw IllegalStateException("Missing model file $prefix*$suffix in ${dir.absolutePath}")
    }

    private fun ensureModelCopied(context: Context): File {
        val modelDir = File(context.filesDir, "supertonic_model_v1")
        val marker = File(modelDir, ".ready_v1")
        val hasJson = File(modelDir, "tts.json").exists()
        val hasVoice = File(modelDir, "voice.bin").exists()
        if (!marker.exists() || !hasJson || !hasVoice) {
            modelDir.deleteRecursively()
            copyAssetsRecursive(context.assets, "supertonic_model", modelDir)
            marker.writeText("ok")
        }
        return modelDir
    }

    private fun copyAssetsRecursive(assets: AssetManager, path: String, outFile: File) {
        val list = assets.list(path) ?: return
        if (list.isEmpty()) {
            outFile.parentFile?.mkdirs()
            try {
                assets.open(path).use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (_: Exception) {
                outFile.mkdirs()
            }
        } else {
            outFile.mkdirs()
            for (item in list) {
                copyAssetsRecursive(assets, "$path/$item", File(outFile, item))
            }
        }
    }
}

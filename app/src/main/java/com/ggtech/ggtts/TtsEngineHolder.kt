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
import kotlin.math.sqrt

object TtsEngineHolder {
    @Volatile
    private var tts: OfflineTts? = null
    private val initLock = Any()
    private val genLock = Any()

    private fun optimalThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return when {
            cores <= 4 -> 2
            cores <= 6 -> 3
            else -> 4
        }
    }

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
                numThreads = optimalThreadCount(),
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
            .replace(Regex("\\r?\\n\\s*\\r?\\n+"), ", ")
            .replace(Regex("\\r?\\n+"), " ")
            .replace(Regex("[*_`~#|•→←↑↓\\[\\]{}<>=/\\\\^@\$%&+()\"'“”‘’]+"), " ")
            .replace(Regex("\\?+"), ", ")
            .replace(Regex("!+"), "। ")
            .replace(Regex("[,;:—–-]+"), ", ")
            .replace(Regex("(,\\s*){2,}"), ", ")
            .replace(Regex("\\s+,"), ",")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim(',', '.', ';', ':', ' ')
        val hasSpeakableChar = cleaned.any { it.isLetterOrDigit() }
        return if (hasSpeakableChar) cleaned else ""
    }

    fun splitFastChunks(cleanedText: String): List<String> {
        if (cleanedText.isBlank()) return emptyList()
        val rawParts = cleanedText.split(Regex("(?<=[।.,])\\s+"))
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        for (part in rawParts) {
            val p = part.trim()
            if (p.isEmpty()) continue
            if (current.isNotEmpty() && current.length + p.length > 105) {
                chunks.add(current.toString().trim().trimEnd(','))
                current.clear()
            }
            if (current.isNotEmpty()) current.append(" ")
            current.append(p)
            if (current.length >= 65 && (p.endsWith("।") || p.endsWith("."))) {
                chunks.add(current.toString().trim().trimEnd(','))
                current.clear()
            }
        }
        if (current.isNotEmpty()) {
            chunks.add(current.toString().trim().trimEnd(','))
        }
        return chunks.filter { it.any { ch -> ch.isLetterOrDigit() } }
    }

    private fun compressLongSilence(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.isEmpty()) return samples
        val frameSize = (sampleRate / 50).coerceAtLeast(160) // 20ms frame
        val rmsThreshold = 0.015f
        val maxSilentFrames = 10 // max 200ms internal pause
        val edgePaddingFrames = 2 // 40ms edge padding

        val totalFrames = (samples.size + frameSize - 1) / frameSize
        val isSpeech = BooleanArray(totalFrames)
        var firstSpeech = -1
        var lastSpeech = -1

        for (f in 0 until totalFrames) {
            val start = f * frameSize
            val end = minOf(start + frameSize, samples.size)
            var sumSq = 0.0
            for (i in start until end) {
                val s = samples[i]
                if (s.isFinite()) sumSq += (s * s).toDouble()
            }
            val rms = sqrt(sumSq / (end - start)).toFloat()
            if (rms >= rmsThreshold) {
                isSpeech[f] = true
                if (firstSpeech == -1) firstSpeech = f
                lastSpeech = f
            }
        }

        if (firstSpeech == -1) return FloatArray(0)

        val startFrame = (firstSpeech - edgePaddingFrames).coerceAtLeast(0)
        val endFrame = (lastSpeech + edgePaddingFrames).coerceAtMost(totalFrames - 1)

        val out = FloatArray(((endFrame - startFrame + 1) * frameSize).coerceAtMost(samples.size))
        var outIdx = 0
        var silentFrames = 0

        for (f in startFrame..endFrame) {
            val speech = isSpeech[f]
            if (speech) {
                silentFrames = 0
            } else {
                silentFrames++
                if (silentFrames > maxSilentFrames) continue
            }
            val start = f * frameSize
            val end = minOf(start + frameSize, samples.size)
            val len = end - start
            System.arraycopy(samples, start, out, outIdx, len)
            outIdx += len
        }
        return out.copyOf(outIdx)
    }

    fun generateSingleChunk(
        context: Context,
        chunk: String,
        sid: Int,
        numSteps: Int,
        speed: Float,
        lang: String,
        shouldStop: () -> Boolean = { false }
    ): Pair<FloatArray, Int> {
        val engine = getInstance(context)
        val rate = engine.sampleRate()
        val maxSpeakers = engine.numSpeakers().coerceAtLeast(1)
        val safeSid = sid.coerceIn(0, maxSpeakers - 1)
        val genConfig = GenerationConfig(
            sid = safeSid,
            numSteps = numSteps.coerceIn(2, 16),
            speed = speed.coerceIn(0.6f, 1.8f),
            extra = mapOf("lang" to lang)
        )
        synchronized(genLock) {
            val audio = engine.generateWithConfigAndCallback(
                text = chunk,
                config = genConfig,
                callback = { if (shouldStop()) 0 else 1 }
            )
            if (shouldStop()) return Pair(FloatArray(0), rate)
            val trimmed = compressLongSilence(audio.samples, rate)
            return Pair(trimmed, rate)
        }
    }

    fun generateSamples(
        context: Context,
        text: String,
        sid: Int,
        numSteps: Int,
        speed: Float,
        lang: String,
        shouldStop: () -> Boolean = { false },
        onSamplesReady: ((FloatArray, Int) -> Boolean)? = null
    ): Pair<FloatArray, Int> {
        val engine = getInstance(context)
        val rate = engine.sampleRate()
        val safeText = cleanTextForTts(text)
        if (safeText.isEmpty()) return Pair(FloatArray(0), rate)

        val chunks = splitFastChunks(safeText)
        val allSamples = ArrayList<Float>()

        for (chunk in chunks) {
            if (shouldStop()) break
            val chunkLang = if (chunk.any { it in '\u0900'..'\u097F' }) "hi" else lang
            val (trimmed, _) = generateSingleChunk(
                context = context,
                chunk = chunk,
                sid = sid,
                numSteps = numSteps,
                speed = speed,
                lang = chunkLang,
                shouldStop = shouldStop
            )
            if (trimmed.isNotEmpty() && !shouldStop()) {
                if (onSamplesReady != null) {
                    val cont = onSamplesReady(trimmed, rate)
                    if (!cont) break
                } else {
                    for (s in trimmed) allSamples.add(s)
                }
            }
        }
        return Pair(allSamples.toFloatArray(), rate)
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

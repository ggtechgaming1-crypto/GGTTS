package com.ggtech.ggtts

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileOutputStream

object TtsEngineHolder {
    @Volatile
    private var tts: OfflineTts? = null

    @Volatile
    private var loadedModelId: String? = null

    private val lock = Any()

    fun invalidate() {
        synchronized(lock) {
            try {
                tts?.release()
            } catch (_: Throwable) {
            }
            tts = null
            loadedModelId = null
        }
    }

    fun getInstance(context: Context): OfflineTts {
        val appCtx = context.applicationContext
        val targetId = VoiceModelManager.getSelectedModelId(appCtx)

        val current = tts
        if (current != null && loadedModelId == targetId) {
            return current
        }

        synchronized(lock) {
            val wantedId = VoiceModelManager.getSelectedModelId(appCtx)
            val existing = tts
            if (existing != null && loadedModelId == wantedId) {
                return existing
            }

            try {
                existing?.release()
            } catch (_: Throwable) {
            }
            tts = null
            loadedModelId = null

            val defaultModel = VoiceModelManager.getModelById("priyamvada")
            val defaultDir = ensureBundledModelCopied(appCtx, defaultModel)

            val wantedModel = VoiceModelManager.getModelById(wantedId)
            val activeModel: VoiceModel
            val activeDir: File

            if (wantedModel.id == defaultModel.id) {
                activeModel = defaultModel
                activeDir = defaultDir
            } else if (VoiceModelManager.isDownloadedOnDisk(appCtx, wantedModel)) {
                activeModel = wantedModel
                activeDir = VoiceModelManager.getModelDir(appCtx, wantedModel)
            } else {
                activeModel = defaultModel
                activeDir = defaultDir
            }

            val onnxFile = activeDir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
                ?: throw IllegalStateException("No .onnx file found for ${activeModel.id}")
            val tokensFile = File(activeDir, "tokens.txt")

            val modelEspeakDir = File(activeDir, "espeak-ng-data")
            val dataDir = if (File(modelEspeakDir, "hi_dict").exists()) {
                modelEspeakDir
            } else {
                File(defaultDir, "espeak-ng-data")
            }

            val vitsConfig = OfflineTtsVitsModelConfig(
                model = onnxFile.absolutePath,
                tokens = tokensFile.absolutePath,
                dataDir = dataDir.absolutePath
            )
            val modelConfig = OfflineTtsModelConfig(
                vits = vitsConfig,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineTtsConfig(model = modelConfig)
            val instance = OfflineTts(assetManager = null, config = config)
            tts = instance
            loadedModelId = activeModel.id
            return instance
        }
    }

    private fun ensureBundledModelCopied(context: Context, model: VoiceModel): File {
        val modelDir = VoiceModelManager.getModelDir(context, model)
        val hiDict = File(File(modelDir, "espeak-ng-data"), "hi_dict")
        val hasOnnx = modelDir.listFiles()?.any { it.name.endsWith(".onnx") } == true
        if (!hiDict.exists() || !hasOnnx) {
            modelDir.deleteRecursively()
            copyAssetsRecursive(context.assets, "hindi_model", modelDir)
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

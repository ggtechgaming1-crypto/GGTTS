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
    private val lock = Any()

    fun getInstance(context: Context): OfflineTts {
        tts?.let { return it }
        synchronized(lock) {
            tts?.let { return it }
            val appCtx = context.applicationContext
            val modelDir = File(appCtx.filesDir, "hindi_model")
            val onnxFileCheck = modelDir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
            if (onnxFileCheck == null) {
                copyAssetsRecursive(appCtx.assets, "hindi_model", modelDir)
            }

            val onnxFile = modelDir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
                ?: throw IllegalStateException("No .onnx file found in ${modelDir.absolutePath}")
            val tokensFile = File(modelDir, "tokens.txt")
            val dataDir = File(modelDir, "espeak-ng-data")

            val vitsConfig = OfflineTtsVitsModelConfig(
                model = onnxFile.absolutePath,
                tokens = tokensFile.absolutePath,
                dataDir = dataDir.absolutePath
            )
            val modelConfig = OfflineTtsModelConfig(
                vits = vitsConfig,
                numThreads = 2,
                debug = true,
                provider = "cpu"
            )
            val config = OfflineTtsConfig(model = modelConfig)
            val instance = OfflineTts(assetManager = null, config = config)
            tts = instance
            return instance
        }
    }

    private fun copyAssetsRecursive(assets: AssetManager, path: String, outFile: File) {
        val list = assets.list(path) ?: return
        if (list.isEmpty()) {
            outFile.parentFile?.mkdirs()
            assets.open(path).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            outFile.mkdirs()
            for (item in list) {
                copyAssetsRecursive(assets, "$path/$item", File(outFile, item))
            }
        }
    }
}

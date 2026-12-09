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
            val dataDir = copyDataDir(appCtx, "hindi_model/espeak-ng-data")

            val vitsConfig = OfflineTtsVitsModelConfig(
                model = "hindi_model/hi_IN-priyamvada-medium.onnx",
                tokens = "hindi_model/tokens.txt",
                dataDir = dataDir
            )
            val modelConfig = OfflineTtsModelConfig(
                vits = vitsConfig,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineTtsConfig(model = modelConfig)
            val instance = OfflineTts(assetManager = appCtx.assets, config = config)
            tts = instance
            return instance
        }
    }

    private fun copyDataDir(context: Context, assetPath: String): String {
        val outDir = File(context.filesDir, assetPath)
        if (!outDir.exists() || outDir.list().isNullOrEmpty()) {
            copyAssetsRecursive(context.assets, assetPath, outDir)
        }
        return outDir.absolutePath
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

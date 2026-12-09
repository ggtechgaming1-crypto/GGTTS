package com.ggtech.ggtts

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class VoiceModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val folderName: String,
    val downloadUrl: String,
    val bundledInAssets: Boolean
)

object VoiceModelManager {
    private const val PREFS_NAME = "ggtts_settings"
    private const val KEY_SELECTED_MODEL = "selected_model_id"

    val models: List<VoiceModel> = listOf(
        VoiceModel(
            id = "priyamvada",
            title = "Priyamvada (Female)",
            subtitle = "Built-in • Natural Hindi voice",
            folderName = "vits-piper-hi_IN-priyamvada-medium",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2",
            bundledInAssets = true
        ),
        VoiceModel(
            id = "pratham",
            title = "Pratham (Male)",
            subtitle = "Deep & clear Hindi voice (~60 MB)",
            folderName = "vits-piper-hi_IN-pratham-medium",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-pratham-medium.tar.bz2",
            bundledInAssets = false
        ),
        VoiceModel(
            id = "rohan",
            title = "Rohan (Male)",
            subtitle = "Smooth everyday Hindi voice (~60 MB)",
            folderName = "vits-piper-hi_IN-rohan-medium",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-rohan-medium.tar.bz2",
            bundledInAssets = false
        )
    )

    fun getModelById(id: String): VoiceModel {
        return models.firstOrNull { it.id == id } ?: models.first()
    }

    fun getSelectedModelId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_SELECTED_MODEL, "priyamvada") ?: "priyamvada"
        val model = getModelById(saved)
        return if (isAvailable(context, model)) model.id else "priyamvada"
    }

    fun setSelectedModelId(context: Context, modelId: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_MODEL, modelId).apply()
    }

    fun getModelDir(context: Context, model: VoiceModel): File {
        return File(File(context.applicationContext.filesDir, "models"), model.id)
    }

    fun isDownloadedOnDisk(context: Context, model: VoiceModel): Boolean {
        val dir = getModelDir(context, model)
        val hasOnnx = dir.listFiles()?.any { it.name.endsWith(".onnx") && it.length() > 1000 } == true
        val hasTokens = File(dir, "tokens.txt").exists()
        return hasOnnx && hasTokens
    }

    fun isAvailable(context: Context, model: VoiceModel): Boolean {
        return model.bundledInAssets || isDownloadedOnDisk(context, model)
    }

    fun deleteModel(context: Context, model: VoiceModel): Boolean {
        if (model.bundledInAssets) return false
        val current = getSelectedModelId(context)
        if (current == model.id) {
            setSelectedModelId(context, "priyamvada")
            TtsEngineHolder.invalidate()
        }
        return getModelDir(context, model).deleteRecursively()
    }

    fun downloadAndExtract(
        context: Context,
        model: VoiceModel,
        onProgress: (percent: Int, status: String) -> Unit
    ) {
        val appCtx = context.applicationContext
        val modelsRoot = File(appCtx.filesDir, "models").apply { mkdirs() }
        val archiveFile = File(modelsRoot, "${model.id}.tar.bz2")
        val tempDir = File(modelsRoot, "${model.id}_tmp")
        val finalDir = getModelDir(appCtx, model)

        try {
            if (archiveFile.exists()) archiveFile.delete()
            if (tempDir.exists()) tempDir.deleteRecursively()

            onProgress(0, "Connecting...")
            downloadFile(model.downloadUrl, archiveFile) { downloaded, total ->
                val pct = if (total > 0) ((downloaded * 85) / total).toInt().coerceIn(0, 85) else 10
                val mbDone = downloaded / (1024f * 1024f)
                val mbTotal = if (total > 0) String.format(" / %.1f MB", total / (1024f * 1024f)) else ""
                onProgress(pct, String.format("Downloading %.1f MB%s", mbDone, mbTotal))
            }

            onProgress(88, "Extracting voice files...")
            tempDir.mkdirs()
            extractTarBz2(archiveFile, tempDir, model.folderName)

            val hasOnnx = tempDir.listFiles()?.any { it.name.endsWith(".onnx") } == true
            val hasTokens = File(tempDir, "tokens.txt").exists()
            if (!hasOnnx || !hasTokens) {
                throw IllegalStateException("Extracted model files incomplete")
            }

            if (finalDir.exists()) finalDir.deleteRecursively()
            if (!tempDir.renameTo(finalDir)) {
                tempDir.copyRecursively(finalDir, overwrite = true)
                tempDir.deleteRecursively()
            }
            archiveFile.delete()
            onProgress(100, "Ready")
        } catch (e: Exception) {
            archiveFile.delete()
            tempDir.deleteRecursively()
            throw e
        }
    }

    private fun downloadFile(
        startUrl: String,
        outFile: File,
        onBytes: (downloaded: Long, total: Long) -> Unit
    ) {
        var currentUrl = startUrl
        var redirects = 0
        var conn: HttpURLConnection

        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20000
                readTimeout = 30000
                setRequestProperty("User-Agent", "GGTTS-Android")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Redirect without Location")
                conn.disconnect()
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
                if (redirects > 6) throw IllegalStateException("Too many redirects")
            } else if (code == HttpURLConnection.HTTP_OK) {
                break
            } else {
                conn.disconnect()
                throw IllegalStateException("HTTP $code while downloading model")
            }
        }

        try {
            val total = conn.contentLengthLong
            var downloaded = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 200) {
                            lastReport = now
                            onBytes(downloaded, total)
                        }
                    }
                    onBytes(downloaded, total)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractTarBz2(archiveFile: File, destDir: File, topFolder: String) {
        val prefix = "$topFolder/"
        val canonicalDest = destDir.canonicalPath
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        var entry = tarIn.nextTarEntry
                        val buf = ByteArray(16 * 1024)
                        while (entry != null) {
                            if (!entry.isSymbolicLink) {
                                val cleanName = entry.name.trimStart('/')
                                val relPath = when {
                                    cleanName.startsWith(prefix) -> cleanName.removePrefix(prefix)
                                    cleanName.contains('/') -> cleanName.substringAfter('/')
                                    else -> cleanName
                                }
                                if (relPath.isNotEmpty() && !relPath.contains("..")) {
                                    val outFile = File(destDir, relPath)
                                    if (outFile.canonicalPath.startsWith(canonicalDest)) {
                                        if (entry.isDirectory) {
                                            outFile.mkdirs()
                                        } else {
                                            outFile.parentFile?.mkdirs()
                                            FileOutputStream(outFile).use { fos ->
                                                while (true) {
                                                    val len = tarIn.read(buf)
                                                    if (len == -1) break
                                                    fos.write(buf, 0, len)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            entry = tarIn.nextTarEntry
                        }
                    }
                }
            }
        }
    }
}

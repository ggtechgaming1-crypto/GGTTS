package com.ggtech.ggtts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Process
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MainActivity : AppCompatActivity() {

    private var currentSpeed = 1.0f
    private var audioTrack: AudioTrack? = null
    private lateinit var debugLogText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val statusText = findViewById<TextView>(R.id.statusText)
        val inputText = findViewById<EditText>(R.id.inputText)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeekBar = findViewById<SeekBar>(R.id.speedSeekBar)
        val btnSpeak = findViewById<Button>(R.id.btnSpeak)
        val btnSystemSettings = findViewById<Button>(R.id.btnSystemSettings)
        val btnCopyLog = findViewById<Button>(R.id.btnCopyLog)
        debugLogText = findViewById(R.id.debugLogText)

        btnSpeak.isEnabled = false

        btnCopyLog.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GGTTS Log", debugLogText.text))
            Toast.makeText(this, "Log copied!", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val engine = TtsEngineHolder.getInstance(this@MainActivity)
                val diag = buildDiagnostics()
                withContext(Dispatchers.Main) {
                    statusText.text = "Engine Ready (${engine.sampleRate()} Hz)"
                    debugLogText.text = diag
                    btnSpeak.isEnabled = true
                }
            } catch (e: Exception) {
                val diag = buildDiagnostics()
                withContext(Dispatchers.Main) {
                    statusText.text = "Init Error: ${e.message}"
                    debugLogText.text = "EXCEPTION: ${e.stackTraceToString()}\n\n$diag"
                }
            }
        }

        speedSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                currentSpeed = 0.5f + (progress / 100f)
                speedLabel.text = String.format("Speed: %.1fx", currentSpeed)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnSpeak.setOnClickListener {
            val text = inputText.text.toString().trim()
            if (text.isEmpty()) return@setOnClickListener
            btnSpeak.isEnabled = false
            statusText.text = "Generating Voice..."

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val engine = TtsEngineHolder.getInstance(this@MainActivity)
                    val audio = engine.generate(text = text, sid = 0, speed = currentSpeed)
                    val count = audio.samples.size
                    val rate = engine.sampleRate()
                    val diag = buildDiagnostics()
                    if (count == 0) {
                        withContext(Dispatchers.Main) {
                            statusText.text = "0 samples | ${TtsEngineHolder.debugInfo}"
                            debugLogText.text = diag
                            btnSpeak.isEnabled = true
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            statusText.text = "Playing ($count samples @ ${rate}Hz)"
                            debugLogText.text = diag
                        }
                        playSamples(audio.samples, rate)
                        withContext(Dispatchers.Main) {
                            statusText.text = "Engine Ready (${rate} Hz)"
                            btnSpeak.isEnabled = true
                        }
                    }
                } catch (e: Exception) {
                    val diag = buildDiagnostics()
                    withContext(Dispatchers.Main) {
                        statusText.text = "Error: ${e.message}"
                        debugLogText.text = "EXCEPTION: ${e.stackTraceToString()}\n\n$diag"
                        btnSpeak.isEnabled = true
                    }
                }
            }
        }

        btnSystemSettings.setOnClickListener {
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            } catch (_: Exception) {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
    }

    private fun buildDiagnostics(): String {
        val sb = StringBuilder()
        val base = File(filesDir, "hindi_model_v2")
        val data = File(base, "espeak-ng-data")
        val onnx = base.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
        val tok = File(base, "tokens.txt")

        sb.appendLine("=== FILES ===")
        sb.appendLine("onnx: ${onnx?.name} (${(onnx?.length() ?: 0) / 1024} KB)")
        sb.appendLine("tokens: ${tok.exists()} (${tok.length()} B)")
        sb.appendLine("phontab:${File(data, "phontab").exists()} phondata:${File(data, "phondata").exists()} phonindex:${File(data, "phonindex").exists()}")
        sb.appendLine("hi_dict:${File(data, "hi_dict").exists()} lang/inc/hi:${File(data, "lang/inc/hi").exists()}")
        sb.appendLine("lang/inc/hi size:${File(data, "lang/inc/hi").length()} B")
        sb.appendLine("\n=== SHERPA LOGCAT ===")

        try {
            val proc = Runtime.getRuntime().exec(
                arrayOf("logcat", "-d", "--pid=${Process.myPid()}", "-v", "brief")
            )
            val lines = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readLines() }
            proc.destroy()

            val relevant = lines.filter { line ->
                val l = line.lowercase()
                l.contains("sherpa") || l.contains("espeak") || l.contains("onnx") ||
                    l.contains("piper") || l.contains("vits") || l.contains("token") ||
                    l.contains("phoneme") || l.contains("ggtts") || l.startsWith("e/") || l.startsWith("w/")
            }
            val display = if (relevant.isNotEmpty()) relevant.takeLast(35) else lines.takeLast(30)
            for (line in display) {
                sb.appendLine(line)
            }
        } catch (e: Exception) {
            sb.appendLine("Logcat read error: ${e.message}")
        }
        return sb.toString()
    }

    private fun playSamples(samples: FloatArray, sampleRate: Int) {
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}

        val pcmBytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (s in samples) {
                putShort((s.coerceIn(-1.0f, 1.0f) * 32767f).toInt().toShort())
            }
        }.array()

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        track.play()
        track.write(pcmBytes, 0, pcmBytes.size)
    }

    override fun onResume() {
        super.onResume()
        if (::debugLogText.isInitialized) {
            debugLogText.text = buildDiagnostics()
        }
    }

    override fun onDestroy() {
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}

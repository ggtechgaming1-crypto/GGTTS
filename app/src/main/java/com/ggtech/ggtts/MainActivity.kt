package com.ggtech.ggtts

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MainActivity : AppCompatActivity() {

    private var currentSpeed = 1.0f
    private var audioTrack: AudioTrack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val statusText = findViewById<TextView>(R.id.statusText)
        val inputText = findViewById<EditText>(R.id.inputText)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeekBar = findViewById<SeekBar>(R.id.speedSeekBar)
        val btnSpeak = findViewById<Button>(R.id.btnSpeak)
        val btnSystemSettings = findViewById<Button>(R.id.btnSystemSettings)

        btnSpeak.isEnabled = false

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val engine = TtsEngineHolder.getInstance(this@MainActivity)
                withContext(Dispatchers.Main) {
                    statusText.text = "Engine Ready (${engine.sampleRate()} Hz)"
                    btnSpeak.isEnabled = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "Init Error: ${e.message}"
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
                    if (count == 0) {
                        withContext(Dispatchers.Main) {
                            statusText.text = "0 samples | ${TtsEngineHolder.debugInfo}"
                            btnSpeak.isEnabled = true
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            statusText.text = "Playing ($count samples @ ${rate}Hz)"
                        }
                        playSamples(audio.samples, rate)
                        withContext(Dispatchers.Main) {
                            statusText.text = "Engine Ready (${rate} Hz)"
                            btnSpeak.isEnabled = true
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        statusText.text = "Error: ${e.message}"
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

    override fun onDestroy() {
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}

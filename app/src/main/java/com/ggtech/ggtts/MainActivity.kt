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
                TtsEngineHolder.getInstance(this@MainActivity)
                withContext(Dispatchers.Main) {
                    statusText.text = "Engine Ready (Offline Hindi AI)"
                    btnSpeak.isEnabled = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "Error: ${e.message}"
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
                    playSamples(audio.samples, engine.sampleRate())
                    withContext(Dispatchers.Main) {
                        statusText.text = "Engine Ready (Offline Hindi AI)"
                        btnSpeak.isEnabled = true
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
        audioTrack?.stop()
        audioTrack?.release()

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, samples.size * 4))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        track.play()
        audioTrack = track
    }

    override fun onDestroy() {
        audioTrack?.release()
        super.onDestroy()
    }
}

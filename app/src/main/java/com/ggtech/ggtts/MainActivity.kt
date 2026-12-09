package com.ggtech.ggtts

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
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
    private var activeDownloadId: String? = null

    private lateinit var statusText: TextView
    private lateinit var modelsContainer: LinearLayout
    private lateinit var btnSpeak: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        modelsContainer = findViewById(R.id.modelsContainer)
        val inputText = findViewById<EditText>(R.id.inputText)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeekBar = findViewById<SeekBar>(R.id.speedSeekBar)
        btnSpeak = findViewById(R.id.btnSpeak)
        val btnSystemSettings = findViewById<Button>(R.id.btnSystemSettings)

        btnSpeak.isEnabled = false
        renderModelCards()
        loadActiveEngine()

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
            if (text.isEmpty() || activeDownloadId != null) return@setOnClickListener
            btnSpeak.isEnabled = false
            statusText.text = "Generating voice..."

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val engine = TtsEngineHolder.getInstance(this@MainActivity)
                    val audio = engine.generate(text = text, sid = 0, speed = currentSpeed)
                    val rate = engine.sampleRate()
                    if (audio.samples.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            statusText.text = "Playing..."
                        }
                        playSamples(audio.samples, rate)
                    }
                    val activeName = VoiceModelManager.getModelById(
                        VoiceModelManager.getSelectedModelId(this@MainActivity)
                    ).title
                    withContext(Dispatchers.Main) {
                        statusText.text = "Ready • Active: $activeName"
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

    private fun loadActiveEngine() {
        btnSpeak.isEnabled = false
        val selected = VoiceModelManager.getModelById(VoiceModelManager.getSelectedModelId(this))
        statusText.text = "Loading ${selected.title}..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                TtsEngineHolder.getInstance(this@MainActivity)
                withContext(Dispatchers.Main) {
                    statusText.text = "Ready • Active: ${selected.title}"
                    btnSpeak.isEnabled = activeDownloadId == null
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "Engine error: ${e.message}"
                }
            }
        }
    }

    private fun renderModelCards() {
        modelsContainer.removeAllViews()
        val selectedId = VoiceModelManager.getSelectedModelId(this)

        for (model in VoiceModelManager.models) {
            val isAvailable = VoiceModelManager.isAvailable(this, model)
            val isSelected = model.id == selectedId
            val isDownloadingThis = activeDownloadId == model.id

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(if (isSelected) Color.parseColor("#1A2D42") else Color.parseColor("#1E1E1E"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(
                        dp(if (isSelected) 2 else 1),
                        if (isSelected) Color.parseColor("#2196F3") else Color.parseColor("#333333")
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(10)
                }
            }

            val titleTv = TextView(this).apply {
                text = if (isSelected) "${model.title}  •  ACTIVE" else model.title
                setTextColor(if (isSelected) Color.parseColor("#64B5F6") else Color.WHITE)
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }

            val subTv = TextView(this).apply {
                text = when {
                    isSelected -> "${model.subtitle} (System Default)"
                    isAvailable -> "${model.subtitle} • Downloaded"
                    else -> model.subtitle
                }
                setTextColor(Color.parseColor("#AAAAAA"))
                textSize = 12f
                setPadding(0, dp(2), 0, dp(8))
            }

            val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                visibility = if (isDownloadingThis) View.VISIBLE else View.GONE
            }

            val progressTv = TextView(this).apply {
                setTextColor(Color.parseColor("#FFCA28"))
                textSize = 12f
                visibility = if (isDownloadingThis) View.VISIBLE else View.GONE
                setPadding(0, dp(2), 0, dp(6))
            }

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val primaryBtn = Button(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                textSize = 13f
                when {
                    isDownloadingThis -> {
                        text = "Downloading..."
                        isEnabled = false
                    }
                    isSelected -> {
                        text = "Selected ✓"
                        isEnabled = false
                        setBackgroundColor(Color.parseColor("#2E7D32"))
                        setTextColor(Color.WHITE)
                    }
                    isAvailable -> {
                        text = "Set Active"
                        isEnabled = activeDownloadId == null
                        setBackgroundColor(Color.parseColor("#1976D2"))
                        setTextColor(Color.WHITE)
                        setOnClickListener {
                            VoiceModelManager.setSelectedModelId(this@MainActivity, model.id)
                            renderModelCards()
                            loadActiveEngine()
                            Toast.makeText(
                                this@MainActivity,
                                "${model.title} set as active voice",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    else -> {
                        text = "Download"
                        isEnabled = activeDownloadId == null
                        setBackgroundColor(Color.parseColor("#EF6C00"))
                        setTextColor(Color.WHITE)
                        setOnClickListener {
                            startDownload(model, progressBar, progressTv, this)
                        }
                    }
                }
            }
            btnRow.addView(primaryBtn)

            if (!model.bundledInAssets && isAvailable && !isDownloadingThis) {
                val deleteBtn = Button(this).apply {
                    text = "Delete"
                    textSize = 12f
                    isEnabled = activeDownloadId == null
                    setBackgroundColor(Color.parseColor("#422222"))
                    setTextColor(Color.parseColor("#FF8A80"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(40)
                    ).apply {
                        marginStart = dp(8)
                    }
                    setOnClickListener {
                        VoiceModelManager.deleteModel(this@MainActivity, model)
                        renderModelCards()
                        loadActiveEngine()
                        Toast.makeText(this@MainActivity, "${model.title} deleted", Toast.LENGTH_SHORT).show()
                    }
                }
                btnRow.addView(deleteBtn)
            }

            card.addView(titleTv)
            card.addView(subTv)
            card.addView(progressBar)
            card.addView(progressTv)
            card.addView(btnRow)
            modelsContainer.addView(card)
        }
    }

    private fun startDownload(
        model: VoiceModel,
        progressBar: ProgressBar,
        progressTv: TextView,
        btn: Button
    ) {
        if (activeDownloadId != null) return
        activeDownloadId = model.id
        btnSpeak.isEnabled = false
        btn.isEnabled = false
        btn.text = "Downloading..."
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        progressTv.visibility = View.VISIBLE
        progressTv.text = "Starting download..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                VoiceModelManager.downloadAndExtract(this@MainActivity, model) { pct, msg ->
                    runOnUiThread {
                        progressBar.progress = pct
                        progressTv.text = "$msg ($pct%)"
                    }
                }
                VoiceModelManager.setSelectedModelId(this@MainActivity, model.id)
                withContext(Dispatchers.Main) {
                    activeDownloadId = null
                    Toast.makeText(
                        this@MainActivity,
                        "${model.title} downloaded & activated!",
                        Toast.LENGTH_SHORT
                    ).show()
                    renderModelCards()
                    loadActiveEngine()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    activeDownloadId = null
                    Toast.makeText(
                        this@MainActivity,
                        "Download failed: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    renderModelCards()
                    btnSpeak.isEnabled = true
                }
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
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

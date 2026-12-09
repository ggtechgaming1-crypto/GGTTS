package com.ggtech.ggtts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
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
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var currentSpeed = 1.0f
    private var totalSpeakers = 1
    private var sampleRate = 44100
    private var audioTrack: AudioTrack? = null
    private var systemTts: TextToSpeech? = null

    private lateinit var statusText: TextView
    private lateinit var speakersContainer: LinearLayout
    private lateinit var stepsLabel: TextView
    private lateinit var stepsRow: LinearLayout
    private lateinit var btnSpeak: Button
    private lateinit var traceText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        speakersContainer = findViewById(R.id.speakersContainer)
        stepsLabel = findViewById(R.id.stepsLabel)
        stepsRow = findViewById(R.id.stepsRow)
        val inputText = findViewById<EditText>(R.id.inputText)
        val speedLabel = findViewById<TextView>(R.id.speedLabel)
        val speedSeekBar = findViewById<SeekBar>(R.id.speedSeekBar)
        btnSpeak = findViewById(R.id.btnSpeak)
        val btnTestSystemTts = findViewById<Button>(R.id.btnTestSystemTts)
        val btnSystemSettings = findViewById<Button>(R.id.btnSystemSettings)
        val btnClearTrace = findViewById<Button>(R.id.btnClearTrace)
        val btnCopyTrace = findViewById<Button>(R.id.btnCopyTrace)
        traceText = findViewById(R.id.traceText)

        btnSpeak.isEnabled = false
        renderStepButtons()
        refreshTrace()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val engine = TtsEngineHolder.getInstance(this@MainActivity)
                totalSpeakers = engine.numSpeakers().coerceAtLeast(1)
                sampleRate = engine.sampleRate()
                val savedSid = TtsSettings.getSpeakerId(this@MainActivity).coerceIn(0, totalSpeakers - 1)
                TtsSettings.setSpeakerId(this@MainActivity, savedSid)

                withContext(Dispatchers.Main) {
                    renderSpeakerButtons()
                    updateReadyStatus()
                    btnSpeak.isEnabled = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText.text = "Engine error: ${e.message}"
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
            statusText.text = "Generating Supertonic-3 voice..."

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val sid = TtsSettings.getSpeakerId(this@MainActivity).coerceIn(0, totalSpeakers - 1)
                    val steps = TtsSettings.getNumSteps(this@MainActivity)
                    val lang = if (text.any { it in '\u0900'..'\u097F' }) "hi" else "en"
                    val (samples, rate) = TtsEngineHolder.generateSamples(
                        context = this@MainActivity,
                        text = text,
                        sid = sid,
                        numSteps = steps,
                        speed = currentSpeed,
                        lang = lang
                    )
                    if (samples.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            statusText.text = "Playing Voice ${sid + 1}..."
                        }
                        playSamples(samples, rate)
                    }
                    withContext(Dispatchers.Main) {
                        updateReadyStatus()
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

        btnTestSystemTts.setOnClickListener {
            val text = inputText.text.toString().trim().ifEmpty { "नमस्ते, यह सिस्टम टेस्ट है।" }
            ServiceTrace.log(this, "APP init TextToSpeech(pkg=$packageName)")
            refreshTrace()

            systemTts?.shutdown()
            systemTts = TextToSpeech(this, { status ->
                ServiceTrace.log(this, "APP onInit status=$status")
                if (status == TextToSpeech.SUCCESS) {
                    val tts = systemTts
                    val langRes = tts?.setLanguage(Locale("hi", "IN"))
                    tts?.setSpeechRate(currentSpeed)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            ServiceTrace.log(this@MainActivity, "APP utterance onStart")
                            runOnUiThread { refreshTrace() }
                        }
                        override fun onDone(utteranceId: String?) {
                            ServiceTrace.log(this@MainActivity, "APP utterance onDone")
                            runOnUiThread { refreshTrace() }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            ServiceTrace.log(this@MainActivity, "APP utterance onError")
                            runOnUiThread { refreshTrace() }
                        }
                    })
                    val speakRes = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "ggtts_test")
                    ServiceTrace.log(this, "APP setLang=$langRes speak=$speakRes")
                }
                runOnUiThread { refreshTrace() }
            }, packageName)
        }

        btnSystemSettings.setOnClickListener {
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            } catch (_: Exception) {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        btnClearTrace.setOnClickListener {
            ServiceTrace.clear(this)
            refreshTrace()
        }

        btnCopyTrace.setOnClickListener {
            refreshTrace()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GGTTS Trace", traceText.text))
            Toast.makeText(this, "Trace copied!", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTrace()
    }

    private fun refreshTrace() {
        if (::traceText.isInitialized) {
            traceText.text = ServiceTrace.read(this)
        }
    }

    private fun updateReadyStatus() {
        val sid = TtsSettings.getSpeakerId(this)
        statusText.text = "Ready • Voice ${sid + 1} of $totalSpeakers (${sampleRate} Hz)"
    }

    private fun renderSpeakerButtons() {
        speakersContainer.removeAllViews()
        val selectedSid = TtsSettings.getSpeakerId(this)
        val perRow = 2
        var i = 0
        while (i < totalSpeakers) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            }
            for (col in 0 until perRow) {
                val sid = i + col
                if (sid >= totalSpeakers) break
                val isSelected = sid == selectedSid
                val btn = Button(this).apply {
                    text = if (isSelected) "Voice ${sid + 1} ✓" else "Voice ${sid + 1}"
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(if (isSelected) Color.parseColor("#1976D2") else Color.parseColor("#1E1E1E"))
                        cornerRadius = dp(10).toFloat()
                        setStroke(
                            dp(if (isSelected) 2 else 1),
                            if (isSelected) Color.parseColor("#64B5F6") else Color.parseColor("#333333")
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                        if (col == 0 && sid + 1 < totalSpeakers) marginEnd = dp(8)
                    }
                    setOnClickListener {
                        TtsSettings.setSpeakerId(this@MainActivity, sid)
                        renderSpeakerButtons()
                        updateReadyStatus()
                        Toast.makeText(
                            this@MainActivity,
                            "Voice ${sid + 1} set as system default",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                row.addView(btn)
            }
            speakersContainer.addView(row)
            i += perRow
        }
    }

    private fun renderStepButtons() {
        stepsRow.removeAllViews()
        val currentSteps = TtsSettings.getNumSteps(this)
        val options = listOf(5 to "Fast (5)", 8 to "Balanced (8)", 12 to "High (12)")
        val currentLabel = options.firstOrNull { it.first == currentSteps }?.second ?: "$currentSteps"
        stepsLabel.text = "Voice Quality Steps: $currentLabel"

        options.forEachIndexed { idx, (steps, label) ->
            val isSelected = steps == currentSteps
            val btn = Button(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(if (isSelected) Color.parseColor("#2E7D32") else Color.parseColor("#1E1E1E"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), if (isSelected) Color.parseColor("#81C784") else Color.parseColor("#333333"))
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (idx < options.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    TtsSettings.setNumSteps(this@MainActivity, steps)
                    renderStepButtons()
                }
            }
            stepsRow.addView(btn)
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
                val safe = if (s.isFinite()) s.coerceIn(-1.0f, 1.0f) else 0f
                putShort((safe * 32767f).toInt().toShort())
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
        systemTts?.shutdown()
        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }
}

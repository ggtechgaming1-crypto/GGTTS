package com.ggtech.ggtts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech

class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val resultIntent = Intent().apply {
            putExtra(
                TextToSpeech.Engine.EXTRA_SAMPLE_TEXT,
                "नमस्ते, यह ऑफलाइन हिंदी टेक्स्ट टू स्पीच का एक उदाहरण है।"
            )
        }
        setResult(TextToSpeech.Engine.LANG_AVAILABLE, resultIntent)
        finish()
    }
}

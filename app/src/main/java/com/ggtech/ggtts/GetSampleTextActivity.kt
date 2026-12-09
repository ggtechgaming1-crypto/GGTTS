package com.ggtech.ggtts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech

class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sample = "नमस्ते, यह जीजी टीटीएस ऑफलाइन हिंदी आवाज़ का एक नमूना है।"
        ServiceTrace.log(this, "GET_SAMPLE_TEXT -> len=${sample.length}")
        val resultIntent = Intent().apply {
            putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, sample)
        }
        setResult(TextToSpeech.LANG_AVAILABLE, resultIntent)
        finish()
    }
}

package com.ggtech.ggtts

import android.content.Context

object TtsSettings {
    private const val PREFS_NAME = "ggtts_supertonic_settings"
    private const val KEY_SPEAKER_ID = "speaker_id"
    private const val KEY_NUM_STEPS = "num_steps_v2"

    fun getSpeakerId(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SPEAKER_ID, 0).coerceAtLeast(0)
    }

    fun setSpeakerId(context: Context, sid: Int) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_SPEAKER_ID, sid.coerceAtLeast(0)).apply()
    }

    fun getNumSteps(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_NUM_STEPS, 4).coerceIn(2, 16)
    }

    fun setNumSteps(context: Context, steps: Int) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_NUM_STEPS, steps.coerceIn(2, 16)).apply()
    }
}

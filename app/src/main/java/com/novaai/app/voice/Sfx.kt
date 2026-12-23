package com.novaai.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** Archer-এর মতো assets/onboarding/sfx থেকে SoundPool লোড। ফাইলগুলো নিজের বানানো। */
object Sfx {
    const val APPEARANCE = "onboarding/sfx/sfx_appearance.wav"
    const val BUTTON = "onboarding/sfx/sfx_button.wav"
    const val ACTION = "onboarding/sfx/sfx_action.wav"
    const val ALERT = "onboarding/sfx/sfx_alert.wav"
    const val MIC = "onboarding/sfx/sfx_mic.wav"
    const val INITIALIZE = "onboarding/sfx/sfx_initialize.wav"
    const val LOADING = "onboarding/sfx/sfx_loading.wav"
    const val ACCESS = "onboarding/sfx/sfx_access.wav"
    const val WEBSEARCH = "onboarding/sfx/sfx_websearch.wav"
    const val SUCCESS = "sfx/nova_success.wav"
    const val ERROR = "sfx/nova_error.wav"
    const val NOVA_APPEARANCE = "sfx/nova_appearance.wav"

    private var pool: SoundPool? = null
    private val ids = mutableMapOf<String, Int>()
    private val loaded = mutableSetOf<Int>()
    private val pending = mutableListOf<Int>()

    fun init(ctx: Context) {
        if (pool != null) return
        val p = SoundPool.Builder().setMaxStreams(4)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
        pool = p
        // SoundPool লোড async: লোড শেষ হওয়ার আগে play() করলে শব্দ হয় না।
        // তাই লোড-পূর্ণ হলে অপেক্ষমাণ play গুলো বাজানো হয় (প্রথম ট্যাপেও শব্দ হবে)।
        p.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) synchronized(loaded) {
                loaded.add(sampleId)
                val it = pending.iterator()
                while (it.hasNext()) {
                    if (it.next() == sampleId) { it.remove(); p.play(sampleId, 1f, 1f, 1, 0, 1f) }
                }
            }
        }
        listOf(APPEARANCE, BUTTON, ACTION, ALERT, MIC, INITIALIZE, LOADING, ACCESS,
            WEBSEARCH, SUCCESS, ERROR, NOVA_APPEARANCE).forEach { path ->
            runCatching { ids[path] = p.load(ctx.assets.openFd(path), 1) }
        }
    }

    fun play(path: String) {
        val p = pool ?: return
        val id = ids[path] ?: return
        synchronized(loaded) {
            if (id in loaded) p.play(id, 1f, 1f, 1, 0, 1f) else pending.add(id)
        }
    }
}

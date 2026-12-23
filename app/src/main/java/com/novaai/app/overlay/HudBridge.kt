package com.novaai.app.overlay

/**
 * Archer-এর Xg0 (static StateFlow<RT> + c/d/e/f callback) এর Nova রূপ। ViewModel এগুলো বসায়, ভাসমান HUD পড়ে।
 * প্রতিটি মান বদলালে [onChange] ডাকা হয় — HUD পোল করে না, Archer-এর flow-collect-এর মতো ঘটনা-চালিত।
 */
object HudBridge {
    @Volatile var onChange: (() -> Unit)? = null
    private fun ping() { onChange?.invoke() }

    /** Nova অ্যাপ নিজে সামনে আছে কিনা (MainActivity onStart/onStop)। সামনে থাকলে HUD কখনো নয়। */
    @Volatile var appForeground = false
        set(v) { field = v; ping() }
    @Volatile var liveOn = false
        set(v) { field = v; ping() }
    @Volatile var status = "LISTENING" // LISTENING / SPEAKING (আগের কোডের জন্য)
        set(v) { field = v; ping() }
    @Volatile var muted = false
        set(v) { field = v; ping() }
    /** Archer-এর ST enum: IDLE / CONNECTING / LISTENING / THINKING / SPEAKING / ERROR */
    @Volatile var state = "IDLE"
        set(v) { field = v; ping() }
    /** ERROR অবস্থার বার্তা (Archer: প্রথম ২৮ অক্ষর, না থাকলে "ERROR") */
    @Volatile var errorText = ""
        set(v) { field = v; ping() }
    @Volatile var avatarMode = "orb" // orb / female / male — অ্যাপের ক্যারেক্টারই HUD-এ
        set(v) { field = v; ping() }

    @Volatile var onStart: (() -> Unit)? = null      // Xg0.c
    @Volatile var onTerminate: (() -> Unit)? = null  // Xg0.d
    @Volatile var onToggleMute: (() -> Unit)? = null // Xg0.e
}

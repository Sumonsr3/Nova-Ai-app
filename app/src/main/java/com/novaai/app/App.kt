package com.novaai.app

import android.app.Application
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.room.Room
import com.novaai.app.data.AppDb
import com.novaai.app.data.GeminiClient
import com.novaai.app.data.MIGRATION_1_2
import com.novaai.app.data.MIGRATION_2_3
import com.novaai.app.data.MIGRATION_3_4
import com.novaai.app.data.MIGRATION_4_5
import com.novaai.app.data.MIGRATION_5_6
import com.novaai.app.data.MIGRATION_6_7
import com.novaai.app.data.Prefs

class App : Application() {
    lateinit var db: AppDb
    lateinit var prefs: Prefs
    val gemini = GeminiClient()
    val news = com.novaai.app.data.NewsClient()

    // Archer-এর লজিক: অ্যাপ চালুর সময় SoundPool-এ সাউন্ড আগেই লোড (max 4 stream,
    // USAGE_ASSISTANCE_SONIFICATION + CONTENT_TYPE_SONIFICATION), বাজানোর সময় দেরি নেই।
    // সাউন্ড ফাইলগুলো আমাদের নিজের বানানো, Archer-এর ফাইল নয়।
    private var sfxPool: SoundPool? = null
    private val sfxIds = mutableMapOf<Int, Int>()
    private val sfxLoaded = mutableSetOf<Int>()
    private val sfxPending = mutableListOf<Int>()

    private fun initSfx() {
        runCatching {
            val pool = SoundPool.Builder().setMaxStreams(4)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                ).build()
            sfxPool = pool
            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) synchronized(sfxLoaded) {
                    sfxLoaded.add(sampleId)
                    val it = sfxPending.iterator()
                    while (it.hasNext()) {
                        val pendingId = it.next()
                        if (pendingId == sampleId) { it.remove(); pool.play(sampleId, 1f, 1f, 1, 0, 1f) }
                    }
                }
            }
            listOf("sfx/nova_appearance.wav", "sfx/nova_success.wav", "sfx/nova_error.wav")
                .forEachIndexed { i, path ->
                    runCatching { sfxIds[i] = pool.load(assets.openFd(path), 1) }
                }
        }
    }

    fun playSfxRes(res: Int) {
        val pool = sfxPool ?: return
        val id = sfxIds[res] ?: return
        synchronized(sfxLoaded) {
            if (id in sfxLoaded) pool.play(id, 1f, 1f, 1, 0, 1f) else sfxPending.add(id)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                java.io.File(filesDir, "crash.txt").writeText(
                    java.util.Date().toString() + "\n" + com.novaai.app.data.LogRedactor.redact(e.stackTraceToString()))
            }
            prev?.uncaughtException(t, e)
        }
        HeadlineSkillWorker.schedule(this)
        // Maya-র মতো speaker মডেল নিজে ডাউনলোড: কণ্ঠ enroll/gate থাকলেই পেছনে নামে
        Thread {
            runCatching {
                if ((com.novaai.app.groupb.VoiceGuardian.enrolled(this) ||
                        com.novaai.app.groupb.VoiceGuardian.gateOn(this)) &&
                    !com.novaai.app.groupb.SpeakerModel.present(this))
                    com.novaai.app.groupb.SpeakerModel.download(this)
            }
        }.start()
        GuardianWorker.schedule(this)
        db = Room.databaseBuilder(this, AppDb::class.java, "nova.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7).build()
        prefs = Prefs(this)
        initSfx()
        com.novaai.app.voice.Sfx.init(this) // সব sfx আগেই লোড, প্রথম ট্যাপেই শব্দ
        com.novaai.app.routine.RoutineScheduler.scheduleAll(this)
    }
}

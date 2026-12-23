package com.novaai.app.routine

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.novaai.app.App
import com.novaai.app.data.RoutineEntity
import kotlinx.coroutines.runBlocking
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Routine-এর সময়সূচি WorkManager দিয়ে: প্রতিটি routine-এর জন্য "পরের নির্ধারিত সময়" পর্যন্ত delay দেওয়া একটা
 * OneTimeWork; চলার পর worker নিজেই পরেরটা বসায়। Doze মোডে কয়েক মিনিট দেরি হতে পারে (WorkManager-এর স্বভাব)।
 */
object RoutineScheduler {
    const val ALL_DAYS = 127
    val DAY_KEYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    val DAY_LABELS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    private fun workName(id: Long) = "routine_$id"

    /** [from] এর পরের প্রথম নির্ধারিত মুহূর্ত (epoch ms), না থাকলে null। */
    fun nextTrigger(r: RoutineEntity, from: Long = System.currentTimeMillis()): Long? {
        val mask = if (r.days == 0) ALL_DAYS else r.days
        for (d in 0..7) {
            val c = Calendar.getInstance().apply {
                timeInMillis = from
                add(Calendar.DAY_OF_YEAR, d)
                set(Calendar.HOUR_OF_DAY, r.hour); set(Calendar.MINUTE, r.minute)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val bit = c.get(Calendar.DAY_OF_WEEK) - 1
            if (c.timeInMillis > from && (mask shr bit) and 1 == 1) return c.timeInMillis
        }
        return null
    }

    fun schedule(ctx: Context, r: RoutineEntity, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val wm = WorkManager.getInstance(ctx)
        if (!r.enabled) { wm.cancelUniqueWork(workName(r.id)); return }
        val at = nextTrigger(r) ?: return
        val req = OneTimeWorkRequestBuilder<RoutineWorker>()
            .setInitialDelay(at - System.currentTimeMillis(), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("id" to r.id))
            .build()
        wm.enqueueUniqueWork(workName(r.id), policy, req)
    }

    fun cancel(ctx: Context, id: Long) { WorkManager.getInstance(ctx).cancelUniqueWork(workName(id)) }

    /** অ্যাপ চালুর সময় সব সক্রিয় routine আবার বসানো (WorkManager নিজেও রিবুট সামলায়, এটা নিরাপত্তার জন্য)। */
    fun scheduleAll(app: App) {
        Thread {
            runCatching { runBlocking { app.db.routines().enabled() }.forEach { schedule(app, it, ExistingWorkPolicy.KEEP) } }
        }.also { it.isDaemon = true }.start()
    }

    fun daysLabel(mask: Int): String {
        val m = if (mask == 0) ALL_DAYS else mask
        if (m == ALL_DAYS) return "Every day"
        return DAY_LABELS.filterIndexed { i, _ -> (m shr i) and 1 == 1 }.joinToString(" ")
    }
}

class RoutineWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val id = inputData.getLong("id", -1L)
        val r = app.db.routines().get(id) ?: return Result.success()
        if (r.enabled) {
            RoutineRunner.run(app, r)
            app.db.routines().setLastRun(id, System.currentTimeMillis())
        }
        // চলার মধ্যে বন্ধ/বদল হয়ে থাকতে পারে: হালনাগাদ অবস্থা পড়ে তবেই পরেরটা বসাই।
        app.db.routines().get(id)?.let { RoutineScheduler.schedule(app, it) }
        return Result.success()
    }
}

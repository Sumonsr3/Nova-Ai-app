package com.novaai.app

import android.content.Context
import androidx.work.*
import com.novaai.app.data.HeadlineEntity
import com.novaai.app.data.HeadlineSkillEntity
import java.util.concurrent.TimeUnit

/** রেফারেন্সের headline_skills: নির্ধারিত সময়ে পছন্দের খবর এনে DB-তে রাখে। */
class HeadlineSkillWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val dao = app.db.headlineSkills()
        if (dao.count() == 0) dao.insert(HeadlineSkillEntity(
            name = "সকালের খবর", scheduledMinuteOfDay = 480, customQuery = "বাংলাদেশ"))
        val now = System.currentTimeMillis()
        for (skill in dao.allOnce().filter { it.enabled }) {
            val q = skill.customQuery.ifBlank { "বাংলাদেশ" }
            app.news.fetchAll(app.prefs.feedUrlValue(), q).onSuccess { list ->
                list.forEach { h -> runCatching { app.db.headlines().insert(HeadlineEntity(
                    title = h.title, link = h.link, source = h.source,
                    category = skill.categories, fetchedAt = now)) } }
                dao.markRun(skill.id, now)
            }
        }
        return Result.success()
    }
    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<HeadlineSkillWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "headline_skills", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

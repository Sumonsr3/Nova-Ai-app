package com.novaai.app.data

import com.novaai.app.App
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Maya-র backup/restore ধারণা থেকে (clean-room): memories, notes, tasks,
 * ledger, aliases, routines আর settings এক JSON ফাইলে। API key কখনোই
 * backup-এ ওঠে না (exportSettings আগেই key বাদ দেয়; restore-এও উপেক্ষা হয়)।
 * Restore যোগ করে (merge), মুছে ফেলে না — একই memory আবার এলে দ্বিগুণ হবে না।
 */
object Backup {
    suspend fun exportJson(app: App): String {
        val o = JSONObject()
        o.put("app", "NovaAI").put("backupVersion", 1).put("exportedAt", System.currentTimeMillis())
        o.put("settings", JSONObject(app.prefs.exportSettings()))
        o.put("memories", JSONArray().also { arr ->
            app.db.memories().allOnce().forEach { m ->
                arr.put(JSONObject().put("content", m.content).put("createdAt", m.createdAt)
                    .put("isActive", m.isActive).put("priority", m.priority)
                    .put("source", m.source).put("category", m.category).put("key", m.key))
            }
        })
        o.put("notes", JSONArray().also { arr ->
            app.db.notes().allOnce().forEach { n ->
                arr.put(JSONObject().put("title", n.title).put("body", n.body).put("updatedAt", n.updatedAt))
            }
        })
        o.put("tasks", JSONArray().also { arr ->
            app.db.tasks().allOnce().forEach { t ->
                arr.put(JSONObject().put("title", t.title).put("done", t.done)
                    .put("createdAt", t.createdAt).put("completedAt", t.completedAt ?: JSONObject.NULL))
            }
        })
        o.put("ledger", JSONArray().also { arr ->
            app.db.ledger().allFlow().first().forEach { e ->
                arr.put(JSONObject().put("title", e.title).put("amount", e.amount).put("at", e.at))
            }
        })
        o.put("aliases", JSONArray().also { arr ->
            app.db.aliases().all().first().forEach { a ->
                arr.put(JSONObject().put("alias", a.alias).put("contactName", a.contactName))
            }
        })
        o.put("routines", JSONArray().also { arr ->
            app.db.routines().allOnce().forEach { r ->
                arr.put(JSONObject().put("name", r.name).put("hour", r.hour).put("minute", r.minute)
                    .put("days", r.days).put("steps", r.steps).put("enabled", r.enabled))
            }
        })
        // Maya-র মতো: সংখ্যার সারাংশ + Group B/C ডেটা (token/key/voice-face print কখনো নয়)
        o.put("counts", JSONObject()
            .put("memories", o.optJSONArray("memories")?.length() ?: 0)
            .put("notes", o.optJSONArray("notes")?.length() ?: 0)
            .put("tasks", o.optJSONArray("tasks")?.length() ?: 0)
            .put("routines", o.optJSONArray("routines")?.length() ?: 0))
        val gb = app.getSharedPreferences("nova_groupb", android.content.Context.MODE_PRIVATE)
        o.put("groupb", JSONObject().also { g ->
            for ((k, v) in gb.all) if ((v is String || v is Boolean) && k !in setOf("voices", "voice_template", "subagent_custom")) g.put(k, v)
        })
        val sec = app.getSharedPreferences("nova_security", android.content.Context.MODE_PRIVATE)
        o.put("security", JSONObject().also { g ->
            // শুধু নিরাপদ অংশ: SOS contact, locked apps, find keyword, watchlist, profile
            for (k in listOf("sos_contacts", "locked_apps", "find_keyword",
                "watchlist", "mkt_profile")) sec.getString(k, null)?.let { g.put(k, it) }
            for (k in listOf("app_lock_on", "find_phone_on"))
                if (sec.contains(k)) g.put(k, sec.getBoolean(k, false))
        })
        runCatching {
            val leads = java.io.File(app.filesDir, "leads.json")
            if (leads.exists()) o.put("leads", JSONArray(leads.readText()))
        }
        o.put("notIncluded", "API keys, connector tokens, licence, voice/face print backup-এ নেই")
        return o.toString(2)
    }

    /** @return মানুষের পড়ার মতো সারাংশ; ভুল ফাইল হলে ব্যতিক্রম ছোড়ে। */
    suspend fun importJson(app: App, json: String): String {
        val o = JSONObject(json)
        require(o.optString("app") == "NovaAI") { "এটা NovaAI backup ফাইল নয়" }
        var mem = 0; var notes = 0; var tasks = 0; var ledger = 0; var aliases = 0; var routines = 0
        o.optJSONObject("settings")?.let { app.prefs.importSettings(it.toString()) }
        val existingMem = app.db.memories().allOnce().map { it.content }.toHashSet()
        o.optJSONArray("memories")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val content = m.optString("content")
                if (content.isBlank() || content in existingMem) continue
                app.db.memories().insert(MemoryEntity(
                    content = content, createdAt = m.optLong("createdAt", System.currentTimeMillis()),
                    isActive = m.optBoolean("isActive", true), priority = m.optInt("priority", 1),
                    source = m.optString("source", "backup"), category = m.optString("category", "fact"),
                    key = m.optString("key")))
                mem++
            }
        }
        val existingNotes = app.db.notes().allOnce().map { it.title to it.body }.toHashSet()
        o.optJSONArray("notes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val n = arr.getJSONObject(i)
                val pair = n.optString("title") to n.optString("body")
                if (pair in existingNotes) continue
                app.db.notes().insert(NoteEntity(title = pair.first, body = pair.second,
                    updatedAt = n.optLong("updatedAt", System.currentTimeMillis())))
                notes++
            }
        }
        val existingTasks = app.db.tasks().allOnce().map { it.title }.toHashSet()
        o.optJSONArray("tasks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                val title = t.optString("title")
                if (title.isBlank() || title in existingTasks) continue
                app.db.tasks().insert(TaskEntity(title = title, done = t.optBoolean("done"),
                    createdAt = t.optLong("createdAt", System.currentTimeMillis()),
                    completedAt = if (t.isNull("completedAt")) null else t.optLong("completedAt")))
                tasks++
            }
        }
        o.optJSONArray("ledger")?.let { arr ->
            val existing = app.db.ledger().allFlow().first()
                .map { Triple(it.title, it.amount, it.at) }.toHashSet()
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val triple = Triple(e.optString("title"), e.optDouble("amount"), e.optLong("at"))
                if (triple in existing) continue
                app.db.ledger().insert(LedgerEntity(title = triple.first, amount = triple.second, at = triple.third))
                ledger++
            }
        }
        o.optJSONArray("aliases")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                if (a.optString("alias").isBlank()) continue
                app.db.aliases().upsert(ContactAliasEntity(
                    alias = a.optString("alias"), contactName = a.optString("contactName")))
                aliases++
            }
        }
        val existingRoutines = app.db.routines().allOnce().map { it.name }.toHashSet()
        o.optJSONArray("routines")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val name = r.optString("name")
                if (name.isBlank() || name in existingRoutines) continue
                app.db.routines().upsert(RoutineEntity(
                    name = name, steps = r.optString("steps"),
                    hour = r.optInt("hour"), minute = r.optInt("minute"),
                    days = r.optInt("days"), enabled = r.optBoolean("enabled", true),
                    lastRunAt = 0L))
                routines++
            }
        }
        o.optJSONObject("groupb")?.let { g ->
            val e = app.getSharedPreferences("nova_groupb",
                android.content.Context.MODE_PRIVATE).edit()
            for (k in g.keys()) when (val v = g.get(k)) {
                is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v) }
            e.apply()
        }
        o.optJSONObject("security")?.let { g ->
            val e = app.getSharedPreferences("nova_security",
                android.content.Context.MODE_PRIVATE).edit()
            for (k in g.keys()) when (val v = g.get(k)) {
                is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v) }
            e.apply()
        }
        o.optJSONArray("leads")?.let { arr ->
            runCatching { java.io.File(app.filesDir, "leads.json").writeText(arr.toString()) }
        }
        return "Restore শেষ: memory $mem, note $notes, task $tasks, ledger $ledger, " +
            "alias $aliases, routine $routines যোগ হলো; settings বসানো হয়েছে। API key backup-এ থাকে না — হাতে বসাতে হবে।"
    }
}

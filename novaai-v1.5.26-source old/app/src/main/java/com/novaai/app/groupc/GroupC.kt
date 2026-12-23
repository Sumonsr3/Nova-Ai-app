package com.novaai.app.groupc

import android.content.*
import android.net.Uri
import com.novaai.app.groupb.DecisionLog
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.io.File
import java.util.concurrent.TimeUnit

/** Group C 18/19/23: connectors, coding/website/Termux, marketing/leads/markets।
 *  Maya-র feature-তালিকা মিলিয়ে clean-room; token ফোনেই থাকে। */
object Http {
    val client = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val b = Request.Builder().url(url); headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { return it.body?.string() ?: "" }
    }
    fun post(url: String, json: String, headers: Map<String, String> = emptyMap()): String {
        val b = Request.Builder().url(url)
            .post(json.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { return it.body?.string() ?: "" }
    }
    fun put(url: String, json: String, headers: Map<String, String> = emptyMap()): String {
        val b = Request.Builder().url(url)
            .put(json.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { return it.body?.string() ?: "" }
    }
}

object Connectors {
    fun token(ctx: Context, name: String) = SecPrefs.str(ctx, "conn_$name")
    fun status(ctx: Context): String = listOf("github", "telegram", "drive", "gmail", "vercel", "notion", "todoist")
        .joinToString("\n") { "$it: " + if (token(ctx, it).isBlank()) "জোড়া নেই" else "জোড়া আছে" }

    fun notion(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "notion"); if (t.isBlank()) return "Notion token বসানো নেই (Settings → Group C)"
        val h = mapOf("Authorization" to "Bearer $t", "Notion-Version" to "2022-06-28")
        return runCatching {
            val body = JSONObject().put("query", text).put("page_size", 10)
            val o = JSONObject(Http.post("https://api.notion.com/v1/search", body.toString(), h))
            val arr = o.optJSONArray("results") ?: JSONArray()
            if (arr.length() == 0) "Notion-এ কিছু পাওয়া যায়নি"
            else (0 until arr.length()).joinToString("\n") { i ->
                val r = arr.getJSONObject(i)
                "- " + r.optString("object") + " " + r.optString("id").take(8) + " " +
                    r.optString("url") }
        }.getOrElse { "Notion ব্যর্থ: ${it.message}" }
    }
    fun todoist(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "todoist"); if (t.isBlank()) return "Todoist token বসানো নেই (Settings → Group C)"
        val h = mapOf("Authorization" to "Bearer $t")
        return runCatching {
            if (action == "add") {
                Http.post("https://api.todoist.com/rest/v2/tasks",
                    JSONObject().put("content", text).toString(), h)
                "Todoist-এ task যোগ হলো: $text"
            } else {
                val arr = JSONArray(Http.get("https://api.todoist.com/rest/v2/tasks", h))
                if (arr.length() == 0) "Todoist-এ task নেই"
                else (0 until minOf(arr.length(), 20)).joinToString("\n") {
                    "- " + arr.getJSONObject(it).optString("content") }
            }
        }.getOrElse { "Todoist ব্যর্থ: ${it.message}" }
    }
    fun github(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "github"); if (t.isBlank()) return "GitHub token বসানো নেই (Settings → Group C)"
        val h = mapOf("Authorization" to "Bearer $t", "Accept" to "application/vnd.github+json")
        return when (action) {
            "repos" -> {
                val arr = JSONArray(Http.get("https://api.github.com/user/repos?per_page=20", h))
                (0 until arr.length()).joinToString("\n") {
                    val r = arr.getJSONObject(it); "- ${r.optString("full_name")}" }
                    .ifBlank { "repo নেই" }
            }
            "issue" -> { // text = owner/repo|title|body
                val p = text.split("|"); if (p.size < 2) return "owner/repo|title আকারে দাও"
                val r = JSONObject(Http.post("https://api.github.com/repos/${p[0]}/issues",
                    JSONObject().put("title", p[1]).put("body", p.getOrElse(2) { "" }).toString(), h))
                "Issue তৈরি: " + r.optString("html_url", r.optString("message"))
            }
            "search" -> {
                val r = JSONObject(Http.get("https://api.github.com/search/repositories?q=" +
                    Uri.encode(text) + "&per_page=5", h))
                val arr = r.optJSONArray("items") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") {
                    "- " + arr.getJSONObject(it).optString("full_name") }.ifBlank { "পাওয়া যায়নি" }
            }
            else -> "github action: repos|issue|search"
        }
    }

    fun telegram(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "telegram") // botToken|chatId
        val p = t.split("|"); if (p.size < 2) return "Telegram bot token|chatId বসানো নেই"
        return when (action) {
            "send" -> {
                val r = JSONObject(Http.post("https://api.telegram.org/bot${p[0]}/sendMessage",
                    JSONObject().put("chat_id", p[1]).put("text", text).toString()))
                if (r.optBoolean("ok")) "Telegram-এ পাঠানো হয়েছে" else "ব্যর্থ: ${r.optString("description")}"
            }
            "me" -> JSONObject(Http.get("https://api.telegram.org/bot${p[0]}/getMe"))
                .optJSONObject("result")?.optString("username") ?: "bot পাওয়া যায়নি"
            else -> "telegram action: send|me"
        }
    }

    fun drive(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "drive"); if (t.isBlank()) return "Drive access token বসানো নেই"
        val h = mapOf("Authorization" to "Bearer $t")
        return when (action) {
            "list" -> {
                val r = JSONObject(Http.get(
                    "https://www.googleapis.com/drive/v3/files?pageSize=20&fields=files(name,mimeType)", h))
                val arr = r.optJSONArray("files") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") {
                    "- " + arr.getJSONObject(it).optString("name") }.ifBlank { "ফাইল নেই" }
            }
            "search" -> {
                val q = Uri.encode("name contains '${text.replace("'", "")}'")
                val r = JSONObject(Http.get(
                    "https://www.googleapis.com/drive/v3/files?q=$q&fields=files(name)", h))
                val arr = r.optJSONArray("files") ?: JSONArray()
                (0 until arr.length()).joinToString("\n") {
                    "- " + arr.getJSONObject(it).optString("name") }.ifBlank { "পাওয়া যায়নি" }
            }
            else -> "drive action: list|search"
        }
    }

    fun gmail(ctx: Context, action: String, text: String): String {
        val t = token(ctx, "gmail"); if (t.isBlank()) return "Gmail access token বসানো নেই"
        val h = mapOf("Authorization" to "Bearer $t")
        return when (action) {
            "list" -> {
                val r = JSONObject(Http.get(
                    "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5", h))
                val arr = r.optJSONArray("messages") ?: JSONArray()
                if (arr.length() == 0) "ইনবক্স খালি" else buildString {
                    for (i in 0 until arr.length()) {
                        val id = arr.getJSONObject(i).optString("id")
                        val m = JSONObject(Http.get(
                            "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=Subject&metadataHeaders=From", h))
                        val hs = m.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
                        var subj = ""; var from = ""
                        for (j in 0 until hs.length()) { val hh = hs.getJSONObject(j)
                            if (hh.optString("name") == "Subject") subj = hh.optString("value")
                            if (hh.optString("name") == "From") from = hh.optString("value") }
                        append("- $from: $subj\n")
                    }
                }.trim()
            }
            "send" -> { // text = to|subject|body
                val p = text.split("|"); if (p.size < 3) return "to|subject|body আকারে দাও"
                val raw = android.util.Base64.encodeToString(
                    "To: ${p[0]}\r\nSubject: ${p[1]}\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n${p[2]}"
                        .toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
                val r = JSONObject(Http.post(
                    "https://gmail.googleapis.com/gmail/v1/users/me/messages/send",
                    JSONObject().put("raw", raw).toString(), h))
                if (r.has("id")) "Email পাঠানো হয়েছে" else "ব্যর্থ: ${r.optJSONObject("error")?.optString("message")}"
            }
            else -> "gmail action: list|send"
        }
    }
}

object Coding {
    fun root(ctx: Context) = File(ctx.filesDir, "projects").apply { mkdirs() }
    fun list(ctx: Context): String =
        root(ctx).listFiles()?.joinToString("\n") { "- ${it.name}" } ?: "project নেই"
    fun create(ctx: Context, name: String, html: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9_-]"), "-").ifBlank { "project" }
        val dir = File(root(ctx), safe).apply { mkdirs() }
        File(dir, "index.html").writeText(html)
        codingPill(ctx, true); CodingPillService.show(ctx, true); DecisionLog.add(ctx, "coding", "project $safe তৈরি")
        return "Project '$safe' তৈরি, index.html লেখা হয়েছে"
    }
    /** Maya-ধাঁচে project ZIP share। */
    fun shareZip(ctx: Context, name: String): String {
        val dir = File(root(ctx), name)
        if (!dir.exists()) return "project পাওয়া যায়নি"
        val zip = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "$name.zip")
        runCatching {
            java.util.zip.ZipOutputStream(zip.outputStream()).use { out ->
                dir.walkTopDown().filter { it.isFile }.forEach { f ->
                    out.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(dir).path))
                    f.inputStream().use { it.copyTo(out) }; out.closeEntry()
                }
            }
        }.onFailure { return "ZIP হয়নি: ${it.message}" }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx,
            ctx.packageName + ".fileprovider", zip)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK) }
        ctx.startActivity(Intent.createChooser(i, "$name share করো")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Project '$name' ZIP share খুললাম"
    }
    /** Coding চললে Maya-ধাঁচের pill notification। */
    fun codingPill(ctx: Context, on: Boolean) {
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        if (!on) { nm.cancel(91); return }
        val ch = "nova_coding"
        nm.createNotificationChannel(android.app.NotificationChannel(ch, "Coding",
            android.app.NotificationManager.IMPORTANCE_LOW))
        nm.notify(91, androidx.core.app.NotificationCompat.Builder(ctx, ch)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Nova coding করছে")
            .setContentText("Website-এর কাজ চলছে 🛠️")
            .setOngoing(true).build())
    }
    fun delete(ctx: Context, name: String): String {
        val dir = File(root(ctx), name)
        return if (dir.exists() && dir.deleteRecursively()) "Project '$name' মুছে ফেললাম"
        else "project পাওয়া যায়নি"
    }
    fun termuxStatus(ctx: Context): String {
        val installed = runCatching {
            ctx.packageManager.getPackageInfo("com.termux", 0); true }.getOrDefault(false)
        return if (installed) "Termux আছে। প্রথমবার Termux-এ গিয়ে allow-external-apps=true করতে হবে (~/.termux/termux.properties)"
        else "Termux install নেই — GitHub release থেকে Termux.apk নামিয়ে install করো, তারপর আমি command চালাতে পারবো"
    }
    fun read(ctx: Context, name: String): String {
        val f = File(root(ctx), "$name/index.html")
        return if (f.exists()) f.readText().take(4000) else "project পাওয়া যায়নি"
    }
    fun preview(ctx: Context, name: String): String {
        val f = File(root(ctx), "$name/index.html")
        if (!f.exists()) return "project পাওয়া যায়নি"
        val i = Intent(Intent.ACTION_VIEW, Uri.fromFile(f)).apply {
            setDataAndType(Uri.fromFile(f), "text/html")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        return runCatching { ctx.startActivity(i); "Preview খুললাম" }
            .getOrDefault("Preview খোলা যায়নি")
    }
    /** Vercel-এ publish (token লাগবে)। */
    fun deploy(ctx: Context, name: String): String {
        val t = Connectors.token(ctx, "vercel")
        if (t.isBlank()) return "Vercel token বসানো নেই (Settings → Group C)"
        val f = File(root(ctx), "$name/index.html")
        if (!f.exists()) return "project পাওয়া যায়নি"
        val body = JSONObject().put("name", name.lowercase())
            .put("files", JSONArray().put(JSONObject().put("file", "index.html")
                .put("data", f.readText())))
            .put("projectSettings", JSONObject().put("framework", JSONObject.NULL))
        val r = JSONObject(Http.post("https://api.vercel.com/v13/deployments", body.toString(),
            mapOf("Authorization" to "Bearer $t")))
        val url = r.optString("url")
        return if (url.isNotBlank()) "Publish হয়েছে: https://$url"
            else "ব্যর্থ: ${r.optJSONObject("error")?.optString("message")}"
    }
    /** Termux-এ command (Termux অ্যাপ + allow-external-apps লাগবে)। */
    fun termux(ctx: Context, cmd: String): String {
        val i = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", cmd))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
        }
        return runCatching { ctx.startService(i); DecisionLog.add(ctx, "termux", cmd.take(80))
            "Termux-এ চালালাম: $cmd" }
            .getOrDefault("Termux পাওয়া যায়নি — আগে Termux install করে " +
                "~/.termux/termux.properties-এ allow-external-apps=true দাও")
    }
}

object Marketing {
    fun profile(ctx: Context) = SecPrefs.str(ctx, "mkt_profile")
    fun setProfile(ctx: Context, v: String): String {
        SecPrefs.putStr(ctx, "mkt_profile", v); return "Business profile সেভ হয়েছে" }
    fun calendar(ctx: Context): String {
        val days = listOf("সোম", "মঙ্গল", "বুধ", "বৃহস্পতি", "শুক্র", "শনি", "রবি")
        val ideas = listOf("পণ্যের ছবি + দাম", "কাস্টমারের মতামত", "টিপস/শিক্ষামূলক পোস্ট",
            "অফার ঘোষণা", "পেছনের গল্প", "প্রশ্ন-উত্তর", "সাপ্তাহিক সারাংশ")
        return days.indices.joinToString("\n") { "${days[it]}: ${ideas[it]}" }
    }
}

object Leads {
    private fun file(ctx: Context) = File(ctx.filesDir, "leads.json")
    private fun load(ctx: Context): JSONArray = runCatching {
        JSONArray(file(ctx).readText()) }.getOrDefault(JSONArray())
    private fun save(ctx: Context, a: JSONArray) = file(ctx).writeText(a.toString())
    fun add(ctx: Context, name: String, phone: String, note: String): String {
        val a = load(ctx); a.put(JSONObject().put("name", name).put("phone", phone)
            .put("note", note).put("at", System.currentTimeMillis()))
        save(ctx, a); return "Lead যোগ: $name ($phone)"
    }
    fun list(ctx: Context): String {
        val a = load(ctx); if (a.length() == 0) return "lead নেই"
        return (0 until a.length()).joinToString("\n") { val o = a.getJSONObject(it)
            "- ${o.optString("name")} ${o.optString("phone")} ${o.optString("note")}" }
    }
    fun followup(ctx: Context): String {
        val a = load(ctx); val cutoff = System.currentTimeMillis() - 3 * 86400_000L
        val old = (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optLong("at") < cutoff }
        return if (old.isEmpty()) "follow-up বাকি নেই"
            else old.joinToString("\n") { "⏰ ${it.optString("name")} ${it.optString("phone")}" }
    }
    fun weekly(ctx: Context): String {
        val a = load(ctx); val week = System.currentTimeMillis() - 7 * 86400_000L
        val n = (0 until a.length()).count { a.getJSONObject(it).optLong("at") >= week }
        val spend = SecPrefs.str(ctx, "mkt_spend").toDoubleOrNull() ?: 0.0
        val cpl = if (n > 0 && spend > 0) "%.0f".format(spend / n) else "—"
        return "গত সপ্তাহের marketing: lead $n, spend ${"%.0f".format(spend)}, CPL $cpl (তোমার দেওয়া তথ্য থেকে), মোট lead ${a.length()}"
    }
    fun setSpend(ctx: Context, amount: String): String {
        SecPrefs.putStr(ctx, "mkt_spend", amount)
        return "Marketing spend $amount সেভ হলো"
    }
}

object Markets {
    fun quote(symbol: String): String {
        val r = JSONObject(Http.get(
            "https://query1.finance.yahoo.com/v8/finance/chart/${Uri.encode(symbol)}?interval=1d&range=5d",
            mapOf("User-Agent" to "Mozilla/5.0")))
        val res = r.optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)
            ?: return "$symbol পাওয়া যায়নি"
        val meta = res.optJSONObject("meta") ?: return "$symbol ডেটা নেই"
        val price = meta.optDouble("regularMarketPrice")
        val prev = meta.optDouble("chartPreviousClose")
        val chg = if (prev > 0) (price - prev) / prev * 100 else 0.0
        return "$symbol: $price (${if (chg >= 0) "+" else ""}%.2f%%)".format(chg)
    }
    fun watchlist(ctx: Context): String {
        val syms = SecPrefs.str(ctx, "watchlist", "BTC-USD,ETH-USD,^GSPC")
            .split(",").map { it.trim() }.filter { it.isNotBlank() }
        return syms.joinToString("\n") { runCatching { quote(it) }.getOrDefault("$it ব্যর্থ") }
    }
    fun setWatchlist(ctx: Context, v: String): String {
        SecPrefs.putStr(ctx, "watchlist", v); return "Watchlist সেভ: $v" }
}

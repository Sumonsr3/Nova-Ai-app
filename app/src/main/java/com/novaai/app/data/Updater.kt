package com.novaai.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest

/**
 * নিজস্ব updater (Archer-এর মতো): update URL-এ JSON manifest থাকলে
 * { "versionCode": 140, "versionName": "0.5.9", "apkUrl": "https://…/NovaAI.apk",
 *   "sha256": "…" (ঐচ্ছিক), "notes": "…" }
 * ডাউনলোডের পর package নাম ও signing certificate বর্তমান অ্যাপের সঙ্গে মিললেই
 * কেবল install খোলে — ভুয়া/বদলানো APK ইনস্টল হয় না।
 * পুরোনো ধাঁচের plain versionCode লেখা থাকলেও check কাজ করে (শুধু জানায়)।
 */
object Updater {
    data class Manifest(val versionCode: Int, val versionName: String, val apkUrl: String,
                        val sha256: String, val notes: String)

    suspend fun fetchManifest(url: String): Manifest? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = URL(url).openConnection().apply {
                connectTimeout = 15000; readTimeout = 15000
            }.getInputStream().bufferedReader().use { it.readText() }.trim()
            if (raw.startsWith("{")) {
                val o = JSONObject(raw)
                Manifest(
                    o.optInt("versionCode", 0), o.optString("versionName"),
                    o.optString("apkUrl"), o.optString("sha256").lowercase(), o.optString("notes"),
                )
            } else {
                val code = raw.take(20).trim().toIntOrNull() ?: return@runCatching null
                Manifest(code, "", "", "", "")
            }
        }.getOrNull()
    }

    fun currentCode(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()

    /** ডাউনলোড + যাচাই; সফল হলে install intent খোলে। ফলাফলের লেখা ফেরত দেয়। */
    suspend fun downloadAndInstall(ctx: Context, m: Manifest): String = withContext(Dispatchers.IO) {
        runCatching {
            if (m.apkUrl.isBlank()) error("manifest-এ apkUrl নেই")
            if (!m.apkUrl.startsWith("https://")) error("apkUrl https হতে হবে")
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val apk = File(dir, "NovaAI-${m.versionCode}.apk")
            URL(m.apkUrl).openConnection().apply { connectTimeout = 20000; readTimeout = 60000 }
                .getInputStream().use { input -> apk.outputStream().use { input.copyTo(it) } }
            if (m.sha256.isNotBlank()) {
                val digest = MessageDigest.getInstance("SHA-256")
                apk.inputStream().use { s ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = s.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
                }
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (hex != m.sha256) { apk.delete(); error("APK-র SHA-256 মেলেনি — ফাইল বদলানো হতে পারে, ইনস্টল বন্ধ") }
            }
            // package + certificate যাচাই: বর্তমান অ্যাপের cert-এর সঙ্গে হুবহু মিলতে হবে
            val pm = ctx.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
                ?: error("ডাউনলোড করা ফাইলটি APK নয়")
            if (archive.packageName != ctx.packageName) { apk.delete(); error("APK-র package মেলেনি: ${archive.packageName}") }
            fun certs(info: android.content.pm.PackageInfo): Set<String> {
                val signers = if (Build.VERSION.SDK_INT >= 28)
                    info.signingInfo?.apkContentsSigners?.toList().orEmpty() else emptyList()
                return signers.map {
                    MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
                        .joinToString("") { b -> "%02x".format(b) }
                }.toSet()
            }
            val mine = certs(pm.getPackageInfo(ctx.packageName, flags))
            val theirs = certs(archive)
            if (mine.isEmpty() || theirs.isEmpty() || mine.intersect(theirs).isEmpty()) {
                apk.delete(); error("APK-র signing certificate মেলেনি — ইনস্টল বন্ধ")
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            withContext(Dispatchers.Main) { ctx.startActivity(intent) }
            "✓ যাচাই শেষ — installer খুলেছে, Install চাপুন"
        }.getOrElse { "Update ব্যর্থ: ${it.message}" }
    }
}

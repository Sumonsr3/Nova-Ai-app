package com.novaai.app.groupc

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** মডেল ডাউনলোডার: progress, cancel, .part ফাইল আর সাইজ যাচাই সহ। UI এখান থেকে state পড়ে। */
object ModelDl {
    class St {
        @Volatile var running = false
        @Volatile var done = 0L
        @Volatile var total = 0L
        @Volatile var error = ""
        @Volatile var cancel = false
    }
    private val map = ConcurrentHashMap<String, St>()
    fun st(id: String): St = map.getOrPut(id) { St() }
    fun begin(id: String) { val s = st(id); s.running = true; s.cancel = false; s.error = "" }
    fun cancel(id: String) { st(id).cancel = true }

    fun fetch(id: String, url: String, dest: File, minBytes: Long): Boolean {
        val s = st(id)
        s.running = true; s.cancel = false; s.error = ""; s.done = 0; s.total = 0
        val tmp = File(dest.parentFile, dest.name + ".part")
        return try {
            dest.parentFile?.mkdirs()
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
            var ok = true
            client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null) {
                    s.error = "HTTP ${r.code}"; ok = false
                } else {
                    s.total = body.contentLength().coerceAtLeast(0L)
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        val inp = body.byteStream()
                        while (true) {
                            if (s.cancel) { s.error = "বাতিল করা হয়েছে"; ok = false; break }
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); s.done += n
                        }
                    }
                }
            }
            if (!ok) { tmp.delete(); false }
            else if (tmp.length() < minBytes || (s.total > 0 && tmp.length() != s.total)) {
                tmp.delete(); s.error = "ফাইল অসম্পূর্ণ, আবার চেষ্টা করো"; false
            } else {
                if (dest.exists()) dest.delete()
                if (tmp.renameTo(dest)) true else { s.error = "ফাইল সেভ করা যায়নি"; false }
            }
        } catch (e: Exception) {
            tmp.delete(); s.error = e.message ?: "নেটওয়ার্ক ত্রুটি"; false
        } finally { s.running = false }
    }
}

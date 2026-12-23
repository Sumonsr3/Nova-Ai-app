package com.novaai.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.TimeUnit

data class Headline(val title: String, val link: String, val source: String = "RSS", val category: String = "general", val imageUrl: String = "")

/** Reads headlines from any RSS 2.0 feed (https only). No third-party news API or key needed. */
class NewsClient {
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Archer-style: নিজের RSS + Google News + Bing News, dedupe করে। */
    suspend fun fetchAll(feedUrl: String, query: String = "বাংলাদেশ", count: Int = 15, lang: String = "bn"): Result<List<Headline>> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val hl = if (lang == "en") "en" else "bn"
        val sources = listOf(
            feedUrl to "RSS",
            "https://news.google.com/rss/search?q=$q&hl=$hl&gl=BD&ceid=BD:$hl" to "Google News",
            "https://www.bing.com/news/search?q=$q&format=rss" to "Bing News",
        )
        val all = mutableListOf<Headline>()
        var lastError: Throwable? = null
        for ((url, src) in sources) {
            fetch(url, maxOf(8, count)).onSuccess { list -> all += list.map { it.copy(source = src) } }
                .onFailure { lastError = it }
        }
        val deduped = all.distinctBy { it.title.lowercase().take(60) }.take(count)
        return if (deduped.isNotEmpty()) Result.success(deduped)
            else Result.failure(lastError ?: IllegalStateException("কোনো খবর পাওয়া যায়নি"))
    }

    suspend fun fetch(feedUrl: String, limit: Int = 12): Result<List<Headline>> = withContext(Dispatchers.IO) {
        runCatching {
            require(feedUrl.startsWith("https://")) { "ফিড URL অবশ্যই https:// দিয়ে শুরু হতে হবে" }
            val req = Request.Builder().url(feedUrl).header("User-Agent", "NovaAI/0.2").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(r.body!!.byteStream(), null)
                val out = mutableListOf<Headline>()
                var inItem = false; var title = ""; var link = ""; var tag = ""; var image = ""
                var ev = parser.eventType
                while (ev != XmlPullParser.END_DOCUMENT && out.size < limit) {
                    when (ev) {
                        XmlPullParser.START_TAG -> {
                            tag = parser.name
                            if (tag == "item") { inItem = true; title = ""; link = ""; image = "" }
                            if (inItem && (tag == "media:thumbnail" || tag == "media:content" || tag == "enclosure")) {
                                val u = parser.getAttributeValue(null, "url").orEmpty()
                                if (u.startsWith("http")) image = u
                            }
                        }
                        XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (inItem) {
                            if (tag == "title") title += parser.text
                            if (tag == "link") link += parser.text
                            if ((tag == "media:thumbnail" || tag == "image") && parser.text.trim().startsWith("http"))
                                image = parser.text.trim()
                        }
                        XmlPullParser.END_TAG -> {
                            if (parser.name == "item") {
                                inItem = false
                                if (title.isNotBlank()) out += Headline(title.trim(), link.trim(), imageUrl = image)
                            }
                            tag = ""
                        }
                    }
                    ev = parser.next()
                }
                out
            }
        }
    }
}

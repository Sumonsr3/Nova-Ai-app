package com.novaai.app.control

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * কন্টাক্ট খোঁজার ঝাপসা (fuzzy) লজিক — WhatsApp / IMO / Messenger / call / SMS সবার জন্য এক।
 *
 *  - বাংলা ↔ ইংরেজি (আরিফ ভাই = arif bhai), "bhai / bai / vai / bhay / bhaiya / ভাই" সব এক ধরা হয়।
 *  - হুবহু (বা প্রায় হুবহু) একটাই মিললে সরাসরি [Result.Found]।
 *  - হুবহু নেই কিন্তু নামের প্রথম অংশ/কাছাকাছি নাম আছে, বা একাধিক মিল আছে হলে [Result.Suggest]:
 *    মডেল ব্যবহারকারীকে জিজ্ঞেস করবে "এদের কেউ কি?"; 'না' হলে ভদ্রভাবে কথা শেষ করে Nova-তে ফিরবে।
 *  - কিছুই কাছাকাছি না হলে [Result.None]।
 */
object ContactMatcher {
    /** fail বার্তায় থাকে; ViewModel এটা দেখে ✅ ব্যানার/অটো-রিটার্ন দেয় না (মডেল আগে ব্যবহারকারীকে জিজ্ঞেস করবে)। */
    const val NOT_DONE = "কিছু করিনি"

    data class Entry(val name: String, val number: String)

    sealed class Result {
        data class Found(val name: String, val number: String) : Result()
        data class Suggest(val query: String, val options: List<Entry>) : Result()
        data class None(val query: String) : Result()
        object NoPermission : Result()
    }

    /** call/sms/whatsapp-এর ফল: নম্বর পাওয়া গেলে Ok, নইলে মডেলকে বলার বার্তা। */
    sealed class Lookup {
        data class Ok(val number: String, val label: String?) : Lookup()
        data class Fail(val msg: String, val names: List<String> = emptyList(), val permissionMissing: Boolean = false) : Lookup()
    }

    // ---- বাংলা → রোমান (নাম মেলানোর জন্য যথেষ্ট সরল ম্যাপ) ----
    private val BN: Map<Char, String> = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i", 'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri",
        'এ' to "e", 'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou",
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh", 'স' to "s", 'হ' to "h",
        '\u09DC' to "r", '\u09DD' to "r", '\u09DF' to "y", '\u09BC' to "", 'ৎ' to "t", 'ং' to "ng", 'ঃ' to "", 'ঁ' to "",
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u", 'ৃ' to "ri",
        'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou", '্' to "",
    )

    private val BN_DIGITS = "০১২৩৪৫৬৭৮৯"

    private fun roman(s: String): String {
        val sb = StringBuilder()
        // ড+়, ঢ+়, য+় (decomposed) → precomposed
        val src = s.lowercase().replace("\u09A1\u09BC", "\u09DC").replace("\u09A2\u09BC", "\u09DD").replace("\u09AF\u09BC", "\u09DF")
        for (ch in src) {
            val d = BN_DIGITS.indexOf(ch)
            when {
                d >= 0 -> sb.append(d)
                BN.containsKey(ch) -> sb.append(BN[ch])
                ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString()
    }

    /** bhai, bai, vai, bhay, bhaiya, bhaia, ভাই, ভাইয়া … */
    private val REL = Regex("^(bh|b|v)a(i|y|ee)(y?a|e|er)?$")
    private const val BHAI = "bhai"

    private fun canon(tok: String): String {
        var t = tok.replace("ph", "f").replace("z", "j").replace("q", "k")
            .replace("ee", "i").replace("oo", "u").replace("w", "o")
        t = Regex("(.)\\1+").replace(t, "$1")   // দ্বিত্ব একক: rahhim → rahim
        return t
    }

    private val TITLES = setOf("md", "mo", "mohammad", "muhammad", "mohammed", "mr", "mrs", "dr", "sir", "engr")

    private fun tokens(s: String): List<String> {
        val all = roman(s).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            .map { if (REL.matches(it)) BHAI else canon(it) }
        val noTitle = all.filter { it !in TITLES }
        return if (noTitle.isEmpty()) all else noTitle
    }

    private fun skeleton(t: String): String =
        if (t.length < 2) t else t.first() + t.drop(1).filter { it !in "aeiouyh" }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    private fun sim(a: String, b: String): Double {
        val m = maxOf(a.length, b.length)
        return if (m == 0) 1.0 else 1.0 - lev(a, b).toDouble() / m
    }

    private fun tokenSim(a: String, b: String): Double {
        var best = sim(a, b)
        val sa = skeleton(a); val sb = skeleton(b)
        if (sa.length >= 2 && sb.length >= 2) best = maxOf(best, 0.92 * sim(sa, sb))
        if (minOf(a.length, b.length) >= 3 && (a.startsWith(b) || b.startsWith(a))) best = maxOf(best, 0.85)
        return best
    }

    private class Scored(val entry: Entry, val score: Double, val extra: Int, val relOk: Boolean, val firstSim: Double)

    private fun score(q: List<String>, c: List<String>, entry: Entry): Scored {
        val qCore = q.filter { it != BHAI }.ifEmpty { q }
        val cCore = c.filter { it != BHAI }.ifEmpty { c }
        val qRel = BHAI in q; val cRel = BHAI in c
        val relOk = !(qRel && !cRel)
        if (q.joinToString("") == c.joinToString("")) return Scored(entry, 1.0, 0, true, 1.0)
        val avg = qCore.map { qt -> cCore.maxOf { ct -> tokenSim(qt, ct) } }.average()
        val extra = (cCore.size - qCore.size).coerceAtLeast(0)
        val first = if (qCore.isNotEmpty() && cCore.isNotEmpty()) tokenSim(qCore.first(), cCore.first()) else 0.0
        return Scored(entry, avg, extra, relOk, first)
    }

    /** পর্দার header/নাম তুলনার জন্য: দুটো নাম "প্রায় এক" কি না। */
    fun looseMatch(a: String, b: String): Boolean {
        val ta = tokens(a).filter { it != BHAI }; val tb = tokens(b).filter { it != BHAI }
        if (ta.isEmpty() || tb.isEmpty()) return false
        if (ta.joinToString("") == tb.joinToString("")) return true
        val (small, big) = if (ta.size <= tb.size) ta to tb else tb to ta
        return small.all { s -> big.any { tokenSim(s, it) >= 0.85 } }
    }

    /** header যাচাই: শব্দসংখ্যা সমান এবং প্রতিটি শব্দ মিলতে হবে। */
    fun sameName(a: String, b: String): Boolean {
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || ta.size != tb.size) return false
        return ta.indices.all { tokenSim(ta[it], tb[it]) >= 0.92 }
    }

    private fun loadContacts(app: Context): List<Entry> {
        val out = ArrayList<Entry>()
        app.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { c ->
            while (c.moveToNext() && out.size < 30000) {
                val n = c.getString(0)?.trim().orEmpty(); val p = c.getString(1)?.trim().orEmpty()
                if (n.isNotEmpty() && p.isNotEmpty()) out += Entry(n, p.replace(Regex("[ ()-]"), ""))
            }
        }
        return out
    }

    fun resolve(app: Context, rawName: String): Result {
        val q = tokens(rawName)
        if (q.isEmpty()) return Result.None(rawName)
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return Result.NoPermission
        val contacts = runCatching { loadContacts(app) }.getOrDefault(emptyList())
        return classify(rawName, contacts)
    }

    /**
     * নামের তালিকা (ফোনবুক বা অ্যাপের search-ফল) থেকে [rawName]-এর সেরা মিল বের করে:
     * একটাই নিশ্চিত মিল = Found; কাছাকাছি/একাধিক = Suggest; নইলে None।
     */
    fun classify(rawName: String, contacts: Collection<Entry>): Result {
        val q = tokens(rawName)
        if (q.isEmpty()) return Result.None(rawName)
        // একই নামে একাধিক নম্বর থাকলে একজন ধরা (প্রথমটা)
        val byName = LinkedHashMap<String, Entry>()
        for (e in contacts) byName.putIfAbsent(e.name, e)
        val scored = byName.values.map { score(q, tokens(it.name), it) }

        fun ranked(): List<Entry> = scored.filter { it.score >= 0.6 || it.firstSim >= 0.85 }
            .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.extra }.thenByDescending { it.firstSim })
            .take(5).map { it.entry }

        val strong = scored.filter { it.score >= 0.97 && it.extra == 0 && it.relOk }
        if (strong.size == 1) return Result.Found(strong[0].entry.name, strong[0].entry.number)
        if (strong.size > 1) {
            val top = strong.sortedByDescending { it.score }
            if (top[0].score >= 0.999 && top[1].score < 0.999) return Result.Found(top[0].entry.name, top[0].entry.number)
            return Result.Suggest(rawName, ranked())
        }
        val partial = scored.filter { it.score >= 0.97 && it.extra > 0 && it.relOk }
        val others = scored.filter { it.score >= 0.75 }
        if (partial.size == 1 && others.size <= 1) return Result.Found(partial[0].entry.name, partial[0].entry.number)

        val cands = ranked()
        return if (cands.isEmpty()) Result.None(rawName) else Result.Suggest(rawName, cands)
    }

    /** মডেলের জন্য নির্দেশসহ বার্তা (tool result হিসেবে ফেরত যায়; মডেল এটাই মুখে বলে)। */
    fun askMessage(query: String, names: List<String>, where: String = ""): String =
        "'$query' নামে$where হুবহু কাউকে পাইনি, কিন্তু কাছাকাছি এগুলো পেয়েছি: " + names.joinToString("; ") + "। $NOT_DONE। " +
            "ব্যবহারকারীকে এক বাক্যে জিজ্ঞেস করো এদের কেউ কি না (নামগুলো বলো)। কেউ হলে সেই নামটা target দিয়ে একই tool আবার চালাও। " +
            "'না' বললে স্বাভাবিক ভদ্র কথা বলে (যেমন \"ঠিক আছে\") return_to_nova tool কল করে Nova-তে ফিরে এসো।"

    fun noneMessage(query: String, where: String = ""): String =
        "'$query' নামে$where কোনো চ্যাট/কন্টাক্ট পাইনি, কাছাকাছি নামও নেই। $NOT_DONE। " +
            "ব্যবহারকারীকে সংক্ষেপে বলো নামটা আবার বলতে বা নম্বর দিতে। তিনি আর চান না বললে ভদ্রভাবে কথা শেষ করে return_to_nova tool কল করো।"

    fun failMessage(r: Result): String = when (r) {
        is Result.NoPermission -> "কন্টাক্ট পড়ার অনুমতি লাগবে (Settings → কল ও কন্টাক্ট চালু করুন)"
        is Result.None -> noneMessage(r.query)
        is Result.Suggest -> askMessage(r.query, r.options.map { it.name })
        is Result.Found -> ""
    }

    /**
     * অ্যাপের নিজস্ব search-এ যা টাইপ করা হবে (Archer-এর মতো আগে পুরো নাম; না মিললে প্রথম অংশ):
     * পুরো নাম → (বাংলা হলে) ইংরেজি রূপ → নামের প্রথম টুকরো। "arif bhai" → ["arif bhai", "arif"]।
     */
    fun searchVariants(query: String): List<String> {
        val raw = query.trim()
        val out = LinkedHashSet<String>()
        if (raw.isNotEmpty()) out += raw
        val rom = roman(raw).trim().replace(Regex("\\s+"), " ")
        if (rom.isNotEmpty() && rom != raw.lowercase()) out += rom
        val first = roman(raw).split(Regex("[^a-z0-9]+")).firstOrNull { it.isNotEmpty() && !REL.matches(it) }
        if (!first.isNullOrEmpty() && first.length >= 2) out += first
        return out.toList().take(3)
    }
}

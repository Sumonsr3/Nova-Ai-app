package com.novaai.app.data

import org.json.JSONArray

/**
 * Archer AI-এর মগজ (C2897yN / C1783lN) অনুযায়ী: কথোপকথন থেকে নিজে তথ্য বের করা,
 * ভুল শোধরানো চেনা, আর তাৎক্ষণিক (heuristic) ছাঁচ-চেনা শেখা।
 */
object Brain {
    /** Archer-এর correction regex (ইংরেজি + বাংলা)। */
    private val CORRECTION = Regex(
        "(?i)\\b(actually|i meant|instead|correction|correct(?:ion)?|change my|update my|replace my|from now on)\\b" +
            "|(?:আসলে|ভুল বলেছি|সংশোধন|পরিবর্তন কর|এখন থেকে|আমি আসলে|না.{0,30}(?:বরং|বলেছি))"
    )
    fun isCorrection(u: String) = CORRECTION.containsMatchIn(u)

    const val EXTRACT_SYSTEM = """You are a memory extraction engine for NOVA AI.

Analyze the conversation below. Proactively extract durable long-term facts, preferences, dislikes, routines, plans, or personal context about the user (even if the user never says "remember") into structured categories:
- "identity": user name, profession, relationships, location/city
- "preference": things the user likes, enjoys, prefers, favorite styles/foods/topics
- "dislike": things the user dislikes, hates, or avoids
- "context": personal environment, ongoing projects, daily routine, schedules, goals, or constraints

Return ONLY a JSON array of objects. Each object:
{
  "category": "identity" | "preference" | "dislike" | "context",
  "key": "short_snake_case_label",
  "content": "concise factual statement",
  "priority": 0 | 1 | 2,
  "operation": "add" | "replace"
}

Rules:
- If nothing worth remembering, return []
- Extract the actual entity value (e.g., content: "User's name is Samir", key: "user_name")
- Keys MUST be UNIQUE PER DISTINCT FACT. Two different facts must never share a key.
  e.g. name -> "user_name", nickname/address form -> "address_as", favourite food ->
  "favourite_food", city -> "user_city". Additional values of the same type get a
  distinct key ("favourite_food_2"), so a NEW fact is ADDED and never replaces an old one.
- Default to operation "add". Only use "replace" when the user's message explicitly
  corrects an existing fact. In that case, reuse the exact existing category/key from
  the existing-memory context. Never replace based on an assistant claim or inference.
- Priority: 2 for identity, 1 for preferences/dislikes, 0 for context
- Keep the user's own language for the content text."""

    data class Extracted(
        val category: String, val key: String, val content: String, val priority: Int,
        val replace: Boolean, val replacesContent: String = "",
    )

    private val CATS = setOf("identity", "preference", "dislike", "context")
    fun defaultPriority(cat: String) = when (cat) { "identity" -> 2; "preference", "dislike" -> 1; else -> 0 }

    /** key কে snake_case বানায় (বাংলা অক্ষরও থাকতে পারে), সর্বোচ্চ ৪০ অক্ষর। */
    fun snake(k: String): String =
        k.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(40)

    /** একই key আগে থাকলে _2, _3… যোগ করে — নতুন তথ্য পুরোনোকে চাপা দেয় না। */
    fun uniqueKey(base: String, existing: Collection<String>): String {
        if (base.isEmpty() || base !in existing) return base
        var n = 2
        while ("${base}_$n" in existing) n++
        return "${base}_$n"
    }

    fun parse(json: String): List<Extracted> = runCatching {
        val start = json.indexOf('['); val end = json.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = JSONArray(json.substring(start, end + 1))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val content = o.optString("content").trim(); if (content.isEmpty()) return@mapNotNull null
            val cat = o.optString("category", "context").lowercase().let { if (it in CATS) it else "context" }
            val op = o.optString("operation").ifEmpty { o.optString("action") }
            Extracted(cat, snake(o.optString("key")), content,
                o.optInt("priority", defaultPriority(cat)).coerceIn(0, 2), op == "replace",
                o.optString("replaces_content").trim())
        }
    }.getOrDefault(emptyList())

    // ───────── তাৎক্ষণিক ছাঁচ-চেনা শেখা (ইংরেজি + বাংলা), মূল্যটুকুই সেভ হয় ─────────
    private val SEP = "[^\\n.,!?।]"
    private data class Rule(val re: Regex, val cat: String, val key: String, val tmpl: String, val keyFromValue: Boolean = false)
    private val RULES = listOf(
        Rule(Regex("(?i)\\b(?:my name is|i am called|i'm called)\\s+(\\p{L}$SEP{1,38})"), "identity", "user_name", "User's name is %s"),
        Rule(Regex("(?i)\\bcall me\\s+(\\p{L}$SEP{1,38})"), "identity", "address_as", "User likes to be called %s"),
        Rule(Regex("(?i)\\bi work as (?:an? )?($SEP{2,60})"), "identity", "profession", "User works as %s"),
        Rule(Regex("(?i)\\bi (?:live|stay) in\\s+($SEP{2,40})"), "identity", "user_city", "User lives in %s"),
        Rule(Regex("(?i)\\bi (?:hate|dislike|can't stand|don't like)\\s+($SEP{2,80})"), "dislike", "dislikes", "User dislikes %s", true),
        Rule(Regex("(?i)\\bi (?:really )?(?:like|love|enjoy|prefer)\\s+($SEP{2,80})"), "preference", "likes", "User likes %s", true),
        Rule(Regex("(?i)\\bi (?:always|usually)\\s+($SEP{2,80})"), "context", "routine", "User usually %s", true),
        Rule(Regex("আমার নাম\\s+([^\\s,।.!?]{2,30}(?:\\s+[^\\s,।.!?]{2,30})?)"), "identity", "user_name", "ব্যবহারকারীর নাম %s"),
        Rule(Regex("আমাকে\\s+($SEP{2,30}?)\\s+(?:বলে|বলো|ডাকো|ডাকবে)"), "identity", "address_as", "ব্যবহারকারীকে %s বলে ডাকতে হবে"),
        Rule(Regex("আমি\\s+($SEP{2,40}?)\\s+থাকি"), "identity", "user_city", "ব্যবহারকারী %s থাকে"),
        Rule(Regex("আমি\\s+($SEP{2,60}?)\\s+(?:পছন্দ করি না|অপছন্দ করি|ঘৃণা করি)"), "dislike", "dislikes", "ব্যবহারকারী %s পছন্দ করে না", true),
        Rule(Regex("আমি\\s+($SEP{2,60}?)\\s+(?:পছন্দ করি|ভালোবাসি)(?! না)"), "preference", "likes", "ব্যবহারকারী %s পছন্দ করে", true),
        Rule(Regex("আমার প্রিয়\\s+(\\S{2,20})\\s+($SEP{2,60})"), "preference", "favourite", "ব্যবহারকারীর প্রিয় %s হলো %s", true),
        Rule(Regex("(?i)\\bmy fav(?:ou?rite)?\\s+(\\p{L}[\\p{L} ]{1,28}?)\\s+is\\s+($SEP{2,80})"), "preference", "favourite", "User's favourite %s is %s", true),
        Rule(Regex("(?i)\\bremember that\\s+($SEP{3,200})"), "context", "note", "%s", true),
        Rule(Regex("মনে রাখো(?: যে)?\\s+($SEP{3,200})"), "context", "note", "%s", true),
    )

    fun heuristics(u: String): List<Extracted> {
        val out = ArrayList<Extracted>()
        val seen = HashSet<String>()
        for (r in RULES) {
            for (m in r.re.findAll(u)) {
                val groups = m.groupValues.drop(1).map { it.trim().trim('"', '\'', ' ') }
                if (groups.any { it.isEmpty() }) continue
                val content = String.format(r.tmpl, *groups.toTypedArray())
                if (content.length !in 3..200) continue
                val key = if (r.keyFromValue) snake(r.key + "_" + groups.last().take(24)) else r.key
                if (seen.add(content.lowercase())) out += Extracted(r.cat, key, content, defaultPriority(r.cat), false)
            }
        }
        return out
    }
}

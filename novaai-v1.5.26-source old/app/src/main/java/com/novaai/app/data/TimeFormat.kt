package com.novaai.app.data

/** সময় মানুষের মতো বাংলায়: 17:00 নয়, "বিকেল ৫:০০"। */
object TimeFormat {
    private val bn = "০১২৩৪৫৬৭৮৯"
    fun bnDigits(s: String): String = s.map { if (it.isDigit()) bn[it - '0'] else it }.joinToString("")

    /** "17:00" -> "বিকেল ৫:০০"; বুঝতে না পারলে আগেরটাই। */
    fun pretty(hhmm: String): String {
        val m = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(hhmm.trim()) ?: return hhmm
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        if (h !in 0..23 || min !in 0..59) return hhmm
        val period = when (h) {
            in 4..5 -> "ভোর"; in 6..11 -> "সকাল"; in 12..14 -> "দুপুর"
            in 15..17 -> "বিকেল"; in 18..19 -> "সন্ধ্যা"; else -> "রাত"
        }
        val h12 = when { h == 0 -> 12; h > 12 -> h - 12; else -> h }
        val time = if (min == 0) "${h12}টা" else "$h12:${"%02d".format(min)}"
        return bnDigits("$period $time")
    }

    /** টাস্কের নামে থাকা (17:00) জাতীয় সময় দেখানোর সময় ঠিক করে দেয়; পুরোনো টাস্কেও কাজ করে। */
    fun prettyTaskTitle(title: String): String =
        Regex("""\((\d{1,2}:\d{2})\)""").replace(title) { "(${pretty(it.groupValues[1])})" }
}

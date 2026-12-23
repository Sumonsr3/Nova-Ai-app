package com.novaai.app.data

/** "ফিমেল এজেন্ট করো" / "change agent to Jarvis" ধরনের কমান্ড। */
object VoiceSwitch {
    data class Cmd(val avatar: String?, val soul: String?)

    // ক্রম জরুরি: female-এর ভেতরে male, best friend-এর ভেতরে friend আছে।
    private val avatars = listOf(
        "female" to listOf("female", "ফিমেল", "মেয়ে", "মহিলা"),
        "male" to listOf("male", "মেল ", "মেইল ", "ছেলে", "পুরুষ"),
        "orb" to listOf("orb", "অর্ব")
    )
    private val souls = listOf(
        "bestfriend" to listOf("best friend", "বেস্ট ফ্রেন্ড"),
        "girlfriend" to listOf("girlfriend", "girl friend", "গার্লফ্রেন্ড"),
        "boyfriend" to listOf("boyfriend", "boy friend", "বয়ফ্রেন্ড"),
        "friend" to listOf("friend", "ফ্রেন্ড", "বন্ধু"),
        "assistant" to listOf("assistant", "অ্যাসিস্ট্যান্ট", "এসিস্ট্যান্ট"),
        "jarvis" to listOf("jarvis", "জার্ভিস"),
        "bro" to listOf("bro ", "ব্রো"),
        "sibling" to listOf("sibling", "ভাইবোন"),
        "mentor" to listOf("mentor", "মেন্টর"),
        "partner" to listOf("partner", "পার্টনার"),
        "soulmate" to listOf("soulmate", "সোলমেট")
    )
    private val nouns = listOf("agent", "এজেন্ট", "avatar", "অ্যাভাটার", "অবতার", "persona", "পারসোনা", "soul", "সোল")
    private val verbs = listOf("change", "switch", "চেঞ্জ", "বদল", "পাল্ট", "সুইচ", "করো", "কর ", "করুন", "করে দাও", "হও", "হয়ে যাও")

    /** null = এটা বদলানোর কমান্ড নয়। দুটোই null = কোনটা চাই তা বলা হয়নি। */
    fun parse(input: String): Cmd? {
        // য় দুইভাবে (এক অক্ষর বা য + নুকতা) আসতে পারে, তাই দুই দিকই এক রূপে আনা হয়।
        fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFC)
        val t = norm(input).replace(Regex("[।,.!?]"), " ") + " "
        fun has(words: List<String>) = words.any { norm(it) in t }
        if (!has(nouns) || !has(verbs)) return null
        return Cmd(avatars.firstOrNull { has(it.second) }?.first, souls.firstOrNull { has(it.second) }?.first)
    }
}

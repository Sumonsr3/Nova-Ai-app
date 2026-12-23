package com.novaai.app.control

/**
 * প্রমাণ-সংগ্রহ (অনুমান নয়): ফোন-টুল চলার সময় কী ঘটল তার ছোট নোট। প্রতিটি টুলের ৭ সেকেন্ড পর LOG-এ "diag …" লাইনে যায়।
 * সংবেদনশীল তথ্য নেই: SIM-এর নম্বর/ICCID লেখা হয় না, শুধু slot/ID/নাম।
 */
object Diag {
    private val sb = StringBuilder()
    @Synchronized fun reset() { sb.setLength(0) }
    @Synchronized fun add(s: String) { if (sb.length < 1800) sb.append(" | ").append(s.take(240)) }
    @Synchronized fun dump(): String = sb.toString()
}

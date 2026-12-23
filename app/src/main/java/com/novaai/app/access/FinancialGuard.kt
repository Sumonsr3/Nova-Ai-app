package com.novaai.app.access

/**
 * Archer-এর "BankingAppCloaker" (AbstractC2369s9): bKash/Nagad/ব্যাংক/ওয়ালেট অ্যাপ সামনে থাকলে অটোমেশন বন্ধ।
 * Archer নিজের সার্ভিস disableSelf() করে; Nova সার্ভিস চালু রেখে শুধু ওই অ্যাপের স্ক্রিন পড়া/ট্যাপ করা বন্ধ করে
 * (যাতে প্রতিবার Accessibility আবার চালু করতে না হয়)।
 */
object FinancialGuard {
    private val exact = setOf(
        "com.bkash.customerapp", "com.konasl.nagad", "com.ibbl.cellfin", "com.dbbl.nexus.pay",
        "com.sslwireless.nexuspay", "com.upay.customer", "com.citybank.citytouch", "com.thecitybank.citytouch",
    )
    private val fragments = listOf("bkash", "nagad", "cellfin", "nexuspay", "upay", "paypal", "wallet", "bank")

    fun isFinancial(pkg: String?): Boolean {
        val p = pkg?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
        if (p.startsWith("com.novaai")) return false
        return p in exact || fragments.any { p.contains(it) }
    }

    const val BLOCKED_TEXT = "[আর্থিক অ্যাপ খোলা আছে — গোপনীয়তা ও নিরাপত্তার জন্য আমি এখানে স্ক্রিন পড়ি না, ট্যাপ বা টাইপ করি না। আপনি নিজে করুন।]"
}

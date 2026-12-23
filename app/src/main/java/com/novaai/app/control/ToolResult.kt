package com.novaai.app.control

/**
 * Maya-র tool-result কাঠামো (clean-room): প্রতিটি টুলের ফল একই status-সেটে ফেরে —
 * ok / needs_input / needs_permission / not_found / blocked_by_policy /
 * blocked_by_os / nothing_to_do / failed। ব্যর্থ হলে মডেল কারণ বুঝে পরের ধাপ নেয়,
 * চুপ থাকে না, সফল বলে মিথ্যা দাবিও করে না। আসল লেখা অপরিবর্তিত, সামনে status।
 */
object ToolResult {
    fun statusOf(res: String): String {
        val r = res.lowercase()
        return when {
            r.contains("blocked_by_policy") ||
                (res.contains("টাকা") && (res.contains("পারব না") || res.contains("পাঠাব না"))) ||
                res.contains("OTP") && res.contains("পারব না") -> "blocked_by_policy"
            r.contains("blocked_by_os") || res.contains("Android বাধা") ||
                res.contains("secure keyboard") || res.contains("payment app") ||
                res.contains("ব্যাংকিং অ্যাপে") || res.contains("স্ক্রিনশট নেওয়া যায় না") ->
                "blocked_by_os"
            r.contains("needs_permission") || res.contains("অনুমতি") ||
                res.contains("Accessibility চালু") || r.contains("permission") ||
                res.contains("token বসানো নেই") || res.contains("grant") -> "needs_permission"
            r.contains("needs_input") || res.contains("বলা হয়নি") ||
                res.contains("কোনটা") || res.contains("কোনটি") ||
                res.contains("জিজ্ঞেস") || res.contains("আকারে দাও") ||
                res.contains("নাম বলো") -> "needs_input"
            r.contains("not_found") || res.contains("পাওয়া যায়নি") ||
                res.contains("পাইনি") || res.contains("খুঁজে পাইনি") ||
                res.contains("নেই (Settings") -> "not_found"
            r.contains("nothing_to_do") || res.contains("ইতিমধ্যে") ||
                res.contains("দরকার নেই") || res.contains("কিছু করার নেই") ||
                res.contains("খালি") && res.contains("ইনবক্স") -> "nothing_to_do"
            res.contains(ContactMatcher.NOT_DONE) || res.contains("পাঠাইনি") ||
                res.contains("ব্যর্থ") || res.contains("হয়নি") ||
                res.contains("যায়নি") || res.contains("পারিনি") ||
                res.contains("করা গেল না") || r.contains("failed") -> "failed"
            else -> "ok"
        }
    }

    fun wrap(res: String): String =
        if (res.startsWith("[status=")) res else "[status=${statusOf(res)}] $res"
}

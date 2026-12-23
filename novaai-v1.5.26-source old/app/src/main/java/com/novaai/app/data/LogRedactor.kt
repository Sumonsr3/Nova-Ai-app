package com.novaai.app.data

/**
 * Archer-এর DebugLogBuffer-এর মতো: লগ/ক্র্যাশ ফাইলে API key, token, Bearer, ইমেইল মাস্ক করা হয়।
 */
object LogRedactor {
    private val query = Regex("""([?&;\s](?:key|api_key|apikey|token|auth|access_token)\s*[=:]\s*)[^&\s"',;]+""", RegexOption.IGNORE_CASE)
    private val bearer = Regex("""(Bearer\s+)[A-Za-z0-9._\-]+""", RegexOption.IGNORE_CASE)
    private val googleKey = Regex("""AIza[0-9A-Za-z_\-]{20,}""")
    private val email = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")

    fun redact(s: String): String =
        s.replace(googleKey, "[KEY_REDACTED]")
            .replace(query) { it.groupValues[1] + "[REDACTED]" }
            .replace(bearer) { it.groupValues[1] + "[REDACTED]" }
            .replace(email, "[EMAIL_REDACTED]")
}

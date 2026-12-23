package com.novaai.app.control

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Voice/chat web tasks ("goal\nstartUrl") go to the in-app browser. The browser screen loads the page, reads the
 * visible text and calls [finish], so the voice model gets the real page text back as the tool result
 * (and can speak the answer) instead of a blind "request sent".
 */
object BrowserBus {
    val request = MutableStateFlow<String?>(null)
    @Volatile private var pending: CompletableDeferred<String>? = null

    /** ব্রাউজার স্ক্রিন অনুরোধটা ধরেছে কিনা (timeout-এর বার্তা ঠিক রাখতে)। */
    @Volatile var started = false

    fun current(): CompletableDeferred<String>? = pending

    /** কেবল যে কাজের অনুরোধ ছিল তাকেই উত্তর দেয়; বাতিল হওয়া পুরোনো কাজ নতুনটাকে শেষ করতে পারে না। */
    fun finish(owner: CompletableDeferred<String>?, text: String) {
        owner?.complete(text)
        if (pending === owner) pending = null
    }

    fun begin(req: String): CompletableDeferred<String> {
        started = false
        pending?.complete("আগের ওয়েব অনুরোধ বাতিল হয়েছে, নতুনটা এসেছে")
        val d = CompletableDeferred<String>()
        pending = d
        request.value = req
        return d
    }

    /** Called by the browser screen when the page text is ready (or loading failed). */
    fun finish(text: String) { pending?.complete(text); pending = null }

    /** Never call from the main thread. */
    fun await(d: CompletableDeferred<String>, ms: Long): String? =
        runCatching { runBlocking { withTimeoutOrNull(ms) { d.await() } } }.getOrNull()

    fun cancel() { request.value = null; pending = null }
}

package com.novaai.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Lets the Nova agent read the current screen and tap / type / scroll in other apps.
 * It does nothing on its own: every action is requested by [com.novaai.app.AppViewModel]'s agent loop
 * only money/payment/delete steps ask on an on-screen overlay first. Password fields are never read or typed into.
 */
class NovaAccessibilityService : AccessibilityService() {
    /** যাচাইসহ মেসেজ পাঠানোর অনুরোধ। [packages] ছাড়া অন্য অ্যাপে কখনো টাইপ/ট্যাপ হবে না। */
    data class PendingMessage(
        val packages: Set<String>,
        val recipient: String,          // নাম/username/নম্বর — header-এ মিলিয়ে দেখা হয়
        val text: String,
        val alreadyTyped: Boolean,      // WhatsApp wa.me: লেখা URL দিয়েই ঘরে বসে
        val urlVerified: Boolean,       // wa.me নম্বর দিয়ে চ্যাট খোলে, প্রাপক URL-এই নির্দিষ্ট
        val expiresAt: Long = System.currentTimeMillis() + 30_000,
    ) { @Volatile var sendTappedAt: Long = 0 }

    companion object {
        @Volatile var instance: NovaAccessibilityService? = null
        const val ALLOW = 1; const val DENY = 0; const val STOP = 2
        @Volatile var pendingSimTap: Int = 0
        @Volatile var pendingSimName: String = ""   // SIM-এর নাম (Grameenphone/Robi…), chooser-এর সারি চিনতে
        @Volatile var pendingSimDialed: String = "" // ডায়াল করা নম্বর (chooser-এর উপরে দেখায়) — সারি ভেবে ভুল ধরা ঠেকাতে
        @Volatile var pendingSimAt: Long = 0
        @Volatile var pendingMessage: PendingMessage? = null
        /** শেষ মেসেজ চেষ্টার ফল; null = এখনো চলছে/কোনো চেষ্টা হয়নি। */
        @Volatile var messageResult: String? = null
        @Volatile var pendingYoutubeTapAt: Long = 0

        fun requestMessage(m: PendingMessage) { messageResult = null; pendingMessage = m }
        fun cancelMessage(reason: String) {
            val tapped = (pendingMessage?.sendTappedAt ?: 0L) != 0L
            pendingMessage = null
            messageResult = if (tapped) "Send চেপেছি, কিন্তু নিশ্চিত হতে পারিনি; আবার পাঠানোর আগে চ্যাট দেখে নিন" else reason
        }
    }

    data class Snap(val text: String, val nodes: List<AccessibilityNodeInfo>, val pkg: String)

    private val main = Handler(Looper.getMainLooper())
    private var overlay: View? = null

    override fun onServiceConnected() { instance = this
        com.novaai.app.health.A11yHealth.recordAlive(this) }
    override fun onUnbind(intent: Intent?): Boolean {
        com.novaai.app.health.A11yHealth.recordGone(this, "unbind")
        return super.onUnbind(intent) }
    @Volatile private var messageBusy = false
    @Volatile private var simBusy = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            com.novaai.app.groupc.AppLock.onForeground(this, event.packageName?.toString())
        if (pendingMessage != null && !messageBusy) {
            messageBusy = true
            main.postDelayed({ try { processPendingMessage() } finally { messageBusy = false } }, 600)
        }
        if (pendingSimTap > 0 && !simBusy) {
            if (System.currentTimeMillis() - pendingSimAt > 15000) { pendingSimTap = 0; return }
            simBusy = true
            main.postDelayed({ try { tapSimChooser() } finally { simBusy = false } }, 400)
        }
    }

    /** এখন সামনের অ্যাপ আর্থিক/ব্যাংকিং হলে তার প্যাকেজ। */
    fun financialForeground(): String? =
        rootInActiveWindow?.packageName?.toString()?.takeIf { FinancialGuard.isFinancial(it) }

    fun tapAt(x: Int, y: Int): Boolean {
        if (financialForeground() != null) return false
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null)
    }

    /** Maya-র wait_for_screen_text: নির্দিষ্ট লেখা পর্দায় আসা (gone=true হলে যাওয়া) পর্যন্ত অপেক্ষা। */
    fun waitForScreenText(text: String, timeoutMs: Long = 15000, gone: Boolean = false): Boolean {
        val needle = norm(text)
        if (needle.isBlank()) return false
        val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(500, 60000)
        while (System.currentTimeMillis() < deadline) {
            val root = rootInActiveWindow
            val found = root != null && allNodes(root).any { n ->
                norm((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: ""))
                    .contains(needle)
            }
            if (found != gone) return true
            Thread.sleep(300)
        }
        return false
    }

    /**
     * Maya-র undo_last_step-এর নিরাপদ রূপ: শেষ ধাপের আগের পর্দায় Back দিয়ে ফেরা।
     * ট্যাপের উল্টো কাজ (যেমন পাঠানো মেসেজ) ফেরানো যায় না — সেটা সৎভাবে বলা হয়।
     */
    // শেষ ধাপের ইতিহাস (Maya undo): type হলে আগের লেখা, scroll হলে উল্টো scroll,
    // tap/open হলে Back। পাঠানো মেসেজ ফেরানো যায় না — সৎভাবে বলা হয়।
    data class Step(val action: String, val prevText: String = "", val direction: String = "")
    private val stepHistory = ArrayDeque<Step>()
    fun recordStep(step: Step) {
        stepHistory.addLast(step)
        while (stepHistory.size > 20) stepHistory.removeFirst()
    }
    fun undoLastStep(): String {
        val last = stepHistory.removeLastOrNull()
        return when (last?.action) {
            "type" -> {
                val root = rootInActiveWindow
                val node = root?.let { allNodes(it).firstOrNull { n -> n.isEditable && n.isFocused }
                    ?: allNodes(it).firstOrNull { n -> n.isEditable } }
                if (node == null) "লেখার জায়গা পাওয়া যায়নি, undo হয়নি"
                else {
                    val b = Bundle().apply { putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, last.prevText) }
                    if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b))
                        "লেখা আগের অবস্থায় ফেরালাম"
                    else "লেখা ফেরানো যায়নি"
                }
            }
            "scroll" -> {
                val root = rootInActiveWindow
                val target = root?.let { allNodes(it).firstOrNull { n -> n.isScrollable } }
                val reverse = if (last.direction == "up")
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                if (target?.performAction(reverse) == true) "উল্টো দিকে scroll করে ফেরালাম"
                else "scroll ফেরানো যায়নি"
            }
            else -> {
                val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                if (ok) "এক ধাপ পেছনে ফিরলাম (Back)। পাঠানো মেসেজের মতো কাজ ফেরানো যায় না।"
                else "পেছনে ফেরা যায়নি"
            }
        }
    }

    private fun norm(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFC)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun allNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || out.size >= 400) return
            out.add(n)
            for (c in 0 until n.childCount) walk(n.getChild(c))
        }
        walk(root); return out
    }

    /** প্রাপক পর্দার উপরের অংশে (header) আছে কি না; নম্বর হলে শেষ ৯ সংখ্যা মিললেই হবে। */
    private fun recipientVisible(nodes: List<AccessibilityNodeInfo>, recipient: String): Boolean {
        val digits = recipient.filter { it.isDigit() }
        val screenH = resources.displayMetrics.heightPixels
        val headerTexts = nodes.mapNotNull { n ->
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.top > screenH / 4) null
            else (n.text ?: n.contentDescription)?.toString()
        }
        if (digits.length >= 7) {
            val tail = digits.takeLast(9)
            if (headerTexts.any { it.filter { c -> c.isDigit() }.endsWith(tail) }) return true
        }
        val want = norm(recipient)
        if (want.isBlank()) return false
        // আংশিক মিল ("Arif" বনাম "Arif Khan") চলবে না — ভুল মানুষকে মেসেজ যেতে পারে
        return headerTexts.any { norm(it) == want || com.novaai.app.control.ContactMatcher.sameName(it, recipient) }
    }

    private fun messageField(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? =
        nodes.filter { it.isEditable && it.isEnabled && !it.isPassword && it.isVisibleToUser &&
                // search বার মেসেজ-ঘর নয় — নইলে চ্যাট-তালিকাকেই "চ্যাটের ভেতর" ভেবে BACK দিয়ে অ্যাপ বন্ধ হয়ে যেত
                !(it.viewIdResourceName.orEmpty().contains("search", true) || nodeLabel(it).let { l -> l.contains("search", true) || l.contains("ask meta ai", true) }) }
            .maxByOrNull { n ->
                val id = n.viewIdResourceName.orEmpty().lowercase()
                val hint = (n.hintText ?: n.contentDescription)?.toString()?.lowercase().orEmpty()
                var score = 0
                if ("entry" in id || "chat_input" in id || "message" in id || "composer" in id) score += 4
                if ("message" in hint || "মেসেজ" in hint) score += 2
                val r = Rect(); n.getBoundsInScreen(r)
                if (r.top > resources.displayMetrics.heightPixels / 2) score += 1
                score
            }

    private fun sendButton(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? =
        nodes.firstOrNull { n ->
            val id = n.viewIdResourceName.orEmpty().lowercase()
            val d = n.contentDescription?.toString().orEmpty()
            id.endsWith(":id/send") || "chat_send" in id || "send_button" in id ||
                d.equals("Send", true) || d.contains("Send message", true)
        }

    private fun finishMessage(result: String) { pendingMessage = null; messageResult = result }

    /**
     * একবারে এক ধাপ: সঠিক অ্যাপ → প্রাপক যাচাই → (দরকার হলে) টাইপ ও যাচাই → Send → ঘর খালি হয়েছে যাচাই।
     * কোনো যাচাই না মিললে পাঠানো হয় না এবং কারণ messageResult-এ থাকে।
     */
    private fun processPendingMessage() {
        val m = pendingMessage ?: return
        if (m.sendTappedAt != 0L) return // Send একবারই চাপা হবে; যাচাই চলছে
        if (System.currentTimeMillis() > m.expiresAt) {
            finishMessage("সময় শেষ: ${m.recipient}-এর চ্যাট যাচাই করা যায়নি, মেসেজ পাঠাইনি"); return
        }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg !in m.packages) return // সঠিক অ্যাপ সামনে আসা পর্যন্ত অপেক্ষা; অন্য অ্যাপে কিছু করা হবে না
        val nodes = allNodes(root)
        if (!m.urlVerified && !recipientVisible(nodes, m.recipient)) return // header না মিললে অপেক্ষা, শেষে timeout-এ বাতিল
        val field = messageField(nodes) ?: return
        if (!m.alreadyTyped) {
            val current = field.text?.toString().orEmpty()
            if (current != m.text) {
                val args = Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, m.text)
                var ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!ok) {
                    field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val clip = getSystemService(android.content.ClipboardManager::class.java)
                    clip.setPrimaryClip(android.content.ClipData.newPlainText("nova", m.text))
                    ok = field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                }
                if (!ok) { finishMessage("মেসেজের ঘরে লেখা যায়নি, পাঠাইনি"); return }
                // লেখা বসেছে যাচাই করে পরের event-এ Send চাপা হবে
                main.postDelayed({ if (!messageBusy) { messageBusy = true; try { processPendingMessage() } finally { messageBusy = false } } }, 700)
                return
            }
        } else {
            val current = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
            if (current.isNotBlank() && current != m.text) {
                finishMessage("চ্যাটের ঘরে অন্য লেখা ছিল, নিরাপত্তার জন্য পাঠাইনি"); return
            }
            if (current.isBlank()) return // wa.me লেখা এখনো বসেনি
        }
        val send = sendButton(allNodes(rootInActiveWindow ?: root))
        if (send == null) return
        m.sendTappedAt = System.currentTimeMillis()
        if (!tap(send)) { finishMessage("Send বাটনে ট্যাপ করা যায়নি, মেসেজ পাঠাইনি"); return }
        // পাঠানোর পর ঘর খালি হয়েছে কি না যাচাই
        main.postDelayed({
            val r2 = rootInActiveWindow
            val f2 = r2?.let { messageField(allNodes(it)) }
            val left = f2?.text?.toString().orEmpty()
            if (pendingMessage === m) {
                if (f2 == null) finishMessage("Send চেপেছি, কিন্তু যাচাই করতে পারিনি; আবার পাঠানোর আগে চ্যাট দেখে নিন: ${m.recipient}")
                else if (left.isBlank() || left != m.text) finishMessage("মেসেজ পাঠানো হয়েছে: ${m.recipient}")
                else finishMessage("Send চাপার পরও লেখা ঘরেই আছে, পাঠানো নিশ্চিত নয়: ${m.recipient}")
            }
        }, 1200)
    }

    private fun tapSimChooser() {
        val sim = pendingSimTap
        if (sim <= 0) return
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val t = (n.text ?: n.contentDescription)?.toString().orEmpty()
            if (t.isNotBlank()) texts.add(n to t)
            for (c in 0 until n.childCount) walk(n.getChild(c))
        }
        walk(root)
        if (texts.none { it.second.contains("Choose SIM", true) }) return
        com.novaai.app.control.Diag.add("chooser seen pkg=${root.packageName} texts=" + texts.take(14).map { it.second.take(18) })
        fun clickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var c: AccessibilityNodeInfo? = n
            while (c != null && !c.isClickable) c = c.parent
            return c
        }
        val dialed = pendingSimDialed.filter { it.isDigit() }
        // স্ক্রিনশটে chooser-এর প্রতিটি সারিতে আলাদা "1"/"2" ব্যাজ, SIM-এর নাম ও নম্বর আছে। সবচেয়ে নির্ভুল থেকে কম:
        // (ক) ব্যাজ == স্লট, (খ) সারিতে SIM-এর নাম, (গ) সারির ক্রম।
        val byBadge = texts.firstOrNull { it.second.trim() == sim.toString() }?.first?.let { clickableAncestor(it) }
        val byName = pendingSimName.takeIf { it.isNotBlank() }?.let { nm ->
            texts.firstOrNull { it.second.contains(nm, true) }?.first?.let { clickableAncestor(it) } }
        val rows = texts.filter { (_, t) ->
            !t.equals("Cancel", true) && !t.contains("Choose SIM", true) &&
                !(dialed.isNotEmpty() && t.filter { it.isDigit() } == dialed) &&
                (t.any { it.isDigit() } || t.contains("SIM", true))
        }
        val clickables = mutableListOf<AccessibilityNodeInfo>()
        for ((n, _) in rows) {
            val c = clickableAncestor(n)
            if (c != null && clickables.none { it == c }) clickables.add(c)
        }
        com.novaai.app.control.Diag.add("chooser rows=${rows.size} clickables=${clickables.size} wantSim=$sim badge=${byBadge != null} name=${byName != null}")
        val target = byBadge ?: byName ?: clickables.getOrNull(sim - 1) ?: clickables.firstOrNull() ?: run {
            com.novaai.app.control.Diag.add("chooser: no clickable row found"); return }
        pendingSimTap = 0
        val ok = tap(target)
        com.novaai.app.control.Diag.add("chooser tapped via=${if (target == byBadge) "badge" else if (target == byName) "name" else "order"} ok=$ok")
    }
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null
        com.novaai.app.health.A11yHealth.recordGone(this, "destroy")
        main.post { removeOverlay() }; super.onDestroy() }

    // ---------- reading ----------
    fun snapshot(): Snap? {
        val root = rootInActiveWindow ?: return null
        root.packageName?.toString()?.takeIf { FinancialGuard.isFinancial(it) }?.let {
            return Snap(FinancialGuard.BLOCKED_TEXT, emptyList(), it)
        }
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || nodes.size >= 80 || !n.isVisibleToUser) return
            val label = (n.text ?: n.contentDescription)?.toString()?.replace("\n", " ")?.take(80)
            if (n.isClickable || n.isEditable || n.isScrollable || !label.isNullOrBlank()) {
                val i = nodes.size; nodes.add(n)
                if (n.isPassword) sb.append("[$i] password field (hidden, do not touch)\n")
                else {
                    val kind = when { n.isEditable -> "input"; n.isClickable -> "button"; n.isScrollable -> "list"; else -> "text" }
                    sb.append("[$i] $kind \"${label.orEmpty()}\"\n")
                }
            }
            for (c in 0 until n.childCount) walk(n.getChild(c))
        }
        walk(root)
        return Snap(sb.toString().take(4000), nodes, root.packageName?.toString().orEmpty())
    }

    // ---------- অ্যাপের নিজস্ব search দিয়ে চ্যাট খোলা ----------
    // Archer-এর GhostAccessibilityService.Q()-র ধাপ: অ্যাপ খোলা → search-এ পৌঁছানো → নাম টাইপ → ফল পড়া →
    // মিলিয়ে চ্যাট খোলা → header যাচাই। হুবহু না মিললে প্রথম অংশ দিয়ে আবার খুঁজে কাছাকাছি নাম ফেরত দেয়।
    // ব্লকিং: ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকতে হবে (main thread-এ নয়)।
    sealed class ChatOpen {
        data class Opened(val name: String) : ChatOpen()
        data class Suggest(val query: String, val names: List<String>) : ChatOpen()
        data class NotFound(val query: String) : ChatOpen()
        data class Failed(val reason: String) : ChatOpen()
    }

    private fun waitUntil(timeoutMs: Long, stepMs: Long = 150, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(stepMs) }
        return cond()
    }

    private fun appRoot(pkgs: Set<String>): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.packageName?.toString() in pkgs }

    private fun boundsOf(n: AccessibilityNodeInfo): Rect = Rect().also { n.getBoundsInScreen(it) }

    private val searchIds = setOf("menuitem_search", "search_button", "action_search", "search_icon", "toolbar_search", "search_bar", "search", "search_view", "search_input", "search_src_text")

    private fun searchInput(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val h = resources.displayMetrics.heightPixels
        return nodes.firstOrNull { n ->
            n.isEditable && n.isVisibleToUser && !n.isPassword && boundsOf(n).top < h / 3 &&
                (n.viewIdResourceName.orEmpty().let { it.contains("search", true) || it.endsWith(":id/search_input") || it.endsWith(":id/search_src_text") } ||
                    // hint/text/contentDescription তিনটাই দেখি: `?:` শুধু প্রথম non-null (ফাঁকা "" ও non-null!) দেখত, তাই hint-এর "Search" হারাত
                    nodeLabel(n).let { it.contains("search", true) || it.contains("ask meta ai", true) || it.contains("খুঁজ") || it.contains("সার্চ") })
        } ?: nodes.firstOrNull { it.isEditable && it.isVisibleToUser && !it.isPassword && boundsOf(it).top < h / 5 }
    }

    private fun nodeLabel(n: AccessibilityNodeInfo): String =
        listOfNotNull(n.text, n.contentDescription, n.hintText).joinToString(" ") { it.toString() }

    /**
     * search-এ ঢোকার বাটন/বার। id বা লেখা/বিবরণ/hint-এর যেকোনো জায়গায় "search" থাকলে (যেমন WhatsApp-এর নতুন
     * "Ask Meta AI or Search" বার, যেটা শুধু "Search" দিয়ে শুরু হয় না); না পেলে উপরের সবচেয়ে চওড়া clickable বার।
     */
    private fun searchButton(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val h = resources.displayMetrics.heightPixels
        val w = resources.displayMetrics.widthPixels
        val top = nodes.filter { it.isVisibleToUser && !it.isEditable && boundsOf(it).top < h / 3 }
        top.firstOrNull { n ->
            val id = n.viewIdResourceName.orEmpty().substringAfter(":id/").lowercase()
            val d = nodeLabel(n)
            id in searchIds || id.contains("search") || d.contains("search", true) || d.contains("খুঁজ") || d.contains("সার্চ")
        }?.let { return it }
        return top.filter { n -> n.isClickable && boundsOf(n).let { b -> b.width() > w * 0.55 && b.height() in 70..260 && b.top > h / 14 } }
            .minByOrNull { boundsOf(it).top }
    }

    /** ব্যর্থতার কারণ বোঝার জন্য স্ক্রিনের উপরের অংশের সংক্ষিপ্ত তালিকা (LOG-এ দেখা যায়)। */
    private fun dumpTop(nodes: List<AccessibilityNodeInfo>): String {
        val h = resources.displayMetrics.heightPixels
        return nodes.filter { it.isVisibleToUser && boundsOf(it).top < h / 3 }.take(14).joinToString(" | ") { n ->
            (n.className?.toString()?.substringAfterLast('.') ?: "?") + ":" + n.viewIdResourceName.orEmpty().substringAfter(":id/") +
                ":" + nodeLabel(n).take(24) + (if (n.isClickable) ":c" else "") + (if (n.isEditable) ":e" else "")
        }.take(420)
    }

    fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    private val chooserTitles = listOf("select app", "open with", "choose an app", "complete action using", "open using", "অ্যাপ নির্বাচন", "অ্যাপ বেছে")

    /**
     * ColorOS/MIUI/Android-এর "Select app" চুজার (ফোনে WhatsApp ক্লোনসহ দুটো থাকলে আসে) এলে মূল অ্যাপটা বেছে নেয়
     * (ক্লোন/ডুয়াল চিহ্নিতটা এড়িয়ে, নইলে বাঁ-উপরের প্রথমটা)। true = কিছু চাপা হয়েছে।
     */
    fun resolveAppChooser(labels: Set<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = allNodes(root)
        fun txt(n: AccessibilityNodeInfo) = (n.text ?: n.contentDescription)?.toString()?.trim()?.lowercase().orEmpty()
        val isChooser = nodes.any { n -> val t = txt(n); t.isNotEmpty() && t.length < 40 && chooserTitles.any { t.startsWith(it) } }
        if (!isChooser) return false
        val want = labels.map { it.lowercase() }.toSet()
        val items = nodes.filter { it.isVisibleToUser && txt(it) in want }
            .sortedWith(compareBy({ boundsOf(it).top }, { boundsOf(it).left }))
        val pick = items.firstOrNull { n -> val d = nodeLabel(n).lowercase()
            !d.contains("clone") && !d.contains("dual") && !d.contains("second") && !d.contains("ক্লোন") } ?: items.firstOrNull()
            ?: return false
        return tap(pick)
    }

    private val timeLike = Regex("^(\\d{1,2}[:.]\\d{2}.*|yesterday|today|.*\\b(am|pm)\\b|\\d+|গতকাল|আজ)$", RegexOption.IGNORE_CASE)

    private fun firstLabel(n: AccessibilityNodeInfo, depth: Int = 0): String? {
        val t = n.text?.toString()?.trim().orEmpty()
        if (t.isNotEmpty() && t.length <= 60 && !timeLike.matches(t)) return t
        if (depth >= 5) return null
        for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; firstLabel(c, depth + 1)?.let { return it } }
        return null
    }

    /** search-ফলের সারি: (দেখানো নাম, সারির node)। search ঘরের নিচের clickable সারিগুলো। */
    private fun resultRows(pkgs: Set<String>): List<Pair<String, AccessibilityNodeInfo>> {
        val root = appRoot(pkgs) ?: return emptyList()
        val nodes = allNodes(root)
        val h = resources.displayMetrics.heightPixels
        val minTop = searchInput(nodes)?.let { boundsOf(it).bottom } ?: (h / 8)
        val out = LinkedHashMap<String, Pair<String, AccessibilityNodeInfo>>()
        for (n in nodes) {
            if (!n.isClickable || !n.isVisibleToUser || n.isEditable) continue
            val b = boundsOf(n)
            if (b.top < minTop || b.height() < 60 || b.height() > h / 4) continue
            val name = firstLabel(n) ?: continue
            if (name.equals("search", true) || name.contains("meta ai", true)) continue   // "Ask Meta AI" সারি চ্যাট নয়
            out.putIfAbsent(norm(name), name to n)
        }
        return out.values.toList()
    }

    private fun setSearchText(n: AccessibilityNodeInfo, text: String): Boolean {
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        val clip = getSystemService(android.content.ClipboardManager::class.java)
        clip.setPrimaryClip(android.content.ClipData.newPlainText("nova", text))
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun openRow(pkgs: Set<String>, row: AccessibilityNodeInfo, name: String): ChatOpen {
        if (!tap(row)) return ChatOpen.Failed("'$name' ফলটা চাপতে পারিনি।")
        val ok = waitUntil(5000, 200) {
            val r = appRoot(pkgs) ?: return@waitUntil false
            val nodes = allNodes(r)
            messageField(nodes) != null && recipientVisible(nodes, name)
        }
        if (ok) return ChatOpen.Opened(name)
        val nodes = appRoot(pkgs)?.let { allNodes(it) }.orEmpty()
        return if (messageField(nodes) != null) ChatOpen.Failed("চ্যাট খুলেছে কিন্তু হেডারে '$name' মেলেনি।")
        else ChatOpen.Failed("'$name' চাপার পর চ্যাট খোলেনি।")
    }

    fun openChatBySearch(pkgs: Set<String>, query: String, labels: Set<String> = emptySet()): ChatOpen {
        // অ্যাপ সামনে আসা পর্যন্ত অপেক্ষা; এর মাঝে "Select app" চুজার এলে সেটা পার করি
        var ready = false
        val end = System.currentTimeMillis() + 12000
        while (System.currentTimeMillis() < end) {
            if (appRoot(pkgs) != null) { ready = true; break }
            if (labels.isNotEmpty()) resolveAppChooser(labels)
            Thread.sleep(250)
        }
        if (!ready) return ChatOpen.Failed("অ্যাপ সামনে আসেনি।")
        Thread.sleep(700)
        // ১) search-এ পৌঁছানো। BACK শুধু চ্যাটের ভেতরে থাকলে (চ্যাট থেকে তালিকায় ফিরতে) — অ্যাপের মূল পর্দায় বা অ্যাপের বাইরে কখনও নয়,
        //    নইলে অ্যাপ/Nova নিজেই বন্ধ হয়ে হোম স্ক্রিনে চলে যায়।
        var input: AccessibilityNodeInfo? = null
        var backs = 0
        var dbg = ""
        for (attempt in 0 until 6) {
            val root = appRoot(pkgs)
            if (root == null) { if (labels.isNotEmpty()) resolveAppChooser(labels); Thread.sleep(500); continue }
            val nodes = allNodes(root)
            input = searchInput(nodes)
            if (input != null) break
            if (messageField(nodes) == null) {
                val btn = searchButton(nodes)
                if (btn == null) { dbg = dumpTop(nodes); break }
                tap(btn)
                if (waitUntil(2500) { appRoot(pkgs)?.let { searchInput(allNodes(it)) } != null }) {
                    input = appRoot(pkgs)?.let { searchInput(allNodes(it)) }
                    break
                }
                dbg = dumpTop(appRoot(pkgs)?.let { allNodes(it) }.orEmpty())
                continue
            }
            if (backs >= 3) break
            backs++
            performGlobalAction(GLOBAL_ACTION_BACK); Thread.sleep(700)
        }
        if (input == null) return ChatOpen.Failed("অ্যাপে search খুঁজে পাইনি।" +
            (if (dbg.isNotEmpty()) " (ডিবাগ — ব্যবহারকারীকে পড়ে শোনাবে না: $dbg)" else ""))
        // ২) পুরো নাম → (বাংলা হলে) ইংরেজি রূপ → প্রথম অংশ: যেটায় নিশ্চিত মিল মেলে সেটাই খোলা
        val seen = LinkedHashMap<String, String>()
        for (v in com.novaai.app.control.ContactMatcher.searchVariants(query)) {
            val inp = appRoot(pkgs)?.let { searchInput(allNodes(it)) } ?: return ChatOpen.Failed("search ঘর হারিয়ে গেল।")
            if (!setSearchText(inp, v)) return ChatOpen.Failed("search-এ '$v' লেখা যায়নি।")
            Thread.sleep(1300)
            val rows = resultRows(pkgs)
            rows.forEach { seen.putIfAbsent(norm(it.first), it.first) }
            val r = com.novaai.app.control.ContactMatcher.classify(query, rows.map { com.novaai.app.control.ContactMatcher.Entry(it.first, "") })
            if (r is com.novaai.app.control.ContactMatcher.Result.Found) {
                val row = rows.firstOrNull { it.first == r.name } ?: continue
                return openRow(pkgs, row.second, r.name)
            }
        }
        // ৩) নিশ্চিত মিল নেই: কাছাকাছি নাম ফেরত (নোভা ব্যবহারকারীকে জিজ্ঞেস করবে)। BACK শুধু search ঘর খোলা থাকলে (একবার)।
        val all = com.novaai.app.control.ContactMatcher.classify(query,
            seen.values.map { com.novaai.app.control.ContactMatcher.Entry(it, "") })
        if (appRoot(pkgs)?.let { searchInput(allNodes(it)) } != null) performGlobalAction(GLOBAL_ACTION_BACK)
        return when (all) {
            is com.novaai.app.control.ContactMatcher.Result.Found -> ChatOpen.Suggest(query, listOf(all.name))
            is com.novaai.app.control.ContactMatcher.Result.Suggest -> ChatOpen.Suggest(query, all.options.map { it.name })
            else -> ChatOpen.NotFound(query)
        }
    }

    /** এখন সামনে থাকা চ্যাটের নাম (header থেকে); চ্যাট খোলা না থাকলে null। reply_whatsapp-এর জন্য। */
    fun currentChatName(pkgs: Set<String>): String? {
        val root = appRoot(pkgs) ?: return null
        val nodes = allNodes(root)
        if (messageField(nodes) == null) return null
        val h = resources.displayMetrics.heightPixels
        val byId = nodes.firstOrNull { n ->
            val id = n.viewIdResourceName.orEmpty()
            (id.endsWith(":id/conversation_contact_name") || id.endsWith(":id/title")) && !n.text.isNullOrBlank()
        }?.text?.toString()
        if (!byId.isNullOrBlank()) return byId.trim()
        return nodes.filter { !it.isEditable && !it.text.isNullOrBlank() && boundsOf(it).top < h / 6 }
            .minByOrNull { boundsOf(it).top }?.text?.toString()?.trim()
    }

    /** খোলা চ্যাটে (header যাচাই করে) কল বাটন চাপে; কল সত্যিই লেগেছে কি না নিশ্চিত করতে পারে না। */
    fun callInOpenChat(pkgs: Set<String>, recipient: String, video: Boolean): String {
        val ready = waitUntil(8000, 250) {
            val r = appRoot(pkgs) ?: return@waitUntil false
            val nodes = allNodes(r)
            messageField(nodes) != null && recipientVisible(nodes, recipient)
        }
        if (!ready) return "চ্যাট যাচাই করা যায়নি (হেডারে $recipient মেলেনি), কল করিনি"
        val nodes = appRoot(pkgs)?.let { allNodes(it) }.orEmpty()
        val btn = nodes.firstOrNull { n ->
            val id = n.viewIdResourceName.orEmpty().lowercase()
            val d = (n.contentDescription ?: n.text)?.toString().orEmpty().lowercase()
            if (video) "video_call" in id || "video call" in d || "ভিডিও কল" in d
            else "voice_call" in id || "audio_call" in id || id.endsWith("call_button") ||
                "voice call" in d || "audio call" in d || "ভয়েস কল" in d || "অডিও কল" in d
        } ?: return "চ্যাটে কল বাটন পাইনি, কল করিনি"
        if (!tap(btn)) return "কল বাটনে ট্যাপ করা যায়নি, কল করিনি"
        // WhatsApp মাঝে মাঝে "Call <নাম>?" নিশ্চিতকরণ দেখায়: নাম মিললে তবেই CALL চাপি
        Thread.sleep(1200)
        val after = rootInActiveWindow?.let { allNodes(it) }.orEmpty()
        val confirm = after.firstOrNull { n ->
            n.isClickable && n.isVisibleToUser &&
                (n.text?.toString()?.trim()?.equals("call", true) == true || n.text?.toString()?.trim() == "কল")
        }
        if (confirm != null && after.any { n -> n !== confirm && n.text?.toString().orEmpty().let {
                it.isNotBlank() && com.novaai.app.control.ContactMatcher.looseMatch(it, recipient) } }) tap(confirm)
        // Archer-এর automateWhatsAppCall: "calling UI" না দেখা পর্যন্ত সফল ধরা হয় না
        val kind = if (video) "ভিডিও" else "ভয়েস"
        return when (waitCallState()) {
            "calling" -> "$kind কল শুরু হয়েছে ($recipient) — calling স্ক্রিন দেখেছি"
            "chat" -> "$kind কল শুরু হয়নি: বাটন চাপার পরেও চ্যাটেই আছি ($recipient)। আবার চেষ্টা করতে পারি"
            else -> "$kind কল বাটন চেপেছি ($recipient), কিন্তু calling স্ক্রিন নিশ্চিত হতে পারিনি"
        }
    }

    private val callWords = Regex("(calling|ringing|connecting|end call|leave call|কল করা হচ্ছে|রিং হচ্ছে|সংযুক্ত হচ্ছে|কল শেষ)", RegexOption.IGNORE_CASE)

    /** "calling" = কল স্ক্রিন; "chat" = এখনও চ্যাটে; "unknown" = অন্য কিছু (যেমন অনুমতি ডায়ালগ)। */
    private fun waitCallState(): String {
        val end = System.currentTimeMillis() + 6000
        var last = "unknown"
        while (System.currentTimeMillis() < end) {
            val nodes = rootInActiveWindow?.let { allNodes(it) }.orEmpty()
            val inChat = messageField(nodes) != null
            val byId = nodes.any { n -> n.viewIdResourceName.orEmpty().lowercase().let {
                "end_call" in it || "voip_call" in it || "call_controls" in it || "hangup" in it } }
            val byText = !inChat && nodes.any { n ->
                callWords.containsMatchIn((n.text ?: n.contentDescription)?.toString().orEmpty()) }
            if (byId || byText) return "calling"
            last = if (inChat) "chat" else "unknown"
            Thread.sleep(300)
        }
        return last
    }

    /** Accessibility সার্ভিস ব্যাকগ্রাউন্ড থেকেও নিজের অ্যাপ সামনে আনতে পারে। */
    fun returnToNova() {
        com.novaai.app.control.Diag.add("returnToNova() called, canDrawOverlays=${android.provider.Settings.canDrawOverlays(this)}")
        // কাজ শেষে নিজের অ্যাপে ফেরা। Background থেকে activity খোলা Android/Xiaomi
        // মাঝে মাঝে আটকে দেয়, তাই দুইবার চেষ্টা + full-screen intent fallback।
        val intent = Intent(this, com.novaai.app.MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        // Visible overlay window থাকলে background থেকে activity খোলা যায় (BAL ছাড়)।
        val wm = getSystemService(WindowManager::class.java)
        val dot = View(this)
        val lp = WindowManager.LayoutParams(1, 1,
            if (android.provider.Settings.canDrawOverlays(this))
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { wm.addView(dot, lp) }
        // PiP/ব্যাকগ্রাউন্ড task সামনে আনা (শুধু intent-এ Xiaomi মাঝে মাঝে ফেরে না)
        fun bringFront() {
            runCatching {
                val am = getSystemService(android.app.ActivityManager::class.java)
                am.appTasks.firstOrNull { t ->
                    t.taskInfo.baseActivity?.packageName == packageName
                }?.moveToFront()
            }
            runCatching { startActivity(intent) }
        }
        main.postDelayed({ bringFront() }, 200)
        main.postDelayed({ runCatching { wm.removeView(dot) } }, 2500)
        main.postDelayed({
            val front = rootInActiveWindow?.packageName?.toString()
            com.novaai.app.control.Diag.add("returnToNova +1.2s front=$front")
            if (front == packageName) return@postDelayed
            bringFront()
            main.postDelayed({
                if (rootInActiveWindow?.packageName?.toString() == packageName) return@postDelayed
                runCatching {
                    val pi = android.app.PendingIntent.getActivity(
                        this, 77, intent,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    val nm = getSystemService(android.app.NotificationManager::class.java)
                    nm.createNotificationChannel(android.app.NotificationChannel(
                        "nova_return", "Nova AI", android.app.NotificationManager.IMPORTANCE_HIGH))
                    nm.notify(77, android.app.Notification.Builder(this, "nova_return")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("Nova AI")
                        .setContentText("কাজ শেষ হয়েছে")
                        .setFullScreenIntent(pi, true)
                        .setAutoCancel(true)
                        .build())
                }
            }, 900)
        }, 900)
    }

    // ---------- acting ----------
    /** Runs one action chosen by the model. Returns a short result string for the agent history. */
    fun execute(act: JSONObject, snap: Snap?): String {
        if (act.optString("action") != "open_app" && financialForeground() != null) return FinancialGuard.BLOCKED_TEXT
        val idx = act.optInt("index", -1)
        val node = snap?.nodes?.getOrNull(idx)
        return when (act.optString("action")) {
            "open_app" -> openApp(act.optString("name")).also {
                if (it.startsWith("opened")) recordStep(Step("open_app")) }
            "tap" -> if (node == null) "no such element" else if (node.isPassword) "refused: password field" else if (tap(node)) { recordStep(Step("tap")); "tapped" } else "tap failed"
            "type" -> when {
                node == null -> "no such element"
                node.isPassword -> "refused: password field"
                else -> {
                    val prev = node.text?.toString() ?: ""
                    val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, act.optString("text")) }
                    if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
                        recordStep(Step("type", prevText = prev)); "typed" } else "type failed"
                }
            }
            "scroll" -> {
                val target = node ?: snap?.nodes?.firstOrNull { it.isScrollable }
                val fwd = act.optString("direction", "down") != "up"
                if (target?.performAction(if (fwd) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true) {
                    recordStep(Step("scroll", direction = if (fwd) "down" else "up")); "scrolled"
                } else "scroll failed"
            }
            "back" -> { performGlobalAction(GLOBAL_ACTION_BACK); "back" }
            "home" -> { performGlobalAction(GLOBAL_ACTION_HOME); "home" }
            "wait" -> "waited"
            else -> "unknown action"
        }
    }

    private fun tap(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect(); n.getBoundsInScreen(r)
        val p = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null)
    }

    private fun openApp(name: String): String {
        if (name.isBlank()) return "no app name given"
        val pm = packageManager
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val all = pm.queryIntentActivities(launch, 0)
        val hit = all.firstOrNull { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
            ?: all.firstOrNull { it.loadLabel(pm).toString().contains(name, ignoreCase = true) }
            ?: return "app not found: $name"
        val i = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return "cannot launch"
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "opened ${hit.loadLabel(pm)}"
    }

    // ---------- on-screen confirmation (drawn over any app) ----------
    suspend fun confirm(message: String): Int = suspendCancellableCoroutine { cont ->
        main.post {
            removeOverlay()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#F00D1412"))
                setPadding(32, 24, 32, 24)
            }
            box.addView(TextView(this).apply { text = message; setTextColor(Color.WHITE); textSize = 15f })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun btn(label: String, result: Int) = Button(this).apply {
                text = label
                setOnClickListener { removeOverlay(); if (cont.isActive) cont.resume(result) }
                row.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            btn("অনুমতি দিন", ALLOW); btn("না", DENY); btn("বন্ধ করুন", STOP)
            box.addView(row)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.BOTTOM }
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(box, lp)
            overlay = box
            cont.invokeOnCancellation { main.post { removeOverlay() } }
        }
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } }
        overlay = null
    }
}

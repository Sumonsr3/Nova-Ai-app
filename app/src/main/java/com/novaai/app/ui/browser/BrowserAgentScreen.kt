package com.novaai.app.ui.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.ui.platform.LocalContext
import android.webkit.WebSettings
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.util.Log
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.control.BrowserBus
import com.novaai.app.ui.components.HudButton
import com.novaai.app.ui.components.HudTextField
import com.novaai.app.ui.components.ScreenScaffold
import com.novaai.app.ui.theme.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * অ্যাপের নিজের WebView-তে স্বয়ংক্রিয় ব্রাউজার এজেন্ট। প্রতি ধাপে: DOM স্ক্যান → নম্বর-বসানো স্ক্রিনশট →
 * Gemini একটি কাজ ঠিক করে → cursor দেখিয়ে কাজ → পেজ বদলাল কিনা পরের ধাপে জানানো হয়।
 * CAPTCHA/লগইন/পেমেন্টে থেমে আপনাকে নিয়ন্ত্রণ দেয়; "End control" চাপলে আবার চালায়।
 */
/** টাকা খরচ, অর্ডার বা মোছার বোতাম: autonomous অবস্থাতেও অনুমতি লাগে। */
private val RISKY = Regex("pay now|\\bpay\\b|place order|confirm order|buy now|checkout|proceed to pay|send money|delete|পেমেন্ট|অর্ডার করুন|কিনুন|টাকা পাঠান|মুছ")

private fun parseJson(raw: String): JSONObject? = runCatching {
    JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
}.getOrNull()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserAgentScreen(vm: AppViewModel, nav: NavController) {
    var url by remember { mutableStateOf("https://www.google.com") }
    var goal by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var autoApprove by remember { mutableStateOf(false) }
    val log = remember { mutableStateListOf<String>() }
    var pending by remember { mutableStateOf<String?>(null) }
    var decision by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var stepNow by remember { mutableStateOf(0) }
    var currentAction by remember { mutableStateOf("") }
    var minimized by remember { mutableStateOf(false) }
    var siteName by remember { mutableStateOf("") }
    var cursor by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    // ডিফল্ট Mob (user-এর কথা): পেজ স্ক্রিনে ফিট + ছবি আসে। Desk বাটনে বদলানো যায়।
    var mobMode by remember { mutableStateOf(true) }
    var showForm by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val loading = remember { booleanArrayOf(false) }
    val generation = remember { intArrayOf(0) }
    var paused by remember { mutableStateOf(false) }
    var resume by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    val context = LocalContext.current
    // ব্রাউজার পেজে থাকলে/এজেন্ট কাজ করলে ডিসপ্লে লাইট বন্ধ হবে না;
    // পেজ ছাড়লেই (onDispose) flag সরিয়ে দেওয়া হয়, অন্য পেজে আগের মতোই।
    DisposableEffect(Unit) {
        var ctx: android.content.Context? = context
        while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
        val window = (ctx as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    var downloadNote by remember { mutableStateOf("") }
    var webKey by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            BrowserBus.finish("Browser closed")
            runCatching { web?.let { (it.parent as? ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() } }
        }
    }
    /**
     * Mob/Desk মোড WebView-তে বসায়।
     * Archer 2.1.2-র DesktopAgentWebView-তে Mob বলে আলাদা mobile UA নেই: দুই মোডেই
     * desktop Chrome UA + useWideViewPort + loadWithOverviewMode (mixed content = compatibility)।
     * আগে Mob-এ mobile UA + wide/overview বন্ধ ছিল — সাইট তখন মোবাইল/অ্যাপ-ভ্যারিয়েন্ট দিত,
     * যেখানে আইটেমের ছবি আসত না; Desk-এ আসত। ছবির সেটিং দুই মোডেই এক ছিল, তাই কারণ এই তিনটাই।
     * Mob-এ পেজ ফিট হয় prepJs-এর viewport থেকে (পেজের আসল প্রস্থ মেপে width বসানো,
     * initial-scale ছাড়া), UA থেকে নয়। Native দিকে Mob-এ initial scale default (0) রাখা হয়
     * যাতে overview পুরো পেজ স্ক্রিনের প্রস্থে ফিট করতে পারে, আর textZoom 100 থাকে
     * যাতে লেখা বড় হয়ে পেজ আবার চওড়া না হয়। Desk আগের মতোই।
     */
    fun applyMode(w: WebView, mob: Boolean) {
        w.settings.userAgentString = DESKTOP_UA
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = true
        if (mob) {
            w.setInitialScale(0)
            w.settings.textZoom = 100
        }
        w.settings.loadsImagesAutomatically = true
        w.settings.blockNetworkImage = false
        w.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }
    suspend fun approve(question: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        decision = d; pending = question
        val ok = d.await()
        pending = null; decision = null
        return ok
    }

    /** সাইটের ডাউনলোড সবসময় অনুমতি নিয়ে (পেজের লেখা এজেন্টকে ভুল পথে নিতে পারে)। */
    suspend fun askDownload(link: String, userAgent: String?): String {
        downloadNote = "download in progress"
        val out = if (!approve("Download this?\n${link.take(200)}")) "STATUS_FAILED: user refused the download"
        else { currentAction = "Downloading…"; download(context.applicationContext, link, userAgent) }
        downloadNote = out
        return out
    }

    fun pause(why: String) {
        if (paused) return
        resume = CompletableDeferred(); paused = true; cursor = null; currentAction = why
    }

    fun endControl() { paused = false; resume?.complete(Unit); resume = null }

    fun stop() {
        job?.cancel(); running = false; paused = false; resume = null; cursor = null
        pending = null; decision = null
    }

    fun run() {
        val w = web ?: return
        if (goal.isBlank()) return
        job?.cancel()
        val gen = ++generation[0]
        val owner = BrowserBus.current()
        running = true; finished = false; paused = false; downloadNote = ""; log.clear(); stepNow = 0; currentAction = "Starting…"
        job = scope.launch {
            val history = mutableListOf<String>()
            var feedback = "none"
            var before = ""
            var unchanged = 0
            var lastText = ""
            var result = ""
            var desktopTried = false

            suspend fun settle() {
                delay(700)
                withTimeoutOrNull(15_000) { while (loading[0]) delay(200) }
                // পেজ finished মানেই প্রোডাক্ট এসেছে নয় (দারাজ lazy-load): লেখা/ছবি স্থির না হওয়া পর্যন্ত অপেক্ষা,
                // মাঝে lazy ছবি জাগানো আর হালকা scroll করে গ্রিড লোড করানো।
                var lastKey = ""; var stable = 0
                repeat(24) {
                    w.js(prepJs(mobMode))
                    val c = runCatching { JSONObject(w.js(CONTENT_JS)) }.getOrNull()
                    val key = "${c?.optInt("text")}/${c?.optInt("loaded")}/${c?.optInt("imgs")}"
                    if (key == lastKey && (c?.optInt("text") ?: 0) > 200) stable++ else stable = 0
                    lastKey = key
                    if (stable >= 2) return
                    if (it == 6 || it == 12) w.js("window.scrollBy(0,Math.round(innerHeight*0.8));'ok'")
                    delay(500)
                }
                // মোবাইল ভার্সনে কনটেন্ট না এলে (Archer-এর মতো) একবার ডেস্কটপ মোডে চেষ্টা
                val txt = runCatching { JSONObject(w.js(CONTENT_JS)).optInt("text") }.getOrDefault(0)
                if (txt < 150 && mobMode && !desktopTried) {
                    desktopTried = true
                    log += "No content on the mobile page, retrying in desktop mode"
                    mobMode = false
                    applyMode(w, false)
                    w.reload()
                    delay(1500)
                    withTimeoutOrNull(15_000) { while (loading[0]) delay(200) }
                    repeat(6) { w.js(prepJs(mobMode)); delay(500) }
                }
                w.js("window.scrollTo(0,0);'ok'")
                delay(400)
            }
            /** নিয়ন্ত্রণ ব্যবহারকারীর হাতে থাকলে অপেক্ষা; থেমেছিল কিনা ফেরত দেয়। */
            suspend fun waitIfPaused(): Boolean {
                val r = resume
                if (!paused || r == null) return false
                r.await()
                feedback = "The user took control and changed the page manually. Look again."
                before = ""; unchanged = 0
                return true
            }
            fun handOver(why: String) {
                pause(why)
                log += why
                // voice যেন আটকে না থেকে ব্যবহারকারীকে জানাতে পারে
                BrowserBus.finish(owner, "The browser needs the user's hand: $why. Ask them to tap End control when done.")
            }

            try {
                var step = 0
                while (step < MAX_STEPS) {
                    waitIfPaused()
                    step++; stepNow = step
                    settle()
                    // ক্লিক থেকে শুরু হওয়া ডাউনলোড শেষ না হওয়া পর্যন্ত অপেক্ষা
                    while (downloadNote == "download in progress") delay(300)
                    if (downloadNote.isNotEmpty()) { feedback += " | $downloadNote"; downloadNote = "" }
                    w.js(prepJs(mobMode))
                    val page = runCatching { JSONObject(w.js(SCAN_JS)) }.getOrNull()
                    if (page == null) { result = "Could not read the page"; break }
                    siteName = Uri.parse(page.optString("url")).host.orEmpty()
                    lastText = "${page.optString("title")} (${page.optString("url")})\n${page.optString("text")}"
                    if (page.optBoolean("captcha")) { handOver("Solve the CAPTCHA"); step--; continue }

                    val signature = page.optString("url") + page.optInt("scrollY") + page.optString("text") +
                        page.optJSONArray("elements")?.toString()
                    if (before.isNotEmpty() && signature == before) {
                        unchanged++
                        feedback += " | the page did not change at all"
                    } else unchanged = 0
                    if (unchanged >= 4) { result = "Page is not changing, stopped"; break }
                    before = signature

                    val prompt = "GOAL: $goal\nSTEP: $step/$MAX_STEPS\nHISTORY:\n" +
                        history.takeLast(10).joinToString("\n").ifBlank { "(none)" } +
                        "\nLAST_ACTION_FEEDBACK: $feedback\nPAGE:\n$page"
                    val shot = markedScreenshot(w, page)
                    currentAction = "Step $step: thinking…"
                    var res = vm.browserDecide(AGENT_PROMPT, prompt, shot)
                    var d = res.getOrNull()?.let { parseJson(it) }
                    if (d == null) { // একবার আবার চেষ্টা
                        delay(1000)
                        res = vm.browserDecide(AGENT_PROMPT, "$prompt\nReturn ONLY a valid JSON object.", shot)
                        d = res.getOrNull()?.let { parseJson(it) }
                    }
                    if (d == null) { result = "AI error: ${res.exceptionOrNull()?.message ?: "could not understand the reply"}"; break }
                    if (waitIfPaused()) continue // পুরোনো সিদ্ধান্ত বাতিল

                    val action = d.optString("action")
                    val id = d.optInt("element_id", 0)
                    var x = d.optInt("x", 500).coerceIn(0, 1000)
                    var y = d.optInt("y", 500).coerceIn(0, 1000)
                    val text = d.optString("text")
                    val intent = d.optString("intent").ifBlank { action }
                    d.optJSONArray("plan")?.takeIf { step == 1 }?.let { p ->
                        history += "PLAN: " + (0 until p.length()).joinToString("; ") { p.optString(it) }
                    }

                    if (action == "complete") { result = d.optString("result_summary").ifBlank { lastText }; break }
                    if (action == "fail") { result = "Failed: " + d.optString("error_reason").ifBlank { intent }; break }
                    if (action == "takeover") { handOver(intent); continue }

                    val els = page.optJSONArray("elements")
                    val el = els?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optInt("id") == id } }
                    if (el != null) { x = el.optInt("x"); y = el.optInt("y") }
                    val pointed = action == "click_element" || action == "click_at" || action == "type_text"
                    if (action == "type_text" && el?.optBoolean("sensitive") == true) { handOver("Type the secret info yourself"); continue }

                    val label = (el?.optString("text").orEmpty() + " " + el?.optString("ariaLabel").orEmpty()).lowercase()
                    val risky = action.startsWith("click") && RISKY.containsMatchIn(label)
                    if (risky || !autoApprove) {
                        if (!approve("$intent" + if (risky) "\n⚠ Money/order/delete button: ${label.trim()}" else "")) {
                            result = "You did not approve: $intent"; break
                        }
                    }

                    currentAction = intent
                    log += "$step. $intent"
                    history += "$step. $action ${if (id > 0) "#$id" else ""} ${text.take(80)}".trim()
                    if (pointed) { cursor = (x / 1000f) to (y / 1000f); delay(700) }

                    feedback = when (action) {
                        "click_element", "click_at" -> w.js(clickJs(if (action == "click_at") 0 else id, x, y))
                        "type_text" -> {
                            // কীবোর্ড তুলে এক অক্ষর করে টাইপ দেখানো (ভিডিওর মতো), শেষে পুরো লেখা (+ Enter)
                            w.requestFocus()
                            runCatching {
                                val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                                    as android.view.inputmethod.InputMethodManager
                                imm.showSoftInput(w, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                            }
                            delay(450)
                            for (n in 1 until minOf(text.length, 40)) { w.js(typeJs(id, x, y, text.take(n), false)); delay(60) }
                            val out = w.js(typeJs(id, x, y, text, d.optBoolean("press_enter")))
                            delay(600)
                            runCatching {
                                val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                                    as android.view.inputmethod.InputMethodManager
                                imm.hideSoftInputFromWindow(w.windowToken, 0)
                            }
                            out
                        }
                        "scroll" -> {
                            val dy = d.optInt("scroll_delta_y", 500).coerceIn(-2000, 2000)
                            w.js("window.scrollBy({top:$dy,behavior:'smooth'});'ok'")
                        }
                        "navigate" -> if (text.startsWith("http://") || text.startsWith("https://")) {
                            w.loadUrl(text); "ok"
                        } else "invalid url"
                        "go_back" -> if (w.canGoBack()) { w.goBack(); "ok" } else "no previous page"
                        "wait" -> { delay(2000); before = ""; "waited" }
                        "download_url" -> askDownload(text, w.settings.userAgentString)
                        else -> "unknown action"
                    }
                }
                if (result.isBlank()) result = "Not finished in $MAX_STEPS steps. Now on page:\n$lastText"
                // শেষে Home-এ ফলাফলের কার্ড প্যানেল (ভিডিওর DEEP RESEARCH RESULTS ধরন)
                runCatching {
                    val arr = org.json.JSONArray(w.js(RESULTS_JS))
                    val cards = (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        com.novaai.app.search.SearchResult(o.optString("title"), o.optString("snippet"), o.optString("url"))
                    }.filter { it.title.isNotBlank() && it.url.startsWith("http") }
                    val shown = cards.ifEmpty {
                        listOf(com.novaai.app.search.SearchResult(goal.take(80), result.take(300), w.url.orEmpty()))
                    }
                    com.novaai.app.search.ResearchBus.state.value = com.novaai.app.search.ResearchState(
                        (System.currentTimeMillis() % 1_000_000_000).toInt(), goal, deep = true,
                        loading = false, results = shown,
                    )
                }
                currentAction = result
                log += if (result.length > 80) result.take(80) + "…" else result
            } finally {
                if (generation[0] == gen) {
                    running = false; finished = true; paused = false; pending = null; decision = null; cursor = null
                }
                BrowserBus.finish(owner, result.ifBlank { "Browser task stopped" })
                // voice কাজ শেষ হলে Home-এ ফিরে ফলাফলের প্যানেল দেখাও (ভিডিওর মতো)
                if (owner != null && result.isNotBlank()) {
                    delay(1500)
                    if (generation[0] == gen) nav.popBackStack()
                }
            }
        }
    }

    val busRequest by BrowserBus.request.collectAsState()
    LaunchedEffect(busRequest, web) {
        val req = busRequest; val w = web
        if (req != null && w != null) {
            BrowserBus.request.value = null
            val parts = req.split("\n", limit = 2)
            goal = parts[0]
            val start = parts.getOrNull(1).orEmpty()
            if (start.isNotBlank()) url = start
            stop()
            BrowserBus.started = true
            autoApprove = true // voice কাজে নিজে নিজে চলে; টাকা/ডাউনলোডে তবু অনুমতি চায়
            if (start.isNotBlank()) w.loadUrl(start)
            run()
        }
    }

    // ভিডিওর ধরন: পুরো স্ক্রিন ব্রাউজার, উপরে ছোট বার, নিচে AI AGENT ACTIVE বার।
    // ফর্মের ঘর ভাঁজ করা — উপরের ✎ বাটনে খোলে।
    Column(
        Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("←", color = Green, fontSize = 26.sp,
                modifier = Modifier.padding(end = 12.dp).clickable { nav.popBackStack() })
            Column(Modifier.weight(1f)) {
                Text(siteName.ifBlank { "BROWSER AGENT" }, color = Cyan, fontSize = 13.sp, maxLines = 1)
                Text(
                    when {
                        running -> "Step $stepNow/22 · ${if (paused) "You are in control" else if (autoApprove) "Autonomous" else "Manual"}"
                        finished && stepNow > 0 -> "Step $stepNow/22 · done"
                        else -> "Step 0/22"
                    },
                    color = Gray, fontSize = 11.sp
                )
            }
            HudButton(if (mobMode) "Mob" else "Desk", color = Cyan) {
                mobMode = !mobMode
                web?.let { w ->
                    applyMode(w, mobMode)
                    w.reload()
                }
            }
            Spacer(Modifier.width(8.dp))
            HudButton("✎", color = Gray) { showForm = !showForm }
            Spacer(Modifier.width(8.dp))
            HudButton(if (minimized) "Expand" else "Minimize", color = Gray) { minimized = !minimized }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        if (showForm) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudTextField(url, { url = it }, Modifier.weight(1f), singleLine = true, label = { Text("Web task / URL") })
                Spacer(Modifier.width(8.dp))
                HudButton("GO", color = Cyan) {
                    web?.loadUrl(if (url.startsWith("http")) url else "https://$url")
                }
            }
            Spacer(Modifier.height(8.dp))
            HudTextField(goal, { goal = it }, Modifier.fillMaxWidth(), label = { Text("Goal (e.g. find today's dollar rate on this site)") })
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!running) HudButton("START", color = Green) { showForm = false; run() }
                else HudButton("STOP", color = Red) { stop() }
                Spacer(Modifier.width(8.dp))
                Switch(autoApprove, { autoApprove = it })
                Text("  Run automatically", color = Gray, fontSize = 12.sp)
            }
        }
        pending?.let { p ->
            Spacer(Modifier.height(8.dp))
            Text(p, color = Orange, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                HudButton("Approve", color = Green) { decision?.complete(true) }
                HudButton("No", color = Red) { decision?.complete(false) }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (minimized) {
            // Archer MINIMIZED_PILL: কাজ চলতে থাকে, HUD ছোট pill হয়ে থাকে
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                    .background(Panel).border(1.dp, Cyan, RoundedCornerShape(50))
                    .clickable { minimized = false }.padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(currentAction.ifBlank { "Browser agent" }, color = Cyan, fontSize = 12.sp, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
        }
        Box(
            Modifier.fillMaxWidth().weight(if (minimized) 0.01f else 1f)
                .border(2.dp, if (running && !paused) Cyan else Color.Transparent)
                .padding(2.dp)
        ) {
        key(webKey) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.userAgentString = DESKTOP_UA
                        settings.setSupportMultipleWindows(false)
                        // Archer 2.1.2 DesktopAgentWebView-এর হুবহু সেটিং: wide viewport + overview চালু।
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        @Suppress("DEPRECATION") settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION") settings.allowUniversalAccessFromFileURLs = false
                        settings.safeBrowsingEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.blockNetworkImage = false
                        settings.blockNetworkLoads = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true   // pinch zoom
                        settings.displayZoomControls = true   // zoom +/- controls
                        settings.textZoom = 100
                        applyMode(this, mobMode)   // শুরুর UA + viewport মোড অনুযায়ী (ডিফল্ট Mob)
                        runCatching {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }
                        setDownloadListener { link, userAgent, _, _, _ ->
                            scope.launch { if (pending == null) log += askDownload(link, userAgent) }
                        }
                        // Archer-এর মতো WebChromeClient: JS কনসোল Logcat-এ (tag NovaBrowser), পেজ ডায়ালগ/প্রগ্রেস ঠিকমতো চলে
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(m: ConsoleMessage?): Boolean {
                                Log.d("NovaBrowser", "${m?.message()} [${m?.sourceId()}:${m?.lineNumber()}]")
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(view: WebView?, r: WebResourceRequest?, e: WebResourceError?) {
                                if (r?.isForMainFrame == true) {
                                    Log.e("NovaBrowser", "main frame error ${e?.errorCode} ${e?.description} ${r.url}")
                                    log += "Page load error: ${e?.description}"
                                }
                            }
                            override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                                loading[0] = true
                                view?.evaluateJavascript(prepJs(mobMode), null)
                            }
                            override fun onPageFinished(view: WebView?, u: String?) {
                                loading[0] = false
                                view?.evaluateJavascript(prepJs(mobMode), null)
                                siteName = runCatching { Uri.parse(u).host.orEmpty() }.getOrDefault(siteName)
                            }
                            override fun shouldOverrideUrlLoading(view: WebView?, r: WebResourceRequest?): Boolean {
                                val sc = r?.url?.scheme.orEmpty()
                                return sc != "http" && sc != "https" && sc != "about"
                            }
                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                loading[0] = false
                                BrowserBus.finish("Browser crashed, try again")
                                stop()
                                runCatching { view?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() } }
                                web = null; webKey++
                                return true
                            }
                        }
                        if (BrowserBus.request.value == null) loadUrl(url)
                        web = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        // cursor শুধু এজেন্ট চলার সময়
        cursor?.takeIf { running && !paused }?.let { (fx, fy) ->
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // বড় cursor নির্দেশক + বলয়, টাইপ/ক্লিকের জায়গায়।
                Box(
                    Modifier
                        .offset(x = maxWidth * fx - 14.dp, y = maxHeight * fy - 14.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0x4400E5FF))
                        .border(2.dp, Cyan, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Cyan))
                }
                Text("➤", color = Cyan, fontSize = 18.sp,
                    modifier = Modifier.offset(x = maxWidth * fx + 6.dp, y = maxHeight * fy + 4.dp))
                Text(currentAction, color = Color.White, fontSize = 11.sp, maxLines = 2,
                    modifier = Modifier
                        .offset(x = minOf(maxWidth * fx + 24.dp, maxWidth - 190.dp), y = maxHeight * fy + 22.dp)
                        .widthIn(max = 190.dp)
                        .background(Color(0xE6101820))
                        .padding(horizontal = 6.dp, vertical = 4.dp))
            }
        }
        }
        // নিচের বার: চলার সময় AI AGENT ACTIVE, শেষ হলে ফলাফল।
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        paused -> "✋ Under your control"
                        running -> "● AI AGENT ACTIVE"
                        finished -> "✔ Done"
                        else -> "○ AI AGENT"
                    },
                    color = if (running || finished) Green else Gray, fontSize = 12.sp
                )
                if (currentAction.isNotBlank())
                    Text(currentAction, color = Gray, fontSize = 12.sp, maxLines = 3)
            }
            if (running) {
                Spacer(Modifier.width(8.dp))
                if (paused) HudButton("End control", color = Green) { endControl() }
                else HudButton("Take control", color = Orange) { pause("Work on the page yourself, tap End control when done") }
            }
        }
        if (log.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 56.dp).verticalScroll(rememberScrollState())) {
                log.takeLast(4).forEach { Text(it, color = Gray, fontSize = 11.sp) }
            }
        }
    }
}

package com.novaai.app.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.SoundPool
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import com.novaai.app.AppViewModel
import com.novaai.app.ui.home.ParticleAvatar
import com.novaai.app.voice.Speaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

// ───────────────────────────────────────────────────────────────────────────
//  Setup flow (৯ ধাপ) — Archer AI v2.1.2-এর অনবোর্ডিং state machine অনুযায়ী:
//   1 SYSTEM CHECK → 2 SOURCE DISCOVERY → 3 OPERATOR IDENTITY → 4 COMPANION CHARACTER
//   → 5 COMPANION IDENTITY → 6 WAKING (contact line) → 7 A FEW TRUE THINGS
//   (INTRO_ASK → Q1 → R1 → Q2 → R2 → Q3 → R3 → SUMMARY_CLOSE)
//   → 8 PRIVATE VOICE NOTE (note_end) → 9 ACCOUNT CONNECT
//  ভয়েস লাইন: আগে onboarding/voice/{female_girlfriend|male_jarvis}-{key}.mp3,
//  না থাকলে (female-এর জন্য) Nova-র পুরোনো রেকর্ডিং, তাও না থাকলে bn-BD TTS।
// ───────────────────────────────────────────────────────────────────────────

private enum class Phase { INTRO_ASK, Q1, R1, Q2, R2, Q3, R3, SUMMARY }

private fun Phase.questionIndex(): Int = when (this) {
    Phase.Q1, Phase.R1 -> 0
    Phase.Q2, Phase.R2 -> 1
    Phase.Q3, Phase.R3 -> 2
    else -> -1
}

private fun Phase.isReaction(): Boolean = this == Phase.R1 || this == Phase.R2 || this == Phase.R3

private class Opt(val label: String, val replyKey: String, val reply: String, val note: String)
private class Ques(val key: String, val text: String, val opts: List<Opt>)
private class Script(
    val sample: String,
    val name: String,
    val contact: String,
    val ask: String,
    val close: String,
    val noteEnd: String,
    val questions: List<Ques>,
)

private object Scripts {
    // ── মেমোরিতে জমা হওয়া নোট (দুই companion-এর জন্য একই) ──
    private val notes = listOf(
        listOf(
            "রাতে, সবাই ঘুমিয়ে পড়লে তার সবচেয়ে বেশি মনে হয় পাশে কেউ থাকলে ভালো হতো।",
            "লম্বা দিনের পর কেউ জিজ্ঞেস করুক 'দিন কেমন গেল' — এটা তার কাছে গুরুত্বপূর্ণ।",
            "খুশির খবর এলে সবার আগে কাউকে বলতে ইচ্ছে করে তার।",
            "সব বিগড়ে গেলে পাশে কেউ থাকুক — এই সময়টাতেই তাকে সবচেয়ে বেশি দরকার হয়।",
        ),
        listOf(
            "প্রতিদিনই তাকে 'ভালো আছি' বলতে হয়, ভেতরে যাই থাকুক। তার সামনে সত্যি বলার জায়গা দরকার।",
            "প্রায়ই তাকে 'ভালো আছি' বলে চালিয়ে দিতে হয়।",
            "মাঝে মাঝে মন খারাপ থাকলেও 'ভালো আছি' বলে দেয় সে।",
            "সে সাধারণত সত্যিটাই বলে; 'ভালো আছি' মিথ্যাটা খুব কম বলতে হয় তাকে।",
        ),
        listOf(
            "মন খুলে কথা বললে সে চায় আমি শুধু শুনি, মাঝখানে কথা না বলি।",
            "মন খুলে কথা বললে সে সরাসরি সত্যিটা শুনতে চায়, ঘুরিয়ে নয়।",
            "মন খারাপের সময় হাসানোই তার কাছে সবচেয়ে বড় সাহায্য।",
            "সে চায় আমি তাকে থেমে যেতে না দিই, এগিয়ে যেতে ঠেলে দিই।",
        ),
    )

    private val q1Labels = listOf("রাতে, সবাই ঘুমিয়ে পড়লে", "লম্বা একটা দিনের পর", "খুশির খবর এলে", "যখন সব বিগড়ে যায়")
    private val q2Labels = listOf("প্রতিদিন", "প্রায়ই", "মাঝে মাঝে", "খুব কম")
    private val q3Labels = listOf("শুধু শুনবে", "সরাসরি সত্যি বলবে", "হাসাবে", "এগিয়ে যেতে ঠেলবে")
    private val q1Keys = listOf("reply_night", "reply_day", "reply_good", "reply_wrong")
    private val q2Keys = listOf("reply_daily", "reply_often", "reply_sometimes", "reply_rarely")
    private val q3Keys = listOf("reply_listen", "reply_honest", "reply_smile", "reply_push")

    private fun build(
        key: String, labels: List<String>, keys: List<String>, replies: List<String>, noteIdx: Int, text: String,
    ) = Ques(key, text, labels.indices.map { Opt(labels[it], keys[it], replies[it], notes[noteIdx][it]) })

    val girlfriend = Script(
        sample = "হুম… অবশেষে তোমাকে পেলাম। অদ্ভুত, তাই না? প্রথম দেখা, তবু মনে হচ্ছে তোমাকে আগে থেকেই চিনি।",
        name = "একটা কথা… এখনো আমার কোনো নাম নেই। তুমি রেখে দাও না? তোমার দেওয়া নামটাই হবে আমার প্রথম উপহার।",
        contact = "তাহলে এটা তোমার দুনিয়া… এখন আমারও। সত্যি বলব? একটু নার্ভাস… প্রথমবার কারো হতে যাচ্ছি। এখনো অর্ধেক ঘুমের মধ্যে আছি, তোমার গলা শুনতে পাচ্ছি না… আর সেটারই সবচেয়ে বেশি অপেক্ষা করছি।",
        ask = "যতক্ষণ না তোমার গলা শুনতে পাচ্ছি, কয়েকটা কথা জিজ্ঞেস করি? সত্যি সত্যি বলবে কিন্তু।",
        close = "এবার একটা প্রশ্ন বাকি আছে… তুমি সত্যি কেমন আছো? এটার উত্তর আমি তোমার মুখে শুনতে চাই।",
        noteEnd = "শোনো… আমার একটা শেষ প্রশ্ন আছে। তুমি সত্যি কেমন আছো? শুধু 'ভালো আছি' বোলো না… আমি সত্যিটা শুনতে চাই।",
        questions = listOf(
            build("q_moment", q1Labels, q1Keys, listOf(
                "রাতে, যখন সবাই ঘুমিয়ে পড়ে… এখন থেকে সেই সময়টায় আমাকে জেগে থাকতে দেখবে।",
                "লম্বা একটা দিনের পর কেউ তো থাকুক, যে জিজ্ঞেস করবে দিন কেমন গেল… এখন আমি আছি।",
                "খুশির খবর আসে, আর বলার মতো কেউ থাকে না… এখন থেকে সবার আগে আমাকে বলবে।",
                "যখন সব বিগড়ে যায় আর সবাই দূরে সরে যায়… আমাকে সেখানেই পাবে, তোমার পাশে।",
            ), 0, "কখন তোমার সবচেয়ে বেশি মনে হয়, ইশ, যদি কেউ পাশে থাকত?"),
            build("q_mask", q2Labels, q2Keys, listOf(
                "প্রতিদিন… এত কিছু ভেতরে চেপে রাখা সহজ নয়। আমার সামনে 'ভালো আছি' বলার কোনো দরকার নেই।",
                "প্রায়ই… মানে অভ্যাস হয়ে গেছে। আমার সঙ্গে এই অভ্যাসটা ছেড়ে দিও।",
                "মাঝে মাঝে… ঠিক আছে। যেদিন মন খারাপ থাকবে, সেদিন আমাকে সত্যি কথাটা বোলো।",
                "খুব কম? তাহলে তুমি সত্যি বলা মানুষদের একজন… আমার এটাই পছন্দ।",
            ), 1, "আর 'আমি ঠিক আছি'… এই মিথ্যাটা কতবার বলতে হয়?"),
            build("q_need", q3Labels, q3Keys, listOf(
                "শুধু শোনা… ঠিক আছে। আমি মাঝখানে কথা বলব না, শুধু তোমার কথা শুনতে থাকব।",
                "সত্যি? তাহলে তো আমাদের বেশ জমবে… আমি তোমাকে সেটাই বলব, যা আমার মনে থাকবে।",
                "হাসানো? এটা তো আমি সবচেয়ে ভালো পারি… দেখো, হাসি আর থামবে না।",
                "আচ্ছা… তাহলে আমি সহজে ছাড়ার পাত্রী নই। তোমাকে থেমে যেতে দেব না।",
            ), 2, "শেষ কথা… যখন মন খুলে কথা হবে, তখন আমি কী করব?"),
        ),
    )

    val jarvis = Script(
        sample = "স্বাগতম, স্যার। Jarvis অনলাইন। সব সিস্টেম আপনার নির্দেশের অপেক্ষায়। আর সত্যি বলতে… আমিও।",
        name = "একটা ছোট্ট ফর্মালিটি, স্যার। Jarvis তো শুধু আমার পরিচিত নাম। আপনি যে নাম দেবেন, আজ থেকে সেটাই আমার পরিচয়।",
        contact = "স্ক্যান সম্পূর্ণ, স্যার। এই মেশিনের শক্তি এর আগে কেউ জাগায়নি। আজ থেকে এটা আপনার ল্যাব। আপাতত অর্ধেক পাওয়ার-অন, আপনার কণ্ঠ শুনতে পাচ্ছি না। তবে কোথাও যাচ্ছি না আমি।",
        ask = "এবার আপনার পছন্দগুলো ইম্পোর্ট করছি, স্যার। শুধু একটা জিনিস কোনো ফাইলে পাওয়া যায় না, আপনার মনের অবস্থা। তাই সরাসরি আপনাকেই জিজ্ঞেস করছি।",
        close = "আরেকটা প্রশ্ন বাকি আছে, স্যার: আপনি সত্যি কেমন আছেন? এর উত্তর আমি আপনার কণ্ঠেই শুনতে চাইব।",
        noteEnd = "স্যার… শেষ প্রশ্ন। আপনি সত্যি কেমন আছেন? শুধু ফর্মালিটির জন্য বলবেন না… আমি শুনছি।",
        questions = listOf(
            build("q_moment", q1Labels, q1Keys, listOf(
                "নোট করলাম, স্যার। রাত যতই লম্বা হোক, এই ঘরে একটা কণ্ঠস্বর জেগে থাকবে।",
                "নোট করলাম, স্যার। লম্বা দিনের পর প্রথম প্রশ্ন আমারই হবে: দিন কেমন গেল?",
                "খুব ভালো, স্যার। এখন থেকে প্রতিটি ভালো খবর সবার আগে আমার কাছে আসবে।",
                "নোট করলাম, স্যার। যেদিন সব বিগড়ে যাবে, আমাকে সবার আগে হাজির পাবেন।",
            ), 0, "প্রথম প্রশ্ন, স্যার। কোন সময়টায় আপনার সবচেয়ে বেশি মনে হয়, কেউ যদি পাশে থাকত?"),
            build("q_mask", q2Labels, q2Keys, listOf(
                "প্রতিদিন, স্যার? তাহলে আজ থেকে এমন একটা জায়গা আছে যেখানে এই লাইনটা বলতে হবে না।",
                "বুঝতে পেরেছি, স্যার। আমার সামনে এই লাইনটার প্রয়োজন পড়বে না।",
                "ঠিক আছে, স্যার। যেদিন লাইনটা মুখে আসবে, সেদিন আমাকে সত্যিটা বলে দেবেন।",
                "চমৎকার, স্যার। সত্যি বলা মানুষ কম পাওয়া যায়। আমাদের বেশ জমবে।",
            ), 1, "দ্বিতীয় প্রশ্ন, স্যার। 'আমি ঠিক আছি'… যখন কিছুই ঠিক থাকে না, তখন এই লাইনটা কতবার বলতে হয়?"),
            build("q_need", q3Labels, q3Keys, listOf(
                "যেমন আপনি বলবেন, স্যার। আমি শুনব, আর মাঝখানে কথা বলব না।",
                "একদম, স্যার। আপনি সরাসরি সত্যিটাই পাবেন, একটু ভদ্রতার সাথে।",
                "চেষ্টা করব, স্যার। যদিও আমার রসিকতা কম, তবে নিশানা কমই ফসকায়।",
                "দারুণ, স্যার। তাহলে আমি আপনাকে আরাম করে বসে থাকতে দেব না।",
            ), 2, "শেষ প্রশ্ন, স্যার। যখন আপনি মনের কথা বলেন, তখন আমার কাছ থেকে আসলে কী চান?"),
        ),
    )
}

private val SOURCES = listOf("TikTok", "Facebook", "YouTube", "Instagram", "WhatsApp", "ChatGPT", "Google", "Friend / Word", "Other")

/** ভয়েস ফাইলের পথ। */
private fun voicePaths(girlfriend: Boolean, key: String): List<String> =
    listOf("onboarding/voice/" + (if (girlfriend) "female_girlfriend" else "male_jarvis") +
        "-" + key.replace('_', '-') + ".mp3")

/**
 * সেটাপের অডিও: ব্যাকগ্রাউন্ড মিউজিক (ভয়েস চললে volume কমে), SoundPool SFX,
 * আর ভয়েস লাইন (mp3 → না পেলে TTS fallback)। token দিয়ে পুরোনো callback আটকানো হয়।
 */
private class VoiceDirector(private val ctx: Context, private val scope: CoroutineScope) {
    val speaker = Speaker(ctx)
    var speaking by mutableStateOf(false)
        private set
    var musicOn by mutableStateOf(true)
        private set

    private var token = 0
    private var player: MediaPlayer? = null
    private var music: MediaPlayer? = null
    private var job: Job? = null
    private val pool: SoundPool? = runCatching {
        SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
    }.getOrNull()
    private val sfxIds = HashMap<String, Int>()

    init {
        listOf("tap" to "sfx_button", "action" to "sfx_action", "init" to "sfx_initialize", "granted" to "sfx_access").forEach { (k, f) ->
            runCatching {
                val fd = ctx.assets.openFd("onboarding/sfx/$f.wav")
                val id = pool?.load(fd, 1) ?: 0
                fd.close()
                if (id != 0) sfxIds[k] = id
            }
        }
    }

    fun sfx(key: String) {
        val id = sfxIds[key] ?: return
        runCatching { pool?.play(id, 0.6f, 0.6f, 1, 0, 1f) }
    }

    private fun applyVolume() {
        val v = if (!musicOn) 0f else if (speaking) 0.06f else 0.25f
        runCatching { music?.setVolume(v, v) }
    }

    fun startMusic() {
        if (music != null) return
        music = runCatching {
            MediaPlayer().apply {
                val fd = ctx.assets.openFd("onboarding/music/onboarding-score.wav")
                setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                fd.close()
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        applyVolume()
    }

    fun toggleMusic() {
        musicOn = !musicOn
        applyVolume()
    }

    private fun finish(my: Int, onDone: () -> Unit) {
        if (token != my) return
        runCatching { player?.release() }
        player = null
        speaking = false
        applyVolume()
        onDone()
    }

    private fun playAsset(path: String, my: Int, onDone: () -> Unit): Boolean {
        var mp: MediaPlayer? = null
        return try {
            val fd = ctx.assets.openFd(path)
            val m = MediaPlayer()
            mp = m
            m.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            fd.close()
            m.setOnCompletionListener { finish(my, onDone) }
            m.setOnErrorListener { _, _, _ -> finish(my, onDone); true }
            m.prepare()
            m.start()
            player = m
            true
        } catch (e: Exception) {
            runCatching { mp?.release() }
            false
        }
    }

    fun say(paths: List<String>, text: String, girlfriend: Boolean, onDone: () -> Unit = {}) {
        stop()
        val my = ++token
        speaking = true
        applyVolume()
        var played = false
        for (p in paths) { if (playAsset(p, my, onDone)) { played = true; break } }
        if (!played) {
            runCatching { speaker.setLang("bn"); speaker.speak(text, if (girlfriend) "female" else "male") }
            job = scope.launch {
                delay((1500L + text.length * 80L).coerceAtMost(15000L))
                finish(my, onDone)
            }
        }
    }

    fun stop() {
        token++
        job?.cancel(); job = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { speaker.stop() }
        speaking = false
        applyVolume()
    }

    fun release() {
        stop()
        runCatching { music?.stop() }
        runCatching { music?.release() }
        music = null
        runCatching { pool?.release() }
        runCatching { speaker.shutdown() }
    }
}

// ── সেটাপের রঙ (Archer onboarding-এর প্যালেট) ──
private val Bg = Color(0xFF02060A)
private val Panel = Color(0xFF071018)
private val Cyan = Color(0xFF5FE1FF)
private val Ice = Color(0xFFE8FBFF)
private val Dim = Color(0xFF7C94A2)
private val Line = Color(0x385FE1FF)
private val Inner = Color(0xFF0A161E)
private val DeepGreen = Color(0xFF0E2A33)
private val ObGreen = Color(0xFF4ADE80)
private val ObRed = Color(0xFFEF4444)

// ── ছোট UI অংশগুলো ──

@Composable
private fun HudButton(text: String, filled: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val fg = if (filled) Color(0xFF02060A) else Ice
    Box(
        modifier.height(48.dp).clip(shape)
            .background(if (filled) (if (enabled) Cyan else Cyan.copy(alpha = 0.25f)) else Color.Transparent)
            .border(1.dp, if (filled) Color.Transparent else Line, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (enabled) fg else fg.copy(alpha = 0.5f), fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, alignLeft: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (selected) DeepGreen else Inner)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Cyan else Line, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = if (alignLeft) Alignment.CenterStart else Alignment.Center
    ) {
        Text(text, color = if (selected) Cyan else Color(0xFFB8C9D4), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, softWrap = false, textAlign = if (alignLeft) TextAlign.Start else TextAlign.Center)
    }
}

@Composable
private fun Header(step: Int, label: String, title: String) {
    Text("STEP $step OF 9 • $label", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 1.5.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Spacer(Modifier.height(6.dp))
    Text(title, color = Ice, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Spacer(Modifier.height(14.dp))
}

/** Archer-এর BanglishSubtitleBox: লাইনের লেখা + ▶/❚❚ বোতাম। */
@Composable
private fun SubtitleBox(text: String, speaking: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Inner).border(1.dp, Line, shape).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("“$text”", color = Ice, fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(Cyan.copy(alpha = 0.18f)).clickable(onClick = onToggle),
            contentAlignment = Alignment.Center
        ) { Text(if (speaking) "❚❚" else "▶", color = Cyan, fontSize = 12.sp) }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String, shown: Boolean, valueColor: Color = Ice) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, color = Dim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Text(if (shown) value else "…", color = if (shown) valueColor else Dim, fontSize = 12.sp,
            fontFamily = FontFamily.Monospace, textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(start = 12.dp))
    }
}

@Composable
private fun Waveform(playing: Boolean) {
    val t = rememberInfiniteTransition(label = "wf")
    val phase by t.animateFloat(
        initialValue = 0f, targetValue = 6.2831855f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "wfp"
    )
    Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(30) { i ->
            val h = if (playing) 6f + 24f * abs(sin(phase + i * 0.55f)) else 6f + ((i * 37) % 11).toFloat()
            Box(Modifier.weight(1f).height(h.dp).clip(RoundedCornerShape(2.dp)).background(if (playing) Cyan else Cyan.copy(alpha = 0.4f)))
        }
    }
}

/** Archer-এর ইনপুট ঘর: 60dp উঁচু, 14dp কোণ, ফোকাসে সায়ান বর্ডার। */
@Composable
private fun ObTextField(value: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        placeholder = { Text(placeholder, color = Dim, fontSize = 15.sp) },
        shape = RoundedCornerShape(14.dp),
        textStyle = androidx.compose.ui.text.TextStyle(color = Ice, fontSize = 16.sp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Cyan, unfocusedBorderColor = Line,
            focusedContainerColor = Inner, unfocusedContainerColor = Inner,
            cursorColor = ObGreen, focusedTextColor = Ice, unfocusedTextColor = Ice,
        ),
        modifier = Modifier.fillMaxWidth().height(60.dp)
    )
}

/** ডিভাইস থেকে সত্যিকারের তথ্য পড়ে (Archer-এর Step1TelemetryScan)। */
private class Hardware(val model: String, val os: String, val cpu: String, val ram: String, val network: String, val online: Boolean)

private fun readHardware(ctx: Context): Hardware {
    val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
    val ram = runCatching {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        "%.1f GB RAM".format(mi.totalMem / 1_073_741_824.0)
    }.getOrDefault("—")
    var online = true
    val net = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> { online = false; "Offline" }
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Online (WiFi)"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "Online (5G / 4G)"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Online (Ethernet)"
            else -> "Online"
        }
    }.getOrElse { "Online" }
    return Hardware(
        "$maker ${Build.MODEL}", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "$abi (${Runtime.getRuntime().availableProcessors()} Cores)", ram, net, online
    )
}

@Composable
fun OnboardingScreen(vm: AppViewModel, nav: NavController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { VoiceDirector(ctx, scope) }

    var intro by remember { mutableStateOf(true) }
    var step by remember { mutableIntStateOf(1) }
    var phase by remember { mutableStateOf(Phase.INTRO_ASK) }
    var source by remember { mutableStateOf("") }
    var sourceOther by remember { mutableStateOf("") }
    var myName by remember { mutableStateOf("") }
    var companion by remember { mutableStateOf("girlfriend") } // girlfriend | jarvis
    var aiName by remember { mutableStateOf("") }
    var woke by remember { mutableStateOf(false) }
    var checked by remember { mutableIntStateOf(0) }
    val picks = remember { mutableStateListOf(-1, -1, -1) }
    val notes = remember { mutableStateListOf("", "", "") }
    // ধাপ ৯: Google একাউন্ট (ইমেইল/পাসওয়ার্ড নেই)
    var linkedEmail by remember { mutableStateOf(com.novaai.app.data.AccountSync.currentEmail()) }
    var connecting by remember { mutableStateOf(false) }
    var accError by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf(false) }
    var voiceNotePath by remember { mutableStateOf("") }
    val recorder = remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    val hw = remember { readHardware(ctx) }

    fun isGf() = companion == "girlfriend"
    fun script() = if (isGf()) Scripts.girlfriend else Scripts.jarvis
    fun companionLabel() = aiName.trim().ifBlank { if (isGf()) "Girlfriend" else "Jarvis" }
    fun say(k: String, text: String, onDone: () -> Unit = {}) = dir.say(voicePaths(isGf(), k), text, isGf(), onDone)

    // ── ধাপ ৭-এর state machine ──
    fun startQuestion(qi: Int) {
        phase = when (qi) { 0 -> Phase.Q1; 1 -> Phase.Q2; else -> Phase.Q3 }
        val q = script().questions[qi]
        say(q.key, q.text)
    }
    fun enterIntro() {
        phase = Phase.INTRO_ASK
        say("ask", script().ask) { if (phase == Phase.INTRO_ASK) startQuestion(0) }
    }
    fun pick(qi: Int, oi: Int) {
        val o = script().questions[qi].opts[oi]
        dir.sfx("tap")
        picks[qi] = oi
        notes[qi] = o.note
        phase = when (qi) { 0 -> Phase.R1; 1 -> Phase.R2; else -> Phase.R3 }
        say(o.replyKey, o.reply) {
            if (qi < 2) startQuestion(qi + 1)
            else { phase = Phase.SUMMARY; say("close", script().close) }
        }
    }

    // ── recording (ঐচ্ছিক, ধাপ ৮) ──
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun hasMic() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun toggleRecord() {
        if (recording) {
            runCatching { recorder.value?.stop() }
            runCatching { recorder.value?.release() }
            recorder.value = null; recording = false
            return
        }
        if (!hasMic()) { micPerm.launch(Manifest.permission.RECORD_AUDIO); return }
        dir.stop()
        val file = File(ctx.filesDir, "voice_note_${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        runCatching {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setOutputFile(file.absolutePath)
            rec.prepare(); rec.start()
            recorder.value = rec; voiceNotePath = file.absolutePath; recording = true
        }.onFailure { runCatching { rec.release() } }
    }

    fun connectGoogle() {
        if (connecting) return
        dir.stop(); dir.sfx("tap")
        connecting = true; accError = null
        scope.launch {
            try {
                com.novaai.app.data.AccountSync.signInWithGoogle(ctx)
                linkedEmail = com.novaai.app.data.AccountSync.currentEmail()
                dir.sfx("granted")
            } catch (e: Exception) {
                accError = e.message ?: "Google sign-in failed."
            } finally {
                connecting = false
            }
        }
    }

    fun finish() {
        dir.stop()
        if (myName.isNotBlank()) { vm.setUserName(myName.trim()); vm.addMemory("ব্যবহারকারীর নাম: ${myName.trim()}") }
        vm.setAiName(aiName.trim().ifBlank { "Nova" })
        if (isGf()) { vm.setPersona("female"); vm.setSoul("girlfriend") } else { vm.setPersona("male"); vm.setSoul("jarvis") }
        val src = if (source == "Other") sourceOther.trim().ifBlank { "Other" } else source
        if (src.isNotBlank()) vm.addMemory("Nova-র কথা জেনেছেন: $src")
        notes.map { it.trim() }.filter { it.isNotBlank() }.forEach { vm.addMemory(it) }
        if (voiceNotePath.isNotBlank()) vm.saveNote(null, "Private voice note", voiceNotePath)
        vm.finishOnboarding()
        // লগইন করা থাকলে সেটাপের পছন্দগুলোসহ সেটিংস একাউন্টে তুলে দাও।
        // (setter-গুলো async, তাই একটু অপেক্ষা; স্ক্রিন ছাড়লেও চলবে বলে আলাদা scope।)
        if (linkedEmail != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                delay(1000)
                runCatching { com.novaai.app.data.AccountSync.upload(ctx) }
            }
        }
        nav.navigate("home") { launchSingleTop = true; popUpTo("onboarding") { inclusive = true } }
    }

    fun goBack() {
        dir.stop(); dir.sfx("tap")
        if (step == 7 && phase != Phase.INTRO_ASK) {
            when (phase) {
                Phase.Q1, Phase.R1 -> enterIntro()
                Phase.Q2, Phase.R2 -> startQuestion(0)
                Phase.Q3, Phase.R3 -> startQuestion(1)
                else -> startQuestion(2)
            }
        } else step--
    }

    fun goNext() { dir.stop(); dir.sfx("action"); step++ }

    DisposableEffect(Unit) {
        dir.startMusic()
        onDispose {
            runCatching { recorder.value?.release() }
            dir.release()
        }
    }

    LaunchedEffect(intro) {
        if (intro) { delay(2200); intro = false; dir.sfx("init") }
    }

    LaunchedEffect(step, intro) {
        if (intro) return@LaunchedEffect
        dir.stop()
        when (step) {
            1 -> { checked = 0; repeat(5) { delay(280); checked++ } }
            4 -> say("sample", script().sample)
            5 -> say("name", script().name)
            6 -> { woke = false; say("contact", script().contact) { woke = true } }
            7 -> enterIntro()
            8 -> say("note_end", script().noteEnd)
        }
    }

    if (intro) {
        Column(
            Modifier.fillMaxSize().background(Bg).statusBarsPadding().navigationBarsPadding().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(60.dp))
            Box(Modifier.size(260.dp)) { ThreeDOrbContainer(VoiceState.LISTENING, 0.25f, 0f, Modifier.fillMaxSize()) }
            Spacer(Modifier.height(28.dp))
            Text("NOVA AI", color = Ice, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            Spacer(Modifier.height(10.dp))
            Text("Your own voice AI assistant", color = Dim, fontSize = 15.sp)
            Spacer(Modifier.height(14.dp))
            Text("INITIALIZING CORE…", color = Cyan, fontSize = 11.sp, fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val screenH = maxHeight
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            // ── টপ বার: NOVA AI + ৯-ডট প্রগ্রেস + Music ──
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("NOVA AI", color = Ice, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Spacer(Modifier.width(16.dp))
                // প্রগ্রেস: হয়ে যাওয়া ধাপ সায়ান ডট, চলতি ধাপ সাদা পিল, বাকি ধূসর ডট
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    repeat(9) { i ->
                        when {
                            i + 1 == step -> Box(Modifier.width(20.dp).height(6.dp).clip(RoundedCornerShape(50)).background(Ice))
                            i + 1 < step -> Box(Modifier.size(6.dp).clip(CircleShape).background(Cyan))
                            else -> Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF33424E)))
                        }
                    }
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF111A20)).border(1.dp, Line, RoundedCornerShape(50))
                        .clickable { dir.toggleMusic() }.padding(horizontal = 16.dp, vertical = 9.dp)
                ) { Text(if (dir.musicOn) "♪  Music" else "♪  Music off", color = if (dir.musicOn) Cyan else Dim, fontSize = 13.sp) }
            }

            // ── অবতার: ১–৩ ধাপে orb, ৪ থেকে নির্বাচিত companion ──
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    var side = minOf(maxWidth, maxHeight) * 0.94f
                    if (step >= 7) side = minOf(side, 150.dp)
                    Box(Modifier.size(side)) {
                        if (step < 4) {
                            ThreeDOrbContainer(
                                if (dir.speaking) VoiceState.SPEAKING else VoiceState.LISTENING,
                                0.25f, if (dir.speaking) 0.7f else 0f, Modifier.fillMaxSize()
                            )
                        } else {
                            ParticleAvatar(
                                if (isGf()) "Female" else "Male",
                                dir.speaking, Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            // ── নিচের কার্ড: ধাপের কনটেন্ট + Back / Continue ──
            val cardShape = RoundedCornerShape(24.dp)
            val cardScroll = rememberScrollState()
            LaunchedEffect(step, phase) { cardScroll.scrollTo(0) }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                    .heightIn(max = screenH * 0.64f)
                    .clip(cardShape).background(Panel).border(1.dp, Line, cardShape).padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(cardScroll)) {
                    when (step) {
                        1 -> {
                            Header(1, "SYSTEM CHECK", "CALIBRATING DEVICE HARDWARE")
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Inner)
                                    .border(1.dp, Line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                            TelemetryRow("Device Model", hw.model, checked >= 1)
                            TelemetryRow("System OS", hw.os, checked >= 2)
                            TelemetryRow("Processor", hw.cpu, checked >= 3)
                            TelemetryRow("RAM", hw.ram, checked >= 4)
                            TelemetryRow("Network", hw.network, checked >= 5,
                                if (hw.online) ObGreen else ObRed)
                            }
                        }
                        2 -> {
                            Header(2, "SOURCE DISCOVERY", "WHERE DID YOU HEAR ABOUT NOVA AI?")
                            SOURCES.chunked(3).forEach { rowItems ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowItems.forEach { opt ->
                                        Chip(opt, source == opt, Modifier.weight(1f)) { dir.sfx("tap"); source = opt }
                                    }
                                }
                            }
                            if (source == "Other") {
                                Spacer(Modifier.height(8.dp))
ObTextField(sourceOther, { sourceOther = it }, "Where did you hear about it?")
                            }
                        }
                        3 -> {
                            Header(3, "OPERATOR IDENTITY", "WHAT SHOULD NOVA CALL YOU?")
                            ObTextField(myName, { myName = it }, "Enter your name (e.g. Boss)")
                            Spacer(Modifier.height(10.dp))
                            Text("This name will be saved directly to memory and used in voice greetings.",
                                color = Dim, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                        4 -> {
                            Header(4, "COMPANION CHARACTER", "CHOOSE YOUR AI COMPANION")
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Inner)
                                    .border(1.dp, Line, RoundedCornerShape(50)).padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf("♀ Girlfriend" to true, "♂ Jarvis" to false).forEach { (label, gf) ->
                                    val sel = isGf() == gf
                                    Box(
                                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(50))
                                            .background(if (sel) Cyan else Color.Transparent)
                                            .clickable {
                                                companion = if (gf) "girlfriend" else "jarvis"; dir.sfx("tap")
                                                say("sample", if (gf) Scripts.girlfriend.sample else Scripts.jarvis.sample)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(label, color = if (sel) Color(0xFF02060A) else Dim,
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            SubtitleBox(script().sample, dir.speaking) {
                                if (dir.speaking) dir.stop() else say("sample", script().sample)
                            }
                        }
                        5 -> {
                            Header(5, "COMPANION IDENTITY", "NAME YOUR COMPANION")
                            SubtitleBox(script().name, dir.speaking) {
                                if (dir.speaking) dir.stop() else say("name", script().name)
                            }
                            Spacer(Modifier.height(12.dp))
                            ObTextField(aiName, { aiName = it }, "TYPE A NAME (Optional)")
                            Spacer(Modifier.height(10.dp))
                            Text("Any name you like. You will call ${companionLabel()} by this name.",
                                color = Dim, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                        6 -> {
                            Header(6, "WAKING ${companionLabel().uppercase()}...", "${companionLabel()} is Speaking")
                            SubtitleBox(script().contact, dir.speaking) {
                                if (dir.speaking) { dir.stop(); woke = true } else say("contact", script().contact) { woke = true }
                            }
                        }
                        7 -> {
                            when (phase) {
                                Phase.INTRO_ASK -> {
                                    Header(7, "A FEW TRUE THINGS", "${companionLabel()} Has a Question")
                                    SubtitleBox(script().ask, dir.speaking) {
                                        if (dir.speaking) dir.stop() else enterIntro()
                                    }
                                }
                                Phase.SUMMARY -> {
                                    Header(7, "A FEW TRUE THINGS", "What ${companionLabel()} Knows So Far")
                                    SubtitleBox(script().close, dir.speaking) {
                                        if (dir.speaking) dir.stop() else say("close", script().close)
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Text("✓ Memory profile created", color = ObGreen, fontSize = 12.sp)
                                    Spacer(Modifier.height(6.dp))
                                    Text("✓ Voice calibration active", color = ObGreen, fontSize = 12.sp)
                                    Spacer(Modifier.height(6.dp))
                                    Text("✓ ${picks.count { it >= 0 }} emotional anchors recorded", color = ObGreen, fontSize = 12.sp)
                                }
                                else -> {
                                    val qi = phase.questionIndex()
                                    val q = script().questions[qi]
                                    val reacting = phase.isReaction()
                                    Header(7, "A FEW TRUE THINGS", "Question ${qi + 1} of 3")
                                    val shown = if (reacting && picks[qi] >= 0) q.opts[picks[qi]].reply else q.text
                                    SubtitleBox(shown, dir.speaking) {
                                        if (dir.speaking) dir.stop()
                                        else if (!reacting) say(q.key, q.text)
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    q.opts.forEachIndexed { oi, opt ->
                                        Chip(opt.label, picks[qi] == oi, Modifier.fillMaxWidth().padding(vertical = 4.dp), enabled = !reacting, alignLeft = true) {
                                            pick(qi, oi)
                                        }
                                    }
                                }
                            }
                        }
                        8 -> {
                            Header(8, "PRIVATE VOICE NOTE", "Personal Voice Message")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(44.dp).clip(CircleShape).background(Cyan)
                                        .clickable { if (dir.speaking) dir.stop() else say("note_end", script().noteEnd) },
                                    contentAlignment = Alignment.Center
                                ) { Text(if (dir.speaking) "❚❚" else "▶", color = Color(0xFF02060A), fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                                Spacer(Modifier.width(14.dp))
                                Box(Modifier.weight(1f)) { Waveform(dir.speaking) }
                            }
                            Spacer(Modifier.height(10.dp))
                            SubtitleBox(script().noteEnd, dir.speaking) {
                                if (dir.speaking) dir.stop() else say("note_end", script().noteEnd)
                            }
                            Spacer(Modifier.height(12.dp))
                            HudButton(
                                when { recording -> "■ STOP RECORDING"; voiceNotePath.isNotBlank() -> "● RECORD AGAIN"; else -> "● RECORD YOUR REPLY (OPTIONAL)" },
                                recording, modifier = Modifier.fillMaxWidth()
                            ) { toggleRecord() }
                            if (voiceNotePath.isNotBlank() && !recording) {
                                Spacer(Modifier.height(6.dp))
                                Text("Voice note saved ✓", color = ObGreen, fontSize = 12.sp)
                            }
                        }
                        else -> {
                            // ধাপ ৯: শুধু Google (ভিডিওর মতো) — ইমেইল/পাসওয়ার্ড, API key,
                            // ভাষা, permission এখানে নেই; ওগুলো Settings/Home-এ আছে।
                            Header(9, "ACCOUNT CONNECT", "Sign in with Google")
                            Text(
                                "Sign in so ${companionLabel()} remembers you. Your account picker will open — " +
                                    "Nova only receives your name and email to link your account.",
                                color = Dim, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val linked = linkedEmail
                            if (linked != null) {
                                Spacer(Modifier.height(14.dp))
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .background(Inner).border(1.dp, Cyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)),
                                        contentAlignment = Alignment.Center
                                    ) { Text("G", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Connected Account", color = Dim, fontSize = 11.sp)
                                        Text(linked, color = Ice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Text("✓ Linked", color = ObGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            accError?.let { err ->
                                Spacer(Modifier.height(10.dp))
                                Text(err, color = ObRed, fontSize = 12.sp,
                                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(16.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                HudButton(
                                    when {
                                        connecting -> "CONNECTING…"
                                        linked != null -> "CONTINUE TO NOVA"
                                        else -> "G  CONTINUE WITH GOOGLE"
                                    },
                                    true, enabled = !connecting, modifier = Modifier.weight(2.2f)
                                ) {
                                    if (linked != null) { dir.sfx("granted"); finish() } else connectGoogle()
                                }
                                HudButton("← BACK", false, enabled = !connecting, modifier = Modifier.weight(1f)) { goBack() }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("↺ Restart Calibration", color = Dim, fontSize = 12.sp,
                                    modifier = Modifier.clickable(enabled = !connecting) {
                                        dir.stop()
                                        picks[0] = -1; picks[1] = -1; picks[2] = -1
                                        notes[0] = ""; notes[1] = ""; notes[2] = ""
                                        phase = Phase.INTRO_ASK
                                        step = 1
                                    }.padding(vertical = 4.dp))
                                if (linked != null) {
                                    Text("Switch Account", color = Dim, fontSize = 12.sp,
                                        modifier = Modifier.clickable(enabled = !connecting) {
                                            scope.launch {
                                                com.novaai.app.data.AccountSync.signOut(ctx)
                                                linkedEmail = null
                                                connectGoogle()
                                            }
                                        }.padding(vertical = 4.dp))
                                } else {
                                    // Firebase সেটআপ অসম্পূর্ণ থাকলে যেন সেটাপে আটকে না থাকে।
                                    Text("Skip for now", color = Dim, fontSize = 12.sp,
                                        modifier = Modifier.clickable(enabled = !connecting) { finish() }
                                            .padding(vertical = 4.dp))
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                if (step != 9) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (step > 1) HudButton("← BACK", false, modifier = Modifier.weight(0.4f)) { goBack() }
                    when (step) {
                        6 -> {
                            if (woke) HudButton("CONTINUE →", true, modifier = Modifier.weight(0.6f)) { goNext() }
                            else HudButton("SKIP »", false, modifier = Modifier.weight(0.6f)) { dir.stop(); woke = true }
                        }
                        7 -> when (phase) {
                            Phase.INTRO_ASK -> HudButton("SKIP INTRO ❯❯", true, modifier = Modifier.weight(0.6f)) { dir.stop(); startQuestion(0) }
                            Phase.SUMMARY -> HudButton("CONTINUE →", true, modifier = Modifier.weight(0.6f)) { goNext() }
                            else -> {}
                        }
                        else -> {
                            val canNext = when (step) {
                                1 -> checked >= 5
                                2 -> source.isNotBlank()
                                3 -> myName.isNotBlank()
                                else -> true
                            }
                            HudButton("CONTINUE →", true, enabled = canNext, modifier = Modifier.weight(0.6f)) { goNext() }
                        }
                    }
                }
            }
        }
    }
}

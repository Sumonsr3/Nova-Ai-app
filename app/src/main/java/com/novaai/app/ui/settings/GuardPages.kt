package com.novaai.app.ui.settings

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.novaai.app.groupb.GroupB
import com.novaai.app.groupb.Skills
import com.novaai.app.groupb.SpeakerModel
import com.novaai.app.groupb.SubAgent
import com.novaai.app.groupb.VoiceGuardian
import com.novaai.app.groupc.AppLock
import com.novaai.app.groupc.Connectors
import com.novaai.app.groupc.FaceEngine
import com.novaai.app.groupc.FaceLockActivity
import com.novaai.app.groupc.FaceModel
import com.novaai.app.groupc.FaceModels
import com.novaai.app.groupc.ModelDl
import com.novaai.app.groupc.SecPrefs
import com.novaai.app.groupc.YuNet
import com.novaai.app.ui.components.*
import com.novaai.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Maya-ধাঁচের পেজ (Voice Guardian, Faces, Face Lock, Skills, Sub-agents, Connectors) —
 * Nova-র থিমে। রিয়েল ব্যাকএন্ডের সাথে জোড়া; নকল toggle নেই।
 */

private fun mb(b: Long) = "%.1f".format(b / 1048576.0)

/** মডেল ডাউনলোড card: progress %, MB, Cancel, ব্যর্থ হলে কারণ, ready হলে Delete। */
@Composable
fun ModelDlCard(
    title: String, hint: String, readyLine: String,
    ready: () -> Boolean, running: () -> Boolean, percent: () -> Int, progressText: () -> String,
    error: () -> String, markStart: () -> Unit, work: () -> Unit, cancel: () -> Unit,
    delete: () -> Unit, onChanged: () -> Unit,
) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val busy = remember(tick) { running() }
    val isReady = remember(tick) { ready() }
    LaunchedEffect(busy) {
        if (busy) {
            while (running()) { delay(250); tick++ }
            tick++; onChanged()
        }
    }
    MCard {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        when {
            busy -> {
                val p = percent()
                Text("Download হচ্ছে… " + (if (p > 0) "$p%" else ""), color = Cyan, fontSize = 13.sp)
                MProgress(if (p > 0) p else -1)
                Text(progressText(), color = Dim, fontSize = 12.sp)
                MAction("Cancel", Red) { cancel() }
            }
            isReady -> {
                Text(readyLine, color = Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            else -> {
                Text(hint, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
                val e = error()
                if (e.isNotBlank()) Text("ব্যর্থ: $e", color = Red, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp))
                MAction(if (e.isBlank()) "এখনই download করো" else "আবার চেষ্টা করো") {
                    markStart(); tick++; scope.launch(Dispatchers.IO) { work() } }
            }
        }
    }
}

// ---------------------------------------------------------------- Voice Guardian
private val PHRASES = listOf(
    "Hey Nova, আজকের দিনটা খুব ভালো কাটল, বেশ মজা হয়েছে",
    "আজ আমি অনেক কাজ করেছি, এখন একটু বিশ্রাম নেব",
    "Nova, please set an alarm for seven in the morning",
    "মেসেজটা পাঠিয়ে দাও আর গানটা চালিয়ে দাও",
    "What's the weather like today, should I take an umbrella",
    "এই আমার গলা, আমি যখন কথা বলি তখন শুধু আমাকেই উত্তর দিও",
)
private val HINTS = listOf(
    "ফোন হাতে, স্বাভাবিক গলায়।", "ফোন টেবিলে রেখে বলো।", "একটু দূর থেকে বলো।",
    "একটু আস্তে বলো।", "একটু জোরে, উত্তেজিত গলায়।", "শেষবার, স্বাভাবিক গলায়।")

@Composable
fun VoiceGuardianPage() {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val rv = refresh
    var status by remember { mutableStateOf("") }
    var gate by remember { mutableStateOf(VoiceGuardian.gateOn(ctx)) }
    var askName by remember { mutableStateOf(false) }
    var enrollName by remember { mutableStateOf("Owner") }
    var enrollRole by remember { mutableStateOf("boss") }
    var gateAfter by remember { mutableStateOf(false) }
    var phrase by remember { mutableStateOf(-1) }
    val takes = remember { mutableStateListOf<FloatArray>() }
    var recording by remember { mutableStateOf(false) }
    var recMsg by remember { mutableStateOf("") }
    val modelReady = remember(rv) { SpeakerModel.present(ctx) }

    fun beginEnroll(wantGate: Boolean) {
        if (!SpeakerModel.present(ctx)) { status = "আগে Recognition model download করো"; return }
        val first = VoiceGuardian.voices(ctx).length() == 0
        enrollName = if (first) "Owner" else ""
        enrollRole = if (first) "boss" else "family"
        gateAfter = wantGate; askName = true
    }

    MCard {
        MHeader("🎙", "Voice Guardian", "শুধু তোমার গলার জবাব দেবে")
        Text(
            if (modelReady) "প্রতিটা গলার আলাদা voiceprint শুধু এই ফোনে থাকে — কখনো upload বা backup হয় না।"
            else "এই ফোনে এখনো কোনো recognition model নেই — নিচের \"Recognition model\" থেকে download করো। তার আগে Guardian কাউকে চেনে না এবং মাঝে আসে না।",
            color = if (modelReady) Dim else Cyan, fontSize = 13.sp, lineHeight = 18.sp)
    }
    ModelDlCard(
        title = "Recognition model",
        hint = "Powerful · ReDimNet2-B6 — একবারের download, তারপর অফলাইনে চলে।",
        readyLine = "Powerful · ${SpeakerModel.sizeMb(ctx)} MB · ব্যবহারে",
        ready = { SpeakerModel.present(ctx) }, running = { SpeakerModel.running() },
        percent = { SpeakerModel.percent() },
        progressText = { val s = ModelDl.st("speaker"); "${mb(s.done)} / ${mb(s.total)} MB" },
        error = { ModelDl.st("speaker").error },
        markStart = { ModelDl.begin("speaker") }, work = { SpeakerModel.download(ctx) },
        cancel = { SpeakerModel.cancel() }, delete = { status = SpeakerModel.delete(ctx) },
        onChanged = { refresh++ })

    MCard {
        MToggle("Voice Guardian " + if (gate) "ON" else "OFF",
            "তোমার গলা record হতে হবে — ON করতেই recorder খুলবে।", gate) { want ->
            if (want && VoiceGuardian.voices(ctx).length() == 0) beginEnroll(true)
            else { gate = want; GroupB.putBool(ctx, "voice_gate", want) }
        }
    }

    MLabel("ENROLLED কণ্ঠ")
    MCard {
        val o = remember(rv) { VoiceGuardian.voices(ctx) }
        val roles = remember(rv) { VoiceGuardian.roles(ctx) }
        val names = o.keys().asSequence().toList()
        if (names.isEmpty()) Text("এখনো কোনো কণ্ঠ save হয়নি।", color = Dim, fontSize = 13.sp)
        names.forEach { name ->
            MInner {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MAvatar(name.take(2).uppercase())
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name.replaceFirstChar { it.uppercase() }, color = Color.White,
                            fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(roles.optString(name, "boss") + " · voiceprint save করা আছে", color = Dim, fontSize = 12.sp)
                    }
                    MAction("মুছো", Red) { com.novaai.app.ui.components.confirmDelete(cctx, "এই voice") { status = VoiceGuardian.removeVoice(ctx, name); refresh++ } }
                }
            }
        }
        MAction(if (names.isEmpty()) "+ Owner-এর কণ্ঠ record করো" else "+ আরেকজনের কণ্ঠ record করো") { beginEnroll(false) }
        MAction("আমার কণ্ঠ test করো") {
            if (!modelReady) status = "আগে Recognition model download করো"
            else { status = "শুনছি… ৪ সেকেন্ড কথা বলো"
                scope.launch(Dispatchers.IO) { status = VoiceGuardian.verify(ctx) } }
        }
    }
    if (status.isNotBlank()) MNote(status, Cyan)

    if (askName) MDialog({ askName = false }) {
        MDialogTitle("এক কণ্ঠ enroll করো")
        Text("ছয়টা ছোট বাক্য জোরে পড়ো — কিছু বাংলা, কিছু English; একবার ফোন টেবিলে রেখে, একবার একটু দূর থেকে, একবার আস্তে। প্রতিটা আলাদা voiceprint বানায়, যাতে ক্লান্ত বা উত্তেজিত থাকলেও চিনতে পারে।",
            color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
        HudTextField(enrollName, { enrollName = it }, Modifier.fillMaxWidth().padding(top = 10.dp),
            singleLine = true, label = { Text("নাম") })
        Text("Role / ভরসা", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("boss", "family", "friend", "guest", "blocked").forEach { r ->
                MChip(r, enrollRole == r) { enrollRole = r } }
        }
        MDialogButtons("Cancel", "শুরু করো", enrollName.isNotBlank(),
            { askName = false },
            { askName = false; takes.clear(); recMsg = ""; phrase = 0 })
    }

    if (phrase >= 0 && phrase < PHRASES.size) MDialog({ if (!recording) phrase = -1 }) {
        MDialogTitle("Phrase ${phrase + 1}/${PHRASES.size} বলো")
        Text("“${PHRASES[phrase]}”", color = Color.White, fontSize = 17.sp,
            fontWeight = FontWeight.Bold, lineHeight = 24.sp)
        Text(HINTS[phrase], color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        Text(if (recording) "🎙 শুনছি… এখন বলো" else "বোতাম চাপো, তারপর বলো। ৫ সেকেন্ড পরে record থেমে যায়।",
            color = if (recording) Green else Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        if (recMsg.isNotBlank()) Text(recMsg, color = Orange, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
            if (!recording) {
                MAction("Cancel", Dim) { phrase = -1 }
                MAction("Phrase ${phrase + 1}/${PHRASES.size} record করো") {
                    recording = true; recMsg = ""
                    scope.launch(Dispatchers.IO) {
                        val (e, err) = VoiceGuardian.captureTake(ctx, 5)
                        recording = false
                        if (e == null) recMsg = err
                        else {
                            takes.add(e)
                            if (takes.size >= PHRASES.size) {
                                val r = VoiceGuardian.saveEnrollment(ctx, enrollName.trim(), enrollRole, takes.toList())
                                status = r; phrase = -1
                                if (r.contains("save হয়ে গেছে")) {
                                    gate = true; GroupB.putBool(ctx, "voice_gate", true) }
                                refresh++
                            } else phrase = takes.size
                        }
                    }
                }
            } else Text("record হচ্ছে…", color = Dim, fontSize = 13.sp)
        }
    }
}

// ---------------------------------------------------------------- Faces
@Composable
fun FacesPage(openLock: () -> Unit) {
    val cctx = androidx.compose.ui.platform.LocalContext.current
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val rv = refresh
    var status by remember { mutableStateOf("") }
    var consentAsk by remember { mutableStateOf<(() -> Unit)?>(null) }
    var addPerson by remember { mutableStateOf(false) }
    var pName by remember { mutableStateOf("") }
    var pRole by remember { mutableStateOf("Family") }
    var contactFor by remember { mutableStateOf("") }
    val modelReady = remember(rv) { FaceModels.ready(ctx) }
    val enrolled = remember(rv) { FaceEngine.enrolled(ctx) }
    val people = remember(rv) { FaceEngine.peopleInfo(ctx) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null && contactFor.isNotBlank()) {
            val n = runCatching {
                ctx.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            if (!n.isNullOrBlank()) { FaceEngine.setContact(ctx, contactFor, n); refresh++ }
        }
    }
    fun launchEnroll(name: String, role: String) {
        ctx.startActivity(Intent(ctx, FaceLockActivity::class.java).putExtra("mode", "enroll")
            .putExtra("name", name).putExtra("role", role))
    }
    fun withConsent(go: () -> Unit) {
        if (!modelReady) { status = "আগে নিচের Face model download করো"; return }
        if (SecPrefs.bool(ctx, "face_consent")) go() else consentAsk = go
    }

    MCard {
        MHeader("🙂", "Face pehchaan", "Camera দেখলেই Nova তোমাকে আর তোমার saved লোকদের চিনবে।")
        Text("বলো: \"আমাকে চেনো\", \"এ কে\", \"মায়ের ছবি দেখাও\", \"আমার face save করো\"। ফোনের lock এতে খোলে না — এটা শুধু Nova-র জন্য।",
            color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
        Row(Modifier.padding(top = 8.dp)) {
            MPill("🔒 শুধু এই ফোনে")
            MPill(if (modelReady) "✓ Model ready" else "Model download হয়নি", if (modelReady) Green else Orange)
            MPill("${(if (enrolled) 1 else 0) + people.size} saved")
        }
        Spacer(Modifier.height(8.dp))
        MPrimary(if (enrolled) "আমার face আবার scan করো" else "আমার face add করো", enabled = modelReady) {
            withConsent { launchEnroll("", "") } }
        MSecondary("Live test", enabled = modelReady) {
            ctx.startActivity(Intent(ctx, FaceLockActivity::class.java).putExtra("mode", "livetest")) }
    }

    ModelDlCard(
        title = "Face model",
        hint = "একবারের download (~10 MB)। পরে অফলাইনে চলে।",
        readyLine = "✓ YuNet + SFace ready",
        ready = { FaceModels.ready(ctx) }, running = { FaceModels.running() },
        percent = { FaceModels.percent() },
        progressText = { "${mb(FaceModels.doneBytes())} / ${mb(FaceModels.totalBytes())} MB" },
        error = { FaceModels.error().ifBlank { if (FaceModels.ready(ctx)) "" else FaceEngine.lastError } },
        markStart = {
            if (!YuNet.present(ctx)) ModelDl.begin("yunet")
            if (!FaceModel.present(ctx)) ModelDl.begin("sface") },
        work = { FaceModels.downloadAll(ctx) }, cancel = { FaceModels.cancel() },
        delete = { FaceModels.delete(ctx) }, onChanged = { refresh++ })

    MLabel("NOVA যাদের চেনে")
    if (!enrolled && people.isEmpty()) {
        MCard {
            Text("এখনো কেউ save নেই", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("আগে নিজের face save করো, তারপর পরিবার আর বন্ধু add করো — প্রত্যেককে ক্যামেরার সামনে রাখো।",
                color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
    if (enrolled) MCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MAvatar("ME")
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("তুমি", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row { MPill("Owner", Cyan); MPill("${FaceEngine.ownerViews(ctx)} views") }
            }
            MAction("↻", Cyan) { withConsent { launchEnroll("", "") } }
        }
    }
    people.forEach { p ->
        MCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MAvatar(p.name.take(2).uppercase())
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row { MPill(p.role, Cyan); MPill("${p.views} views") }
                    if (p.contact.isNotBlank()) Text("📇 ${p.contact}", color = Dim, fontSize = 12.sp)
                }
                MAction("📇") { contactFor = p.name; pick.launch(null) }
                MAction("↻") { withConsent { launchEnroll(p.name, p.role) } }
                MAction("🗑", Red) { com.novaai.app.ui.components.confirmDelete(cctx, "এই মানুষের face data") { FaceEngine.removePerson(ctx, p.name); status = "${p.name} কে হটানো হলো"; refresh++ } }
            }
        }
    }
    MCard {
        Row(Modifier.fillMaxWidth().clickable {
            if (!enrolled) status = "আগে নিজের face save করো"
            else { pName = ""; pRole = "Family"; addPerson = true } },
            verticalAlignment = Alignment.CenterVertically) {
            Text("+", color = Cyan, fontSize = 26.sp, modifier = Modifier.padding(end = 12.dp))
            Column {
                Text("কাউকে add করো", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Family, বন্ধু, partner, colleague — তারা তোমার সাথে এখানে থাকতে হবে।",
                    color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }

    MLabel("নিজের FACE ব্যবহার করো")
    MNavRow("🔒", "Face Lock & Safety", "App lock · Find Phone · SOS · কে খুলতে চেষ্টা করেছে", openLock)

    MCard {
        Text("Privacy", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text("Face print সংখ্যার তালিকা, ছবি নয়। শুধু এই ফোনে থাকে — কখনো upload, sync বা backup হয় না, আর অচেনা মুখ কখনো save হয় না।",
            color = Dim, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 6.dp))
        MAction("🗑 সব face data মুছে ফেলো", Red) { com.novaai.app.ui.components.confirmDelete(cctx, "সব face data") { FaceEngine.wipe(ctx); status = "সব face data মুছে ফেলা হলো"; refresh++ } }
    }
    if (status.isNotBlank()) MNote(status, Cyan)

    consentAsk?.let { go ->
        MDialog({ consentAsk = null }) {
            MDialogTitle("এই ফোনে faces save করবে?")
            Text("Nova প্রতিটা saved মানুষের একটা face print (মুখ বোঝানো সংখ্যা, ছবি নয়) শুধু এই ফোনে রাখে। এটা কখনো upload, sync বা backup হয় না। শুধু তাদেরই save করো যারা তোমার সাথে আছে আর রাজি। যেকোনো সময় এই পর্দা থেকে মুছতে পারো।",
                color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
            MDialogButtons("Cancel", "আমি রাজি", true, { consentAsk = null },
                { consentAsk = null; SecPrefs.putBool(ctx, "face_consent", true); go() })
        }
    }
    if (addPerson) MDialog({ addPerson = false }) {
        MDialogTitle("কাকে add করবে?")
        HudTextField(pName, { pName = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("নাম") })
        Text("সম্পর্ক", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("Family", "Friend", "Partner", "Colleague", "Kid").forEach { r ->
                MChip(r, pRole == r) { pRole = r } }
        }
        MDialogButtons("Cancel", "Face scan", pName.isNotBlank(), { addPerson = false },
            { addPerson = false; val n = pName.trim(); val r = pRole; withConsent { launchEnroll(n, r) } })
    }
}

// ---------------------------------------------------------------- Face Lock & Safety
@Composable
private fun AppPickerDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    val apps = remember {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(i, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != ctx.packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    }
    var locked by remember { mutableStateOf(AppLock.lockedApps(ctx)) }
    MDialog(onDismiss) {
        MDialogTitle("কোন apps lock করবে?")
        HudTextField(q, { q = it }, Modifier.fillMaxWidth(), search = true, singleLine = true, placeholder = { Text("Search") })
        val list = apps.filter { q.isBlank() || it.first.contains(q, true) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = 8.dp)) {
            items(list) { (label, pkg) ->
                val on = pkg in locked
                Row(Modifier.fillMaxWidth().clickable {
                    AppLock.setLocked(ctx, pkg, !on); locked = AppLock.lockedApps(ctx) }
                    .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Checkbox(checked = on, onCheckedChange = {
                        AppLock.setLocked(ctx, pkg, it); locked = AppLock.lockedApps(ctx) },
                        colors = CheckboxDefaults.colors(checkedColor = Cyan, uncheckedColor = Dim))
                }
            }
        }
        MDialogButtons("", "হয়ে গেছে", true, onDismiss, onDismiss)
    }
}

@Composable
fun FaceLockPage() {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val rv = refresh
    var status by remember { mutableStateOf("") }
    var picker by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var appLockOn by remember { mutableStateOf(SecPrefs.bool(ctx, "app_lock_on")) }
    var live by remember { mutableStateOf(SecPrefs.bool(ctx, "face_liveness", true)) }
    var relock by remember { mutableStateOf(SecPrefs.str(ctx, "relock_sec", "300")) }
    var intruder by remember { mutableStateOf(SecPrefs.bool(ctx, "intruder_photo", true)) }
    var findOn by remember { mutableStateOf(SecPrefs.bool(ctx, "find_phone_on")) }
    var findKw by remember { mutableStateOf(SecPrefs.str(ctx, "find_keyword", "nova find")) }
    var sos by remember { mutableStateOf(SecPrefs.str(ctx, "sos_contacts")) }
    var pin by remember { mutableStateOf(SecPrefs.str(ctx, "lock_pin")) }
    val enrolled = remember(rv) { FaceEngine.enrolled(ctx) }
    val lockedCount = remember(rv, picker) { AppLock.lockedApps(ctx).size }

    MCard {
        MHeader("🔒", "Face Lock & Safety", "যেখানে Nova তোমার face use করে — প্রতিটা আলাদা ON/OFF।")
        MNote("ক্যামেরা দেখে Nova ঠিক করে সামনে তুমি কিনা। ফোনের PIN/pattern/fingerprint আলাদাভাবে চলতেই থাকে।", Green)
        MNote("ফটো বা ভিডিওতে face কপি হতে পারে। নিচের \"মাথা ঘোরাও\" ছবি আটকায়, ভিডিও নয় — আসল secrets-এর জন্য ফোনের lock-ও রাখো।", Orange)
        if (!enrolled) MNote("আগে নিজের face save করো (Faces → আমার face add করো)।", Red)
    }

    MCard {
        MHeader("📱", "অন্য apps lock করো", "WhatsApp, Gallery, Instagram — যেগুলো তুমি বাছবে")
        if (com.novaai.app.access.NovaAccessibilityService.instance == null) {
            MNote("Accessibility বন্ধ — এটা ON না করলে app lock কাজ করবে না।", Red)
            MPrimary("Accessibility settings খোলো") {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        MNote("Xiaomi/Redmi/Poco, Oppo, Vivo ইত্যাদি ফোনে App info → Other permissions থেকে background-এ window খোলার অনুমতিও দাও।", Orange)
        MSecondary("App info খোলো") {
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + ctx.packageName))) }
        MToggle("App lock", "বাছা app খুললে আগে তোমার face চাইবে", appLockOn) {
            appLockOn = it; SecPrefs.putBool(ctx, "app_lock_on", it) }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Apps বাছো", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(if (lockedCount == 0) "কোনো app বাছা নেই" else "$lockedCount টা app lock করা আছে",
                    color = Dim, fontSize = 12.sp)
            }
            MAction("Edit") { picker = true }
        }
    }

    MCard {
        MHeader("🛡", "Check কীভাবে হয়", "ছবি দেখিয়ে ঠকানো আটকানোর ধাপ")
        MToggle("মাথা ঘোরাও", "Face মেলার পর একটু মাথা ঘোরাতে বলবে — ছবি দেখালে পারবে না", live) {
            live = it; SecPrefs.putBool(ctx, "face_liveness", it) }
        Text("আবার কখন জিজ্ঞেস করবে", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        listOf("0" to ("প্রতিবার" to "যতবার app খুলবে, face চাইবে"),
            "60" to ("১ মিনিট দূরে থাকার পর" to "১ মিনিটের মধ্যে ফিরলে আর জিজ্ঞেস করবে না"),
            "300" to ("৫ মিনিট দূরে থাকার পর" to "চেক কম, সুরক্ষা একটু কম")).forEach { (v, tt) ->
            val sel = relock == v
            MInner(Modifier.clickable { relock = v; SecPrefs.putStr(ctx, "relock_sec", v) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tt.first, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(tt.second, color = Dim, fontSize = 12.sp)
                    }
                    Text(if (sel) "✓" else "", color = Cyan, fontSize = 18.sp)
                }
            }
        }
        MToggle("Fail হওয়া চেষ্টার ছবি", "শুধু Nova রাখে, gallery-তে নয়। সামনে তুমি না হলে ছবি সেভ হয়।", intruder) {
            intruder = it; SecPrefs.putBool(ctx, "intruder_photo", it) }
        HudTextField(pin, { pin = it; SecPrefs.putStr(ctx, "lock_pin", it) }, Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true, label = { Text("Fallback PIN") })
    }

    MLabel("HISTORY")
    MNavRow("🕘", "কে খুলতে চেষ্টা করেছে", "ব্যর্থ face check আর সফল unlock-এর তালিকা") { showLog = !showLog }
    if (showLog) MCard {
        val photos = java.io.File(ctx.filesDir, "intruders").listFiles()?.size ?: 0
        Text(AppLock.attempts(ctx), color = Dim, fontSize = 12.sp, lineHeight = 17.sp)
        Text("সেভ করা ছবি: $photos টা", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }

    MCard {
        MHeader("📍", "Find Phone & SOS", "ফোন হারালে বা বিপদে")
        MToggle("Find phone (SMS keyword)", "অন্য ফোন থেকে keyword পাঠালে location জানাবে", findOn) {
            findOn = it; SecPrefs.putBool(ctx, "find_phone_on", it) }
        HudTextField(findKw, { findKw = it; SecPrefs.putStr(ctx, "find_keyword", it) },
            Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, label = { Text("Find keyword") })
        HudTextField(sos, { sos = it; SecPrefs.putStr(ctx, "sos_contacts", it) },
            Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
            label = { Text("SOS contacts (কমা দিয়ে নম্বর)") })
    }
    if (status.isNotBlank()) MNote(status, Cyan)
    if (picker) AppPickerDialog { picker = false }
}

// ---------------------------------------------------------------- Skills
@Composable
fun SkillsPage() {
    val ctx = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val rv = refresh
    val active = remember(rv) { Skills.active(ctx) }
    MCard {
        MHeader("⚡", "Installed skills", "${active.size}/${Skills.CATALOG.size} ON — যেগুলো ON, Nova-র context-এ যায়")
        Text("প্রতিটা skill Nova-কে একটা বিষয়ে কীভাবে উত্তর দেবে তার নিয়ম দেয়।", color = Dim, fontSize = 12.sp)
        MAction("সব চালু করো") { Skills.installAll(ctx); refresh++ }
    }
    MCard {
        MHeader("＋", "Skill store", "Nova-র ভেতরের skill তালিকা")
        Skills.CATALOG.forEach { (name, prompt) ->
            var on by remember(name, rv) { mutableStateOf(name in Skills.active(ctx)) }
            MToggle(name.replaceFirstChar { it.uppercase() }, prompt.substringAfter(": ", prompt), on) {
                on = it; Skills.set(ctx, name, it) }
        }
    }
}

// ---------------------------------------------------------------- Sub-agents
@Composable
fun SubAgentsPage() {
    val ctx = LocalContext.current
    val saved = remember { GroupB.getStr(ctx, "subagent_custom").split("|") }
    var pName by remember { mutableStateOf(saved.getOrElse(0) { "" }) }
    var pBase by remember { mutableStateOf(saved.getOrElse(1) { "" }) }
    var pModel by remember { mutableStateOf(saved.getOrElse(2) { "" }) }
    var pKey by remember { mutableStateOf(saved.getOrElse(3) { "" }) }
    var msg by remember { mutableStateOf("") }
    MCard {
        MHeader("🧠", "Sub-agent-এর দিমাগ", "Nova ভারী কাজ ভূমিকা-ভিত্তিক sub-agent-কে দেয়")
        MInner {
            Text("Gemini chain (default)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("gemini-3.5-flash-lite → gemini-3.8-flash → gemini-4-hydrogen। একটা ব্যর্থ হলে পরেরটা চেষ্টা করে। নিজের API key দিয়ে চলে।",
                color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
    MLabel("ভূমিকা")
    MCard {
        SubAgent.ROLES.forEach { (role, desc) ->
            MInner {
                Text(role.replaceFirstChar { it.uppercase() }, color = Cyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(desc, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
    MCard {
        MHeader("🔌", "Custom provider", "Groq, OpenRouter, DeepSeek বা যেকোনো OpenAI-compatible endpoint")
        Text("Gemini chain ব্যর্থ হলে এটা শেষ ভরসা। Key শুধু এই ফোনে থাকে।", color = Dim, fontSize = 12.sp)
        HudTextField(pName, { pName = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("নাম (যেমন groq)") })
        HudTextField(pBase, { pBase = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, label = { Text("Base URL") })
        HudTextField(pModel, { pModel = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true, label = { Text("Model") })
        HudTextField(pKey, { pKey = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
            label = { Text("API key") }, visualTransformation = PasswordVisualTransformation())
        MPrimary("Save করো") {
            if (pName.isBlank() && pBase.isBlank() && pModel.isBlank() && pKey.isBlank()) {
                GroupB.putStr(ctx, "subagent_custom", ""); msg = "Custom provider সরানো হলো"
            } else if (pBase.isBlank() || pModel.isBlank() || pKey.isBlank()) msg = "Base URL, Model আর API key — তিনটাই লাগবে"
            else { GroupB.putStr(ctx, "subagent_custom",
                listOf(pName.ifBlank { "custom" }, pBase.trim(), pModel.trim(), pKey.trim()).joinToString("|"))
                msg = "Custom provider save হয়েছে" }
        }
    }
    if (msg.isNotBlank()) MNote(msg, Cyan)
}

// ---------------------------------------------------------------- Connectors
private data class Conn(val key: String, val title: String, val sub: String, val cat: String,
                        val field: String, val letter: String)
private val CONNS = listOf(
    Conn("drive", "Google Drive", "Files you create or pick", "Files", "Google Drive access token", "G"),
    Conn("github", "GitHub", "Repos, issues and files", "Code", "GitHub token", "G"),
    Conn("vercel", "Vercel", "Put a site online", "Code", "Vercel token (website publish)", "V"),
    Conn("notion", "Notion", "Pages, notes and databases", "Notes & tasks", "Notion token", "N"),
    Conn("telegram", "Telegram", "Send yourself messages and files", "Chat", "Telegram botToken|chatId", "T"),
    Conn("todoist", "Todoist", "Your real task list", "Notes & tasks", "Todoist token", "T"),
    Conn("gmail", "Gmail", "Read and send mail", "Chat", "Gmail access token", "M"),
)

@Composable
fun ConnectorsPage() {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("Sab") }
    var open by remember { mutableStateOf<Conn?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val rv = refresh
    HudTextField(q, { q = it }, Modifier.fillMaxWidth(), search = true, singleLine = true,
        placeholder = { Text("Connectors search করো") })
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp)) {
        listOf("Sab", "Files", "Code", "Notes & tasks", "Chat").forEach { c -> MChip(c, cat == c) { cat = c } }
    }
    MLabel("CONNECTORS")
    val list = remember(q, cat) {
        CONNS.filter { (cat == "Sab" || it.cat == cat) && (q.isBlank() || it.title.contains(q, true) || it.sub.contains(q, true)) }
    }
    MCard {
        if (list.isEmpty()) Text("কিছু পাওয়া যায়নি", color = Dim, fontSize = 13.sp)
        list.forEach { c ->
            val linked = remember(rv) { Connectors.token(ctx, c.key).isNotBlank() }
            Row(Modifier.fillMaxWidth().clickable { open = c }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                MAvatar(c.letter)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(c.sub, color = Dim, fontSize = 12.sp)
                }
                Text(if (linked) "● জোড়া" else "›", color = if (linked) Green else Cyan, fontSize = if (linked) 12.sp else 22.sp)
            }
        }
    }
    open?.let { c ->
        var token by remember(c.key) { mutableStateOf(Connectors.token(ctx, c.key)) }
        MDialog({ open = null }) {
            MDialogTitle(c.title)
            Text("Token শুধু এই ফোনে থাকে।", color = Dim, fontSize = 12.sp)
            HudTextField(token, { token = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                label = { Text(c.field) }, visualTransformation = PasswordVisualTransformation())
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                if (token.isNotBlank()) MAction("Disconnect", Red) {
                    SecPrefs.putStr(ctx, "conn_${c.key}", ""); open = null; refresh++ }
                MAction("Cancel", Dim) { open = null }
                MAction("Save") { SecPrefs.putStr(ctx, "conn_${c.key}", token.trim()); open = null; refresh++ }
            }
        }
    }
}

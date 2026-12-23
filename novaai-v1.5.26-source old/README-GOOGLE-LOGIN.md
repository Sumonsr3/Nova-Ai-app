# Nova AI — Google লগইন সেটআপ (ভিডিওর Step 9-এর মতো)

ইমেইল/পাসওয়ার্ড পুরোপুরি বাদ। সেটাপের ৯ নম্বর ধাপে এখন শুধু
**CONTINUE WITH GOOGLE** + BACK, নিচে Restart Calibration / Switch Account —
ভিডিওর অ্যাপের Step9GoogleAuth-এর সঙ্গে মিলিয়ে করা।

## লগইন কীভাবে কাজ করে (দুই পথ)

ভিডিওর অ্যাপের সোর্স মিলিয়ে দেখা গেছে ওরা দুই পথ রাখে, Nova-তেও তাই করা হয়েছে
(`data/AccountSync.kt`):

1. **Credential Manager picker** — অ্যাপের ভেতরেই Google একাউন্ট বেছে নেওয়া যায়।
2. সেটা না চললে **Firebase Web OAuth** — Chrome Custom Tab-এ
   `firebaseapp.com` হয়ে লগইন (ভিডিওর শেষে যেটা দেখা গেছে), ২ মিনিট timeout।
   এই পথে SHA-1 লাগে না।

ব্যবহারকারী নিজে বাতিল করলে দ্বিতীয় পথ খোলে না।

## Firebase Console-এ যা করতে হবে (একবার)

1. **Authentication → Sign-in method → Google → Enable → Save.**
   (এটা না করলে দুই পথই ব্যর্থ হবে।)
2. **Project settings → General → Your apps → Android app (`com.novaai.app`)
   → Add fingerprint** — নিচের SHA-1 আর SHA-256 বসান। এটা `NovaAI-debug.keystore`
   থেকে নেওয়া, যেটা দিয়ে এখন অ্যাপ সাইন হয়:
   - SHA-1: `50:94:86:20:6C:86:44:52:DB:A0:07:0B:61:B7:1A:35:13:8A:46:D7`
   - SHA-256: `35:61:EB:4D:15:DA:4D:AE:3B:48:97:C5:E0:F6:A1:CF:56:D6:AA:CA:6A:30:5B:7D:29:65:82:F0:44:F6:05:1E`
   তারপর নতুন `google-services.json` ডাউনলোড করে `app/`-এ বসান।
   (এখনকার ফাইলে web client আছে, কিন্তু Android OAuth client নেই — মানে SHA-1
   সম্ভবত এখনো যোগ হয়নি। SHA-1 ছাড়া picker পথ চলবে না, তবে Web OAuth
   fallback দিয়ে লগইন তবু হবে।)
3. **Firestore Database → Rules**-এ প্রজেক্টের `firestore.rules` ফাইলের
   পুরো লেখা বসিয়ে **Publish** করুন। এতে প্রত্যেকে শুধু নিজের সেটিংসই
   পড়তে/লিখতে পারবে।

## সেটিংস সিঙ্ক — একটা গুরুত্বপূর্ণ বদল

- লগইন হলে সেটিংস Firestore-এর `users/{uid}`-তে সেভ/রিস্টোর হয়।
- **API key আর ক্লাউডে ওঠে না।** আগে পাসওয়ার্ড দিয়ে key এনক্রিপ্ট করে রাখা
  হতো; Google লগইনে পাসওয়ার্ড নেই, তাই key নিরাপদে ক্লাউডে রাখার উপায়ও নেই।
  key শুধু এই ফোনের SecureStore-এ থাকে — নতুন ফোনে Settings-এ আবার বসাতে হবে।
- আগের ইমেইল/পাসওয়ার্ড আমলের এনক্রিপ্ট করা ব্যাকআপ আর খোলা যাবে না;
  প্রথম Google লগইনের পর সেটা মুছে নতুন সেটিংস সেভ হয়ে যায়।

## যা বদলেছে

- `data/AccountSync.kt` — পুরো নতুন: Google-only লগইন (picker + Web OAuth
  fallback), সেটিংস আপলোড/রিস্টোর, sign-out-এ Credential Manager-ও পরিষ্কার।
- `ui/onboarding/OnboardingScreen.kt` — Step 9 ভিডিওর মতো পরিষ্কার:
  Google বোতাম, Connected Account কার্ড (✓ Linked), CONNECTING… অবস্থা,
  Restart Calibration, Switch Account। API key/ভাষা/permission-এর ঘর সরানো
  হয়েছে (ওগুলো Settings/Home-এ আগেই আছে)। Firebase সেটআপ অসম্পূর্ণ থাকলে
  আটকে না থাকার জন্য ছোট "Skip for now" রাখা হয়েছে।
- `ui/settings/SettingsScreen.kt` — Account অংশেও শুধু Google:
  CONTINUE WITH GOOGLE / SAVE TO ACCOUNT / RESTORE / SWITCH ACCOUNT / LOGOUT।
- `data/Prefs.kt` — `exportSettings/importSettings`: সিঙ্কে API key ওঠে না,
  রিস্টোরে ফোনের key মুছেও যায় না।
- `app/build.gradle.kts` — Credential Manager + googleid dependency,
  আর `kotlinx-coroutines-play-services` (Firebase-এর `Task.await()`-এর জন্য;
  এটা আগে ছিল না)।

## সতর্কতা

- এই কোড এখানে **compile-verify করা হয়নি** (এই মেশিনে Android SDK/Java নেই,
  zip-এ `gradlew`-ও ছিল না)। বিল্ডে error এলে পুরো error লেখাটা পাঠান,
  সেটা দেখে ঠিক করে দেব।
- `NovaAI-debug.keystore` প্রজেক্ট zip-এর ভেতরেই আছে আর তার পাসওয়ার্ড
  `build.gradle.kts`-এ লেখা। নিজের ব্যবহারের জন্য ঠিক আছে, কিন্তু এই zip
  কাউকে পাঠাবেন না — পাঠালে সে আপনার অ্যাপের নামে সাইন করা APK বানাতে পারবে।

## v0.2.54 — গ্লোব + সেটাপ UI মিল

- Orb এখন ভিডিওর গ্লোব: ঘূর্ণায়মান কণা-গোলক (সায়ান + সোনালি ঝাঁক), দুই কক্ষপথ-রিং
  (সোনালি প্রায় অনুভূমিক, সায়ান খাড়া তির্যক), মাঝখানে টিল আভা, বাইরে HUD বৃত্ত নেই।
  মুখের (Female/Male) আকৃতিতে আগের মতোই morph হয়।
- সেটাপের সব পেজের বাটন/কার্ড/লেখা Archer onboarding-এর মাপে: কার্ড 24dp কোণ,
  প্যানেল #071018, বর্ডার সায়ান-আলফা, হেডার 11sp, টাইটেল 17sp, বাটন 48dp/14dp কোণ
  monospace, Back:Continue = 0.4:0.6, ইনপুট ঘর 60dp, প্রগ্রেস ডট + সাদা পিল,
  Music পিল, companion segmented toggle, প্রশ্নের অপশন বাঁ-সাজানো।

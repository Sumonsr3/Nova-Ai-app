# Nova AI — প্রজেক্ট

Aria-র নিজের ব্যবহারের voice-first AI companion/agent অ্যাপ (Play Store-এর জন্য নয়)।
Package `com.novaai.app`, minSdk 26, targetSdk 35।

## মূল system
- Gemini Live native-audio voice (resumption, context compression, barge-in, fallback model chain)
- Chat (streaming, ছবি + PDF Files API attachment, grounding সূত্রসহ)
- Ghost accessibility agent (WhatsApp/Telegram/Messenger/IMO, কল, SIM বাছাই, financial guard)
- Browser agent, deep research (Groq), web search
- Memory (long-term FTS + episodic + working + summary), tasks, notes, headlines + skills, ledger, invoice
- Routines, proactive awareness, battery guardian, notification auto-reply
- Wake word (on-device TFLite) + double-clap, floating orb, live camera, screen share
- 12টি Soul persona, ৯ ধাপের onboarding, Google login দিয়ে settings sync (API key কখনো ক্লাউডে ওঠে না)
- নিজস্ব updater: JSON manifest → ডাউনলোড → SHA-256/package/certificate যাচাই → install

## Build
Android Studio বা Gradle দিয়ে `assembleDebug` / `assembleRelease`।
নিজের Gemini API key লাগবে (Settings → Gemini Intelligence Keys);
chat/voice/Groq/voice-beta আলাদা key দেওয়া যায়, ফাঁকা থাকলে chat key-ই চলে।
Release build minify চালু; signing key প্রজেক্টের বাইরে রাখুন।

## ইতিহাস
পরিবর্তনের তালিকা CHANGES.txt-তে।

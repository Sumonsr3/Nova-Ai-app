package com.novaai.app.voice

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import com.novaai.app.MainActivity

/** রেফারেন্সের VoiceInputService-এর মতো: Nova-কে default assistant বসানো যায়। */
class NovaVoiceInteractionService : VoiceInteractionService()

class NovaVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        object : VoiceInteractionSession(this) {
            override fun onHandleAssist(state: AssistState) {
                WakeBus.request.value = true
                startActivity(Intent(this@NovaVoiceSessionService, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("wake", true))
                finish()
            }
        }
}

/** Default assistant-এর recognition অংশ: শুনতে বললেই Nova খুলে Live শুরু করে। */
class NovaRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        WakeBus.request.value = true
        runCatching {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("wake", true))
        }
        runCatching { listener?.error(android.speech.SpeechRecognizer.ERROR_CLIENT) }
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}

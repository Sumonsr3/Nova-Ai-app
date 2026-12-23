package com.novaai.app.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * ফোনের আসল speech service গুলো (Google আগে)।
 */
object SpeechServices {
    fun list(ctx: Context): List<ComponentName> = ctx.packageManager
        .queryIntentServices(Intent("android.speech.RecognitionService"), 0)
        .filter { it.serviceInfo.packageName != ctx.packageName }
        .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        .sortedByDescending { it.packageName.startsWith("com.google") }
}

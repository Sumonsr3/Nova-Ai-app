package com.novaai.app

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// যে মাপে ডিজাইন দেখে ঠিক করা হয়েছে (dp)
private const val DESIGN_W = 393f
private const val DESIGN_H = 830f

/** স্ক্রিন বড়/ছোট হলে পুরো UI একই অনুপাতে বড়/ছোট হয় (সব page, card, dialog)। */
fun Context.scaledToScreen(): Context {
    val dm = Resources.getSystem().displayMetrics
    val short = min(dm.widthPixels, dm.heightPixels)
    val long = max(dm.widthPixels, dm.heightPixels)
    val density = min(short / DESIGN_W, long / DESIGN_H)
    val cfg = Configuration(resources.configuration)
    cfg.densityDpi = (density * 160).roundToInt()
    cfg.screenWidthDp = (dm.widthPixels / density).roundToInt()
    cfg.screenHeightDp = (dm.heightPixels / density).roundToInt()
    cfg.smallestScreenWidthDp = (short / density).roundToInt()
    cfg.fontScale = cfg.fontScale.coerceIn(0.85f, 1.15f)
    return createConfigurationContext(cfg)
}

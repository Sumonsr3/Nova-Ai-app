package com.novaai.app.groupc

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/** Maya-ধাঁচের ভাসমান Coding pill। */
class CodingPillService : Service() {
    private var view: TextView? = null
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (view == null) {
            val wm = getSystemService(WindowManager::class.java)
            val tv = TextView(this).apply {
                text = "🛠️ Coding…"
                setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
                setBackgroundColor(0xE604100B.toInt()); setPadding(36, 18, 36, 18)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 120 }
            runCatching { wm.addView(tv, lp); view = tv }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        view?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        view = null; super.onDestroy()
    }
    companion object {
        fun show(ctx: android.content.Context, on: Boolean) {
            val i = Intent(ctx, CodingPillService::class.java)
            if (on) runCatching { ctx.startService(i) } else runCatching { ctx.stopService(i) }
        }
    }
}

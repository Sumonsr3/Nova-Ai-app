package com.novaai.app.voice

import kotlinx.coroutines.flow.MutableStateFlow

object FrameBus {
    @Volatile var sink: ((ByteArray) -> Unit)? = null
    /** Camera/screen vision preview চালু কিনা — PiP শুধু তখনই (Archer-এর মতো)। */
    @Volatile var visionActive: Boolean = false
    /** সর্বশেষ camera frame (JPEG) — selfie তোলার জন্য। */
    @Volatile var latestFrame: ByteArray? = null
    @Volatile var latestFrameAt: Long = 0L
    /** Tool থেকে live camera খোলার অনুরোধ: front=true/false, seq বদলালেই নতুন অনুরোধ। */
    data class CameraRequest(val front: Boolean, val seq: Long)
    val cameraRequest = MutableStateFlow<CameraRequest?>(null)
    fun requestCamera(front: Boolean) {
        cameraRequest.value = CameraRequest(front, System.currentTimeMillis())
    }
}

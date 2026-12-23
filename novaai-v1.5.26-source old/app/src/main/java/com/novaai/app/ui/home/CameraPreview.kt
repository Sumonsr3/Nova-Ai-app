package com.novaai.app.ui.home

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.novaai.app.voice.FrameBus
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Shows the camera and feeds ~1 frame/second (640 px JPEG) to the Live session via [FrameBus]. */
@Composable
fun CameraPreview(front: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember { LifecycleCameraController(ctx) }
    val exec = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(front) {
        controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    }
    DisposableEffect(owner) {
        var last = 0L
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.setImageAnalysisAnalyzer(exec) { img ->
            val now = System.currentTimeMillis()
            if (now - last >= 1000) {
                last = now
                runCatching {
                    val jpeg = img.toJpeg()
                    FrameBus.latestFrame = jpeg
                    FrameBus.latestFrameAt = now
                    FrameBus.sink?.invoke(jpeg)
                }
            }
            img.close()
        }
        controller.bindToLifecycle(owner)
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            exec.shutdown()
        }
    }
    AndroidView(factory = { PreviewView(it).apply { this.controller = controller } }, modifier = modifier)
}

private fun ImageProxy.toJpeg(): ByteArray {
    var bmp = toBitmap()
    val m = Matrix().apply { postRotate(imageInfo.rotationDegrees.toFloat()) }
    bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    val s = 640f / maxOf(bmp.width, bmp.height)
    if (s < 1f) bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
    return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 60, it) }.toByteArray()
}

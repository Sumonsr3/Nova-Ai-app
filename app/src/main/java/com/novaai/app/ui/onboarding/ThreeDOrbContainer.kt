package com.novaai.app.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.*
import kotlin.random.Random

enum class VoiceState { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING, STOPPING, ERROR }

data class DesktopGlobeParticle(
    val x: Float, val y: Float, val z: Float,
    val isLand: Boolean,
    val offset: Float,
    val jitterSeed: Float
)

private fun buildGlobeParticles(count: Int = 1200): List<DesktopGlobeParticle> {
    // Video match: dots only on continent-like patches; oceans stay EMPTY,
    // and that empty part rotates together with the globe.
    val random = Random(42)
    // continent caps: lat, lon, angular radius (deg), yellow?
    val caps = listOf(
        floatArrayOf(45f, -100f, 38f, 0f),   // North America - cyan
        floatArrayOf(-15f, -60f, 26f, 0f),   // South America - cyan
        floatArrayOf(50f, 15f, 24f, 1f),     // Europe - yellow
        floatArrayOf(5f, 20f, 34f, 0f),      // Africa - cyan
        floatArrayOf(45f, 85f, 40f, 0f),     // Asia - cyan
        floatArrayOf(-25f, 135f, 20f, 1f),   // Australia - yellow
        floatArrayOf(20f, 78f, 18f, 0f),     // India - cyan
    )
    val out = mutableListOf<DesktopGlobeParticle>()
    var guard = 0
    while (out.size < count && guard++ < count * 60) {
        val y = random.nextFloat() * 2f - 1f
        val theta = random.nextFloat() * 2f * PI.toFloat()
        val r = sqrt(max(0f, 1f - y * y))
        val x = cos(theta) * r
        val z = sin(theta) * r
        val lat = asin(y.coerceIn(-1f, 1f)) * 57.295776f
        val lon = theta * 57.295776f - 180f
        var land = false; var yellow = false
        for (c in caps) {
            val dLat = lat - c[0]
            var dLon = lon - c[1]; if (dLon > 180f) dLon -= 360f; if (dLon < -180f) dLon += 360f
            val d = sqrt(dLat * dLat + (dLon * cos(c[0] * 0.0174533f)).pow(2))
            if (d < c[2] * (0.75f + 0.45f * random.nextFloat())) { land = true; yellow = c[3] > 0.5f; break }
        }
        // ocean: almost always empty (only a rare faint speck)
        if (!land && random.nextFloat() > 0.02f) continue
        out.add(DesktopGlobeParticle(x, y, z, yellow, random.nextFloat() * 2f * PI.toFloat(), random.nextFloat()))
    }
    return out
}

@Composable
fun ThreeDOrbContainer(
    voiceState: VoiceState,
    micLevel: Float,
    speechLevel: Float,
    modifier: Modifier = Modifier
) {
    val isSpeaking = voiceState == VoiceState.SPEAKING
    val isListening = voiceState == VoiceState.LISTENING
    val isActive = isListening || voiceState == VoiceState.THINKING || isSpeaking

    val targetAmplitude = sqrt(
        when {
            isSpeaking -> max(speechLevel, micLevel)
            isListening -> 2.2f * micLevel
            else -> 0f
        }.coerceIn(0f, 1f)
    )
    val targetAmpState by rememberUpdatedState(targetAmplitude)
    val isActiveState by rememberUpdatedState(isActive)

    val particles = remember { buildGlobeParticles(1200) }

    var rotation by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableFloatStateOf(0f) }
    var smoothedAmp by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {

                    val dtFrames = ((frameNanos - lastFrameNanos) / 1.6666667E7)
                        .toFloat().coerceIn(0.25f, 3.0f)

                    val rate = if (targetAmpState > smoothedAmp) 0.3f else 0.12f
                    smoothedAmp += min(1f, rate * dtFrames) * (targetAmpState - smoothedAmp)

                    rotation += (if (isActiveState) smoothedAmp * 0.02f + 0.008f else 0.003f) * dtFrames

                    phase += 0.04f * dtFrames
                }
                lastFrameNanos = frameNanos
            }
        }
    }

    val cyan = Color(0xFF00E5FF)
    val landYellow = Color(0xFFFFD600)
    val white = Color(0xFFFFFFFF)

    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension * 0.24f * (1f + smoothedAmp * 0.06f)

        // No shadow/glow: only the round globe, its dots and the two rings.
        val ringColors = listOf(cyan, landYellow)
        for (i in 0 until 2) {
            val tilt = 0.30f + 0.16f * sin(phase * 0.7f + i * 2.1f)
            val angle = (if (i == 0) phase * 14f else -phase * 14f) + i * 24f
            val ringRadius = radius * (1.16f + i * 0.08f)
            rotate(degrees = angle, pivot = center) {
                scale(scaleX = 1f, scaleY = tilt, pivot = center) {
                    drawOval(
                        color = ringColors[i].copy(alpha = 0.75f),
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2f, ringRadius * 2f),
                        style = Stroke(width = 3.6f)
                    )
                }
            }
        }

        val cosY = cos(rotation); val sinY = sin(rotation)
        val tiltX = 0.35f + 0.10f * sin(phase * 0.5f)
        val cosX = cos(tiltX); val sinX = sin(tiltX)

        val projected = particles.map { p ->

            val x1 = p.x * cosY + p.z * sinY
            val z1 = -p.x * sinY + p.z * cosY

            val y2 = p.y * cosX - z1 * sinX
            val z2 = p.y * sinX + z1 * cosX
            Triple(p, Offset(x1, y2), z2)
        }.sortedBy { it.third }

        for ((p, pos, z) in projected) {
            val depth = (z + 1f) / 2f
            val perspective = 1f / (1f - z * 0.16f)
            val screen = Offset(
                center.x + pos.x * radius * perspective,
                center.y - pos.y * radius * perspective
            )
            val pulse = 1f + smoothedAmp * 0.7f * sin(p.offset + phase * 3f)
            val dot = (1.6f + 2.6f * depth + p.jitterSeed * 1.4f) *
                (radius / 170f) * pulse
            val alpha = (0.22f + 0.78f * depth) *
                (0.75f + 0.25f * sin(p.offset + phase * 2f))
            val color = when {
                p.jitterSeed > 0.97f -> white
                p.isLand -> landYellow
                else -> cyan
            }

            drawCircle(
                color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
                radius = dot / 2f,
                center = screen
            )
        }
    }
}

package com.jodx.videomusic.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * 8D and 360° music, made from the decoded PCM on its way to the sink.
 *
 * 8D swings the song from ear to ear in a circle (an equal-power pan, with the
 * far side dulled while the sound is "behind"). 360° is a small binaural
 * model: the far ear hears the sound a fraction of a millisecond later, a
 * little quieter and duller, so the sound seems to circle the whole head, with
 * a distance control that moves it further out.
 *
 * Settings come from [SpatialAudio] and are read every buffer, so a slider is
 * heard immediately. Switching mode crossfades over about 60ms. In Normal the
 * processor is bit-for-bit bypassed. Only stereo 16-bit is handled; anything
 * else leaves the processor inactive.
 */
@UnstableApi
class SpatialAudioProcessor : BaseAudioProcessor() {

    private var theta = 0.0
    private var w8 = 0f
    private var w360 = 0f
    private var depth8 = 0.8f
    private var depth360 = 0.8f
    private var dist = 0.2f

    private val lp8 = FloatArray(2)
    private val lpL = FloatArray(1)
    private val lpR = FloatArray(1)
    private val lpDistL = FloatArray(1)
    private val lpDistR = FloatArray(1)

    private val delay = FloatArray(DELAY_SIZE)
    private var delayPos = 0
    private val comb = FloatArray(COMB_SIZE)
    private var combPos = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush() {
        delay.fill(0f); comb.fill(0f)
        lp8.fill(0f); lpL[0] = 0f; lpR[0] = 0f; lpDistL[0] = 0f; lpDistR[0] = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())

        val mode = SpatialAudio.audioMode
        val t8 = if (mode == SpatialMode.EIGHT_D) 1f else 0f
        val t360 = if (mode == SpatialMode.THREE_SIXTY) 1f else 0f
        if (t8 == 0f && t360 == 0f && w8 == 0f && w360 == 0f) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val sr = inputAudioFormat.sampleRate.toFloat()
        val rate8 = 1.0 / periodSeconds(SpatialAudio.audioSpeed8d)
        val rate360 = 1.0 / periodSeconds(SpatialAudio.audioSpeed360)
        val d8 = SpatialAudio.audioDepth8d
        val d360 = SpatialAudio.audioDepth360
        val dd = SpatialAudio.audioDistance360
        val wStep = 1f / (sr * 0.06f)
        val twoPi = 2.0 * PI

        while (inputBuffer.remaining() >= 4) {
            val l = inputBuffer.short / 32768f
            val r = inputBuffer.short / 32768f

            // Glide the controls so a slider never clicks.
            depth8 += (d8 - depth8) * 0.0015f
            depth360 += (d360 - depth360) * 0.0015f
            dist += (dd - dist) * 0.0015f
            w8 = step(w8, t8, wStep)
            w360 = step(w360, t360, wStep)

            // One phase; the speed of the active mode moves it.
            val rate = if (w360 > w8) rate360 else rate8
            theta += twoPi * rate / sr
            if (theta > twoPi) theta -= twoPi
            val sx = sin(theta).toFloat()
            val cz = cos(theta).toFloat()

            var outL = 0f
            var outR = 0f
            val dryW = max(0f, 1f - w8 - w360)
            outL += l * dryW
            outR += r * dryW

            if (w8 > 0f) {
                val m = (l + r) * 0.5f
                val srcL = l + (m - l) * depth8
                val srcR = r + (m - r) * depth8
                val a = ((sx * depth8) + 1f) * (PI.toFloat() / 4f)
                var pl = srcL * cos(a) * SQRT2
                var pr = srcR * sin(a) * SQRT2
                val behind = max(0f, -cz) * depth8
                val k = 1f - 0.6f * behind
                lp8[0] += k * (pl - lp8[0]); pl = lp8[0]
                lp8[1] += k * (pr - lp8[1]); pr = lp8[1]
                outL += pl * w8
                outR += pr * w8
            }

            if (w360 > 0f) {
                val m = (l + r) * 0.5f
                val s = (l - r) * 0.5f
                delay[delayPos] = m
                val ax = abs(sx) * depth360
                val itd = 0.00066f * sr * ax
                val far = readDelay(itd)
                val near = m
                // Source on the right (sx > 0): the left ear is the far one.
                val rightIsNear = sx >= 0f
                var eL = if (rightIsNear) far else near
                var eR = if (rightIsNear) near else far
                val nearGain = 1f + 0.25f * ax
                val farGain = 1f - 0.55f * ax
                eL *= if (rightIsNear) farGain else nearGain
                eR *= if (rightIsNear) nearGain else farGain
                val behind = max(0f, -cz) * depth360
                val kBase = 1f - 0.4f * behind
                val kFar = kBase * (1f - 0.75f * ax)
                val kL = if (rightIsNear) kFar else kBase
                val kR = if (rightIsNear) kBase else kFar
                lpL[0] += kL * (eL - lpL[0]); eL = lpL[0]
                lpR[0] += kR * (eR - lpR[0]); eR = lpR[0]
                // Distance: quieter, duller, and a little room around it.
                val kd = 1f - 0.55f * dist
                lpDistL[0] += kd * (eL - lpDistL[0]); eL = lpDistL[0]
                lpDistR[0] += kd * (eR - lpDistR[0]); eR = lpDistR[0]
                val roomOut = comb[combPos]
                comb[combPos] = m + roomOut * 0.35f
                combPos = (combPos + 1) % COMB_SIZE
                val room = roomOut * dist * 0.35f
                val level = 1f - 0.45f * dist
                val keepSide = 1f - depth360 * 0.7f
                outL += (eL * level + room + s * keepSide) * w360
                outR += (eR * level - room * 0.8f - s * keepSide) * w360
            }
            delayPos = (delayPos + 1) % DELAY_SIZE

            output.putShort(toShort(outL))
            output.putShort(toShort(outR))
        }
        output.flip()
    }

    private fun readDelay(samples: Float): Float {
        val whole = samples.toInt()
        val frac = samples - whole
        val i0 = (delayPos - whole + DELAY_SIZE * 2) % DELAY_SIZE
        val i1 = (i0 - 1 + DELAY_SIZE) % DELAY_SIZE
        return delay[i0] * (1f - frac) + delay[i1] * frac
    }

    private fun step(value: Float, target: Float, stepSize: Float): Float =
        if (value < target) minOf(target, value + stepSize) else maxOf(target, value - stepSize)

    private fun toShort(v: Float): Short {
        // Soft ceiling so a boosted ear can never wrap.
        val x = if (v > 0.98f) 0.98f + (v - 0.98f) * 0.05f else if (v < -0.98f) -0.98f + (v + 0.98f) * 0.05f else v
        return (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
    }

    private companion object {
        const val SQRT2 = 1.4142135f
        const val DELAY_SIZE = 256
        const val COMB_SIZE = 1301

        /** Slider 0..1 to seconds per full turn: 24s (slow) down to 2.5s (fast). */
        fun periodSeconds(speed: Float): Double =
            24.0 * (2.5 / 24.0).pow(speed.coerceIn(0f, 1f).toDouble())
    }
}

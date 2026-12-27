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
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Equalizer, tone, room, "fun" effects and Front Bass on 16-bit stereo PCM. With
 * effects and Front Bass off the input is copied through untouched. Speed is not done here.
 */
@UnstableApi
class AudioFxProcessor : BaseAudioProcessor() {

    /** A stereo biquad (RBJ cookbook). */
    private class Biquad {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
        private var a1 = 0f; private var a2 = 0f
        private val z1 = FloatArray(2); private val z2 = FloatArray(2)
        var active = false

        fun off() { active = false; z1.fill(0f); z2.fill(0f) }

        fun set(type: Int, sr: Float, hz: Float, q: Float, db: Float = 0f) {
            val w = 2.0 * PI * minOf(hz, sr * 0.45f) / sr
            val cw = cos(w); val al = sin(w) / (2 * q)
            val a = 10.0.pow(db / 40.0)
            val sq = 2 * sqrt(a) * al
            val c = when (type) {
                PEAK -> doubleArrayOf(1 + al * a, -2 * cw, 1 - al * a, 1 + al / a, -2 * cw, 1 - al / a)
                LOW_SHELF -> doubleArrayOf(
                    a * ((a + 1) - (a - 1) * cw + sq), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - sq),
                    (a + 1) + (a - 1) * cw + sq, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - sq)
                HIGH_SHELF -> doubleArrayOf(
                    a * ((a + 1) + (a - 1) * cw + sq), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - sq),
                    (a + 1) - (a - 1) * cw + sq, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - sq)
                LOW_PASS -> doubleArrayOf((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + al, -2 * cw, 1 - al)
                else -> doubleArrayOf((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + al, -2 * cw, 1 - al)
            }
            b0 = (c[0] / c[3]).toFloat(); b1 = (c[1] / c[3]).toFloat(); b2 = (c[2] / c[3]).toFloat()
            a1 = (c[4] / c[3]).toFloat(); a2 = (c[5] / c[3]).toFloat()
            active = true
        }

        fun run(x: Float, ch: Int): Float {
            val y = b0 * x + z1[ch]
            z1[ch] = b1 * x - a1 * y + z2[ch]
            z2[ch] = b2 * x - a2 * y
            return y
        }
    }

    /** Feedback comb with damping. */
    private class Comb(size: Int) {
        private val buf = FloatArray(size); private var pos = 0; private var store = 0f
        fun run(x: Float, feedback: Float): Float {
            val y = buf[pos]
            store = y * 0.7f + store * 0.3f
            buf[pos] = x + store * feedback
            pos = (pos + 1) % buf.size
            return y
        }
    }

    private class Delay(size: Int) {
        private val buf = FloatArray(size); private var pos = 0
        fun run(x: Float, feedback: Float = 0f): Float {
            val y = buf[pos]
            buf[pos] = x + y * feedback
            pos = (pos + 1) % buf.size
            return y
        }
    }

    private val eq = Array(10) { Biquad() }
    private val bass = Biquad()
    private val treble = Biquad()
    private val lofiLow = Biquad()
    private val lofiHigh = Biquad()
    private val water = Biquad()
    private val radioLow = Biquad()
    private val radioHigh = Biquad()
    private val karaokeBass = Biquad()
    // Front Bass
    private val fbRumble = Biquad()
    private val fbShelf = Biquad()
    private val fbPunch = Biquad()
    private val fbMud = Biquad()
    private val fbSource = Biquad()
    private val fbHarmonicLow = Biquad()
    private val fbHarmonicHigh = Biquad()
    private val fbSplit1 = Biquad()
    private val fbSplit2 = Biquad()
    private val fbAir = Biquad()
    private val fbTop = Biquad()
    private val fbBottom = Biquad()
    private val fbClarity = Biquad()
    private var bassGain = 1f
    private var bassRelease = 0f
    private var frontActive = false

    // Peak limiter
    private var limiterGain = 1f
    private var limiterRelease = 0f

    private var combs: Array<Array<Comb>> = emptyArray()
    private var echo: Array<Delay> = emptyArray()
    private var surround: Array<Delay> = emptyArray()
    private var applied: AudioFx.Snapshot? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush() {
        val sr = inputAudioFormat.sampleRate
        if (sr <= 0) return
        fun n(ms: Float) = (sr * ms / 1000f).toInt().coerceAtLeast(1)
        combs = arrayOf(
            arrayOf(Comb(n(29.7f)), Comb(n(37.1f)), Comb(n(41.1f)), Comb(n(43.7f))),
            arrayOf(Comb(n(30.9f)), Comb(n(36.3f)), Comb(n(42.3f)), Comb(n(45.1f))),
        )
        echo = arrayOf(Delay(n(280f)), Delay(n(280f)))
        surround = arrayOf(Delay(n(17f)), Delay(n(23f)))
        eq.forEach { it.off() }
        listOf(bass, treble, lofiLow, lofiHigh, water, radioLow, radioHigh, karaokeBass).forEach { it.off() }
        applied = null
        frontActive = false
        limiterGain = 1f
        limiterRelease = 1f - exp(-1f / (0.25f * sr))
        bassGain = 1f
        bassRelease = 1f - exp(-1f / (0.15f * sr))
    }

    private fun configureFrontBass() {
        val sr = inputAudioFormat.sampleRate.toFloat()
        listOf(fbRumble, fbShelf, fbPunch, fbMud, fbSource, fbHarmonicLow, fbHarmonicHigh, fbSplit1, fbSplit2, fbAir, fbTop, fbBottom, fbClarity).forEach { it.off() }
        fbRumble.set(HIGH_PASS, sr, 30f, 0.7f)
        fbShelf.set(LOW_SHELF, sr, 110f, 0.7f, 5f)
        fbPunch.set(PEAK, sr, 70f, 1f, 2f)
        fbMud.set(PEAK, sr, 320f, 1f, -1.5f)
        fbSource.set(LOW_PASS, sr, 120f, 0.7f)
        fbHarmonicLow.set(HIGH_PASS, sr, 100f, 0.7f)
        fbHarmonicHigh.set(LOW_PASS, sr, 320f, 0.7f)
        fbSplit1.set(LOW_PASS, sr, 160f, 0.5f)
        fbSplit2.set(LOW_PASS, sr, 160f, 0.5f)
        fbAir.set(HIGH_SHELF, sr, 8000f, 0.7f, 2f)
        // Phone speakers only: the left channel is taken as the top speaker.
        fbTop.set(LOW_SHELF, sr, 180f, 0.7f, 4f)
        fbBottom.set(LOW_SHELF, sr, 180f, 0.7f, -4f)
        fbClarity.set(PEAK, sr, 3000f, 0.9f, 3f)
        bassGain = 1f
    }

    private fun configure(s: AudioFx.Snapshot) {
        val sr = inputAudioFormat.sampleRate.toFloat()
        eq.forEachIndexed { i, f ->
            val db = s.bands[i]
            if (abs(db) > 0.1f) f.set(PEAK, sr, AudioFx.BAND_HZ[i].toFloat(), 1.2f, db) else f.off()
        }
        fun amt(p: FxParam, f: Biquad, block: (Float) -> Unit) { val v = s[p]; if (v > 0.01f) block(v) else f.off() }
        amt(FxParam.BASS, bass) { bass.set(LOW_SHELF, sr, 110f, 0.7f, 12f * it) }
        amt(FxParam.TREBLE, treble) { treble.set(HIGH_SHELF, sr, 4000f, 0.7f, 10f * it) }
        amt(FxParam.LOFI, lofiLow) { lofiLow.set(LOW_PASS, sr, 9000f - 6000f * it, 0.7f) }
        amt(FxParam.LOFI, lofiHigh) { lofiHigh.set(HIGH_PASS, sr, 40f + 260f * it, 0.7f) }
        amt(FxParam.UNDERWATER, water) { water.set(LOW_PASS, sr, 2500f - 2150f * it, 0.8f) }
        amt(FxParam.RADIO, radioLow) { radioLow.set(LOW_PASS, sr, 3200f, 0.8f) }
        amt(FxParam.RADIO, radioHigh) { radioHigh.set(HIGH_PASS, sr, 350f, 0.8f) }
        amt(FxParam.KARAOKE, karaokeBass) { karaokeBass.set(LOW_PASS, sr, 180f, 0.7f) }
        applied = s
    }

    /** Set on the music chain only: honours "Use on all music" being off. */
    var perSong = false

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())
        val current = AudioFx.snapshot
        val effectsOn = current.enabled && !(perSong && !current.useForAll && !current.onPinnedTrack)
        val front = AudioFx.frontBassOn
        if (!effectsOn && !front) {
            frontActive = false
            limiterGain = 1f
            output.put(inputBuffer)
            output.flip()
            return
        }
        // With effects off, Front Bass runs alone on a neutral setting.
        val s = if (effectsOn) current else NEUTRAL
        if (applied !== s) configure(s)
        if (front && !frontActive) configureFrontBass()
        frontActive = front

        val reverb = s[FxParam.REVERB]
        val hall = s[FxParam.HALL]
        val sur = s[FxParam.SURROUND]
        val wide = s[FxParam.WIDE]
        val echoAmt = s[FxParam.ECHO]
        val karaoke = s[FxParam.KARAOKE]
        val lofi = s[FxParam.LOFI]
        val radio = s[FxParam.RADIO] > 0.5f
        val mono = s[FxParam.MONO] > 0.5f
        val gain = 10f.pow((12f * s[FxParam.LOUDNESS] + if (s.allLoud) 9f else 0f) / 20f)
        val feedback = if (hall > 0f) 0.72f + 0.16f * hall else 0.7f
        val wet = maxOf(reverb, hall) * 0.22f
        val levels = 1f / (1f + wet)
        // Headroom for boosted bass, so the limiter has less to do.
        val headroom = 10f.pow((-4f * s[FxParam.BASS] - if (front) 2f else 0f) / 20f)

        while (inputBuffer.remaining() >= 4) {
            var l = inputBuffer.short / 32768f
            var r = inputBuffer.short / 32768f

            if (karaoke > 0.01f) {
                val mid = (l + r) * 0.5f
                val cut = (mid - karaokeBass.run(mid, 0)) * karaoke
                l -= cut; r -= cut
            }
            for (f in eq) if (f.active) { l = f.run(l, 0); r = f.run(r, 1) }
            if (bass.active) { l = bass.run(l, 0); r = bass.run(r, 1) }
            if (treble.active) { l = treble.run(l, 0); r = treble.run(r, 1) }
            if (lofiLow.active) {
                l = lofiHigh.run(lofiLow.run(l, 0), 0)
                r = lofiHigh.run(lofiLow.run(r, 1), 1)
                val steps = 2048f - 1900f * lofi
                l = (l * steps).toInt() / steps
                r = (r * steps).toInt() / steps
            }
            if (water.active) { l = water.run(l, 0); r = water.run(r, 1) }
            if (radio) {
                val m = radioHigh.run(radioLow.run((l + r) * 0.5f, 0), 0) * 1.4f
                l = m; r = m
            }
            if (wide > 0.01f || sur > 0.01f) {
                val m = (l + r) * 0.5f
                val side = (l - r) * 0.5f * (1f + 1.5f * wide + 0.5f * sur)
                l = m + side; r = m - side
            }
            if (sur > 0.01f) {
                val dl = surround[0].run(l - r * 0.5f)
                val dr = surround[1].run(r - l * 0.5f)
                l = (l + dr * 0.45f * sur) / (1f + 0.2f * sur)
                r = (r + dl * 0.45f * sur) / (1f + 0.2f * sur)
            }
            if (echoAmt > 0.01f) {
                l += echo[0].run(l, 0.4f) * echoAmt * 0.6f
                r += echo[1].run(r, 0.4f) * echoAmt * 0.6f
            }
            if (wet > 0.002f) {
                var wl = 0f; var wr = 0f
                for (c in combs[0]) wl += c.run(l * 0.5f, feedback)
                for (c in combs[1]) wr += c.run(r * 0.5f, feedback)
                l = (l + wl * wet) * levels
                r = (r + wr * wet) * levels
            }
            if (mono) { val m = (l + r) * 0.5f; l = m; r = m }

            if (front) {
                l = fbMud.run(fbPunch.run(fbShelf.run(fbRumble.run(l, 0), 0), 0), 0)
                r = fbMud.run(fbPunch.run(fbShelf.run(fbRumble.run(r, 1), 1), 1), 1)
                // Small speakers cannot play 40-100 Hz. Its overtones make
                // the ear hear that bass without driving the speaker harder.
                val low = fbSource.run((l + r) * 0.5f, 0)
                val overtone = fbHarmonicHigh.run(fbHarmonicLow.run(abs(low), 0), 0) * 0.6f
                l += overtone; r += overtone
                l = fbAir.run(l, 0); r = fbAir.run(r, 1)
                // The bass is held on its own, so a big beat stays tight and
                // does not pull the voice down with it.
                val lowL = fbSplit1.run(l, 0)
                val lowR = fbSplit2.run(r, 1)
                val bassPeak = maxOf(abs(lowL), abs(lowR))
                val bassNeeded = if (bassPeak > BASS_CEILING) BASS_CEILING / bassPeak else 1f
                bassGain = if (bassNeeded < bassGain) bassNeeded else bassGain + (bassNeeded - bassGain) * bassRelease
                l -= lowL * (1f - bassGain)
                r -= lowR * (1f - bassGain)
                if (AudioFx.onPhoneSpeaker) {
                    l = fbTop.run(l, 0)
                    r = fbClarity.run(fbBottom.run(r, 1), 1)
                }
            }
            l *= gain * headroom
            r *= gain * headroom

            // Turns the level down at a peak and lets it back slowly. The wave
            // keeps its shape, so heavy bass does not crackle.
            val peak = maxOf(abs(l), abs(r))
            val needed = if (peak > CEILING) CEILING / peak else 1f
            limiterGain = if (needed < limiterGain) needed else limiterGain + (needed - limiterGain) * limiterRelease

            output.putShort(toPcm(l * limiterGain))
            output.putShort(toPcm(r * limiterGain))
        }
        output.flip()
    }

    private fun toPcm(v: Float): Short = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    private companion object {
        const val PEAK = 0
        const val LOW_SHELF = 1
        const val HIGH_SHELF = 2
        const val LOW_PASS = 3
        const val HIGH_PASS = 4
        const val CEILING = 0.97f
        const val BASS_CEILING = 0.6f
        val NEUTRAL = AudioFx.Snapshot(false, true, false, emptyMap(), FloatArray(10), false)
    }
}

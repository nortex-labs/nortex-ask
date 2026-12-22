package app.nortex.ask

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

enum class Feedback { SoundAndVibration, Vibration, None }

/** Свои сигналы вместо писка Google: звук автора и мягкая вибрация. */
class Cues(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    /** Возвращает, сколько миллисекунд сигнал будет слышен: свой же микрофон не должен принять его за голос. */
    fun listening(mode: Feedback): Long {
        if (mode != Feedback.None) vibrate(strong = true)
        if (mode != Feedback.SoundAndVibration || audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || !play("listen.wav")) return 0
        return LISTEN_MS
    }

    fun answered(mode: Feedback) {
        if (mode != Feedback.None) vibrate(strong = false)
        if (mode == Feedback.SoundAndVibration && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) play("answer.wav")
    }

    private fun vibrate(strong: Boolean) {
        if (!vibrator.hasVibrator()) return
        val ready = if (strong) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && vibrator.areEffectsSupported(ready)[0] == Vibrator.VIBRATION_EFFECT_SUPPORT_YES ->
                VibrationEffect.createPredefined(ready)
            vibrator.hasAmplitudeControl() -> VibrationEffect.createOneShot(if (strong) 22 else 14, if (strong) 90 else 55)
            else -> VibrationEffect.createOneShot(if (strong) 18 else 10, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        runCatching { vibrator.vibrate(effect) }
    }

    /** Звуки автора нельзя раздавать отдельными файлами, поэтому в открытом коде их нет. Без них остаётся вибрация. */
    private val sounds = context.assets.list("").orEmpty().toSet()

    /** Отдельный поток: подготовка звука не должна задерживать запись голоса. false: такого звука в сборке нет. */
    private fun play(sound: String): Boolean {
        if (sound !in sounds) return false
        thread(name = "cue") {
            runCatching {
                val pcm = samples(context.assets.open(sound).use { it.readBytes() })
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    Thread.sleep(pcm.size * 1000L / RATE + 300)
                } finally {
                    track.release()
                }
            }
        }
        return true
    }

    companion object {
        /** Оба файла: 48 кГц, моно, 16 бит. */
        private const val RATE = 48_000

        /** Сам звук 620 мс, остальное на задержку динамика. */
        private const val LISTEN_MS = 800L

        /** Звук из WAV-файла без заголовка и подписей. */
        fun samples(wav: ByteArray): ShortArray {
            val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            var at = 12
            while (String(wav, at, 4, Charsets.US_ASCII) != "data") at += 8 + b.getInt(at + 4).let { it + it % 2 }
            b.position(at + 8)
            return ShortArray(b.getInt(at + 4) / 2).also { b.asShortBuffer().get(it) }
        }
    }
}

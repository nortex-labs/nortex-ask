package app.nortex.ask

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.log10

/** Отличает голос от тишины по громкости и сам подстраивается под шум вокруг. */
class VoiceMeter {
    private val recent = ArrayDeque<Float>()
    private var streak = 0

    /** Громкость для волны на карточке, 0..1. */
    var level = 0f
        private set

    /** Подаётся громкость каждых [Mic.CHUNK_MS] мс. Щелчок короче трёх кусков голосом не считается. */
    fun voiced(db: Float): Boolean {
        recent.addLast(db)
        if (recent.size > WINDOW) recent.removeFirst()
        val noise = recent.sorted()[recent.size / 8].coerceIn(-60f, -38f)
        level = ((db - noise - 4f) / 32f).coerceIn(0f, 1f)
        streak = if (db > noise + 9f) streak + 1 else 0
        return streak >= 3
    }

    companion object {
        private const val WINDOW = 75

        /** Громкость куска 16-битного звука в децибелах, 0 — самый громкий. */
        fun db(pcm: ByteArray, size: Int): Float {
            var sum = 0.0
            for (i in 0 until size - 1 step 2) {
                val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)) / 32768.0
                sum += s * s
            }
            return (10 * log10(sum / (size / 2).coerceAtLeast(1) + 1e-9)).toFloat()
        }
    }
}

/**
 * Своя запись: 16 кГц, моно, 16 бит. Всё сказанное лежит в памяти до конца вопроса,
 * поэтому службу распознавания можно сменить, не теряя слов.
 */
class Mic(private val listener: Listener) {
    /** Вызывается из потока записи. */
    interface Listener {
        fun onStart()
        fun onLevel(level: Float)
        fun onBroken()
    }

    private val meter = VoiceMeter()
    private var data = ByteArray(BYTES_PER_MS * 15_000)

    @Volatile var size = 0
        private set

    /** Когда последний раз слышали голос, по часам elapsedRealtime. 0 — ещё не слышали. */
    @Volatile var voiceAt = 0L
        private set

    @Volatile var voicedMs = 0
        private set

    @Volatile private var on = true
    @Volatile private var ignoreUntil = 0L

    /** Свой сигнал «слушаю» громкий и долгий, как слово. В запись он попадёт, но голосом его не считаем. */
    fun ignore(ms: Long) { ignoreUntil = SystemClock.elapsedRealtime() + ms }

    fun start() {
        thread(name = "mic") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val rec = open()
            try {
                if (rec == null) { if (on) listener.onBroken(); return@thread }
                val chunk = ByteArray(CHUNK_MS * BYTES_PER_MS)
                var first = true
                while (on) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n <= 0) { if (on) listener.onBroken(); break }
                    append(chunk, n)
                    if (first) { first = false; listener.onStart() }
                    if (SystemClock.elapsedRealtime() < ignoreUntil) continue
                    if (meter.voiced(VoiceMeter.db(chunk, n))) { voiceAt = SystemClock.elapsedRealtime(); voicedMs += CHUNK_MS }
                    listener.onLevel(meter.level)
                }
            } finally {
                rec?.run { runCatching { stop() }; release() }
            }
        }
    }

    fun stop() { on = false }

    @SuppressLint("MissingPermission") // Разрешение проверяет AskActivity до начала записи.
    private fun open(): AudioRecord? = runCatching {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE)
        )
        runCatching {
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        }.onFailure { rec.release() }.getOrThrow()
        rec
    }.getOrNull()

    @Synchronized
    private fun append(chunk: ByteArray, n: Int) {
        if (size + n > data.size) data = data.copyOf(data.size * 2)
        chunk.copyInto(data, size, 0, n)
        size += n
    }

    /** Копирует записанное начиная с [from], возвращает сколько байт. */
    @Synchronized
    fun read(from: Int, into: ByteArray): Int {
        val n = minOf(into.size, size - from).coerceAtLeast(0)
        data.copyInto(into, 0, from, from + n)
        return n
    }

    @Synchronized
    fun wav(): ByteArray = wavHeader(size) + data.copyOf(size)

    companion object {
        const val RATE = 16_000
        const val BYTES_PER_MS = RATE * 2 / 1000
        const val CHUNK_MS = 40

        fun wavHeader(bytes: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes).array()
    }
}

/** Передаёт запись службе распознавания с места [from] и дальше по мере того, как человек говорит. */
class Feed(private val mic: Mic, private val from: Int) {
    private val pipe = ParcelFileDescriptor.createPipe()

    /** Этот конец получает служба. Закрывать его до [close] нельзя: система передаёт его не сразу. */
    val input: ParcelFileDescriptor get() = pipe[0]

    /** Сколько байт служба прочитала. Остаётся 0, если чужой звук она не поддерживает. */
    @Volatile var taken = 0
        private set

    @Volatile private var ending = false
    @Volatile private var closed = false

    fun start() {
        thread(name = "feed") {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    val rest = FileInputStream(input.fileDescriptor)
                    val chunk = ByteArray(Mic.CHUNK_MS * Mic.BYTES_PER_MS)
                    var sent = 0
                    while (!closed) {
                        val unread = rest.available()
                        taken = sent - unread
                        // Полную трубу не дожимаем, иначе поток зависнет вместе со службой.
                        val n = if (unread > MAX_UNREAD) 0 else mic.read(from + sent, chunk)
                        if (n > 0) { out.write(chunk, 0, n); sent += n }
                        else if (ending && unread <= MAX_UNREAD) break
                        else Thread.sleep(15)
                    }
                }
            }
        }
    }

    /** Место в записи, до которого дослушала служба. */
    val position get() = from + taken

    /** Отдать остаток и сообщить службе, что звук кончился. */
    fun end() { ending = true }

    fun close() {
        closed = true
        runCatching { input.close() }
    }

    private companion object {
        const val MAX_UNREAD = 32_000
    }
}

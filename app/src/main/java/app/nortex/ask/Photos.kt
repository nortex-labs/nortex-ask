package app.nortex.ask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Фото к вопросу. Уменьшается в фоне: показать и отправить можно, когда [file] готов. */
class Shot(file: File? = null) {
    /** Обведено на экране: карточка подсвечивает это место, пока вопрос не задан. */
    var piece by mutableStateOf<Piece?>(null)
    var file by mutableStateOf(file)
        private set
    private val done = CompletableDeferred<File?>().also { if (file != null) it.complete(file) }

    fun ready(f: File?) {
        file = f
        done.complete(f)
    }

    suspend fun await(): File? = done.await()
}

/** Фото лежат рядом с историей и живут столько же, сколько разговор. */
class Photos(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "photos")
    private val temp = File(context.cacheDir, "photos")

    /** Сюда системная камера кладёт полный снимок. Как только уменьшим, он не нужен. */
    private val raw = File(temp, "raw.jpg")

    /** Место для нового снимка. Доступ к нему камера получает только на этот раз. */
    fun target(): Uri {
        temp.mkdirs()
        raw.delete()
        return FileProvider.getUriForFile(context, "${context.packageName}.photos", raw)
    }

    /** Часть камер говорит «отменено», хотя снимок сделан, поэтому смотрим на сам файл. */
    val taken get() = raw.length() > 0
    val rawUri: Uri get() = Uri.fromFile(raw)

    /** Уменьшает до [SIDE] и ставит прямо. Так фото уходит быстро, а мелкий текст ещё читается. */
    suspend fun shrink(source: Uri): File = withContext(Dispatchers.IO) {
        fun <T> read(f: (java.io.InputStream) -> T): T = (context.contentResolver.openInputStream(source) ?: throw IOException("Нет файла")).use(f)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read { BitmapFactory.decodeStream(it, null, size) }
        val long = maxOf(size.outWidth, size.outHeight)
        if (long <= 0) throw IOException("Не фото")
        val options = BitmapFactory.Options().apply { inSampleSize = generateSequence(1) { it * 2 }.takeWhile { long / it >= SIDE }.lastOrNull() ?: 1 }
        val big = read { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Не фото")
        val turn = runCatching { read { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
        val scale = minOf(1f, SIDE.toFloat() / maxOf(big.width, big.height))
        val m = Matrix().apply {
            postScale(scale, scale)
            when (turn) { 2, 4, 5, 7 -> postScale(if (turn == 4) 1f else -1f, if (turn == 4) -1f else 1f) }
            postRotate(when (turn) { 3 -> 180f; 6, 7 -> 90f; 5, 8 -> 270f; else -> 0f })
        }
        val upright = Bitmap.createBitmap(big, 0, 0, big.width, big.height, m, true)
        // У картинок бывает прозрачный фон, в JPEG он стал бы чёрным.
        val flat = if (!upright.hasAlpha()) upright else Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).run { drawColor(Color.WHITE); drawBitmap(upright, 0f, 0f, Paint()) }
        }
        write(flat, 82).also { raw.delete() }
    }

    /** Обведённый кусок экрана. Сжимаем слабее, чем снимок камеры: буквы на экране мелкие и чёткие. */
    suspend fun keep(piece: Bitmap): File = withContext(Dispatchers.IO) {
        val scale = minOf(1f, SIDE.toFloat() / maxOf(piece.width, piece.height))
        write(if (scale == 1f) piece else Bitmap.createScaledBitmap(piece, (piece.width * scale).toInt().coerceAtLeast(1), (piece.height * scale).toInt().coerceAtLeast(1), true), 92)
    }

    private fun write(b: Bitmap, quality: Int): File {
        dir.mkdirs()
        val out = File(dir, "${System.currentTimeMillis()}.jpg")
        out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        return out
    }

    /** Стирает всё, кроме [keep]. Только что снятое не трогаем: камера могла вернуть его в этот момент. */
    fun sweep(keep: Set<String>, now: Long) {
        listOf(dir, temp).flatMap { it.listFiles().orEmpty().toList() }.forEach { if (it.path !in keep && now - it.lastModified() > Talk.KEEP_MS) it.delete() }
    }

    fun delete(path: String) {
        val f = File(path)
        if (f.parentFile == dir) f.delete()
    }

    fun wipe() {
        dir.deleteRecursively()
        temp.deleteRecursively()
    }

    companion object {
        private const val SIDE = 1600

        suspend fun encode(path: String): String? = withContext(Dispatchers.IO) {
            runCatching { Base64.encodeToString(File(path).readBytes(), Base64.NO_WRAP) }.getOrNull()
        }
    }
}

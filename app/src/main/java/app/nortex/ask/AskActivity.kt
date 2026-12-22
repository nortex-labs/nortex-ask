package app.nortex.ask

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/** Карточка поверх текущего приложения: открывается из шторки, жестом помощника или из Nortex Ask. */
class AskActivity : ComponentActivity(), Card {
    private val vm get() = (application as App).ask

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.listen() else vm.micDenied()
    }

    private val shoot = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok || vm.photos.taken) attach(vm.photos.rawUri)
    }
    private val choose = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::attach) }

    /** Микрофон открываем, когда карточка снова на экране. */
    private var micSoon = false
    /** Вопрос уже начали печатать: микрофон после фото не нужен. */
    private var typing = false

    private fun attach(photo: Uri) {
        vm.attach(photo)
        micSoon = !vm.keyboardFirst && !typing
    }

    private fun camera() {
        try {
            shoot.launch(vm.photos.target())
        } catch (_: ActivityNotFoundException) {
            vm.noCamera()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        underBars()
        // Слушать начинаем до отрисовки: первые слова не теряются.
        if (state == null) begin(intent) else if (state.getBoolean(TALKING)) vm.restore()
        setContent {
            NortexTheme {
                AskSheet(vm, onMic = ::mic, onPaste = ::pasted, onCamera = { typing = it; camera() }, onGallery = { typing = it; choose.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, onClose = ::close, onPage = { page ->
                    startActivity(MainActivity.open(this, page))
                    close()
                })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Вызвали в тот самый миг, когда карточка закрывалась: эту уже не вернуть, открываем новую.
        if (isFinishing) startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else begin(intent)
    }

    private fun begin(intent: Intent) {
        vm.open()
        if (vm.dropped()) return finish()
        vm.warmUp()
        if (!vm.hasKey) {
            // Читать историю можно и без ключа.
            intent.getStringExtra(TALK)?.let(vm::openTalk)
            return
        }
        // Выделили в другом приложении или нажали там «Поделиться».
        when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            else -> null
        }?.let { vm.quote(it.toString()) }
        val typed = if (BuildConfig.DEBUG) intent.getStringExtra("question") else null
        when {
            typed != null -> { vm.shown(this); vm.ask(typed) }
            // Быстрые действия на значке приложения.
            intent.getStringExtra(QUICK) == VOICE -> mic()
            intent.getStringExtra(QUICK) == PHOTO -> camera()
            intent.hasExtra(TALK) -> vm.openTalk(intent.getStringExtra(TALK).orEmpty())
            // Устарел, пока человек смотрел на главный экран: открываемся как обычно.
            intent.getBooleanExtra("resume", false) && vm.past != null -> vm.resumePast()
            // Вернули набранный вопрос: человек продолжит его, а не заговорит.
            vm.unsent.isNotEmpty() && !vm.held -> {}
            vm.held || !vm.keyboardFirst -> mic()
        }
    }

    private fun mic() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.listen() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    /**
     * Есть скопированный текст: предложим спросить про него. Телеграм и заметки Xiaomi своего меню нам не открывают, а копировать дают все.
     * Смотрим только, что за вид у скопированного. Сам текст читаем, когда человек нажал. Без окна впереди Android не показывает и этого.
     */
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (!focused) return
        val clip = getSystemService(ClipboardManager::class.java).primaryClipDescription
        vm.copied(clip == null || clip.hasMimeType("text/*") && clip.label != OWN_CLIP && clip.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) != true)
    }

    private fun pasted() {
        val text = runCatching { getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this) }.getOrNull()
        vm.takeCopied(text?.toString().orEmpty())
    }

    /** Система может остановить закрытый экран с опозданием, а микрофон нужно отпустить сразу. */
    override fun close() {
        vm.hidden(this)
        finish()
    }

    override fun go(intent: Intent, stay: Boolean): Boolean {
        val gone = runCatching { startActivity(intent) }.isSuccess
        if (gone && !stay) close()
        return gone
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean(TALKING, vm.turns.isNotEmpty())
    }

    override fun onResume() {
        super.onResume()
        if (micSoon) mic()
        micSoon = false
    }

    override fun onStart() {
        super.onStart()
        vm.shown(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) vm.hidden(this)
    }

    companion object {
        /** Так подписано всё, что копируем мы сами. */
        const val OWN_CLIP = "Nortex Ask"
        private const val TALKING = "talking"
        private const val TALK = "talk"
        private const val QUICK = "quick"
        const val VOICE = "voice"
        const val PHOTO = "photo"

        /** Карточка сразу с микрофоном или с камерой. */
        fun quick(context: Context, how: String): Intent = Intent(context, AskActivity::class.java).putExtra(QUICK, how).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Открыть разговор из истории. */
        fun talk(context: Context, id: String): Intent = Intent(context, AskActivity::class.java).putExtra(TALK, id)
    }
}

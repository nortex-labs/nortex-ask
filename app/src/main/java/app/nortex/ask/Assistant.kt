package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Nortex Ask как помощник по умолчанию. Только помощнику Android отдаёт снимок экрана, не спрашивая каждый раз.
 * Снимок делаем, когда человек начал обводить место на экране, и больше никогда: на вызов карточки экран не читаем.
 * Включено с Android 12 (values-v31): до него выбор помощника подменил бы распознавание речи во всём телефоне.
 */

class AssistantService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        runCatching { setDisabledShowContext(EVERYTHING) }
        live = this
    }

    override fun onShutdown() {
        if (live === this) live = null
        super.onShutdown()
    }

    override fun onDestroy() {
        if (live === this) live = null
        super.onDestroy()
    }

    companion object {
        /** Этот Android умеет отдавать экран помощнику. */
        val possible = Build.VERSION.SDK_INT >= 31
        private var live by mutableStateOf<AssistantService?>(null)
        /** Нас выбрали помощником, и система уже подключилась. */
        val ready get() = live != null

        internal const val SHOOT = "shoot"
        private const val EVERYTHING = VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        private var waiting: CompletableDeferred<Bitmap?>? = null

        internal fun shot(b: Bitmap?) { waiting?.complete(b) }

        /** Снимок всего экрана вместе с тем, что рисуем мы сами. null: не вышло или в настройках телефона это запрещено. */
        suspend fun shoot(): Bitmap? {
            val service = live ?: return null
            val shot = CompletableDeferred<Bitmap?>()
            waiting = shot
            return try {
                // Один снимок без «содержимого экрана» Android не отдаёт. Содержимое не берём: onHandleAssist не описан.
                service.setDisabledShowContext(0)
                service.showSession(Bundle().apply { putBoolean(SHOOT, true) }, EVERYTHING)
                withTimeoutOrNull(2_500) { shot.await() }
            } catch (_: RuntimeException) {
                // Помощника сменили в эту самую секунду.
                null
            } finally {
                if (waiting === shot) waiting = null
                runCatching { service.setDisabledShowContext(EVERYTHING) }
            }
        }
    }
}

class AssistantSessions : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistantSession(this)
}

/** Своего окна у неё нет: система вызвала помощника — открываем обычную карточку, просили снимок — забираем его. */
private class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private var shooting = false

    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        shooting = args?.getBoolean(AssistantService.SHOOT) == true
        if (shooting) return
        context.startActivity(AskActivity.open(context))
        hide()
    }

    /** [screenshot] = null: в настройках телефона снимок экрана помощнику запрещён или приложение не даёт себя снимать. */
    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (!shooting) return
        shooting = false
        AssistantService.shot(screenshot)
        hide()
    }
}

/** Без такой службы Android не признаёт помощника. Сама она не нужна: карточка слушает через Google или Gemini. */
class AssistantEars : RecognitionService() {
    override fun onStartListening(intent: Intent?, listener: Callback?) { runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) } }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}

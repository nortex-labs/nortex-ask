package app.nortex.ask

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlin.concurrent.thread

/** Экраны приложения. Кнопка «Назад» ведёт на [parent], с первого экрана закрывает приложение. */
enum class Screen(val parent: Screen? = null) {
    Home, Setup, History(Home), Settings(Home), Keys(Settings), Call(Settings), Voice(Settings), Answer(Settings), View(Settings), Data(Settings), Update(Settings), Report(Settings),
    /** Те же ключи, но сразу на запасной нейросети. */
    Spare(Settings),
    /** «Вызов», но сразу на выборе помощника. */
    Helper(Settings);

    val depth: Int get() = parent?.let { it.depth + 1 } ?: 0
}

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf(Screen.Home)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        underBars()
        thread { Shortcuts.put(applicationContext) }
        screen = savedInstanceState?.getString(SCREEN)?.let(Screen::valueOf) ?: wanted(intent)
        setContent {
            NortexTheme {
                val saved = rememberSaveableStateHolder()
                BackHandler(screen.parent != null) { screen.parent?.let { screen = it } }
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                    AnimatedContent(
                        screen, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), label = "screen",
                        transitionSpec = {
                            val side = if (targetState.depth >= initialState.depth) 1 else -1
                            (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { side * it / 10 }) togetherWith
                                (fadeOut(tween(120)) + slideOutHorizontally(tween(240)) { -side * it / 10 })
                        }
                    ) { s ->
                        // Прокрутка настроек не сбрасывается, когда возвращаешься из раздела.
                        saved.SaveableStateProvider(s) {
                            when (s) {
                                Screen.Home -> HomeScreen(::go)
                                Screen.Setup -> SetupScreen(::go)
                                Screen.History -> HistoryScreen(::go)
                                Screen.Settings -> SettingsScreen(::go)
                                else -> SectionScreen(s, ::go)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun go(to: Screen) { screen = to }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Нажали значок приложения: просто вернулись, например из браузера с ключом. Остаёмся, где были.
        if (intent.action != Intent.ACTION_MAIN) screen = wanted(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SCREEN, screen.name)
    }

    /** Долгое нажатие на кнопку в шторке открывает настройки, карточка просит ключ, а в первый раз идём по шагам. */
    private fun wanted(intent: Intent): Screen = when {
        nortex.prefs.needsSetup -> Screen.Setup
        intent.action == TileService.ACTION_QS_TILE_PREFERENCES -> Screen.Settings
        else -> Screen.entries.find { it.name == intent.getStringExtra(SCREEN) } ?: Screen.Home
    }

    companion object {
        private const val SCREEN = "screen"

        fun open(context: Context, screen: Screen): Intent =
            Intent(context, MainActivity::class.java).putExtra(SCREEN, screen.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

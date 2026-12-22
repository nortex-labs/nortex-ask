package app.nortex.ask

import android.view.View
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private val Light = lightColorScheme(
    primary = Color(0xFF3546D6), onPrimary = Color.White,
    secondary = Color(0xFF5CC8B8), secondaryContainer = Color(0xFFDDE1FB), onSecondaryContainer = Color(0xFF1E2A8F),
    background = Color(0xFFF3F4FB), onBackground = Color(0xFF191B30),
    surface = Color(0xFFFBFBFF), onSurface = Color(0xFF191B30), onSurfaceVariant = Color(0xFF5F6380),
    surfaceContainerHigh = Color(0xFFE9EBF8), outline = Color(0xFFB9BDD6), error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA9B4FF), onPrimary = Color(0xFF151A4A),
    secondary = Color(0xFF3E8F86), secondaryContainer = Color(0xFF363C6E), onSecondaryContainer = Color(0xFFDDE1FB),
    background = Color(0xFF1C1E33), onBackground = Color(0xFFECEDFA),
    surface = Color(0xFF1C1E33), onSurface = Color(0xFFECEDFA), onSurfaceVariant = Color(0xFFA8ACC9),
    surfaceContainerHigh = Color(0xFF2B2E4A), outline = Color(0xFF4C5075), error = Color(0xFFFFB4AB),
)

@OptIn(ExperimentalTextApi::class)
private fun golos(w: FontWeight) =
    Font(R.font.golos, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))

private val Golos = FontFamily(golos(FontWeight.Normal), golos(FontWeight.Medium), golos(FontWeight.SemiBold))

private fun style(size: Int, line: Int, w: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Golos, fontSize = size.sp, lineHeight = line.sp, fontWeight = w)

private val Type = Typography(
    headlineLarge = style(34, 40, FontWeight.SemiBold),
    headlineSmall = style(21, 29, FontWeight.Medium),
    titleMedium = style(17, 24, FontWeight.SemiBold),
    bodyLarge = style(16, 24),
    bodyMedium = style(15, 22),
    bodySmall = style(13, 18),
    labelLarge = style(15, 20, FontWeight.Medium),
    labelMedium = style(13, 18, FontWeight.Medium),
)

/** Цвета волны: на ней стоит главное действие экрана. В тёмной теме сиреневая на такой площади слепит. */
@Immutable
class SeaColors(
    val body: Color, val edge: Color, val back: Color,
    /** Крупный текст и отметки на волне, рядом [deep] для мелкого. */
    val on: Color, val deep: Color,
    /** Круг кнопки. */
    val disc: Color, val onDisc: Color,
    /** Пустые отметки и пунктир на обычном фоне. */
    val ring: Color,
)

private val LightSea = SeaColors(
    body = Color(0xFF3546D6), edge = Color(0xFF3546D6), back = Color(0xFF5CC8B8), on = Color.White, deep = Color(0xFFD9DEFC),
    disc = Color.White, onDisc = Color(0xFF3546D6), ring = Color(0xFF7A7FA0),
)

private val DarkSea = SeaColors(
    body = Color(0xFF3140BE), edge = Color(0xFFA9B4FF), back = Color(0xFF3E8F86), on = Color.White, deep = Color(0xFFD3D9FF),
    disc = Color(0xFFA9B4FF), onDisc = Color(0xFF151A4A), ring = Color(0xFF8A8FB4),
)

private val LocalSea = staticCompositionLocalOf { LightSea }
val MaterialTheme.sea: SeaColors @Composable @ReadOnlyComposable get() = LocalSea.current

/** Тема и размер текста берутся из настроек приложения и меняются сразу. */
@Composable
fun NortexTheme(content: @Composable () -> Unit) {
    val prefs = (LocalContext.current.applicationContext as App).prefs
    val dark = when (prefs.look) {
        Look.System -> isSystemInDarkTheme()
        Look.Light -> false
        Look.Dark -> true
    }
    val window = LocalActivity.current?.window
    // Поворот и смена темы сбрасывают цвет системных значков, поэтому после них ставим его заново.
    DisposableEffect(LocalConfiguration.current, dark) {
        if (window != null) WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !dark
        onDispose {}
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalSea provides if (dark) DarkSea else LightSea,
        LocalDensity provides Density(density.density, density.fontScale * prefs.textSize.scale),
    ) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
    }
}

/** Рисуем под системными полосами. Свою подложку под кнопки Android не кладёт: на волне она была бы белой полосой. */
fun ComponentActivity.underBars() {
    enableEdgeToEdge(navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
    // До Android 9 система сама ставит курсор в первое поле: клавиатура открывалась вместе с карточкой, и микрофон выключался.
    if (Build.VERSION.SDK_INT < 28) findViewById<View>(android.R.id.content).run { isFocusable = true; isFocusableInTouchMode = true; requestFocus() }
}

/** Цвет системных кнопок внизу: на волне они светлые, на обычном фоне по теме. */
@Composable
fun NavBarOn(sea: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val light = !sea && MaterialTheme.colorScheme.background.luminance() > 0.5f
    DisposableEffect(LocalConfiguration.current, light) {
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = light
        onDispose {}
    }
}

/** Высота строк как в макете: без этого Android срезает воздух над первой строкой и под последней. */
val TextStyle.full get() = copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

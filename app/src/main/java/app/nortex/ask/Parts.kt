package app.nortex.ask

import android.view.View
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Поля экранов настроек. */
val Edge = 24.dp
private val ButtonShape = RoundedCornerShape(14.dp)

/** Круг с галочкой: готово. Пустой круг: не сделано. [optional]: пунктир, по желанию. На волне [onSea] цвета другие. */
@Composable
fun Mark(done: Boolean, modifier: Modifier = Modifier, onSea: Boolean = false, optional: Boolean = false) {
    val sea = MaterialTheme.sea
    val fill = if (onSea) sea.on else MaterialTheme.colorScheme.primary
    val tick = if (onSea) sea.body else MaterialTheme.colorScheme.onPrimary
    val ring = if (onSea) sea.deep else sea.ring
    val label = if (done) tr("Готово", "Done") else if (optional) tr("По желанию", "Optional") else tr("Не сделано", "Not done")
    Canvas(modifier.size(20.dp).semantics { contentDescription = label }) {
        val u = size.width / 20f
        if (done) {
            drawCircle(fill)
            val path = Path().apply { moveTo(5.8f * u, 10.3f * u); lineTo(8.7f * u, 13.2f * u); lineTo(14.2f * u, 7.2f * u) }
            drawPath(path, tick, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        } else {
            val dots = if (optional) PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.04f * u)) else null
            drawCircle(ring, 9f * u, Offset(10f * u, 10f * u), style = Stroke(2f * u, cap = StrokeCap.Round, pathEffect = dots))
        }
    }
}

/** Спокойная кнопка второго плана. */
@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier.heightIn(min = 48.dp).clip(ButtonShape).background(c.secondaryContainer)
            .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = c.onSecondaryContainer, modifier = Modifier.alpha(if (enabled) 1f else 0.6f)) }
}

/** Действие словом. Высота нажатия 48, текст стоит по краю поля: отступ слева не нужен. */
@Composable
fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.heightIn(min = 48.dp).clip(ButtonShape).clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.CenterStart
) { Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }

@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center
) { Icon(painterResource(R.drawable.ic_back), tr("Назад", "Back"), tint = MaterialTheme.colorScheme.onBackground) }

/** Круг на волне. Пустой ([filled] = false): действие ещё недоступно. Сам не нажимается, нажимается вся строка. */
@Composable
fun Disc(@DrawableRes icon: Int, size: Dp, iconSize: Dp, modifier: Modifier = Modifier, filled: Boolean = true) {
    val sea = MaterialTheme.sea
    val look = if (filled) Modifier.background(sea.disc, CircleShape) else Modifier.border(2.dp, sea.on, CircleShape)
    Box(modifier.size(size).then(look), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = if (filled) sea.onDisc else sea.on)
    }
}

/** Главное действие на волне: слово слева, круг справа. */
@Composable
fun SeaAction(
    label: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    disc: Dp = 60.dp, iconSize: Dp = 28.dp, filled: Boolean = true, enabled: Boolean = true,
) = Row(
    modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = Edge, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Text(label, Modifier.weight(1f).padding(end = 16.dp), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.sea.on)
    Disc(icon, disc, iconSize, filled = filled)
}

/** Сказать вслух через TalkBack то, чего на экране словами нет. */
@Suppress("DEPRECATION")
fun View.say(text: String) = announceForAccessibility(text)

/** Поле ввода. [note] — строка под ним: подсказка или ошибка. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    secret: Boolean = false, note: String? = null, error: Boolean = false, onDone: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh)
                .then(if (error) Modifier.border(2.dp, c.error, RoundedCornerShape(28.dp)) else Modifier)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) Text(placeholder, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clearAndSetSemantics {})
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth().semantics { if (value.isEmpty()) contentDescription = placeholder }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onBackground), cursorBrush = SolidColor(c.primary),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    capitalization = if (secret) KeyboardCapitalization.None else KeyboardCapitalization.Words,
                    autoCorrectEnabled = !secret, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() })
            )
        }
        if (note != null) Text(
            note, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
            color = if (error) c.error else c.onSurfaceVariant
        )
    }
}

/**
 * Пока внутри печатают, весь блок виден над клавиатурой, а не одна строка с курсором.
 * [settle]: сколько мс экран перестраивается вместе с клавиатурой. Новая подпись [note] тоже показывается.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboveKeyboard(settle: Int, note: String?, content: @Composable () -> Unit) {
    val view = remember { BringIntoViewRequester() }
    var inside by remember { mutableStateOf(false) }
    val typing = inside && WindowInsets.isImeVisible
    LaunchedEffect(typing, note) {
        if (!typing) return@LaunchedEffect
        delay(settle + 50L)
        view.bringIntoView()
    }
    Column(Modifier.onFocusChanged { inside = it.hasFocus }.bringIntoViewRequester(view)) { content() }
}

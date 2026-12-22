package app.nortex.ask

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Все разговоры по дням. Нажатие открывает разговор на карточке, крестик удаляет, несколько секунд можно вернуть. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(go: (Screen) -> Unit) {
    val context = LocalContext.current
    val app = context.nortex
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var onlyStars by rememberSaveable { mutableStateOf(false) }
    /** Есть ли хоть один отмеченный: без них и переключатель ни к чему. */
    var stars by remember { mutableStateOf(false) }
    /** null: ещё читаем. */
    var found by remember { mutableStateOf<List<History.Entry>?>(null) }
    var total by remember { mutableStateOf(app.history.count()) }
    LaunchedEffect(query, onlyStars, app.history.version.intValue) {
        if (found != null && query.isNotEmpty()) delay(150)
        val (f, all) = withContext(Dispatchers.IO) { app.history.find(query) to app.history.entries() }
        total = all.size
        stars = all.any { it.starred }
        if (!stars) onlyStars = false
        found = if (onlyStars) f.filter { it.starred } else f
    }
    // С TalkBack до кнопки «Вернуть» добираются дольше.
    val undo = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(UNDO_MS, containsText = true, containsControls = true) ?: UNDO_MS

    val typing = WindowInsets.isImeVisible
    val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    NavBarOn(sea = !typing)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, contentWindowInsets = WindowInsets(0),
        bottomBar = { if (!typing) AskBar { go(Screen.Keys) } }
    ) { room ->
        val bottom = (room.calculateBottomPadding() - crestRoom(Swell)).coerceAtLeast(0.dp)
        Box(Modifier.fillMaxSize().semantics { paneTitle = tr("История", "History") }.then(sides).statusBarsPadding().imePadding().padding(bottom = bottom), Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                // Низкий экран: место нужнее списку, чем заголовку.
                val low = LocalWindowInfo.current.containerDpSize.height < 600.dp
                val title: @Composable (Modifier) -> Unit = { m ->
                    Ends(
                        { Text(tr("История", "History"), Modifier.semantics { heading() }, maxLines = 1, softWrap = false, autoSize = TitleSize, style = MaterialTheme.typography.headlineLarge.full) },
                        { if (total > 0) Note(talks(if (query.isBlank() && !onlyStars) total else found?.size ?: 0)) }, m.padding(end = Edge)
                    )
                }
                if (!low) {
                    BackButton({ go(Screen.Home) }, Modifier.padding(start = 12.dp, top = 4.dp))
                    title(Modifier.padding(start = Edge))
                } else if (!typing) Row(Modifier.padding(start = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton({ go(Screen.Home) })
                    title(Modifier.padding(start = 8.dp))
                }
                if (total > 0) Field(query, { query = it }, tr("Найти в разговорах", "Search chats"), Modifier.padding(horizontal = Edge, vertical = 12.dp), onDone = { focus.clearFocus() })
                if (stars) Row(Modifier.padding(start = Edge, end = Edge, bottom = 4.dp).selectableGroup(), Arrangement.spacedBy(8.dp)) {
                    Tab(tr("Все", "All"), !onlyStars) { onlyStars = false }
                    Tab(tr("Избранное", "Favorites"), onlyStars) { onlyStars = true }
                }
                val list = found
                when {
                    list == null -> {}
                    total == 0 -> Note(
                        if (app.prefs.keep == Keep.Never) tr("История выключена. Включить её можно в настройках, раздел «Данные»", "History is off. You can turn it on in settings, under “Data”") else tr("Здесь появятся твои вопросы и ответы", "Your questions and answers will appear here"),
                        Modifier.padding(horizontal = Edge, vertical = 16.dp)
                    )
                    list.isEmpty() -> Note(tr("Ничего не нашёл. Попробуй другое слово", "Nothing found. Try another word"), Modifier.padding(horizontal = Edge, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    else -> LazyColumn(contentPadding = PaddingValues(bottom = crestRoom(Swell) + 24.dp)) {
                        val zone = ZoneId.systemDefault()
                        val today = LocalDate.now(zone)
                        list.groupBy { Instant.ofEpochMilli(it.askedAt).atZone(zone).toLocalDate() }.forEach { (day, talks) ->
                            item(day.toString()) { Text(dayName(day, today), Modifier.padding(start = Edge, end = Edge, top = 16.dp, bottom = 4.dp).semantics { heading() }, MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge.full) }
                            items(talks, { it.id }) { e -> TalkRow(e, Modifier.animateItem(), { app.ask.star(e.id, !e.starred) }, { app.ask.remove(e.id, undo) }) { focus.clearFocus(); context.startActivity(AskActivity.talk(context, e.id)) } }
                        }
                        if (query.isEmpty() && !onlyStars) item("all") {
                            Row(Modifier.padding(start = Edge, end = Edge, top = 24.dp), Arrangement.spacedBy(20.dp)) {
                                Confirm(tr("Удалить все разговоры", "Delete all chats"), if (stars) tr("Да, вместе с избранными", "Yes, favorites too") else tr("Да, удалить навсегда", "Yes, delete forever"), app.ask::removeAll)
                            }
                        }
                    }
                }
            }
            app.ask.removed?.let {
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = crestRoom(Swell) + 8.dp).widthIn(max = 568.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 18.dp).heightIn(min = 52.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically
                ) {
                    Text(tr("Разговор удалён", "Chat deleted"), Modifier.weight(1f), MaterialTheme.colorScheme.onSecondaryContainer)
                    LinkButton(tr("Вернуть", "Undo"), app.ask::putBack)
                }
            }
        }
    }
}

@Composable
private fun Tab(name: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        .selectable(on, role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp), Alignment.Center
) { Text(name, color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge) }

@Composable
private fun TalkRow(e: History.Entry, modifier: Modifier, onStar: () -> Unit, onRemove: () -> Unit, onOpen: () -> Unit) = Row(
    modifier.fillMaxWidth().clickable(onClickLabel = tr("Открыть разговор", "Open chat"), role = Role.Button, onClick = onOpen).padding(start = Edge, end = 12.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    val c = MaterialTheme.colorScheme
    e.photos.firstOrNull()?.let {
        AsyncImage(File(it), tr("Твоё фото", "Your photo"), Modifier.padding(end = 14.dp).size(48.dp).clip(RoundedCornerShape(12.dp)).background(c.surfaceContainerHigh), contentScale = ContentScale.Crop)
    }
    Column(Modifier.weight(1f)) {
        Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge.full)
        Text(e.answer, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium.full)
    }
    StarIcon(e.starred, ": ${e.title}", onStar)
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove), Alignment.Center) {
        Icon(painterResource(R.drawable.ic_close), tr("Удалить разговор: ${e.title}", "Delete chat: ${e.title}"), Modifier.size(20.dp), tint = c.onSurfaceVariant)
    }
}

private const val UNDO_MS = 6_000L

private fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
    today -> tr("Сегодня", "Today")
    today.minusDays(1) -> tr("Вчера", "Yesterday")
    else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "d MMMM" else "d MMMM yyyy", Lang.locale))
}

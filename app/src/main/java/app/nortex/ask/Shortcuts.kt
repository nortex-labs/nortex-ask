package app.nortex.ask

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** Долгое нажатие на значок приложения: спросить голосом, вопрос по фото, история. */
object Shortcuts {
    /** Задаём из кода, а не файлом: у проверочных сборок другое имя пакета, и в файле его не подставить. */
    fun put(context: Context) {
        fun item(id: String, label: String, @DrawableRes icon: Int, open: Intent) =
            ShortcutInfoCompat.Builder(context, id).setShortLabel(label).setIcon(IconCompat.createWithResource(context, icon))
                .setIntent(open.setAction(Intent.ACTION_VIEW)).build()
        // На некоторых телефонах значок их не поддерживает: тогда их просто не будет.
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(
                context, listOf(
                    item("voice", tr("Спросить голосом", "Ask by voice"), R.drawable.ic_quick_mic, AskActivity.quick(context, AskActivity.VOICE)),
                    item("photo", tr("Вопрос по фото", "Ask about a photo"), R.drawable.ic_quick_camera, AskActivity.quick(context, AskActivity.PHOTO)),
                    item("history", tr("История", "History"), R.drawable.ic_quick_history, MainActivity.open(context, Screen.History)),
                )
            )
        }
    }
}

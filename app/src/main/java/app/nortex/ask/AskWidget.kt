package app.nortex.ask

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.annotation.IdRes

/** Строка на рабочем столе. Сама ничего не обновляет и батарею не тратит: только открывает карточку. */
class AskWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = manager.updateAppWidget(ids, views(context))

    companion object {
        private fun me(context: Context) = ComponentName(context, AskWidget::class.java)

        fun placed(context: Context) = runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(me(context)).isNotEmpty() }.getOrDefault(false)

        /** Система сама спросит, поставить ли виджет. false: этот рабочий стол так не умеет. */
        fun offer(context: Context) = runCatching {
            AppWidgetManager.getInstance(context).run { isRequestPinAppWidgetSupported && requestPinAppWidget(me(context), null, null) }
        }.getOrDefault(false)

        /** Сменился язык приложения. */
        fun refresh(context: Context) { runCatching { if (placed(context)) AppWidgetManager.getInstance(context).updateAppWidget(me(context), views(context)) } }

        private fun views(context: Context) = RemoteViews(context.packageName, R.layout.widget).apply {
            fun tap(@IdRes id: Int, code: Int, how: String) = setOnClickPendingIntent(
                id, PendingIntent.getActivity(context, code, AskActivity.quick(context, how).setAction(Intent.ACTION_VIEW), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
            tap(R.id.type, 1, AskActivity.TYPE)
            tap(R.id.photo, 2, AskActivity.PHOTO)
            tap(R.id.voice, 3, AskActivity.VOICE)
            setTextViewText(R.id.type, tr("Спросить", "Ask"))
            setContentDescription(R.id.photo, tr("Вопрос по фото", "Ask about a photo"))
            setContentDescription(R.id.voice, tr("Спросить голосом", "Ask by voice"))
        }
    }
}

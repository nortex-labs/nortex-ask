package app.nortex.ask

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Кнопка в шторке. Живёт только в момент нажатия, в фоне ничего не делает. */
class AskTileService : TileService() {
    private val prefs get() = (application as App).prefs

    override fun onTileAdded() { prefs.tileAdded = true }
    override fun onTileRemoved() { prefs.tileAdded = false }

    override fun onStartListening() {
        // Сюда попадаем, только если кнопка уже в шторке.
        if (!prefs.tileAdded) prefs.tileAdded = true
        qsTile?.run {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::open) else open()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val intent = Intent(this, AskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

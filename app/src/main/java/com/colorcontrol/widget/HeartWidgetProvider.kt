package com.colorcontrol.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.Toast
import com.colorcontrol.R
import com.colorcontrol.data.SettingsStore

/**
 * Виджет 1x1: сердечко = лайк текущей обои главного экрана.
 * Тап — переключить лайк. Обновляется по broadcast ACTION_REFRESH
 * (шлётся сервисом после ротации и UI после смены лайков).
 */
class HeartWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TOGGLE -> {
                val store = SettingsStore(context)
                val path = store.lastImage(0)
                if (path == null) {
                    Toast.makeText(
                        context, context.getString(R.string.toast_no_wallpapers),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    store.toggleFavorite(path)
                }
                updateAll(context)
            }
            ACTION_REFRESH -> updateAll(context)
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        updateAll(context)
    }

    private fun updateAll(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        val store = SettingsStore(context)
        val path = store.lastImage(0)
        val liked = path != null && path in store.favorites()
        val res = if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline

        val togglePi = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, HeartWidgetProvider::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val component = android.content.ComponentName(context, HeartWidgetProvider::class.java)
        for (id in mgr.getAppWidgetIds(component)) {
            val views = RemoteViews(context.packageName, R.layout.widget_heart).apply {
                setImageViewResource(R.id.widget_heart, res)
                setOnClickPendingIntent(R.id.widget_root, togglePi)
            }
            mgr.updateAppWidget(id, views)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.colorcontrol.action.WIDGET_TOGGLE_FAV"
        const val ACTION_REFRESH = "com.colorcontrol.action.WIDGET_REFRESH"

        /** Попросить все экземпляры виджета перечитать состояние. */
        fun refresh(context: Context) {
            context.sendBroadcast(
                Intent(context, HeartWidgetProvider::class.java).setAction(ACTION_REFRESH)
            )
        }
    }
}

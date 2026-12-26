package com.podpulse.airpods.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.podpulse.airpods.MainActivity
import com.podpulse.airpods.R
import com.podpulse.airpods.ble.PodStateStore

class PodBatteryWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.podpulse.airpods.ACTION_WIDGET_REFRESH"

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PodBatteryWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val s = PodStateStore.state.value
            val leftDisplay = s.leftBattery ?: s.combinedHfpBattery
            val rightDisplay = s.rightBattery ?: s.combinedHfpBattery
            val views = RemoteViews(context.packageName, R.layout.widget_pod_battery)

            views.setTextViewText(R.id.widget_title, s.deviceName)
            views.setTextViewText(
                R.id.widget_status,
                when {
                    s.bluetoothConnected -> "Connected"
                    s.detected -> "Nearby"
                    else -> "No data"
                }
            )

            views.setTextViewText(
                R.id.widget_left_pct,
                leftDisplay?.let { "$it%${if (s.leftCharging) "⚡" else ""}" } ?: "--"
            )
            views.setProgressBar(R.id.widget_left_bar, 100, leftDisplay ?: 0, false)

            views.setTextViewText(
                R.id.widget_right_pct,
                rightDisplay?.let { "$it%${if (s.rightCharging) "⚡" else ""}" } ?: "--"
            )
            views.setProgressBar(R.id.widget_right_bar, 100, rightDisplay ?: 0, false)

            views.setTextViewText(
                R.id.widget_case_pct,
                s.caseBattery?.let { "$it%${if (s.caseCharging) "⚡" else ""}" } ?: "--"
            )
            views.setProgressBar(R.id.widget_case_bar, 100, s.caseBattery ?: 0, false)

            val openIntent = Intent(context, MainActivity::class.java)
            val pendingOpen = PendingIntent.getActivity(
                context,
                appWidgetId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingOpen)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_REFRESH) {
            updateAllWidgets(context)
        }
    }
}

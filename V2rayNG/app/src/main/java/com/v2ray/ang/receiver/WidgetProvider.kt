package com.v2ray.ang.receiver

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.handler.MmkvManager

class WidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_SWITCH_SERVER = "com.v2ray.ang.action.WIDGET_SWITCH_SERVER"
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        updateWidget(context, appWidgetManager, appWidgetIds)
    }

    private fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val remoteViews = RemoteViews(context.packageName, R.layout.widget_v2ray_material3)

        val selectedGuid = MmkvManager.getSelectServer()
        val config = selectedGuid?.let { MmkvManager.decodeServerConfig(it) }
        val serverName = config?.remarks?.ifBlank { "Без имени" } ?: "Сервер не выбран"
        remoteViews.setTextViewText(R.id.widget_server_name, serverName)

        val isRunning = CoreServiceManager.isRunning()
        remoteViews.setTextViewText(R.id.widget_status, if (isRunning) "Подключён" else "Отключён")
        remoteViews.setTextViewText(R.id.btn_toggle_vpn, if (isRunning) "Отключить" else "Подключить")

        // Switch server button
        val switchIntent = Intent(context, WidgetProvider::class.java).apply {
            action = ACTION_SWITCH_SERVER
        }
        val switchPending = PendingIntent.getBroadcast(
            context,
            0,
            switchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        remoteViews.setOnClickPendingIntent(R.id.btn_switch_server, switchPending)

        // Toggle VPN button
        val toggleIntent = Intent(context, WidgetProvider::class.java).apply {
            action = AppConfig.BROADCAST_ACTION_WIDGET_CLICK
        }
        val togglePending = PendingIntent.getBroadcast(
            context,
            1,
            toggleIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        remoteViews.setOnClickPendingIntent(R.id.btn_toggle_vpn, togglePending)

        for (appWidgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, remoteViews)
        }
    }

    private fun getNextServer(): String? {
        val allServers = MmkvManager.decodeAllServerList()
        if (allServers.isEmpty()) return null

        val current = MmkvManager.getSelectServer()
        val idx = current?.let { allServers.indexOf(it) } ?: -1
        val next = if (idx >= 0 && idx + 1 < allServers.size) {
            allServers[idx + 1]
        } else {
            allServers.first()
        }
        return next
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        when (intent.action) {
            ACTION_SWITCH_SERVER -> {
                val next = getNextServer()
                if (next != null) {
                    MmkvManager.setSelectServer(next)
                    val config = MmkvManager.decodeServerConfig(next)
                    val name = config?.remarks?.ifBlank { "Без имени" } ?: "Сервер не выбран"

                    // If VPN is running, restart with new server
                    if (CoreServiceManager.isRunning()) {
                        LauncherManager.stopService(context)
                        // Small delay to let stop complete
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            LauncherManager.startService(context, next)
                        }, 500L)
                    }

                    // Update all widgets
                    val appWidgetManager = AppWidgetManager.getInstance(context)
                    val ids = appWidgetManager.getAppWidgetIds(
                        ComponentName(context, WidgetProvider::class.java)
                    )
                    updateWidget(context, appWidgetManager, ids)
                }
            }
            AppConfig.BROADCAST_ACTION_WIDGET_CLICK -> {
                if (CoreServiceManager.isRunning()) {
                    LauncherManager.stopService(context)
                } else {
                    LauncherManager.startServiceFromToggle(context)
                }
            }
            AppConfig.BROADCAST_ACTION_ACTIVITY -> {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                when (intent.getIntExtra("key", 0)) {
                    AppConfig.MSG_STATE_RUNNING, AppConfig.MSG_STATE_START_SUCCESS ->
                        updateWidget(
                            context, appWidgetManager,
                            appWidgetManager.getAppWidgetIds(ComponentName(context, WidgetProvider::class.java))
                        )
                    AppConfig.MSG_STATE_NOT_RUNNING, AppConfig.MSG_STATE_START_FAILURE, AppConfig.MSG_STATE_STOP_SUCCESS ->
                        updateWidget(
                            context, appWidgetManager,
                            appWidgetManager.getAppWidgetIds(ComponentName(context, WidgetProvider::class.java))
                        )
                }
            }
        }
    }
}

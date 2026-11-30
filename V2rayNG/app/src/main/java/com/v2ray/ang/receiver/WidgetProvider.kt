package com.v2ray.ang.receiver

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.widget.RemoteViews
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.handler.MmkvManager

/**
 * Square 2x2 home-screen widget.
 *
 * A large round connect/disconnect button sits in the middle; up to four
 * server shortcuts are drawn as flag circles in the corners. Everything is
 * rendered into bitmaps because RemoteViews cannot do custom drawing.
 */
class WidgetProvider : AppWidgetProvider() {

    companion object {
        private const val ACTION_SELECT_SERVER = "com.v2ray.ang.action.WIDGET_SELECT_SERVER"
        private const val EXTRA_GUID = "guid"

        /** Corner slots in clockwise order starting top-left. */
        private val SLOT_IDS = intArrayOf(
            R.id.widget_server_1,
            R.id.widget_server_2,
            R.id.widget_server_3,
            R.id.widget_server_4,
        )

        private const val SLOT_DP = 32f
        private const val CENTER_DP = 52f
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        when (intent.action) {
            ACTION_SELECT_SERVER -> {
                val guid = intent.getStringExtra(EXTRA_GUID) ?: return
                MmkvManager.setSelectServer(guid)
                // If a tunnel is active, restart it so the new profile takes effect.
                if (CoreServiceManager.isRunning()) {
                    LauncherManager.restartService(context)
                }
                updateAll(context)
            }

            AppConfig.BROADCAST_ACTION_WIDGET_CLICK -> {
                if (CoreServiceManager.isRunning()) {
                    LauncherManager.stopService(context)
                } else {
                    LauncherManager.startServiceFromToggle(context)
                }
                updateAll(context)
            }

            AppConfig.BROADCAST_ACTION_ACTIVITY -> {
                if (intent.getIntExtra("key", 0) in STATE_MESSAGES) {
                    updateAll(context)
                }
            }
        }
    }

    // ---------------------------------------------------------------- update

    private fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, WidgetProvider::class.java))
        if (ids.isEmpty()) return
        manager.updateAppWidget(ids, buildRemoteViews(context))
    }

    private fun buildRemoteViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_v2ray_ring)

        val running = CoreServiceManager.isRunning()
        val selected = MmkvManager.getSelectServer()
        val slots = visibleSlots(selected)

        SLOT_IDS.forEachIndexed { index, viewId ->
            val guid = slots.getOrNull(index)
            if (guid == null) {
                views.setImageViewBitmap(viewId, renderEmptySlot(context))
                views.setOnClickPendingIntent(viewId, openAppPending(context, 100 + index))
            } else {
                val remarks = MmkvManager.decodeServerConfig(guid)?.remarks.orEmpty()
                val flag = extractFlag(remarks) ?: initials(remarks)
                views.setImageViewBitmap(
                    viewId,
                    renderServerCircle(context, flag, guid == selected),
                )
                views.setOnClickPendingIntent(viewId, selectPending(context, index, guid))
            }
        }

        views.setImageViewBitmap(R.id.btn_toggle_vpn, renderCenterButton(context, running))
        views.setOnClickPendingIntent(R.id.btn_toggle_vpn, togglePending(context))
        return views
    }

    /**
     * Returns the GUIDs that should be shown in the four corners. When there are
     * more than four profiles, a window around the selected one is used so the
     * active server is always visible.
     */
    private fun visibleSlots(selected: String?): List<String> {
        val all = MmkvManager.decodeAllServerList().toList()
        if (all.isEmpty()) return emptyList()

        val visible = minOf(SLOT_IDS.size, all.size)
        val selectedIndex = selected?.let { all.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        val start = (selectedIndex - 1).coerceIn(0, all.size - visible)
        return all.subList(start, start + visible)
    }

    // ----------------------------------------------------------- pending intents

    private fun selectPending(context: Context, slot: Int, guid: String): PendingIntent {
        val intent = Intent(context, WidgetProvider::class.java).apply {
            action = ACTION_SELECT_SERVER
            putExtra(EXTRA_GUID, guid)
        }
        return PendingIntent.getBroadcast(
            context,
            1000 + slot,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun togglePending(context: Context): PendingIntent {
        val intent = Intent(context, WidgetProvider::class.java).apply {
            action = AppConfig.BROADCAST_ACTION_WIDGET_CLICK
        }
        return PendingIntent.getBroadcast(
            context,
            2000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openAppPending(context: Context, requestCode: Int): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(context.packageName)
            }
        return PendingIntent.getActivity(
            context,
            3000 + requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    // ---------------------------------------------------------------- drawing

    private fun renderServerCircle(context: Context, label: String, selected: Boolean): Bitmap {
        val size = dp(context, SLOT_DP)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val center = size / 2f
        val radius = center - dpF(context, 1.5f)
        val fill = color(context, if (selected) R.color.widget_primary else R.color.widget_surface_variant)
        val ring = if (selected) {
            color(context, R.color.widget_primary)
        } else {
            tinted(context, R.color.widget_text_secondary, 0x59)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawCircle(center, center, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(context, if (selected) 2.5f else 1f)
        paint.color = ring
        canvas.drawCircle(center, center, radius, paint)

        // Selected slot gets a soft halo so the active profile is obvious.
        if (selected) {
            paint.strokeWidth = dpF(context, 1f)
            paint.color = tinted(context, R.color.widget_on_primary, 90)
            canvas.drawCircle(center, center, radius - dpF(context, 3.5f), paint)
        }

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = if (isFlag(label)) Typeface.DEFAULT else Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = size * if (isFlag(label)) 0.52f else 0.38f
            color = color(context, if (selected) R.color.widget_on_primary else R.color.widget_text_primary)
        }
        val metrics = text.fontMetrics
        canvas.drawText(label, center, center - (metrics.ascent + metrics.descent) / 2f, text)

        return bitmap
    }

    private fun renderEmptySlot(context: Context): Bitmap {
        val size = dp(context, SLOT_DP)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size / 2f
        val radius = center - dpF(context, 1.5f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(context, 1f)
        paint.color = tinted(context, R.color.widget_text_secondary, 0x59)
        canvas.drawCircle(center, center, radius, paint)

        paint.style = Paint.Style.FILL
        paint.color = color(context, R.color.widget_text_secondary)
        val arm = radius * 0.45f
        val bar = dpF(context, 1.2f)
        canvas.drawRoundRect(
            RectF(center - arm, center - bar / 2f, center + arm, center + bar / 2f),
            bar, bar, paint,
        )
        canvas.drawRoundRect(
            RectF(center - bar / 2f, center - arm, center + bar / 2f, center + arm),
            bar, bar, paint,
        )
        return bitmap
    }

    private fun renderCenterButton(context: Context, running: Boolean): Bitmap {
        val size = dp(context, CENTER_DP)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = size / 2f
        val radius = center - dpF(context, 1f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        paint.color = color(
            context,
            if (running) R.color.widget_primary else R.color.widget_surface_variant,
        )
        canvas.drawCircle(center, center, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dpF(context, 1.2f)
        paint.color = if (running) {
            color(context, R.color.widget_primary)
        } else {
            tinted(context, R.color.widget_text_secondary, 0x59)
        }
        canvas.drawCircle(center, center, radius, paint)

        val iconColor = color(
            context,
            if (running) R.color.widget_on_primary else R.color.widget_text_secondary,
        )
        drawPowerIcon(canvas, center, radius * 0.62f, iconColor, dpF(context, 2.6f))
        return bitmap
    }

    private fun drawPowerIcon(canvas: Canvas, center: Float, radius: Float, color: Int, stroke: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        val oval = RectF(
            center - radius,
            center - radius,
            center + radius,
            center + radius,
        )
        // 300 degrees of arc, leaving the classic gap at the top.
        canvas.drawArc(oval, -60f, 300f, false, paint)
        canvas.drawLine(center, center - radius * 1.15f, center, center - radius * 0.15f, paint)
    }

    // ---------------------------------------------------------------- helpers

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun dpF(context: Context, value: Float): Float =
        (value * context.resources.displayMetrics.density).coerceAtLeast(0.5f)

    private fun color(context: Context, resId: Int): Int = context.getColor(resId)

    private fun tinted(context: Context, resId: Int, alpha: Int): Int {
        val base = color(context, resId)
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun isFlag(text: String): Boolean =
        text.length >= 2 && text.codePointAt(0) in 0x1F1E6..0x1F1FF

    /** Finds a flag emoji or an ISO country code in the profile name. */
    private fun extractFlag(remarks: String): String? {
        val codePoints = remarks.codePoints().toArray()
        for (i in 0 until codePoints.size - 1) {
            val first = codePoints[i]
            val second = codePoints[i + 1]
            if (first in 0x1F1E6..0x1F1FF && second in 0x1F1E6..0x1F1FF) {
                return String(Character.toChars(first)) + String(Character.toChars(second))
            }
        }

        val bracket = Regex("[\\[(]([A-Za-z]{2})[\\])]").find(remarks)
        val standalone = Regex("^([A-Z]{2})(?=[\\s\\-–—:|])").find(remarks)
        val code = (bracket ?: standalone)?.groupValues?.get(1)?.uppercase() ?: return null
        return code.map { 0x1F1E6 + (it - 'A') }
            .joinToString("") { String(Character.toChars(it)) }
    }

    private fun initials(remarks: String): String {
        val words = remarks.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val text = when {
            words.size >= 2 -> words[0].take(1) + words[1].take(1)
            words.size == 1 -> words[0].take(2)
            else -> "?"
        }
        return text.uppercase()
    }
}

private val STATE_MESSAGES = intArrayOf(
    AppConfig.MSG_STATE_RUNNING,
    AppConfig.MSG_STATE_NOT_RUNNING,
    AppConfig.MSG_STATE_START_SUCCESS,
    AppConfig.MSG_STATE_START_FAILURE,
    AppConfig.MSG_STATE_STOP_SUCCESS,
)

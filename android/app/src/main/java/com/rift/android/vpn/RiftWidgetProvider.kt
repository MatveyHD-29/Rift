package com.rift.android.vpn

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import com.rift.android.MainActivity
import com.rift.android.R
import com.rift.android.data.AppRepository
import com.rift.android.ui.resolveNodeCountryCode

open class RiftWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.rift.android.WIDGET_TOGGLE"
        const val ACTION_PREV_SERVER = "com.rift.android.WIDGET_PREV_SERVER"
        const val ACTION_NEXT_SERVER = "com.rift.android.WIDGET_NEXT_SERVER"

        fun toggleVpn(context: Context) {
            RiftVpnService.toggleOrRequestPermission(context) { open ->
                context.startActivity(open)
            }
        }

        private fun cycleServer(context: Context, delta: Int) {
            val repo = AppRepository.getInstance(context)
            val state = repo.state.value
            val list = state.profiles
            if (list.size < 2) return
            val idx = list.indexOfFirst { it.id == state.activeProfileId }.coerceAtLeast(0)
            val next = list[(idx + delta + list.size) % list.size]
            val prev = list[idx]
            repo.update { it.copy(activeProfileId = next.id) }
            if (RiftVpnService.runtime.value.connected) {
                if (prev.type.equals("http", true) || next.type.equals("http", true)) {
                    RiftVpnService.start(context)
                } else {
                    RiftVpnService.switchProxy(context, "node-${next.id}")
                }
            }
        }

        private fun renderMiniGlobeBitmap(dark: Boolean, connected: Boolean, connecting: Boolean): Bitmap {
            val size = 128
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = size * 0.5f
            val cy = size * 0.5f
            val r = size * 0.43f

            // Subtle outer halo
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, r * 1.15f,
                    intArrayOf(
                        when {
                            connected -> 0x384CC38A
                            connecting -> 0x38E5A93C
                            else -> if (dark) 0x223B82F6 else 0x182563EB
                        },
                        0x00000000
                    ),
                    floatArrayOf(0.7f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawCircle(cx, cy, r * 1.15f, haloPaint)

            // Sphere fill
            val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx - r * 0.3f, cy - r * 0.28f, r * 1.25f,
                    if (dark) intArrayOf(0xFF252A36.toInt(), 0xFF161922.toInt(), 0xFF0E1016.toInt())
                    else intArrayOf(0xFFFFFFFF.toInt(), 0xFFF1F5F9.toInt(), 0xFFE2E8F0.toInt()),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawCircle(cx, cy, r, spherePaint)

            // Crisp meridian & parallel wireframe
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.0f
                color = if (dark) 0x38EDEDED else 0x30171717
            }
            c.drawCircle(cx, cy, r, gridPaint)
            c.drawLine(cx - r, cy, cx + r, cy, gridPaint)
            c.drawOval(RectF(cx - r * 0.92f, cy - r * 0.45f, cx + r * 0.92f, cy + r * 0.45f), gridPaint)
            c.drawOval(RectF(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r), gridPaint)

            // Active node beacon dot on globe
            val accent = when {
                connected -> 0xFF4CC38A.toInt()
                connecting -> 0xFFE5A93C.toInt()
                else -> if (dark) 0xFF3B82F6.toInt() else 0xFF2563EB.toInt()
            }
            val dotX = cx + r * 0.28f
            val dotY = cy - r * 0.22f
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = (accent and 0x00FFFFFF) or 0x66000000
            }
            c.drawCircle(dotX, dotY, 12f, ringPaint)
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accent
            }
            c.drawCircle(dotX, dotY, 6f, dotPaint)
            return bmp
        }

        private fun renderPowerRingBitmap(dark: Boolean, connected: Boolean, connecting: Boolean): Bitmap {
            val size = 112
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = size * 0.5f
            val cy = size * 0.5f
            val r = size * 0.44f

            val accent = when {
                connected -> 0xFF4CC38A.toInt()
                connecting -> 0xFFE5A93C.toInt()
                else -> if (dark) 0xFFEDEDED.toInt() else 0xFF171717.toInt()
            }
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = when {
                    connected -> if (dark) 0xFF1B2B23.toInt() else 0xFFE8F7EE.toInt()
                    connecting -> if (dark) 0xFF2C2518.toInt() else 0xFFFEF6E7.toInt()
                    else -> if (dark) 0xFF232325.toInt() else 0xFFF4F4F5.toInt()
                }
            }
            c.drawCircle(cx, cy, r, bgPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
                color = if (connected || connecting) accent else if (dark) 0x33EDEDED else 0x26171717
            }
            c.drawCircle(cx, cy, r - 2.5f, borderPaint)

            // Crisp power symbol
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5.5f
                strokeCap = Paint.Cap.ROUND
                color = accent
            }
            val ir = r * 0.40f
            c.drawArc(RectF(cx - ir, cy - ir, cx + ir, cy + ir), -52f, 284f, false, iconPaint)
            c.drawLine(cx, cy - ir - 4f, cx, cy - 2f, iconPaint)
            return bmp
        }

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val rt = RiftVpnService.runtime.value
            val repo = AppRepository.getInstance(context)
            val state = repo.state.value
            val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
            val connected = rt.connected
            val connecting = rt.connecting

            val code = if (active != null) resolveNodeCountryCode(active.name, null) else ""
            val titleText = when {
                active == null -> "Выберите сервер"
                code.length == 2 -> "$code · ${active.name}"
                else -> active.name
            }
            val statusText = when {
                connected -> String.format("Подключено · ↓ %.1f ↑ %.1f", rt.downMbps, rt.upMbps)
                connecting -> "Подключение…"
                else -> "Отключено"
            }

            val togglePi = PendingIntent.getBroadcast(
                context, 200,
                Intent(context, RiftWidgetProvider::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val prevPi = PendingIntent.getBroadcast(
                context, 202,
                Intent(context, RiftWidgetProvider::class.java).setAction(ACTION_PREV_SERVER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val nextPi = PendingIntent.getBroadcast(
                context, 203,
                Intent(context, RiftWidgetProvider::class.java).setAction(ACTION_NEXT_SERVER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openPi = PendingIntent.getActivity(
                context, 201,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val darkGlobe = renderMiniGlobeBitmap(dark = true, connected = connected, connecting = connecting)
            val lightGlobe = renderMiniGlobeBitmap(dark = false, connected = connected, connecting = connecting)
            val darkPower = renderPowerRingBitmap(dark = true, connected = connected, connecting = connecting)
            val lightPower = renderPowerRingBitmap(dark = false, connected = connected, connecting = connecting)

            // 1. Dark 3x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RiftWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_rift)
                views.setImageViewBitmap(R.id.widget_globe, darkGlobe)
                views.setImageViewBitmap(R.id.widget_toggle, darkPower)
                views.setTextViewText(R.id.widget_title, titleText)
                views.setTextViewText(R.id.widget_status, statusText)
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                views.setOnClickPendingIntent(R.id.widget_prev, prevPi)
                views.setOnClickPendingIntent(R.id.widget_next, nextPi)
                views.setOnClickPendingIntent(R.id.widget_root, openPi)
                mgr.updateAppWidget(id, views)
            }

            // 2. Light 3x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RiftLightWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_rift_light)
                views.setImageViewBitmap(R.id.widget_globe, lightGlobe)
                views.setImageViewBitmap(R.id.widget_toggle, lightPower)
                views.setTextViewText(R.id.widget_title, titleText)
                views.setTextViewText(R.id.widget_status, statusText)
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                views.setOnClickPendingIntent(R.id.widget_prev, prevPi)
                views.setOnClickPendingIntent(R.id.widget_next, nextPi)
                views.setOnClickPendingIntent(R.id.widget_root, openPi)
                mgr.updateAppWidget(id, views)
            }

            // 3. Mini 1x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RiftMiniWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_rift_mini)
                views.setImageViewBitmap(R.id.widget_mini_icon, darkPower)
                views.setTextViewText(R.id.widget_mini_label, if (connected) (if (code.length == 2) code else "ON") else "RIFT")
                views.setTextColor(R.id.widget_mini_label, if (connected) 0xFF4CC38A.toInt() else 0xFFA1A1A6.toInt())
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                mgr.updateAppWidget(id, views)
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE -> {
                toggleVpn(context)
                updateAll(context)
            }
            ACTION_PREV_SERVER -> {
                cycleServer(context, -1)
                updateAll(context)
            }
            ACTION_NEXT_SERVER -> {
                cycleServer(context, +1)
                updateAll(context)
            }
        }
    }
}

class RiftLightWidgetProvider : RiftWidgetProvider()
class RiftMiniWidgetProvider : RiftWidgetProvider()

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
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import com.rift.android.MainActivity
import com.rift.android.R
import com.rift.android.data.AppRepository
import com.rift.android.ui.DEG
import com.rift.android.ui.GlobeCountry
import com.rift.android.ui.GlobePoint
import com.rift.android.ui.WorldMapStore
import com.rift.android.ui.resolveNodeCountryCode
import com.rift.android.ui.stripLeadingFlag
import org.json.JSONArray
import kotlin.math.cos
import kotlin.math.sin

open class RiftWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.rift.android.WIDGET_TOGGLE"

        fun toggleVpn(context: Context) {
            RiftVpnService.toggleOrRequestPermission(context) { open ->
                context.startActivity(open)
            }
        }

        private fun loadCountriesSync(context: Context): List<GlobeCountry> {
            WorldMapStore.cached?.let { return it }
            return runCatching {
                val text = context.assets.open("world-110m.json").bufferedReader().use { it.readText() }
                val arr = JSONArray(text)
                val list = ArrayList<GlobeCountry>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val code = obj.optString("c").uppercase()
                    val name = obj.optString("n")
                    val rArr = obj.optJSONArray("r") ?: continue
                    val rings = ArrayList<List<GlobePoint>>(rArr.length())
                    for (ri in 0 until rArr.length()) {
                        val ring = rArr.getJSONArray(ri)
                        val pts = ArrayList<GlobePoint>(ring.length())
                        for (pi in 0 until ring.length()) {
                            val pt = ring.getJSONArray(pi)
                            val lon = pt.getDouble(0) * DEG
                            val lat = pt.getDouble(1) * DEG
                            pts.add(GlobePoint(lon, sin(lat), cos(lat)))
                        }
                        if (pts.size >= 3) rings.add(pts)
                    }
                    if (rings.isNotEmpty()) list.add(GlobeCountry(code, name, rings))
                }
                WorldMapStore.cached = list
                list
            }.getOrDefault(emptyList())
        }

        private fun renderRealGlobeBitmap(
            context: Context,
            dark: Boolean,
            connected: Boolean,
            connecting: Boolean,
            highlightCode: String,
            centerLat: Double,
            centerLon: Double
        ): Bitmap {
            val w = 340
            val h = 260
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = minOf(w, h) * 0.45f

            // Rounded stage backdrop
            val stageRect = RectF(1f, 1f, w - 1f, h - 1f)
            val stageBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (dark) 0xFF141416.toInt() else 0xFFF4F4F5.toInt()
            }
            c.drawRoundRect(stageRect, 28f, 28f, stageBg)
            val stageBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (dark) 0x1FEDEDED else 0x1A171717
            }
            c.drawRoundRect(stageRect, 28f, 28f, stageBorder)

            // Ocean sphere
            val spherePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx - r * 0.28f, cy - r * 0.26f, r * 1.2f,
                    if (dark) intArrayOf(0xFF202736.toInt(), 0xFF141923.toInt(), 0xFF0D1118.toInt())
                    else intArrayOf(0xFFFFFFFF.toInt(), 0xFFF1F5F9.toInt(), 0xFFE2E8F0.toInt()),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawCircle(cx, cy, r, spherePaint)

            // Clip to sphere for countries
            c.save()
            val clipPath = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
            c.clipPath(clipPath)

            val rotLon = centerLon * DEG
            val rotLat = centerLat * DEG
            val sinRLat = sin(rotLat)
            val cosRLat = cos(rotLat)

            val landFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = if (dark) 0xFF283040.toInt() else 0xFFCBD5E1.toInt()
            }
            val landStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.1f
                color = if (dark) 0xFF3A4459.toInt() else 0xFF94A3B8.toInt()
            }
            val hlFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = when {
                    connected -> 0xFF3B82F6.toInt()
                    connecting -> 0xFFE5A93C.toInt()
                    else -> if (dark) 0xFF566680.toInt() else 0xFF64748B.toInt()
                }
            }
            val hlStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.0f
                color = if (connected) 0xFF93C5FD.toInt() else if (dark) 0xFFCBD5E1.toInt() else 0xFF334155.toInt()
            }

            val countries = loadCountriesSync(context)
            val landPath = Path()
            val hlPath = Path()
            for (country in countries) {
                val isHl = highlightCode.length == 2 && country.code == highlightCode
                val targetPath = if (isHl) hlPath else landPath
                for (ring in country.rings) {
                    var started = false
                    for (pt in ring) {
                        val dLon = pt.lonRad - rotLon
                        val cosDLon = cos(dLon)
                        val z = sinRLat * pt.sinLat + cosRLat * pt.cosLat * cosDLon
                        if (z < -0.05) {
                            started = false
                            continue
                        }
                        val x = cx + (r * pt.cosLat * sin(dLon)).toFloat()
                        val y = cy - (r * (cosRLat * pt.sinLat - sinRLat * pt.cosLat * cosDLon)).toFloat()
                        if (!started) {
                            targetPath.moveTo(x, y)
                            started = true
                        } else {
                            targetPath.lineTo(x, y)
                        }
                    }
                    if (started) targetPath.close()
                }
            }
            c.drawPath(landPath, landFill)
            c.drawPath(landPath, landStroke)
            if (!hlPath.isEmpty) {
                c.drawPath(hlPath, hlFill)
                c.drawPath(hlPath, hlStroke)
            }
            c.restore()

            // Sphere rim
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                color = if (dark) 0x24EDEDED else 0x22171717
            }
            c.drawCircle(cx, cy, r, rimPaint)

            // Beacon dot at active node
            val accent = when {
                connected -> 0xFF4CC38A.toInt()
                connecting -> 0xFFE5A93C.toInt()
                else -> 0xFF3B82F6.toInt()
            }
            val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = (accent and 0x00FFFFFF) or 0x77000000
            }
            c.drawCircle(cx, cy, 13f, ringP)
            val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accent
            }
            c.drawCircle(cx, cy, 6.5f, dotP)

            return bmp
        }

        private fun renderPowerButtonBitmap(dark: Boolean, connected: Boolean, connecting: Boolean): Bitmap {
            val size = 144
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = size * 0.5f
            val cy = size * 0.5f
            val r = size * 0.46f

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = when {
                    connected -> 0xFF86EFAC.toInt() // crisp soft mint-green circle when ON
                    connecting -> 0xFFFDE68A.toInt()
                    else -> if (dark) 0xFF232325.toInt() else 0xFFF4F4F5.toInt()
                }
            }
            c.drawCircle(cx, cy, r, bgPaint)

            if (!connected && !connecting) {
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.5f
                    color = if (dark) 0x30EDEDED else 0x26171717
                }
                c.drawCircle(cx, cy, r - 2f, borderPaint)
            }

            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6.5f
                strokeCap = Paint.Cap.ROUND
                color = when {
                    connected || connecting -> 0xFF141415.toInt()
                    else -> if (dark) 0xFFEDEDED.toInt() else 0xFF171717.toInt()
                }
            }
            val ir = r * 0.36f
            c.drawArc(RectF(cx - ir, cy - ir, cx + ir, cy + ir), -52f, 284f, false, iconPaint)
            c.drawLine(cx, cy - ir - 5f, cx, cy - 2f, iconPaint)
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
            val cleanName = if (active != null) stripLeadingFlag(active.name).ifBlank { active.name } else "Выберите сервер"

            // Center globe on active server country if known, else Europe/Russia
            val (centerLat, centerLon) = when (code) {
                "DE" -> 51.16 to 10.45
                "NL" -> 52.13 to 5.29
                "US" -> 39.8 to -98.5
                "GB" -> 55.3 to -3.4
                "FI" -> 61.9 to 25.7
                "SE" -> 60.1 to 18.6
                "FR" -> 46.2 to 2.2
                "SG" -> 1.35 to 103.8
                "JP" -> 36.2 to 138.2
                "TR" -> 38.9 to 35.2
                "RU" -> 55.75 to 37.62
                else -> 48.0 to 16.0
            }

            val togglePi = PendingIntent.getBroadcast(
                context, 200,
                Intent(context, RiftWidgetProvider::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val pickerPi = PendingIntent.getActivity(
                context, 204,
                Intent(context, WidgetServerPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openPi = PendingIntent.getActivity(
                context, 201,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val darkIds = mgr.getAppWidgetIds(ComponentName(context, RiftWidgetProvider::class.java))
            if (darkIds.isNotEmpty()) {
                val darkGlobe = renderRealGlobeBitmap(context, true, connected, connecting, code, centerLat, centerLon)
                val darkPower = renderPowerButtonBitmap(true, connected, connecting)
                for (id in darkIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_rift)
                    views.setImageViewBitmap(R.id.widget_globe, darkGlobe)
                    views.setImageViewBitmap(R.id.widget_toggle, darkPower)
                    views.setTextViewText(R.id.widget_code, code)
                    views.setViewVisibility(R.id.widget_code, if (code.length == 2) View.VISIBLE else View.GONE)
                    views.setTextViewText(R.id.widget_title, cleanName)
                    views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                    views.setOnClickPendingIntent(R.id.widget_server_btn, pickerPi)
                    views.setOnClickPendingIntent(R.id.widget_globe, openPi)
                    views.setOnClickPendingIntent(R.id.widget_root, openPi)
                    mgr.updateAppWidget(id, views)
                }
            }

            val lightIds = mgr.getAppWidgetIds(ComponentName(context, RiftLightWidgetProvider::class.java))
            if (lightIds.isNotEmpty()) {
                val lightGlobe = renderRealGlobeBitmap(context, false, connected, connecting, code, centerLat, centerLon)
                val lightPower = renderPowerButtonBitmap(false, connected, connecting)
                for (id in lightIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_rift_light)
                    views.setImageViewBitmap(R.id.widget_globe, lightGlobe)
                    views.setImageViewBitmap(R.id.widget_toggle, lightPower)
                    views.setTextViewText(R.id.widget_code, code)
                    views.setViewVisibility(R.id.widget_code, if (code.length == 2) View.VISIBLE else View.GONE)
                    views.setTextViewText(R.id.widget_title, cleanName)
                    views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                    views.setOnClickPendingIntent(R.id.widget_server_btn, pickerPi)
                    views.setOnClickPendingIntent(R.id.widget_globe, openPi)
                    views.setOnClickPendingIntent(R.id.widget_root, openPi)
                    mgr.updateAppWidget(id, views)
                }
            }

            val miniIds = mgr.getAppWidgetIds(ComponentName(context, RiftMiniWidgetProvider::class.java))
            if (miniIds.isNotEmpty()) {
                val miniPower = renderPowerButtonBitmap(true, connected, connecting)
                for (id in miniIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_rift_mini)
                    views.setImageViewBitmap(R.id.widget_mini_icon, miniPower)
                    views.setTextViewText(R.id.widget_mini_label, if (connected) (if (code.length == 2) code else "ON") else "RIFT")
                    views.setTextColor(R.id.widget_mini_label, if (connected) 0xFF86EFAC.toInt() else 0xFFA1A1A6.toInt())
                    views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                    mgr.updateAppWidget(id, views)
                }
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            toggleVpn(context)
            updateAll(context)
        }
    }
}

class RiftLightWidgetProvider : RiftWidgetProvider()
class RiftMiniWidgetProvider : RiftWidgetProvider()

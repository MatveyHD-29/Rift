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
import android.os.Handler
import android.os.Looper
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
        private val mainHandler = Handler(Looper.getMainLooper())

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

        private fun coordsForCode(code: String): Pair<Double, Double> = when (code.uppercase()) {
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

        private fun renderRealGlobeBitmap(
            context: Context,
            dark: Boolean,
            connected: Boolean,
            connecting: Boolean,
            highlightCode: String,
            centerLat: Double,
            centerLon: Double,
            animFrame: Int = 0
        ): Bitmap {
            val w = 360
            val h = 280
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = w * 0.5f
            val cy = h * 0.5f
            val zoom = if (connected) 1.12f else 1.0f
            val r = minOf(w, h) * 0.43f * zoom

            // Rounded stage backdrop
            val stageRect = RectF(1f, 1f, w - 1f, h - 1f)
            val stageBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (dark) 0xFF141416.toInt() else 0xFFF4F4F5.toInt()
            }
            c.drawRoundRect(stageRect, 32f, 32f, stageBg)
            val stageBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (dark) 0x1FEDEDED else 0x1A171717
            }
            c.drawRoundRect(stageRect, 32f, 32f, stageBorder)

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

            // Clip to sphere for Natural Earth countries
            c.save()
            val clipPath = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
            c.clipPath(clipPath)

            val rotLon = centerLon * DEG
            val rotLat = (if (connected) centerLat else (centerLat * 0.55).coerceIn(-18.0, 32.0)) * DEG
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
                strokeWidth = 2.2f
                color = when {
                    connected -> 0xFF93C5FD.toInt()
                    connecting -> 0xFFFDE68A.toInt()
                    else -> if (dark) 0xFFE2E8F0.toInt() else 0xFF334155.toInt()
                }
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

            // Subtle surgical glitch scanlines during connecting animation frames
            if (connecting || animFrame > 0) {
                val scanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = if (animFrame % 2 == 0) 0x6638BDF8 else 0x55FFFFFF
                }
                val baseY = cy - r * 0.55f + (animFrame * 34f)
                c.drawRect(cx - r, baseY, cx + r, baseY + 4f, scanPaint)
                c.drawRect(cx - r * 0.8f, baseY + 62f, cx + r * 0.9f, baseY + 65f, scanPaint)
                c.drawRect(cx - r * 0.9f, baseY + 128f, cx + r * 0.7f, baseY + 131f, scanPaint)
            }
            c.restore()

            // Sphere rim
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.8f
                color = if (dark) 0x26EDEDED else 0x22171717
            }
            c.drawCircle(cx, cy, r, rimPaint)

            // Beacon dot projected at actual highlight lat/lon
            val nodeLatRad = centerLat * DEG
            val dLonNode = 0.0
            val dotX = cx + (r * cos(nodeLatRad) * sin(dLonNode)).toFloat()
            val dotY = cy - (r * (cosRLat * sin(nodeLatRad) - sinRLat * cos(nodeLatRad))).toFloat()
            val accent = when {
                connected -> 0xFF4CC38A.toInt()
                connecting -> 0xFFE5A93C.toInt()
                else -> 0xFFE2E8F0.toInt()
            }
            val pulseRadius = 14f + (animFrame * 8f)
            val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f
                color = (accent and 0x00FFFFFF) or 0x77000000
            }
            c.drawCircle(dotX, dotY, pulseRadius, ringP)
            val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = accent
            }
            c.drawCircle(dotX, dotY, 7f, dotP)

            return bmp
        }

        private fun renderPowerButtonBitmap(dark: Boolean, connected: Boolean, connecting: Boolean): Bitmap {
            val size = 144
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val cx = size * 0.5f
            val cy = size * 0.5f
            val r = size * 0.45f

            // Exact 1:1 match with the circular Graphite Power button inside Rift app
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = when {
                    connected -> if (dark) 0xFF232325.toInt() else 0xFFF4F4F5.toInt()
                    else -> if (dark) 0xFF19191B.toInt() else 0xFFFFFFFF.toInt()
                }
            }
            c.drawCircle(cx, cy, r, bgPaint)

            val ringColor = when {
                connecting -> if (dark) 0xFFE5A93C.toInt() else 0xFFD97706.toInt()
                connected -> if (dark) 0xFF4CC38A.toInt() else 0xFF16A34A.toInt()
                else -> if (dark) 0xFF343438.toInt() else 0xFFD4D4D8.toInt()
            }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5.0f
                color = ringColor
            }
            c.drawCircle(cx, cy, r - 2.5f, borderPaint)

            val iconColor = when {
                connecting -> if (dark) 0xFFE5A93C.toInt() else 0xFFD97706.toInt()
                connected -> if (dark) 0xFF4CC38A.toInt() else 0xFF16A34A.toInt()
                else -> if (dark) 0xFFEDEDED.toInt() else 0xFF171717.toInt()
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6.2f
                strokeCap = Paint.Cap.ROUND
                color = iconColor
            }
            val ir = r * 0.36f
            c.drawArc(RectF(cx - ir, cy - ir, cx + ir, cy + ir), -52f, 284f, false, iconPaint)
            c.drawLine(cx, cy - ir - 5f, cx, cy - 2f, iconPaint)
            return bmp
        }

        fun updateAll(context: Context, animFrame: Int = 0) {
            val mgr = AppWidgetManager.getInstance(context)
            val rt = RiftVpnService.runtime.value
            val repo = AppRepository.getInstance(context)
            val state = repo.state.value
            val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
            val connected = rt.connected
            val connecting = rt.connecting

            // Resolve active server GeoIP (so names like "Rift-HY2" or "Rift-AnyTLS" get real country code "DE"!)
            val serverGeo = if (active != null) repo.geo.value[active.server] else null
            val serverCode = if (active != null) resolveNodeCountryCode(active.name, serverGeo?.countryCode) else ""
            val cleanName = if (active != null) stripLeadingFlag(active.name).ifBlank { active.name } else "Выберите сервер"

            // Highlight home country when disconnected -> switch to VPN server country when connected!
            val homeGeo = repo.geo.value["__home__"]
            val homeCode = homeGeo?.countryCode?.uppercase()?.takeIf { it.length == 2 } ?: "RU"
            val highlightCode = if (connected && serverCode.length == 2) serverCode else homeCode
            val (centerLat, centerLon) = if (connected && serverGeo != null) {
                serverGeo.lat to serverGeo.lon
            } else if (connected && serverCode.length == 2) {
                coordsForCode(serverCode)
            } else if (homeGeo != null) {
                homeGeo.lat to homeGeo.lon
            } else {
                coordsForCode(homeCode)
            }

            val togglePi = PendingIntent.getBroadcast(
                context, 200,
                Intent(context, RiftWidgetProvider::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openServersPi = PendingIntent.getActivity(
                context, 204,
                Intent(context, MainActivity::class.java)
                    .putExtra("open_tab", 1)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openPi = PendingIntent.getActivity(
                context, 201,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val darkIds = mgr.getAppWidgetIds(ComponentName(context, RiftWidgetProvider::class.java))
            if (darkIds.isNotEmpty()) {
                val darkGlobe = renderRealGlobeBitmap(context, true, connected, connecting, highlightCode, centerLat, centerLon, animFrame)
                val darkPower = renderPowerButtonBitmap(true, connected, connecting)
                for (id in darkIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_rift)
                    views.setImageViewBitmap(R.id.widget_globe, darkGlobe)
                    views.setImageViewBitmap(R.id.widget_toggle, darkPower)
                    views.setTextViewText(R.id.widget_code, serverCode)
                    views.setViewVisibility(R.id.widget_code, if (serverCode.length == 2) View.VISIBLE else View.GONE)
                    views.setTextViewText(R.id.widget_title, cleanName)
                    views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                    views.setOnClickPendingIntent(R.id.widget_server_btn, openServersPi)
                    views.setOnClickPendingIntent(R.id.widget_globe, openPi)
                    views.setOnClickPendingIntent(R.id.widget_root, openPi)
                    mgr.updateAppWidget(id, views)
                }
            }

            val lightIds = mgr.getAppWidgetIds(ComponentName(context, RiftLightWidgetProvider::class.java))
            if (lightIds.isNotEmpty()) {
                val lightGlobe = renderRealGlobeBitmap(context, false, connected, connecting, highlightCode, centerLat, centerLon, animFrame)
                val lightPower = renderPowerButtonBitmap(false, connected, connecting)
                for (id in lightIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_rift_light)
                    views.setImageViewBitmap(R.id.widget_globe, lightGlobe)
                    views.setImageViewBitmap(R.id.widget_toggle, lightPower)
                    views.setTextViewText(R.id.widget_code, serverCode)
                    views.setViewVisibility(R.id.widget_code, if (serverCode.length == 2) View.VISIBLE else View.GONE)
                    views.setTextViewText(R.id.widget_title, cleanName)
                    views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                    views.setOnClickPendingIntent(R.id.widget_server_btn, openServersPi)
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
                    views.setTextViewText(R.id.widget_mini_label, if (connected) (if (serverCode.length == 2) serverCode else "ON") else "RIFT")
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
            val appCtx = context.applicationContext
            toggleVpn(appCtx)
            // Subtle 3-frame glitch/pulse animation while switching country on the widget globe
            updateAll(appCtx, animFrame = 1)
            mainHandler.postDelayed({ updateAll(appCtx, animFrame = 2) }, 160L)
            mainHandler.postDelayed({ updateAll(appCtx, animFrame = 0) }, 340L)
        }
    }
}

class RiftLightWidgetProvider : RiftWidgetProvider()
class RiftMiniWidgetProvider : RiftWidgetProvider()

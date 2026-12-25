package com.rift.android.ui

import android.content.Context
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal const val DEG = PI / 180.0

internal data class GlobePoint(val lonRad: Double, val sinLat: Double, val cosLat: Double)
internal data class GlobeCountry(val code: String, val name: String, val rings: List<List<GlobePoint>>)

data class GlobeNode(
    val code: String,
    val country: String,
    val label: String,
    val lat: Double,
    val lon: Double,
    val pingText: String = "",
    val pingMs: Int = 0,
    val selected: Boolean = false
)

internal enum class GlobePhase {
    IDLE,
    CONN_GLITCH,
    CONN_BREAK,
    CONN_FLY,
    REVEAL,
    DISC_FLY,
    DISC_GLITCH,
    DISC_BREAK
}

internal object WorldMapStore {
    @Volatile var cached: List<GlobeCountry>? = null

    suspend fun load(context: Context): List<GlobeCountry> {
        cached?.let { return it }
        return withContext(Dispatchers.IO) {
            cached?.let { return@withContext it }
            val text = context.assets.open("world-110m.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(text)
            val list = ArrayList<GlobeCountry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val code = obj.optString("c").uppercase()
                val name = obj.optString("n")
                val ringsJson = obj.optJSONArray("r") ?: continue
                val rings = ArrayList<List<GlobePoint>>(ringsJson.length())
                for (r in 0 until ringsJson.length()) {
                    val ringArr = ringsJson.getJSONArray(r)
                    val pts = ArrayList<GlobePoint>(ringArr.length())
                    for (k in 0 until ringArr.length()) {
                        val pt = ringArr.getJSONArray(k)
                        val lonRad = pt.getDouble(0) * DEG
                        val latRad = pt.getDouble(1) * DEG
                        pts.add(GlobePoint(lonRad, sin(latRad), cos(latRad)))
                    }
                    if (pts.size >= 3) rings.add(pts)
                }
                list.add(GlobeCountry(code, name, rings))
            }
            cached = list
            list
        }
    }
}

internal fun wrapLon(lon: Double): Double = ((((lon + 180.0) % 360.0) + 360.0) % 360.0) - 180.0

internal fun lerpAngle(a: Double, b: Double, t: Double): Double {
    val d = ((((b - a + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
    return wrapLon(a + d * t)
}

internal val SCRAMBLE_GLYPHS = charArrayOf('·', ':', '/', '_', '-', '0', '1', 'a', 'c', 'e', 'o', 'x')

internal fun scrambleDisplayText(target: String, progress: Float, seed: Int): String {
    if (progress >= 1f || target.isEmpty()) return target
    val sb = StringBuilder(target.length)
    for (i in target.indices) {
        val ch = target[i]
        if (!ch.isLetterOrDigit()) {
            sb.append(ch)
            continue
        }
        val threshold = ((i.toFloat() / target.length.coerceAtLeast(1)) * 0.72f + 0.14f).coerceIn(0.05f, 0.95f)
        if (progress >= threshold) {
            sb.append(ch)
        } else {
            val idx = ((seed + i * 7 + (progress * 19).toInt()) and 0x7FFFFFFF) % SCRAMBLE_GLYPHS.size
            sb.append(SCRAMBLE_GLYPHS[idx])
        }
    }
    return sb.toString()
}

internal fun prng01(seed: Int): Float {
    var x = seed xor (seed shl 13)
    x = x xor (x ushr 17)
    x = x xor (x shl 5)
    return ((x and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat())
}

/**
 * Monolithic 60/120 Hz globe animation & reusable-buffer engine.
 * Mutates plain fields on vsync (`withFrameNanos`) and invalidates ONLY the Canvas draw pass
 * via a single `frameTick` counter, avoiding Compose recomposition and per-frame allocations.
 */
internal class RiftGlobeEngine {
    // Camera & state machine fields
    var initialized = false
    var connected = false
    var targetCode = ""
    var targetName = ""
    var targetLat = 50.1
    var targetLon = 14.4
    var activePingText = ""

    var hasHome = false
    var homeCode = ""
    var homeName = ""
    var homeLat = 55.75
    var homeLon = 37.62

    private fun idleTiltLat(lat: Double): Double = (lat * 0.42).coerceIn(-18.0, 24.0)

    var idleLon = 37.62
    var idleLat = 23.4
    var camLon = 37.62
    var camLat = 23.4
    var camZoom = RiftGlobeConfig.IDLE_ZOOM
    var connectMix = 0f

    var dragging = false
    var userDraggedIdle = false
    var prevTargetKey = ""

    // Departing snapshot so old & new states never overlap during glitch/fly
    var departConnected = false
    var departCode = ""
    var departName = ""
    var departLat = 50.1
    var departLon = 14.4
    var departPingText = ""

    var phase = GlobePhase.IDLE
    var phaseStartMs = 0L
    var flyFromLon = 37.62
    var flyFromLat = 55.75
    var flyFromZoom = RiftGlobeConfig.IDLE_ZOOM

    var glitchIntensity = 0f
    var glitchStepSeed = 0
    var departFade = 1f
    var activeHl = 0f
    var realHl = 1f
    var idleNodesAlpha = 1f
    var revealScrambleProgress = 1f
    var revealRadarProgress = 1f
    var pulsePhase = 0f
    var lastFrameMs = 0L

    // Single draw-phase invalidation trigger
    var frameTick by mutableIntStateOf(0)
    var wakeSignal by mutableIntStateOf(0)

    // Pre-allocated reusable drawing geometry (zero per-frame Path/RectF/FloatArray allocations)
    val sphereClipPath = Path()
    val landPath = Path()
    val homePath = Path()
    val activePath = Path()
    val secondaryPath = Path()
    val arcPath = Path()
    val placedBoxes = ArrayList<RectF>(16)
    val pillRectPool = ArrayList<RectF>(16)
    val secondaryListScratch = ArrayList<GlobeCountry>(8)
    var xsBuf = FloatArray(128)
    var ysBuf = FloatArray(128)
    var zsBuf = FloatArray(128)

    fun ensureRingBuffers(n: Int) {
        if (xsBuf.size < n) {
            val next = max(n, xsBuf.size * 2)
            xsBuf = FloatArray(next)
            ysBuf = FloatArray(next)
            zsBuf = FloatArray(next)
        }
    }

    fun acquireRect(): RectF {
        val idx = placedBoxes.size
        if (idx < pillRectPool.size) return pillRectPool[idx]
        val r = RectF()
        pillRectPool.add(r)
        return r
    }

    fun syncInputs(
        nextConnected: Boolean,
        nextCode: String,
        nextName: String,
        nextLat: Double,
        nextLon: Double,
        nextPingText: String,
        nextHomeCode: String,
        nextHomeName: String,
        nextHomeLat: Double,
        nextHomeLon: Double,
        scale: Float,
        nowMs: Long
    ) {
        val nextHasHome = nextHomeCode.isNotBlank()
        val homeJustArrived = nextHasHome && !hasHome

        val oldConnected = connected
        val oldCode = targetCode
        val oldName = targetName
        val oldLat = targetLat
        val oldLon = targetLon
        val oldPing = activePingText

        targetCode = nextCode.uppercase()
        targetName = nextName
        targetLat = nextLat
        targetLon = nextLon
        activePingText = nextPingText
        hasHome = nextHasHome
        homeCode = nextHomeCode.uppercase()
        homeName = nextHomeName
        homeLat = nextHomeLat
        homeLon = nextHomeLon

        val nextKey = if (nextConnected) {
            "ON|$targetCode|${(targetLat * 20).toInt()}|${(targetLon * 20).toInt()}"
        } else {
            "OFF"
        }

        if (!initialized) {
            initialized = true
            connected = nextConnected
            prevTargetKey = nextKey
            if (nextConnected) {
                camLon = targetLon
                camLat = targetLat
                camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                connectMix = 1f
                activeHl = 1f
                realHl = 0f
                idleNodesAlpha = 0f
            } else {
                idleLon = if (hasHome) homeLon else 20.0
                idleLat = if (hasHome) idleTiltLat(homeLat) else 22.0
                camLon = idleLon
                camLat = idleLat
                camZoom = RiftGlobeConfig.IDLE_ZOOM
                connectMix = 0f
                activeHl = 0f
                realHl = 1f
                idleNodesAlpha = 1f
            }
            frameTick++
            return
        }

        if (homeJustArrived && !nextConnected && !userDraggedIdle && phase == GlobePhase.IDLE) {
            idleLon = homeLon
            idleLat = idleTiltLat(homeLat)
            camLon = homeLon
            camLat = idleLat
            frameTick++
        }

        if (nextKey != prevTargetKey) {
            val connChanged = oldConnected != nextConnected
            prevTargetKey = nextKey
            connected = nextConnected

            departConnected = oldConnected
            departCode = oldCode
            departName = oldName
            departLat = oldLat
            departLon = oldLon
            departPingText = oldPing

            if (scale <= 0.01f) {
                phase = GlobePhase.IDLE
                glitchIntensity = 0f
                if (nextConnected) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                } else {
                    idleLon = if (hasHome) homeLon else idleLon
                    idleLat = if (hasHome) idleTiltLat(homeLat) else idleLat
                    camLon = idleLon
                    camLat = idleLat
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                }
                revealScrambleProgress = 1f
                revealRadarProgress = 1f
                frameTick++
                return
            }

            flyFromLon = camLon
            flyFromLat = camLat
            flyFromZoom = camZoom
            phaseStartMs = nowMs

            if (nextConnected) {
                // Connect or server switch: conn_glitch -> conn_break -> conn_fly (zoom 1.0 -> 1.42) -> reveal -> idle
                phase = GlobePhase.CONN_GLITCH
                revealScrambleProgress = 0f
                revealRadarProgress = 0f
            } else if (connChanged) {
                // Disconnect: disc_fly (zoom 1.42 -> 1.0) -> disc_glitch (synced home + pins reveal) -> disc_break -> idle
                userDraggedIdle = false
                if (hasHome) {
                    idleLon = homeLon
                    idleLat = idleTiltLat(homeLat)
                }
                phase = GlobePhase.DISC_FLY
            }
            wakeSignal++
            frameTick++
        } else {
            // Ping/metadata refresh without interrupting active animation
            frameTick++
        }
    }

    /**
     * Advances the state machine by one vsync frame. Returns `true` if another frame is needed.
     */
    fun step(nowMs: Long, scale: Float, hasSecondaryArcs: Boolean): Boolean {
        val dtMs = if (lastFrameMs > 0L) (nowMs - lastFrameMs).coerceIn(1L, 50L) else 16L
        lastFrameMs = nowMs
        if (scale > 0.01f) {
            pulsePhase += (dtMs / 16.67f) * 0.024f
        }

        val glitchDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.GLITCH_MS, scale)
        val breakDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.BREAK_MS, scale)
        val connFlyDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.CONNECT_FLY_MS, scale)
        val discFlyDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.DISCONNECT_FLY_MS, scale)
        val scrambleDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.REVEAL_SCRAMBLE_MS, scale)
        val radarDur = RiftGlobeConfig.scaledDuration(RiftGlobeConfig.REVEAL_RADAR_MS, scale)
        val revealTotal = max(scrambleDur, radarDur)

        val elapsed = (nowMs - phaseStartMs).coerceAtLeast(0L)

        when (phase) {
            GlobePhase.CONN_GLITCH -> {
                val p = if (glitchDur > 0L) (elapsed.toFloat() / glitchDur).coerceIn(0f, 1f) else 1f
                glitchIntensity = RiftGlobeConfig.glitchEnvelope(p)
                glitchStepSeed = (elapsed / RiftGlobeConfig.GLITCH_STEP_MS).toInt() + 17
                val gStep = (elapsed / 26L).toInt() + 1
                departFade = if (p <= 0.76f) {
                    if (gStep % 3 == 0) 0.82f else 1f
                } else {
                    (1f - ((p - 0.76f) / 0.24f) * 0.78f).coerceAtLeast(0.22f)
                }
                if (departConnected) {
                    activeHl = departFade
                    realHl = 0f
                    idleNodesAlpha = 0f
                } else {
                    activeHl = 0f
                    realHl = departFade
                    idleNodesAlpha = departFade
                }
                if (elapsed >= glitchDur) {
                    glitchIntensity = 0f
                    phase = GlobePhase.CONN_BREAK
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.CONN_BREAK -> {
                glitchIntensity = 0f
                activeHl = 0f
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= breakDur) {
                    flyFromLon = camLon
                    flyFromLat = camLat
                    flyFromZoom = camZoom
                    phase = GlobePhase.CONN_FLY
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.CONN_FLY -> {
                glitchIntensity = 0f
                val p = if (connFlyDur > 0L) (elapsed.toFloat() / connFlyDur).coerceIn(0f, 1f) else 1f
                val e = RiftGlobeConfig.easeInOutCubic(p)
                camLon = lerpAngle(flyFromLon, targetLon, e.toDouble())
                camLat = flyFromLat + (targetLat - flyFromLat) * e.toDouble()
                camZoom = flyFromZoom + (RiftGlobeConfig.CONNECTED_ZOOM - flyFromZoom) * e
                connectMix = e
                activeHl = e
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= connFlyDur) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    revealScrambleProgress = 0f
                    revealRadarProgress = 0f
                    phase = GlobePhase.REVEAL
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.REVEAL -> {
                glitchIntensity = 0f
                camLon = targetLon
                camLat = targetLat
                camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                connectMix = 1f
                activeHl = 1f
                realHl = 0f
                idleNodesAlpha = 0f
                revealScrambleProgress = if (scrambleDur > 0L) (elapsed.toFloat() / scrambleDur).coerceIn(0f, 1f) else 1f
                revealRadarProgress = if (radarDur > 0L) (elapsed.toFloat() / radarDur).coerceIn(0f, 1f) else 1f
                if (elapsed >= revealTotal) {
                    revealScrambleProgress = 1f
                    revealRadarProgress = 1f
                    phase = GlobePhase.IDLE
                }
            }

            GlobePhase.DISC_FLY -> {
                glitchIntensity = 0f
                val destLon = if (hasHome) homeLon else idleLon
                val destLat = if (hasHome) idleTiltLat(homeLat) else idleLat
                val p = if (discFlyDur > 0L) (elapsed.toFloat() / discFlyDur).coerceIn(0f, 1f) else 1f
                val e = RiftGlobeConfig.easeInOutCubic(p)
                camLon = lerpAngle(flyFromLon, destLon, e.toDouble())
                camLat = flyFromLat + (destLat - flyFromLat) * e.toDouble()
                camZoom = flyFromZoom + (RiftGlobeConfig.IDLE_ZOOM - flyFromZoom) * e
                connectMix = 1f - e
                // Smoothly fade departing VPN across first 72%; home country waits for disc_glitch (zero flat-grey pause)
                activeHl = if (departConnected) (1f - RiftGlobeConfig.easeInOutCubic((p / 0.72f).coerceIn(0f, 1f))) else 0f
                realHl = 0f
                idleNodesAlpha = 0f
                if (elapsed >= discFlyDur) {
                    camLon = destLon
                    camLat = destLat
                    idleLon = destLon
                    idleLat = destLat
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    phase = GlobePhase.DISC_GLITCH
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.DISC_GLITCH -> {
                val p = if (glitchDur > 0L) (elapsed.toFloat() / glitchDur).coerceIn(0f, 1f) else 1f
                glitchIntensity = RiftGlobeConfig.glitchEnvelope(p)
                glitchStepSeed = (elapsed / RiftGlobeConfig.GLITCH_STEP_MS).toInt() + 131
                // Single shared reveal curve: home country fill/border/label AND neighbor server ping pills appear synchronously!
                val reveal = RiftGlobeConfig.easeOutCubic(
                    ((p - RiftGlobeConfig.DISC_REVEAL_START) / RiftGlobeConfig.DISC_REVEAL_SPAN).coerceIn(0f, 1f)
                )
                activeHl = 0f
                realHl = reveal
                idleNodesAlpha = reveal
                if (elapsed >= glitchDur) {
                    glitchIntensity = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                    phase = GlobePhase.DISC_BREAK
                    phaseStartMs = nowMs
                }
            }

            GlobePhase.DISC_BREAK -> {
                glitchIntensity = 0f
                activeHl = 0f
                realHl = 1f
                idleNodesAlpha = 1f
                if (elapsed >= breakDur) {
                    phase = GlobePhase.IDLE
                }
            }

            GlobePhase.IDLE -> {
                glitchIntensity = 0f
                if (connected) {
                    camLon = targetLon
                    camLat = targetLat
                    camZoom = RiftGlobeConfig.CONNECTED_ZOOM
                    connectMix = 1f
                    activeHl = 1f
                    realHl = 0f
                    idleNodesAlpha = 0f
                    frameTick++
                    return hasSecondaryArcs && scale > 0.01f
                } else {
                    connectMix = 0f
                    activeHl = 0f
                    realHl = 1f
                    idleNodesAlpha = 1f
                    camZoom = RiftGlobeConfig.IDLE_ZOOM
                    if (!dragging && scale > 0.01f) {
                        idleLon += (dtMs / 16.67) * 0.045
                        if (idleLon > 180.0) idleLon -= 360.0
                        camLon = idleLon
                        camLat = idleLat
                        frameTick++
                        return true
                    }
                    frameTick++
                    return dragging
                }
            }
        }

        frameTick++
        return true
    }
}


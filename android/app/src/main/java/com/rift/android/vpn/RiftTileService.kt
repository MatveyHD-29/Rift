package com.rift.android.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.rift.android.MainActivity
import com.rift.android.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class RiftTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: Job? = null

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, RiftTileService::class.java))
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
        listenJob?.cancel()
        listenJob = scope.launch {
            RiftVpnService.runtime.collectLatest { syncTile() }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val runToggle = {
            val repo = AppRepository.getInstance(applicationContext)
            val rt = RiftVpnService.runtime.value
            if (!rt.connected && !rt.connecting && repo.state.value.profiles.isEmpty()) {
                openAppFromTile(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                RiftVpnService.toggleOrRequestPermission(applicationContext) { open ->
                    openAppFromTile(open)
                }
            }
            syncTile()
        }
        if (isLocked) {
            unlockAndRun { runToggle() }
        } else {
            runToggle()
        }
    }

    private fun openAppFromTile(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val rt = RiftVpnService.runtime.value
        val state = runCatching { AppRepository.getInstance(applicationContext).state.value }.getOrNull()
        val active = state?.profiles?.find { it.id == state.activeProfileId } ?: state?.profiles?.firstOrNull()
        tile.state = when {
            rt.connected || rt.connecting -> Tile.STATE_ACTIVE
            state?.profiles?.isEmpty() == true -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = "Rift"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                rt.connected -> active?.name ?: "Подключено"
                rt.connecting -> "Подключение…"
                state?.profiles?.isEmpty() == true -> "Нет серверов"
                active != null -> active.name
                else -> "Отключено"
            }
        }
        tile.updateTile()
    }
}

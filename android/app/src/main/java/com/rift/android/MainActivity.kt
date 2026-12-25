package com.rift.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.rift.android.data.AppRepository
import com.rift.android.ui.RiftApp
import com.rift.android.vpn.RiftVpnService

class MainActivity : ComponentActivity() {

    private lateinit var repository: AppRepository

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            RiftVpnService.start(this)
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = AppRepository.getInstance(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (intent?.getBooleanExtra("auto_connect", false) == true) {
            requestVpnStart()
        }

        setContent {
            RiftApp(
                repository = repository,
                onRequestConnect = { requestVpnStart() },
                onRequestDisconnect = { RiftVpnService.stop(this) },
                onSwitchLiveProxy = { nodeTag -> RiftVpnService.switchProxy(this, nodeTag) },
                onChangeLauncherIcon = { key -> pendingLauncherIcon = key }
            )
        }
    }

    private var pendingLauncherIcon: String? = null

    override fun onStart() {
        super.onStart()
        RiftVpnService.setUiVisible(true)
    }

    override fun onStop() {
        RiftVpnService.setUiVisible(false)
        pendingLauncherIcon?.let { key ->
            pendingLauncherIcon = null
            switchLauncherIcon(applicationContext, key)
        }
        super.onStop()
    }

    private fun requestVpnStart() {
        val intent: Intent? = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            RiftVpnService.start(this)
        }
    }

    companion object {
        private val iconAliases = mapOf(
            "dark" to "com.rift.android.MainActivityDark",
            "light" to "com.rift.android.MainActivityLight",
            "blue" to "com.rift.android.MainActivityBlue",
            "metal" to "com.rift.android.MainActivityMetal"
        )

        fun switchLauncherIcon(context: Context, key: String) {
            val target = iconAliases[key] ?: iconAliases["dark"]!!
            val pm = context.packageManager
            for ((_, cls) in iconAliases) {
                val newState = if (cls == target) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, cls),
                    newState,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}

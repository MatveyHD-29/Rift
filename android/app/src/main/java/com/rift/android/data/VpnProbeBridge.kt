package com.rift.android.data

interface VpnProbeDelegate {
    fun isConnected(): Boolean
    fun measureActiveUnifiedDelay(): Int
    fun measureProxyDelay(tag: String): Int
}

object VpnProbeBridge {
    @Volatile
    var delegate: VpnProbeDelegate? = null
}

# Keep hev-socks5-tunnel JNI native bridge
-keep class hev.htproxy.** { *; }

# Keep Android entry points referenced from AndroidManifest.xml
-keep class com.rift.android.MainActivity { *; }
-keep class com.rift.android.vpn.RiftVpnService { *; }
-keep class com.rift.android.vpn.RiftWidgetProvider { *; }
-keep class com.rift.android.vpn.RiftTileService { *; }
-keep class com.rift.android.data.SubscriptionRefreshWorker { *; }

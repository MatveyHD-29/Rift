package com.rift.android.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    @Test
    fun schemaV2RoundTripPreservesTextAnimationAndValidatesEnums() {
        val p1 = Profile(
            id = "srv1",
            name = "DE-Main",
            originalName = "DE-Orig",
            customName = true,
            source = "sub1",
            type = "vless",
            server = "198.51.100.1",
            serverPort = 443,
            outboundJson = """{"type":"vless","server":"198.51.100.1","server_port":443,"uuid":"11111111-1111-1111-1111-111111111111"}"""
        )
        val orig = AppState(
            profiles = listOf(p1),
            subscriptions = listOf(Subscription(id = "sub1", name = "MySub", url = "https://example.com/sub")),
            activeProfileId = "srv1",
            mode = "rules",
            theme = "light",
            appIcon = "light",
            speedUnit = "bits",
            textAnimation = false,
            secureDns = "quad9-doh",
            utlsFingerprint = "safari",
            tlsFragment = true,
            subUpdateHours = 6,
            appFilterMode = "bypass",
            selectedApps = listOf("com.example.bank")
        )

        val exported = BackupCodec.exportBackupJson(orig)
        val root = JSONObject(exported)
        assertEquals(2, root.getInt("schemaVersion"))
        assertFalse(root.getJSONObject("settings").getBoolean("textAnimation"))

        val restored = BackupCodec.parseBackupJson(exported).transform(AppState())
        assertFalse("textAnimation=false must survive round-trip", restored.textAnimation)
        assertEquals("light", restored.theme)
        assertEquals("bits", restored.speedUnit)
        assertEquals("quad9-doh", restored.secureDns)
        assertEquals("safari", restored.utlsFingerprint)
        assertEquals("bypass", restored.appFilterMode)
    }

    @Test
    fun sanitizesOutboundsAndRejectsInvalidEnumsOnImport() {
        val crafted = """
        {
          "schemaVersion": 2,
          "profiles": [
            {
              "id": "../bad_id",
              "name": "BadDirect",
              "outbound": { "type": "direct", "server": "1.1.1.1", "server_port": 443 }
            },
            {
              "id": "../ok_1",
              "name": "CleanVless",
              "outbound": {
                "type": "vless",
                "server": "198.51.100.5",
                "server_port": 443,
                "uuid": "11111111-1111-1111-1111-111111111111",
                "tls": { "enabled": true, "certificate_path": "/etc/passwd" }
              }
            }
          ],
          "settings": {
            "theme": "neon-bogus",
            "appIcon": "rainbow",
            "speedUnit": "furlongs",
            "secureDns": "evil-dns"
          },
          "android": {
            "appFilterMode": "hack"
          }
        }
        """.trimIndent()

        val imported = BackupCodec.parseBackupJson(crafted)
        assertEquals(1, imported.profilesCount)
        val restored = imported.transform(AppState())
        assertEquals("ok_1", restored.profiles[0].id)
        assertFalse(JSONObject(restored.profiles[0].outboundJson).getJSONObject("tls").has("certificate_path"))
        assertEquals("dark", restored.theme)
        assertEquals("dark", restored.appIcon)
        assertEquals("bytes", restored.speedUnit)
        assertEquals("auto", restored.secureDns)
        assertEquals("all", restored.appFilterMode)
    }
}

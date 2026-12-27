package com.rift.android.data

import android.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfileParserTest {

    @Test
    fun parseAllMajorProtocolsIncludingWireGuardAndCyrillic() {
        val vmessJson = JSONObject()
            .put("v", "2")
            .put("ps", "VMess-Москва")
            .put("add", "198.51.100.2")
            .put("port", "443")
            .put("id", "22222222-2222-2222-2222-222222222222")
            .put("aid", "0")
            .put("scy", "auto")
            .put("net", "ws")
            .put("path", "/ws")
            .put("host", "ws.example.com")
            .put("tls", "tls")
            .put("sni", "ws.example.com")
            .toString()
        val vmessUri = "vmess://" + Base64.encodeToString(vmessJson.toByteArray(), Base64.NO_WRAP)
        val ssUserInfo = Base64.encodeToString("aes-256-gcm:mysecret".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val bundle = listOf(
            "# comment line",
            "vless://11111111-1111-1111-1111-111111111111@198.51.100.1:443?encryption=none&security=tls&sni=vless.example&fp=firefox#%D0%9C%D0%BE%D1%81%D0%BA%D0%B2%D0%B0-%D0%A1%D0%B5%D1%80%D0%B2%D0%B5%D1%80",
            vmessUri,
            "ss://$ssUserInfo@198.51.100.3:8388#SS-Node",
            "trojan://trojanpass@198.51.100.4:443?sni=tr.example#Trojan-Node",
            "hy2://hy2pass@198.51.100.5:443?sni=hy2.example&insecure=1#HY2-Node",
            "tuic://33333333-3333-3333-3333-333333333333:tuicpass@198.51.100.6:443?sni=tuic.example#TUIC-Node",
            "socks5://user:pass@198.51.100.7:1080#SOCKS-Node",
            "http://huser:hpass@198.51.100.8:3128#HTTP-Node",
            "wg://AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA%3D@198.51.100.9:51820?publickey=BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB%3D&address=10.0.0.2/32&mtu=1280&reserved=1,2,3#WG-Node",
            "naive+https://alice:s3cr3t@198.51.100.10:443#Naive-Node"
        ).joinToString("\n")

        val (profiles, rejected) = ProfileParser.parseMany("\uFEFF$bundle")
        assertEquals(0, rejected)
        assertEquals(10, profiles.size)

        val byType = profiles.associateBy { it.type }
        assertEquals("Москва-Сервер", byType["vless"]!!.name)
        assertEquals("VMess-Москва", byType["vmess"]!!.name)
        assertNotNull(byType["shadowsocks"])
        assertNotNull(byType["trojan"])
        assertTrue(byType["hysteria2"]!!.isInsecureTls)
        assertNotNull(byType["tuic"])
        assertNotNull(byType["socks"])
        assertNotNull(byType["http"])
        assertNotNull(byType["naive"])

        val wg = byType["wireguard"]!!
        val wgOb = JSONObject(wg.outboundJson)
        assertEquals("198.51.100.9", wgOb.getString("server"))
        assertEquals(51820, wgOb.getInt("server_port"))
        assertEquals("BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=", wgOb.getString("peer_public_key"))
        assertEquals(1280, wgOb.getInt("mtu"))
        assertEquals(3, wgOb.getJSONArray("reserved").length())
    }

    @Test
    fun rejectsExplicitZeroPortAndUnbalancedBrackets() {
        val malformed = listOf(
            "hy2://pass@198.51.100.1:0",
            "http://[invalid-ipv6:80",
            "http://invalid-ipv6]:80",
            "trojan://@:99999",
            "vless://",
            "ss://broken",
            "wireguard://missingpubkey@198.51.100.1:51820"
        ).joinToString("\n")

        val (profiles, rejected) = ProfileParser.parseMany(malformed)
        assertEquals(0, profiles.size)
        assertEquals(7, rejected)
    }

    @Test
    fun sanitizesImportedSingBoxOutboundJson() {
        val directOb = JSONObject().put("type", "direct").put("server", "1.1.1.1").put("server_port", 443)
        assertNull("direct outbound must be rejected", ProfileParser.sanitizeImportedOutbound(directOb))

        val vlessWithPaths = JSONObject()
            .put("type", "vless")
            .put("server", "198.51.100.1")
            .put("server_port", 443)
            .put("uuid", "11111111-1111-1111-1111-111111111111")
            .put("certificate_path", "/etc/passwd")
            .put(
                "tls",
                JSONObject()
                    .put("enabled", true)
                    .put("certificate_path", "/data/secret.pem")
                    .put("key_path", "/data/key.pem")
            )
        val clean = ProfileParser.sanitizeImportedOutbound(vlessWithPaths)
        assertNotNull(clean)
        assertFalse(clean!!.has("certificate_path"))
        assertFalse(clean.getJSONObject("tls").has("certificate_path"))
        assertFalse(clean.getJSONObject("tls").has("key_path"))
    }
}

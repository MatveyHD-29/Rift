package com.rift.android.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SingBoxCompilerTest {

    private fun sampleProfile(
        id: String = "p1",
        type: String = "vless",
        name: String = "Node1"
    ): Profile {
        val ob = JSONObject()
            .put("type", type)
            .put("server", "198.51.100.10")
            .put("server_port", 443)
        if (type == "vless") {
            ob.put("uuid", "11111111-1111-1111-1111-111111111111")
            ob.put("tls", JSONObject().put("enabled", true).put("server_name", "node1.example"))
        }
        return Profile(id = id, name = name, type = type, server = "198.51.100.10", serverPort = 443, outboundJson = ob.toString())
    }

    @Test
    fun rejectsTraversalGeositeGeoipWarnsIpAsnAndFiltersInvalidCidr() {
        val p1 = sampleProfile()
        val state = AppState(
            profiles = listOf(p1),
            activeProfileId = p1.id,
            mode = "rules",
            routing = RoutingState(
                defaultPolicy = "PROXY",
                groups = listOf(
                    RuleGroup(
                        "TestGroup",
                        "DIRECT",
                        true,
                        "globe",
                        listOf(
                            RuleEntry("GEOSITE", "../../evil/payload", "DIRECT"),
                            RuleEntry("GEOIP", "../bad", "DIRECT"),
                            RuleEntry("IP-ASN", "13335", "DIRECT"),
                            RuleEntry("IP-CIDR", "999.999.999.999/99", "DIRECT"),
                            RuleEntry("IP-CIDR", "198.51.100.0/24", "DIRECT"),
                            RuleEntry("GEOSITE", "category-ads-all", "DIRECT")
                        )
                    )
                )
            )
        )
        val warnings = mutableListOf<String>()
        val (jsonStr, _) = SingBoxCompiler.compileSingBoxConfig(
            state, 10808, 9090, "sec", "/tmp/cache.db", warningsOut = warnings
        )
        val cfg = JSONObject(jsonStr)
        val route = cfg.getJSONObject("route")
        val ruleSets = route.getJSONArray("rule_set")
        val ruleSetsStr = ruleSets.toString()
        val rulesStr = route.getJSONArray("rules").toString()

        assertFalse("Traversal GEOSITE must be rejected", ruleSetsStr.contains("../../"))
        assertFalse("Traversal GEOIP must be rejected", ruleSetsStr.contains("../bad"))
        assertFalse("Invalid CIDR must be rejected", rulesStr.contains("999.999.999.999"))
        assertTrue("Valid CIDR must be emitted", rulesStr.contains("198.51.100.0/24"))
        assertEquals(1, ruleSets.length())
        assertEquals("proxy", ruleSets.getJSONObject(0).getString("download_detour"))
        assertTrue("Expected warnings for traversal, IP-ASN, and invalid CIDR", warnings.size == 4)
        assertTrue(warnings.any { "IP-ASN" in it })
    }

    @Test
    fun placesUdp443AndQuicAfterUserDirectRulesAndEmitsRejectNxdomain() {
        val p1 = sampleProfile()
        val state = AppState(
            profiles = listOf(p1),
            activeProfileId = p1.id,
            mode = "rules",
            routing = RoutingState(
                defaultPolicy = "PROXY",
                groups = listOf(
                    RuleGroup("RU", "DIRECT", true, "globe", listOf(RuleEntry("DOMAIN-SUFFIX", "yandex.ru", "DIRECT"))),
                    RuleGroup("Ads", "REJECT", true, "shield", listOf(RuleEntry("DOMAIN-SUFFIX", "ads.example", "REJECT")))
                )
            )
        )
        val (jsonStr, _) = SingBoxCompiler.compileSingBoxConfig(state, 10808, 9090, "sec", "/tmp/cache.db")
        val cfg = JSONObject(jsonStr)
        val rules = cfg.getJSONObject("route").getJSONArray("rules")
        var directIdx = -1
        var quicIdx = -1
        for (i in 0 until rules.length()) {
            val s = rules.getJSONObject(i).toString()
            if ("yandex.ru" in s && directIdx == -1) directIdx = i
            if ("\"protocol\":\"quic\"" in s && quicIdx == -1) quicIdx = i
        }
        assertTrue("User DIRECT rule must precede global QUIC reject", directIdx in 0 until quicIdx)

        val dns = cfg.getJSONObject("dns")
        assertTrue("independent_cache must be true", dns.getBoolean("independent_cache"))
        val dnsRulesStr = dns.getJSONArray("rules").toString()
        assertTrue("REJECT domain must emit NXDOMAIN DNS rule", dnsRulesStr.contains("ads.example") && dnsRulesStr.contains("NXDOMAIN"))
    }

    @Test
    fun upgradesUdpDnsToDohWhenActiveOutboundIsHttpAndSupportsMixedAuth() {
        val httpProfile = sampleProfile(id = "h1", type = "http", name = "HTTP-Proxy")
        val state = AppState(
            profiles = listOf(httpProfile),
            activeProfileId = "h1",
            mode = "proxy",
            secureDns = "udp"
        )
        val (jsonStr, _) = SingBoxCompiler.compileSingBoxConfig(
            state, 10808, 9090, "sec", "/tmp/cache.db",
            proxyUser = "u1", proxyPass = "p1"
        )
        val cfg = JSONObject(jsonStr)
        val dnsServers = cfg.getJSONObject("dns").getJSONArray("servers")
        var remoteType = ""
        for (i in 0 until dnsServers.length()) {
            val s = dnsServers.getJSONObject(i)
            if (s.optString("tag") == "dns-remote") remoteType = s.optString("type")
        }
        assertEquals("HTTP outbound + udp DNS must upgrade to DoH", "https", remoteType)

        val mixed = cfg.getJSONArray("inbounds").getJSONObject(0)
        val users = mixed.getJSONArray("users")
        assertEquals("u1", users.getJSONObject(0).getString("username"))
        assertEquals("p1", users.getJSONObject(0).getString("password"))
    }
}

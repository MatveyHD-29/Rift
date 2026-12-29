package com.rift.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object SingBoxCompiler {

    private val SAFE_RULESET_CODE = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    fun defaultGroups(): List<RuleGroup> = listOf(
        RuleGroup(
            id = "ru-direct",
            name = "RU",
            policy = "DIRECT",
            enabled = true,
            icon = "globe",
            rules = listOf(
                // Госсектор и образование
                RuleEntry("DOMAIN-SUFFIX", "gosuslugi.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "gu-st.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "gov.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "nalog.gov.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "nalog.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mos.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mosreg.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "emias.info", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mosmetro.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mosgortrans.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mcko.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "cbr.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "pochta.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rzd.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rt.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "voskhod.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "garant.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "edu.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "fipi.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "xn--80abucjiibhv9a.xn--p1ai", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "shkolkovo.online", "DIRECT"),
                // Банки и платежи
                RuleEntry("DOMAIN-SUFFIX", "sberbank.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "tbank.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "tbank-online.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "tinkoff.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "cdn-tinkoff.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "t-static.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "t-static-online.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "nspk.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mirconnect.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vtb.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "alfabank.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "gazprombank.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "raiffeisen.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "sovcombank.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "psbank.ru", "DIRECT"),
                // Маркетплейсы и сервисы
                RuleEntry("DOMAIN-SUFFIX", "ozon.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "ozon.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "ozonusercontent.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "wildberries.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "wb.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "wbbasket.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "geobasket.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "avito.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "avito.st", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "dns-shop.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "yandex.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "yandex.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "yandex.net", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "yastatic.net", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "ya.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "kinopoisk.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vk.com", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vk.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vk-portal.net", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vkuserphoto.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "vkuser.net", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "ok.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "okcdn.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mail.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rambler.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rutube.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rutubelist.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "rtbcdn.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "max.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "oneme.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "2gis.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "mts.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "megafon.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "beeline.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "t2.ru", "DIRECT"),
                RuleEntry("DOMAIN-SUFFIX", "tele2.ru", "DIRECT")
            )
        )
    )

    fun presetGroup(preset: String): RuleGroup? = when (preset.trim().lowercase()) {
        "ru" -> defaultGroups().first()
        "ai" -> RuleGroup(
            id = "ai-proxy",
            name = "AI",
            policy = "PROXY",
            enabled = true,
            icon = "gemini",
            rules = listOf(
                RuleEntry("DOMAIN-SUFFIX", "gemini.google.com", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "aistudio.google.com", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "openai.com", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "chatgpt.com", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "claude.ai", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "anthropic.com", "PROXY"),
                RuleEntry("DOMAIN-SUFFIX", "perplexity.ai", "PROXY")
            )
        )
        "ads" -> RuleGroup(
            id = "ads-reject",
            name = "Реклама",
            policy = "REJECT",
            enabled = true,
            icon = "shield",
            rules = listOf(RuleEntry("GEOSITE", "category-ads-all", "REJECT"))
        )
        else -> null
    }

    fun applyPreset(routing: RoutingState, preset: String): RoutingState {
        val g = presetGroup(preset) ?: return routing
        return saveGroup(routing, g.name, g)
    }

    fun autoIconForName(name: String): String {
        val low = name.lowercase()
        return when {
            "gemini" in low -> "gemini"
            "google" in low -> "google"
            "youtube" in low || "youtu" in low -> "youtube"
            "telegram" in low -> "telegram"
            "discord" in low -> "discord"
            "tiktok" in low || "instagram" in low || "social" in low -> "social"
            "game" in low || "steam" in low || "игр" in low -> "game"
            "bank" in low || "банк" in low -> "bank"
            "ad" in low || "block" in low || "рекл" in low -> "shield"
            "ru" in low || "рф" in low || "росс" in low -> "globe"
            else -> "globe"
        }
    }

    private fun dedupeEntries(entries: List<RuleEntry>, policy: String): List<RuleEntry> {
        val seen = linkedSetOf<String>()
        val out = mutableListOf<RuleEntry>()
        for (e in entries) {
            val k = e.kind.trim().uppercase()
            val v = e.value.trim()
            if (k.isEmpty() || v.isEmpty()) continue
            val key = "$k\u0000${v.lowercase()}"
            if (seen.add(key)) {
                out.add(RuleEntry(k, v, policy, e.extra.trim()))
            }
        }
        return out
    }

    fun saveGroup(routing: RoutingState, originalName: String, group: RuleGroup): RoutingState {
        val cleanName = group.name.trim()
        if (cleanName.isEmpty()) return routing
        val pol = group.policy.trim().ifEmpty { "PROXY" }
        val clean = group.copy(
            name = cleanName,
            policy = pol,
            icon = group.icon.trim().ifEmpty { autoIconForName(cleanName) },
            rules = dedupeEntries(group.rules, pol)
        )
        val target = originalName.trim().ifEmpty { cleanName }
        val idx = routing.groups.indexOfFirst { it.name.equals(target, ignoreCase = true) }
        val next = routing.groups.toMutableList()
        if (idx >= 0) {
            next[idx] = clean.copy(id = next[idx].id)
        } else {
            next.add(clean)
        }
        return routing.copy(groups = next)
    }

    fun toggleGroup(routing: RoutingState, name: String, enabled: Boolean): RoutingState {
        return routing.copy(
            groups = routing.groups.map { g ->
                if (g.name.equals(name, ignoreCase = true)) g.copy(enabled = enabled) else g
            }
        )
    }

    fun deleteGroup(routing: RoutingState, name: String): RoutingState {
        return routing.copy(
            groups = routing.groups.filterNot { it.name.equals(name, ignoreCase = true) }
        )
    }

    fun addRulesToGroup(
        routing: RoutingState,
        groupName: String,
        policy: String,
        icon: String,
        entries: List<RuleEntry>
    ): RoutingState {
        val cleanName = groupName.trim()
        if (cleanName.isEmpty() || entries.isEmpty()) return routing
        val idx = routing.groups.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        val next = routing.groups.toMutableList()
        if (idx >= 0) {
            val g = next[idx]
            next[idx] = g.copy(rules = dedupeEntries(g.rules + entries, g.policy))
        } else {
            val pol = policy.trim().ifEmpty { "PROXY" }
            next.add(
                RuleGroup(
                    name = cleanName,
                    policy = pol,
                    enabled = true,
                    icon = icon.ifBlank { autoIconForName(cleanName) },
                    rules = dedupeEntries(entries, pol)
                )
            )
        }
        return routing.copy(groups = next)
    }

    /**
     * Converts a legacy 2.5.8 / Shadowrocket .conf string into JSON RoutingState
     * exclusively during backup migration.
     */
    fun parseLegacyConfToRouting(text: String): RoutingState {
        var defaultPolicy = "PROXY"
        val groups = mutableListOf<RuleGroup>()
        val implicit = linkedMapOf<String, MutableList<RuleEntry>>()
        var inRule = false
        var curName = ""
        var curPolicy = "PROXY"
        var curEnabled = true
        var curIcon = "globe"
        var curRules: MutableList<RuleEntry>? = null

        fun flushCur() {
            val rules = curRules ?: return
            if (curName.isNotEmpty()) {
                groups.add(
                    RuleGroup(
                        name = curName,
                        policy = curPolicy,
                        enabled = curEnabled,
                        icon = curIcon,
                        rules = dedupeEntries(rules, curPolicy)
                    )
                )
            }
            curRules = null
            curName = ""
        }

        for (raw in text.replace("\r\n", "\n").lines()) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                flushCur()
                inRule = line.equals("[Rule]", ignoreCase = true)
                continue
            }
            if (!inRule) continue
            if (line.startsWith("# @group ")) {
                flushCur()
                curName = ""
                curPolicy = "PROXY"
                curEnabled = true
                curIcon = ""
                for (part in line.removePrefix("# @group ").split("|")) {
                    val kv = part.trim().split("=", limit = 2)
                    if (kv.size == 2) {
                        when (kv[0].trim().lowercase()) {
                            "name" -> curName = kv[1].trim()
                            "policy" -> curPolicy = kv[1].trim()
                            "enabled" -> curEnabled = kv[1].trim() != "false"
                            "icon" -> curIcon = kv[1].trim()
                        }
                    }
                }
                if (curIcon.isEmpty()) curIcon = autoIconForName(curName)
                curRules = mutableListOf()
                continue
            }
            if (line.startsWith("# @endgroup")) {
                flushCur()
                continue
            }
            if (line.startsWith("#") || line.startsWith(";") || line.startsWith("//")) {
                if (curRules != null) {
                    val parts = line.removePrefix("#").trim().split(",").map { it.trim() }
                    if (parts.size >= 3) {
                        val k = parts[0].uppercase()
                        if (k != "FINAL" && k != "MATCH" && parts[1].isNotEmpty()) {
                            curRules!!.add(RuleEntry(k, parts[1], curPolicy))
                        }
                    }
                }
                continue
            }
            val parts = line.split(",").map { it.trim() }
            val k = parts[0].uppercase()
            if ((k == "FINAL" || k == "MATCH") && parts.size >= 2) {
                defaultPolicy = if (parts[1].equals("DIRECT", ignoreCase = true)) "DIRECT" else "PROXY"
                continue
            }
            if (parts.size < 3 || parts[1].isEmpty() || parts[2].isEmpty()) continue
            if (curRules != null) {
                curRules!!.add(RuleEntry(k, parts[1], curPolicy))
            } else {
                val pol = parts[2]
                implicit.getOrPut(pol) { mutableListOf() }.add(RuleEntry(k, parts[1], pol))
            }
        }
        flushCur()
        for ((pol, entries) in implicit) {
            val label = when (pol.uppercase()) {
                "DIRECT" -> "Напрямую"
                "PROXY" -> "Через VPN"
                "REJECT", "REJECT-DROP" -> "Блокировка"
                else -> pol
            }
            groups.add(RuleGroup(name = label, policy = pol, enabled = true, icon = autoIconForName(label), rules = dedupeEntries(entries, pol)))
        }
        return if (groups.isEmpty()) RoutingState(defaultPolicy = defaultPolicy) else RoutingState(defaultPolicy = defaultPolicy, groups = groups)
    }

    /**
     * Compiles Rift AppState into a fast sing-box 1.14.9 JSON config.
     */
    fun compileSingBoxConfig(
        state: AppState,
        proxyPort: Int,
        apiPort: Int,
        apiSecret: String,
        cacheDbPath: String,
        useLocalDirectFallback: Boolean = false,
        directDnsServer: String = "",
        naiveLocalPorts: Map<String, Int> = emptyMap(),
        warningsOut: MutableList<String>? = null,
        proxyUser: String = "",
        proxyPass: String = ""
    ): Pair<String, Map<String, String>> {
        val routeLabels = mutableMapOf(
            "direct" to "Напрямую",
            "reject" to "Блокировка",
            "proxy" to "Основной VPN"
        )
        val outbounds = JSONArray()
        val endpoints = JSONArray()
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val proxyTags = mutableListOf<String>()
        val nameToTag = mutableMapOf<String, String>()
        var activeNodeTag = ""
        var activeIsHttp = false

        for (p in state.profiles) {
            val tag = "node-${p.id}"
            val ob = runCatching { JSONObject(p.outboundJson) }.getOrNull() ?: continue
            ob.put("tag", tag)
            val type = ob.optString("type").lowercase()
            if (type == "naive") {
                val localPort = naiveLocalPorts[p.id] ?: continue
                outbounds.put(
                    JSONObject()
                        .put("type", "socks")
                        .put("tag", tag)
                        .put("server", "127.0.0.1")
                        .put("server_port", localPort)
                        .put("version", "5")
                        .put("tcp_keep_alive", "30s")
                        .put("tcp_keep_alive_interval", "15s")
                        .put("connect_timeout", "15s")
                )
            } else if (type == "wireguard") {
                val peer = JSONObject()
                    .put("address", ob.optString("server"))
                    .put("port", ob.optInt("server_port"))
                    .put("public_key", ob.optString("peer_public_key"))
                    .put("allowed_ips", JSONArray().put("0.0.0.0/0").put("::/0"))
                if (ob.has("pre_shared_key")) peer.put("pre_shared_key", ob.optString("pre_shared_key"))
                if (ob.has("reserved")) peer.put("reserved", ob.optJSONArray("reserved"))
                val ep = JSONObject()
                    .put("type", "wireguard")
                    .put("tag", tag)
                    .put("private_key", ob.optString("private_key"))
                    .put("address", ob.optJSONArray("address") ?: JSONArray())
                    .put("peers", JSONArray().put(peer))
                if (ob.has("mtu")) ep.put("mtu", ob.optInt("mtu"))
                endpoints.put(ep)
            } else {
                if (type in setOf("http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls")) {
                    if (!ob.has("tcp_keep_alive")) ob.put("tcp_keep_alive", "30s")
                    if (!ob.has("tcp_keep_alive_interval")) ob.put("tcp_keep_alive_interval", "15s")
                    if (!ob.has("connect_timeout")) {
                        val timeout = if (type == "http" || type == "anytls" || ob.has("detour")) "15s" else "10s"
                        ob.put("connect_timeout", timeout)
                    }
                }
                val tls = ob.optJSONObject("tls")
                if (tls != null && tls.optBoolean("enabled", false) && type in setOf("vless", "vmess", "trojan", "http", "anytls")) {
                    val existingUtls = tls.optJSONObject("utls")
                    if (existingUtls != null) {
                        if (existingUtls.has("enabled") && !existingUtls.optBoolean("enabled", true)) {
                            tls.remove("utls")
                        }
                    } else {
                        val fp = state.utlsFingerprint.trim().lowercase().ifEmpty { "chrome" }
                        if (fp != "off") {
                            tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                        }
                    }
                    val isReality = tls.optJSONObject("reality")?.optBoolean("enabled", false) == true
                    if (state.tlsFragment && !isReality) {
                        tls.put("record_fragment", true)
                    }
                }
                outbounds.put(ob)
            }
            proxyTags.add(tag)
            routeLabels[tag] = p.name
            nameToTag[p.name.uppercase()] = tag
            if (p.id == state.activeProfileId) {
                activeNodeTag = tag
                if (type == "http" || type == "https") activeIsHttp = true
            }
        }
        if (activeNodeTag.isEmpty() && proxyTags.isNotEmpty()) {
            activeNodeTag = proxyTags.first()
            val firstType = state.profiles.firstOrNull()?.type?.lowercase()
            if (firstType == "http" || firstType == "https") activeIsHttp = true
        }

        val fallbackTag = if (state.fallbackProfileId.isNotBlank() &&
            "node-${state.fallbackProfileId}" != activeNodeTag &&
            "node-${state.fallbackProfileId}" in proxyTags
        ) "node-${state.fallbackProfileId}" else ""

        if (fallbackTag.isNotEmpty() && activeNodeTag.isNotEmpty()) {
            outbounds.put(
                JSONObject()
                    .put("type", "urltest")
                    .put("tag", "proxy-auto")
                    .put("outbounds", JSONArray().put(activeNodeTag).put(fallbackTag))
                    .put("url", "https://www.gstatic.com/generate_204")
                    .put("interval", "1m")
                    .put("tolerance", 2000)
            )
        }

        val selectorOutbounds = JSONArray()
        if (proxyTags.isEmpty()) {
            selectorOutbounds.put("direct")
        } else {
            if (fallbackTag.isNotEmpty()) selectorOutbounds.put("proxy-auto")
            proxyTags.forEach { selectorOutbounds.put(it) }
        }
        val selector = JSONObject()
            .put("type", "selector")
            .put("tag", "proxy")
            .put("outbounds", selectorOutbounds)
        if (fallbackTag.isNotEmpty()) selector.put("default", "proxy-auto")
        else if (activeNodeTag.isNotEmpty()) selector.put("default", activeNodeTag)
        outbounds.put(selector)

        val useRemoteDns = activeNodeTag.isNotEmpty()
        val effectiveSecureDns = if (activeIsHttp && state.secureDns == "udp") "cloudflare-doh" else state.secureDns
        val dnsServers = JSONArray()
            .put(buildDirectDnsServer(useLocalDirectFallback, directDnsServer, "dns-direct"))
        if (useRemoteDns) {
            dnsServers.put(buildRemoteDnsServer(effectiveSecureDns, "dns-remote"))
            if (effectiveSecureDns.isBlank() || effectiveSecureDns == "auto") {
                dnsServers.put(buildRemoteDnsServer("google-doh", "dns-remote-fallback"))
            }
        }

        // Collect all non-IP VPN server domains so sidecars (libnaive.so) and outbounds
        // never deadlock resolving or routing their own server hostname through the tunnel.
        val serverDomains = linkedSetOf<String>()
        for (p in state.profiles) {
            val h = p.server.trim().trim('[', ']').lowercase()
            if (h.isNotEmpty() && !h.all { it.isDigit() || it == '.' } && !h.contains(':')) {
                serverDomains.add(h)
            }
        }

        val ruleSets = linkedMapOf<String, JSONObject>()
        val rawRules = mutableListOf<JSONObject>()
        rawRules.add(JSONObject().put("action", "sniff"))
        rawRules.add(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
        rawRules.add(JSONObject().put("ip_is_private", true).put("action", "route").put("outbound", "direct"))
        if (serverDomains.isNotEmpty()) {
            val domArr = JSONArray()
            serverDomains.forEach { domArr.put(it) }
            rawRules.add(JSONObject().put("domain", domArr).put("action", "route").put("outbound", "direct"))
        }
        rawRules.add(JSONObject().put("ip_version", 6).put("action", "reject"))

        var finalOutbound = if (activeNodeTag.isNotEmpty()) "proxy" else "direct"
        val dnsUserRules = mutableListOf<JSONObject>()

        if (state.mode == "rules") {
            if (state.routing.defaultPolicy.equals("DIRECT", ignoreCase = true)) {
                finalOutbound = "direct"
            }
            for (g in state.routing.groups) {
                if (!g.enabled) continue
                val pol = g.policy.uppercase()
                val target = when (pol) {
                    "DIRECT" -> "direct"
                    "REJECT", "REJECT-DROP" -> "reject"
                    "PROXY" -> if (activeNodeTag.isNotEmpty()) "proxy" else "direct"
                    else -> nameToTag[pol] ?: if (activeNodeTag.isNotEmpty()) "proxy" else "direct"
                }
                for (entry in g.rules) {
                    val obj = buildSingBoxRule(entry, target, ruleSets, warningsOut) ?: continue
                    rawRules.add(obj)
                    if (target == "reject") {
                        when (entry.kind.uppercase()) {
                            "DOMAIN" -> dnsUserRules.add(
                                JSONObject().put("domain", JSONArray().put(entry.value))
                                    .put("action", "predefined").put("rcode", "NXDOMAIN")
                            )
                            "DOMAIN-SUFFIX" -> dnsUserRules.add(
                                JSONObject().put("domain_suffix", JSONArray().put(entry.value.removePrefix(".")))
                                    .put("action", "predefined").put("rcode", "NXDOMAIN")
                            )
                            "DOMAIN-KEYWORD" -> dnsUserRules.add(
                                JSONObject().put("domain_keyword", JSONArray().put(entry.value))
                                    .put("action", "predefined").put("rcode", "NXDOMAIN")
                            )
                            "GEOSITE" -> {
                                val rs = obj.optJSONArray("rule_set")
                                if (rs != null && rs.length() > 0) {
                                    val copy = JSONArray()
                                    for (i in 0 until rs.length()) copy.put(rs.getString(i))
                                    dnsUserRules.add(
                                        JSONObject().put("rule_set", copy)
                                            .put("action", "predefined").put("rcode", "NXDOMAIN")
                                    )
                                }
                            }
                        }
                    } else if (useRemoteDns) {
                        val dnsSrv = if (target == "direct") "dns-direct" else "dns-remote"
                        when (entry.kind.uppercase()) {
                            "DOMAIN" -> dnsUserRules.add(
                                JSONObject().put("domain", JSONArray().put(entry.value))
                                    .put("action", "route").put("server", dnsSrv)
                            )
                            "DOMAIN-SUFFIX" -> dnsUserRules.add(
                                JSONObject().put("domain_suffix", JSONArray().put(entry.value.removePrefix(".")))
                                    .put("action", "route").put("server", dnsSrv)
                            )
                            "DOMAIN-KEYWORD" -> dnsUserRules.add(
                                JSONObject().put("domain_keyword", JSONArray().put(entry.value))
                                    .put("action", "route").put("server", dnsSrv)
                            )
                            "GEOSITE" -> {
                                val rs = obj.optJSONArray("rule_set")
                                if (rs != null && rs.length() > 0) {
                                    val copy = JSONArray()
                                    for (i in 0 until rs.length()) copy.put(rs.getString(i))
                                    dnsUserRules.add(
                                        JSONObject().put("rule_set", copy)
                                            .put("action", "route").put("server", dnsSrv)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Global QUIC/UDP443 & DoT TCP/853 fallback rejection placed AFTER user DIRECT/node rules (CAN-21, CAN-39)
        if (activeNodeTag.isNotEmpty()) {
            rawRules.add(JSONObject().put("network", "udp").put("port", 443).put("action", "reject"))
            rawRules.add(JSONObject().put("protocol", "quic").put("action", "reject"))
            rawRules.add(JSONObject().put("network", "tcp").put("port", 853).put("action", "reject"))
            if (activeIsHttp) {
                rawRules.add(JSONObject().put("network", "udp").put("action", "reject"))
            }
        }

        val dnsRules = JSONArray()
        dnsRules.put(
            JSONObject()
                .put("query_type", JSONArray().put("AAAA"))
                .put("action", "predefined")
                .put("rcode", "NOERROR")
        )
        if (serverDomains.isNotEmpty()) {
            val domArr = JSONArray()
            serverDomains.forEach { domArr.put(it) }
            dnsRules.put(
                JSONObject()
                    .put("domain", domArr)
                    .put("action", "route")
                    .put("server", "dns-direct")
            )
        }
        if (dnsUserRules.isNotEmpty()) {
            for (dr in compactDnsRules(dnsUserRules)) {
                dnsRules.put(dr)
            }
        }
        val dnsFinal = when {
            !useRemoteDns -> "dns-direct"
            state.mode == "rules" && finalOutbound == "direct" -> "dns-direct"
            else -> "dns-remote"
        }

        val dns = JSONObject()
            .put("servers", dnsServers)
            .put("rules", dnsRules)
            .put("final", dnsFinal)
            .put("strategy", "ipv4_only")
            .put("independent_cache", true)

        val compacted = compactRules(rawRules)
        val route = JSONObject()
            .put("auto_detect_interface", false)
            .put("default_domain_resolver", "dns-direct")
            .put("rules", JSONArray(compacted))
            .put("final", finalOutbound)

        if (ruleSets.isNotEmpty()) {
            val setsArr = JSONArray()
            ruleSets.values.forEach { setsArr.put(it) }
            route.put("rule_set", setsArr)
        }

        val mixedInbound = JSONObject()
            .put("type", "mixed")
            .put("tag", "mixed-in")
            .put("listen", "127.0.0.1")
            .put("listen_port", proxyPort)
        if (proxyUser.isNotEmpty() && proxyPass.isNotEmpty()) {
            mixedInbound.put(
                "users",
                JSONArray().put(JSONObject().put("username", proxyUser).put("password", proxyPass))
            )
        }
        val inbounds = JSONArray().put(mixedInbound)

        // Omit cache_file (matching Windows compile.go) so sing-box never overrides selector.default
        // with a previously cached server from cache.db after switching profiles.
        val experimental = JSONObject()
            .put("clash_api", JSONObject().put("external_controller", "127.0.0.1:$apiPort").put("secret", apiSecret))

        val root = JSONObject()
            .put("log", JSONObject().put("level", "warn").put("timestamp", true))
            .put("dns", dns)
            .put("inbounds", inbounds)
            .put("outbounds", outbounds)
            .put("route", route)
            .put("experimental", experimental)
        if (endpoints.length() > 0) root.put("endpoints", endpoints)

        return root.toString(2) to routeLabels
    }

    private fun buildDirectDnsServer(useLocalFallback: Boolean, directDnsServer: String, tag: String): JSONObject {
        val cleanIp = directDnsServer.trim()
        return when {
            cleanIp.isNotEmpty() -> JSONObject().put("type", "udp").put("tag", tag).put("server", cleanIp).put("server_port", 53)
            useLocalFallback -> JSONObject().put("type", "local").put("tag", tag)
            else -> JSONObject().put("type", "udp").put("tag", tag).put("server", "77.88.8.8").put("server_port", 53)
        }
    }

    private fun buildRemoteDnsServer(preset: String, tag: String): JSONObject = when (preset) {
        "google-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "8.8.8.8").put("server_port", 443).put("path", "/dns-query").put("detour", "proxy")
        "quad9-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "9.9.9.9").put("server_port", 443).put("path", "/dns-query").put("detour", "proxy")
        "adguard-doh" -> JSONObject().put("type", "https").put("tag", tag).put("server", "94.140.14.14").put("server_port", 443).put("path", "/dns-query").put("detour", "proxy")
        "cloudflare-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "1.1.1.1").put("server_port", 853).put("detour", "proxy")
        "google-dot" -> JSONObject().put("type", "tls").put("tag", tag).put("server", "8.8.8.8").put("server_port", 853).put("detour", "proxy")
        "udp" -> JSONObject().put("type", "udp").put("tag", tag).put("server", "8.8.8.8").put("server_port", 53).put("detour", "proxy")
        else -> JSONObject().put("type", "https").put("tag", tag).put("server", "1.1.1.1").put("server_port", 443).put("path", "/dns-query").put("detour", "proxy")
    }

    private fun normalizeValidCidr(raw: String): String? {
        val parts = raw.split("/")
        if (parts.size > 2) return null
        val ipStr = parts[0].trim()
        if (ipStr.isEmpty()) return null
        val isV6 = ":" in ipStr
        if (!isV6) {
            val octets = ipStr.split(".")
            if (octets.size != 4 || octets.any { val n = it.toIntOrNull(); n == null || n !in 0..255 }) return null
            val prefix = if (parts.size == 2) parts[1].toIntOrNull() else 32
            if (prefix == null || prefix !in 0..32) return null
            return "$ipStr/$prefix"
        }
        val addr = runCatching { java.net.InetAddress.getByName(ipStr) }.getOrNull() ?: return null
        if (addr !is java.net.Inet6Address) return null
        val prefix = if (parts.size == 2) parts[1].toIntOrNull() else 128
        if (prefix == null || prefix !in 0..128) return null
        return "${addr.hostAddress}/$prefix"
    }

    private fun buildSingBoxRule(
        entry: RuleEntry,
        target: String,
        sets: MutableMap<String, JSONObject>,
        warningsOut: MutableList<String>? = null
    ): JSONObject? {
        val kind = entry.kind.uppercase()
        val v = entry.value.trim()
        if (v.isEmpty()) return null
        val obj = JSONObject()
        when (kind) {
            "DOMAIN" -> obj.put("domain", JSONArray().put(v))
            "DOMAIN-SUFFIX" -> obj.put("domain_suffix", JSONArray().put(v.removePrefix(".")))
            "DOMAIN-KEYWORD" -> obj.put("domain_keyword", JSONArray().put(v))
            "IP-CIDR", "IP-CIDR6" -> {
                val cidr = normalizeValidCidr(v)
                if (cidr == null) {
                    warningsOut?.add("[compiler] Пропущено некорректное правило IP-CIDR: $v")
                    return null
                }
                obj.put("ip_cidr", JSONArray().put(cidr))
            }
            "IP-ASN" -> {
                warningsOut?.add("[compiler] Правило IP-ASN ($v) не поддерживается на Android и пропущено (требуется предкомпилированный .srs)")
                return null
            }
            "GEOIP" -> {
                val code = v.lowercase()
                if (code == "private" || code == "lan") {
                    obj.put("ip_is_private", true)
                } else if (!SAFE_RULESET_CODE.matches(code)) {
                    warningsOut?.add("[compiler] Пропущено некорректное правило GEOIP: $v")
                    return null
                } else {
                    val tag = "geoip-$code"
                    sets.putIfAbsent(
                        tag,
                        JSONObject()
                            .put("tag", tag)
                            .put("type", "remote")
                            .put("format", "binary")
                            .put("url", "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-$code.srs")
                            .put("download_detour", "proxy")
                    )
                    obj.put("rule_set", JSONArray().put(tag))
                }
            }
            "GEOSITE" -> {
                val code = v.lowercase()
                if (!SAFE_RULESET_CODE.matches(code)) {
                    warningsOut?.add("[compiler] Пропущено некорректное правило GEOSITE: $v")
                    return null
                }
                val tag = "geosite-$code"
                sets.putIfAbsent(
                    tag,
                    JSONObject()
                        .put("tag", tag)
                        .put("type", "remote")
                        .put("format", "binary")
                        .put("url", "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-$code.srs")
                        .put("download_detour", "proxy")
                )
                obj.put("rule_set", JSONArray().put(tag))
            }
            else -> return null
        }
        if (target == "reject") obj.put("action", "reject")
        else obj.put("action", "route").put("outbound", target)
        return obj
    }

    private val mergeFields = setOf("domain", "domain_suffix", "domain_keyword", "ip_cidr", "rule_set")

    private fun singleMergeField(o: JSONObject): String? {
        var found: String? = null
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "action" || k == "outbound") continue
            if (k !in mergeFields) return null
            if (o.optJSONArray(k) == null) return null
            if (found != null) return null
            found = k
        }
        return found
    }

    private fun compactDnsRules(rules: List<JSONObject>): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (r in rules) {
            val f = singleMergeDnsField(r)
            if (f != null && out.isNotEmpty()) {
                val prev = out.last()
                if (prev.optString("action") == r.optString("action") &&
                    prev.optString("server") == r.optString("server") &&
                    singleMergeDnsField(prev) == f
                ) {
                    val prevArr = prev.getJSONArray(f)
                    val curArr = r.getJSONArray(f)
                    for (i in 0 until curArr.length()) prevArr.put(curArr.get(i))
                    continue
                }
            }
            out.add(r)
        }
        return out
    }

    private fun singleMergeDnsField(r: JSONObject): String? {
        val allowed = setOf("domain", "domain_suffix", "domain_keyword", "rule_set")
        var found: String? = null
        val keys = r.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "action" || k == "server") continue
            if (k !in allowed || r.optJSONArray(k) == null) return null
            if (found != null) return null
            found = k
        }
        return found
    }

    private fun compactRules(rules: List<JSONObject>): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (r in rules) {
            val f = singleMergeField(r)
            if (f != null && out.isNotEmpty()) {
                val prev = out.last()
                if (prev.optString("action") == r.optString("action") &&
                    prev.optString("outbound") == r.optString("outbound") &&
                    singleMergeField(prev) == f
                ) {
                    val dst = prev.getJSONArray(f)
                    val src = r.getJSONArray(f)
                    for (i in 0 until src.length()) dst.put(src.get(i))
                    continue
                }
            }
            out.add(r)
        }
        return out
    }
}

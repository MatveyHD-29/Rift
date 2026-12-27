package com.rift.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Unified schemaVersion 2 backup serializer & importer (with legacy v1 / 2.5.8 .conf migration).
 */
internal object BackupCodec {

    fun routingToJson(r: RoutingState): JSONObject {
        val gArr = JSONArray()
        for (g in r.groups) {
            val rulesArr = JSONArray()
            for (e in g.rules) {
                rulesArr.put(JSONObject().put("kind", e.kind).put("value", e.value))
            }
            gArr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("icon", g.icon)
                    .put("policy", g.policy)
                    .put("enabled", g.enabled)
                    .put("rules", rulesArr)
            )
        }
        return JSONObject()
            .put("defaultPolicy", if (r.defaultPolicy.equals("DIRECT", ignoreCase = true)) "DIRECT" else "PROXY")
            .put("groups", gArr)
    }

    fun routingFromJson(obj: JSONObject?): RoutingState {
        if (obj == null) return RoutingState()
        val defPol = if (obj.optString("defaultPolicy", "PROXY").equals("DIRECT", ignoreCase = true)) "DIRECT" else "PROXY"
        val groups = mutableListOf<RuleGroup>()
        val gArr = obj.optJSONArray("groups") ?: JSONArray()
        for (i in 0 until gArr.length()) {
            val go = gArr.optJSONObject(i) ?: continue
            val name = go.optString("name").trim()
            if (name.isEmpty()) continue
            val pol = go.optString("policy", "PROXY").ifBlank { "PROXY" }
            val rules = mutableListOf<RuleEntry>()
            val rArr = go.optJSONArray("rules") ?: JSONArray()
            for (j in 0 until rArr.length()) {
                val ro = rArr.optJSONObject(j) ?: continue
                val k = ro.optString("kind").trim().uppercase()
                val v = ro.optString("value").trim()
                if (k.isNotEmpty() && v.isNotEmpty()) rules.add(RuleEntry(k, v, pol))
            }
            groups.add(
                RuleGroup(
                    id = go.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "").take(12) },
                    name = name,
                    policy = pol,
                    enabled = go.optBoolean("enabled", true),
                    icon = go.optString("icon").ifBlank { SingBoxCompiler.autoIconForName(name) },
                    rules = rules
                )
            )
        }
        return RoutingState(defaultPolicy = defPol, groups = groups)
    }

    fun exportBackupJson(s: AppState): String {
        val pArr = JSONArray()
        for (p in s.profiles) {
            val obObj = runCatching { JSONObject(p.outboundJson) }.getOrNull() ?: continue
            pArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("originalName", p.originalName)
                    .put("customName", p.customName)
                    .put("source", p.source)
                    .put("outbound", obObj)
            )
        }
        val sArr = JSONArray()
        for (sub in s.subscriptions) {
            sArr.put(
                JSONObject()
                    .put("id", sub.id)
                    .put("name", sub.name)
                    .put("url", sub.url)
                    .put("updated", sub.updated)
                    .put("usage", sub.usage)
            )
        }
        val settingsObj = JSONObject()
            .put("mode", s.mode)
            .put("theme", s.theme)
            .put("appIcon", s.appIcon)
            .put("speedUnit", s.speedUnit)
            .put("textAnimation", s.textAnimation)
            .put("secureDns", s.secureDns)
            .put("utlsFingerprint", s.utlsFingerprint)
            .put("tlsFragment", s.tlsFragment)
            .put("subUpdateHours", s.subUpdateHours)
        val androidObj = JSONObject()
            .put("pingMode", s.pingMode)
            .put("appFilterMode", s.appFilterMode)
            .put("selectedApps", JSONArray(s.selectedApps))
        return JSONObject()
            .put("schemaVersion", 2)
            .put("exportedAt", Instant.now().toString())
            .put("activeProfileId", s.activeProfileId)
            .put("fallbackProfileId", s.fallbackProfileId)
            .put("profiles", pArr)
            .put("subscriptions", sArr)
            .put("routing", routingToJson(s.routing))
            .put("settings", settingsObj)
            .put("android", androidObj)
            .toString(2)
    }

    data class ImportedBackup(
        val transform: (AppState) -> AppState,
        val profilesCount: Int,
        val subsCount: Int
    )

    fun parseBackupJson(jsonText: String): ImportedBackup {
        val root = JSONObject(jsonText)
        val settingsObj = root.optJSONObject("settings")
        val androidObj = root.optJSONObject("android")
        val profiles = mutableListOf<Profile>()
        val pArr = root.optJSONArray("profiles") ?: JSONArray()
        for (i in 0 until pArr.length()) {
            val o = pArr.getJSONObject(i)
            val obObj = o.optJSONObject("outbound")
            val obStr = obObj?.toString() ?: o.optString("outboundJson")
            if (obStr.isBlank()) continue
            val parsedOb = runCatching { JSONObject(obStr) }.getOrNull() ?: continue
            val sanitizedOb = ProfileParser.sanitizeImportedOutbound(parsedOb) ?: continue
            val type = sanitizedOb.optString("type", "proxy").lowercase()
            val server = sanitizedOb.optString("server")
            val port = sanitizedOb.optInt("server_port", 443)
            val rawId = o.optString("id").replace(Regex("[^a-zA-Z0-9_-]"), "").take(64)
            profiles.add(
                Profile(
                    id = rawId.ifBlank { UUID.randomUUID().toString().replace("-", "").take(16) },
                    name = o.optString("name", "$server:$port"),
                    originalName = o.optString("originalName"),
                    customName = o.optBoolean("customName"),
                    source = o.optString("source"),
                    type = type,
                    server = server,
                    serverPort = port,
                    outboundJson = sanitizedOb.toString()
                )
            )
        }

        val subs = mutableListOf<Subscription>()
        val sArr = root.optJSONArray("subscriptions") ?: JSONArray()
        for (i in 0 until sArr.length()) {
            val o = sArr.getJSONObject(i)
            val url = o.optString("url")
            if (url.isBlank()) continue
            subs.add(
                Subscription(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "").take(16) },
                    name = o.optString("name", "Подписка"),
                    url = url,
                    updated = o.optString("updated"),
                    usage = o.optString("usage")
                )
            )
        }

        val importedRouting: RoutingState? = when {
            root.has("routing") -> routingFromJson(root.optJSONObject("routing"))
            else -> {
                var legacyConf = root.optString("confText")
                if (legacyConf.isBlank()) {
                    val docs = root.optJSONArray("documents")
                    if (docs != null && docs.length() > 0) {
                        val activeDoc = root.optString("activeDoc")
                        var chosen = docs.getJSONObject(0)
                        for (i in 0 until docs.length()) {
                            val d = docs.getJSONObject(i)
                            if (d.optString("name") == activeDoc) {
                                chosen = d
                                break
                            }
                        }
                        legacyConf = chosen.optString("text")
                    }
                }
                if (legacyConf.isNotBlank()) SingBoxCompiler.parseLegacyConfToRouting(legacyConf) else null
            }
        }

        fun pickStr(key: String, fallback: String): String =
            settingsObj?.optString(key)?.takeIf { it.isNotBlank() }
                ?: root.optString(key).takeIf { it.isNotBlank() }
                ?: fallback

        val activeId = root.optString("activeProfileId").ifBlank { root.optString("activeProfile") }
        val fallbackId = root.optString("fallbackProfileId").ifBlank { root.optString("fallbackProfile") }
        val importedApps = mutableSetOf<String>()
        val appsArr = androidObj?.optJSONArray("selectedApps") ?: root.optJSONArray("selectedApps")
        if (appsArr != null) {
            for (i in 0 until appsArr.length()) {
                val pkg = appsArr.optString(i)
                if (pkg.isNotBlank()) importedApps.add(pkg)
            }
        }

        return ImportedBackup(
            profilesCount = profiles.size,
            subsCount = subs.size,
            transform = { s ->
                val nextProfiles = if (profiles.isNotEmpty()) profiles else s.profiles
                val nextSubs = if (subs.isNotEmpty()) subs else s.subscriptions
                val nextActive = if (nextProfiles.any { it.id == activeId }) activeId else nextProfiles.firstOrNull()?.id ?: ""
                val nextFallback = if (fallbackId.isNotBlank() && fallbackId != nextActive && nextProfiles.any { it.id == fallbackId }) fallbackId else ""
                s.copy(
                    profiles = nextProfiles,
                    subscriptions = nextSubs,
                    activeProfileId = nextActive,
                    fallbackProfileId = nextFallback,
                    mode = pickStr("mode", s.mode).let { if (it == "proxy") "proxy" else "rules" },
                    theme = pickStr("theme", s.theme).let { if (it in setOf("dark", "light")) it else s.theme },
                    appIcon = pickStr("appIcon", s.appIcon).let { if (it in setOf("dark", "light")) it else s.appIcon },
                    speedUnit = pickStr("speedUnit", s.speedUnit).let { if (it in setOf("bytes", "bits")) it else s.speedUnit },
                    textAnimation = when {
                        settingsObj?.has("textAnimation") == true -> settingsObj.optBoolean("textAnimation")
                        root.has("textAnimation") -> root.optBoolean("textAnimation")
                        else -> s.textAnimation
                    },
                    secureDns = pickStr("secureDns", s.secureDns).let {
                        if (it in setOf("auto", "cloudflare-doh", "google-doh", "quad9-doh", "adguard-doh", "cloudflare-dot", "google-dot", "udp")) it else s.secureDns
                    },
                    utlsFingerprint = pickStr("utlsFingerprint", s.utlsFingerprint).lowercase().let {
                        if (it in setOf("chrome", "firefox", "safari", "off")) it else s.utlsFingerprint
                    },
                    tlsFragment = when {
                        settingsObj?.has("tlsFragment") == true -> settingsObj.optBoolean("tlsFragment")
                        root.has("tlsFragment") -> root.optBoolean("tlsFragment")
                        else -> s.tlsFragment
                    },
                    subUpdateHours = when {
                        settingsObj?.has("subUpdateHours") == true -> settingsObj.optInt("subUpdateHours")
                        root.has("subUpdateHours") -> root.optInt("subUpdateHours")
                        else -> s.subUpdateHours
                    },
                    pingMode = androidObj?.optString("pingMode")?.takeIf { it == "urltest" || it == "tcp" } ?: s.pingMode,
                    appFilterMode = androidObj?.optString("appFilterMode")?.takeIf { it in setOf("all", "bypass", "only") } ?: s.appFilterMode,
                    selectedApps = if (appsArr != null) importedApps.toList() else s.selectedApps,
                    routing = importedRouting ?: s.routing
                )
            }
        )
    }
}

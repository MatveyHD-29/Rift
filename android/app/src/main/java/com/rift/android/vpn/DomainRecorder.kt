package com.rift.android.vpn

import com.rift.android.data.RecordedDomainGroup
import com.rift.android.data.RecordedHost
import org.json.JSONObject

/**
 * Thread-safe bounded domain hit recorder for live traffic inspection.
 */
internal class DomainRecorder {
    private val lock = Any()
    private val domainHits = linkedMapOf<String, Pair<String, Int>>()
    private val seenConnIds = linkedSetOf<String>()
    private val logHostRegex = Regex("""inbound(?: packet)? connection to ([a-zA-Z0-9.-]+):\d+""")

    fun isNotEmpty(): Boolean = synchronized(lock) { domainHits.isNotEmpty() }

    fun clear() {
        synchronized(lock) {
            domainHits.clear()
            seenConnIds.clear()
        }
    }

    fun clearSeenConnections() {
        synchronized(lock) { seenConnIds.clear() }
    }

    fun observeLogLine(line: String) {
        val host = logHostRegex.find(line)?.groupValues?.getOrNull(1)?.lowercase() ?: return
        if (!host.contains('.') || host.all { it.isDigit() || it == '.' }) return
        synchronized(lock) {
            val prev = domainHits[host]
            domainHits[host] = (prev?.first ?: "PROXY") to ((prev?.second ?: 0) + 1)
            if (domainHits.size > 400) domainHits.remove(domainHits.keys.first())
        }
    }

    fun observeConnectionsJson(raw: String, routeLabels: Map<String, String>): Boolean {
        var changed = false
        runCatching {
            val conns = JSONObject(raw).optJSONArray("connections") ?: return false
            for (i in 0 until conns.length()) {
                val c = conns.optJSONObject(i) ?: continue
                val meta = c.optJSONObject("metadata") ?: continue
                val host = meta.optString("host")
                    .ifBlank { meta.optString("sniffHost") }
                    .trim()
                    .lowercase()
                    .trimEnd('.')
                if (host.isEmpty() || !host.contains('.') || host.contains(':') || host.all { it.isDigit() || it == '.' }) {
                    continue
                }
                val chains = c.optJSONArray("chains")
                val rawTag = if (chains != null && chains.length() > 0) chains.optString(0) else ""
                val route = routeLabels[rawTag] ?: rawTag.ifBlank { "—" }
                val connId = c.optString("id")
                synchronized(lock) {
                    val isNewConn = if (connId.isNotEmpty()) {
                        if (seenConnIds.size >= 4000) {
                            val iter = seenConnIds.iterator()
                            repeat(2000) {
                                if (iter.hasNext()) {
                                    iter.next()
                                    iter.remove()
                                }
                            }
                        }
                        seenConnIds.add(connId)
                    } else true
                    val prev = domainHits[host]
                    if (prev == null) {
                        domainHits[host] = route to 1
                        if (domainHits.size > 400) domainHits.remove(domainHits.keys.first())
                        changed = true
                    } else if (isNewConn) {
                        domainHits[host] = (if (route != "—") route else prev.first) to (prev.second + 1)
                        changed = true
                    } else if (route != "—" && prev.first != route) {
                        domainHits[host] = route to prev.second
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    fun buildGroups(): List<RecordedDomainGroup> {
        val snap = synchronized(lock) { domainHits.toMap() }
        val byBase = linkedMapOf<String, MutableList<RecordedHost>>()
        for ((host, pair) in snap) {
            val base = baseDomain(host)
            byBase.getOrPut(base) { mutableListOf() }.add(RecordedHost(host, pair.first, pair.second))
        }
        return byBase.map { (base, hosts) ->
            RecordedDomainGroup(
                baseDomain = base,
                lastRoute = hosts.lastOrNull()?.lastRoute ?: "—",
                hits = hosts.sumOf { it.hits },
                hosts = hosts.sortedByDescending { it.hits }
            )
        }.sortedByDescending { it.hits }
    }

    private fun baseDomain(host: String): String {
        val parts = host.split('.').filter { it.isNotEmpty() }
        return if (parts.size <= 2) host else parts.takeLast(2).joinToString(".")
    }
}

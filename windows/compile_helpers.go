package main

import (
	"fmt"
	"strings"
)

func isTCPOnlyProto(proto string) bool {
	switch strings.ToLower(strings.TrimSpace(proto)) {
	case "http", "https", "naive":
		return true
	default:
		return false
	}
}

func tuneOutbound(outbound object, utlsFingerprint string, tlsFragment bool) {
	kind := strings.ToLower(fmt.Sprint(outbound["type"]))
	if contains([]string{"http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls", "naive"}, kind) {
		if _, set := outbound["tcp_keep_alive"]; !set {
			outbound["tcp_keep_alive"] = "30s"
		}
		if _, set := outbound["tcp_keep_alive_interval"]; !set {
			outbound["tcp_keep_alive_interval"] = "15s"
		}
		if _, set := outbound["connect_timeout"]; !set {
			if kind == "http" || kind == "anytls" || outbound["detour"] != nil {
				outbound["connect_timeout"] = "15s"
			} else {
				outbound["connect_timeout"] = "10s"
			}
		}
	}

	if kind == "vless" || kind == "vmess" {
		if enc, _ := outbound["packet_encoding"].(string); strings.TrimSpace(enc) == "" {
			outbound["packet_encoding"] = "xudp"
		}
	}

	tls, ok := outbound["tls"].(object)
	if !ok || tls == nil || tls["enabled"] != true {
		return
	}
	if kind == "naive" {
		delete(tls, "utls")
		delete(tls, "fragment")
		delete(tls, "fragment_fallback_delay")
		delete(tls, "record_fragment")
		return
	}
	if !contains([]string{"vless", "vmess", "trojan", "http", "anytls"}, kind) {
		return
	}

	// 4-level uTLS hierarchy:
	// 1. Explicit fp=none (utls.enabled == false) -> disable uTLS, never override
	// 2. Profile's own fingerprint -> keep as-is
	// 3. Global utlsFingerprint setting ("chrome"|"firefox"|"safari"|"off")
	// 4. Default ("chrome")
	if existing, hasUTLS := tls["utls"].(object); hasUTLS && existing != nil {
		if enabled, ok := existing["enabled"].(bool); ok && !enabled {
			delete(tls, "utls")
		}
	} else {
		fp := strings.ToLower(strings.TrimSpace(utlsFingerprint))
		if fp == "" {
			fp = "chrome"
		}
		if fp != "off" {
			tls["utls"] = object{"enabled": true, "fingerprint": fp}
		}
	}

	// Optional TLS Fragment (record_fragment avoids sing-box 1.14.9 Windows +500ms fallback_delay stall; never on Reality)
	reality, _ := tls["reality"].(object)
	isReality := reality != nil && reality["enabled"] == true
	if tlsFragment && !isReality {
		tls["record_fragment"] = true
	}
}

func wireguardEndpoint(tag string, src object) object {
	peer := object{
		"address":    src["server"],
		"port":       src["server_port"],
		"public_key": src["peer_public_key"],
		"allowed_ips": []string{"0.0.0.0/0", "::/0"},
	}
	if psk, ok := src["pre_shared_key"].(string); ok && psk != "" {
		peer["pre_shared_key"] = psk
	}
	if res, ok := src["reserved"]; ok {
		peer["reserved"] = res
	}
	ep := object{
		"type":        "wireguard",
		"tag":         tag,
		"private_key": src["private_key"],
		"address":     src["address"],
		"peers":       []object{peer},
	}
	if mtu, ok := src["mtu"]; ok {
		ep["mtu"] = mtu
	}
	return ep
}

func rulesUseProcess(rules []object) bool {
	for _, r := range rules {
		if _, ok := r["process_name"]; ok {
			return true
		}
		if sub, ok := r["rules"].([]object); ok && rulesUseProcess(sub) {
			return true
		}
	}
	return false
}

func clone(src object) object {
	out := make(object, len(src))
	for k, v := range src {
		if m, ok := v.(object); ok {
			out[k] = clone(m)
		} else {
			out[k] = v
		}
	}
	return out
}

func validHostName(host string) bool {
	host = strings.TrimSpace(host)
	if host == "" || len(host) > 253 || strings.HasPrefix(host, ".") || strings.HasSuffix(host, ".") {
		return false
	}
	for _, r := range host {
		if !((r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '-' || r == '.' || r == '_') {
			return false
		}
	}
	return true
}

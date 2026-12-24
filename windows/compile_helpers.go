package main

import (
	"fmt"
	"strings"
)

func tuneOutbound(outbound object) {
	kind := fmt.Sprint(outbound["type"])
	if !contains([]string{"http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls", "naive"}, kind) {
		return
	}
	if _, set := outbound["tcp_keep_alive"]; !set {
		outbound["tcp_keep_alive"] = "30s"
	}
	if _, set := outbound["tcp_keep_alive_interval"]; !set {
		outbound["tcp_keep_alive_interval"] = "15s"
	}
	if _, set := outbound["connect_timeout"]; !set {
		outbound["connect_timeout"] = "10s"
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

func isBuiltinPolicy(p string) bool {
	switch strings.ToUpper(strings.TrimSpace(p)) {
	case "DIRECT", "PROXY", "REJECT", "REJECT-DROP":
		return true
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

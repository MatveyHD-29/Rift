package main

import (
	"fmt"
	"strings"
)

func tuneOutbound(outbound object) {
	kind, _ := outbound["type"].(string)
	if !contains([]string{"http", "socks", "vless", "vmess", "trojan", "shadowsocks", "anytls", "naive"}, kind) {
		return
	}
	// Strip TCP Fast Open (often dropped by ISP/NAT/Windows) and multiplex (HoL-blocking on streams & incompatible with Vision)
	delete(outbound, "tcp_fast_open")
	delete(outbound, "multiplex")
	if _, exists := outbound["connect_timeout"]; !exists {
		outbound["connect_timeout"] = "15s"
	}
	if _, exists := outbound["tcp_keep_alive"]; !exists {
		outbound["tcp_keep_alive"] = "30s"
	}
	if _, exists := outbound["tcp_keep_alive_interval"]; !exists {
		outbound["tcp_keep_alive_interval"] = "15s"
	}
}

func wireguardEndpoint(tag string, src object) object {
	peer := object{
		"address":     src["server"],
		"port":        src["server_port"],
		"public_key":  src["peer_public_key"],
		"allowed_ips": []string{"0.0.0.0/0", "::/0"},
	}
	if psk, ok := src["pre_shared_key"]; ok && psk != "" {
		peer["pre_shared_key"] = psk
	}
	if res, ok := src["reserved"]; ok && res != nil {
		peer["reserved"] = res
	}
	ep := object{
		"type":        "wireguard",
		"tag":         tag,
		"address":     src["address"],
		"private_key": src["private_key"],
		"peers":       []object{peer},
	}
	if mtu, ok := src["mtu"]; ok && mtu != nil {
		ep["mtu"] = mtu
	}
	if detour, ok := src["detour"]; ok && detour != "" {
		ep["detour"] = detour
	}
	return ep
}

func rulesUseProcess(rules []object) bool {
	for _, r := range rules {
		if _, ok := r["process_name"]; ok {
			return true
		}
		if _, ok := r["process_path"]; ok {
			return true
		}
		if nested, ok := r["rules"].([]object); ok && rulesUseProcess(nested) {
			return true
		}
	}
	return false
}

func (c compiled) routeHTTPThrough(backend, agentPort int, secret string) {
	inbounds := c.Config["inbounds"].([]object)
	inbounds[0]["listen_port"] = backend
	if len(c.HTTP.agents) == 0 {
		return
	}
	users := make([]object, 0, len(c.HTTP.agents))
	for _, agent := range c.HTTP.agents {
		users = append(users, object{"username": agent.user, "password": secret})
	}
	c.Config["inbounds"] = append(inbounds, object{
		"type": "http", "tag": "http-agent-in", "listen": "127.0.0.1",
		"listen_port": agentPort, "users": users,
	})
}

func (c compiled) addHealthChecks(port int, secret string) {
	const inbound = "group-health"
	seen := map[string]bool{}
	var users, rules []object
	for _, group := range c.Fallbacks {
		for _, member := range group.Members {
			if seen[member] {
				continue
			}
			seen[member] = true
			users = append(users, object{"username": member, "password": secret})
			rules = append(rules, object{"inbound": []string{inbound}, "auth_user": []string{member}, "action": "route", "outbound": member})
		}
	}
	c.Config["inbounds"] = append(c.Config["inbounds"].([]object), object{
		"type": "http", "tag": inbound, "listen": "127.0.0.1", "listen_port": port, "users": users,
	})
	route := c.Config["route"].(object)
	route["rules"] = append(rules, route["rules"].([]object)...)
}


func confProxy(raw string) (object, error) {
	if strings.Contains(raw, "://") {
		p, err := parseProfile(raw)
		return p.Outbound, err
	}
	pieces := splitOptions(raw)
	if len(pieces) < 3 {
		return nil, fmt.Errorf("не хватает полей")
	}
	server, err := serverFields(pieces[1], pieces[2])
	if err != nil {
		return nil, err
	}
	settings := make(map[string]string)
	for _, piece := range pieces[3:] {
		key, value, ok := keyValue(piece)
		if !ok {
			return nil, fmt.Errorf("неподдерживаемый параметр")
		}
		settings[key] = value
	}
	switch strings.ToLower(pieces[0]) {
	case "socks5", "http", "https":
		server["type"] = "http"
		if strings.EqualFold(pieces[0], "socks5") {
			server["type"], server["version"] = "socks", "5"
		}
		if strings.EqualFold(pieces[0], "https") {
			server["tls"] = object{"enabled": true}
		}
		for _, key := range []string{"username", "password"} {
			if value := settings[key]; value != "" {
				server[key] = value
			}
		}
		if pieces[0] == "socks5" && settings["udp-relay"] == "false" {
			server["network"] = "tcp"
		}
	case "ss", "shadowsocks":
		server["type"], server["method"], server["password"] = "shadowsocks", settings["encrypt-method"], settings["password"]
	default:
		return nil, fmt.Errorf("неподдерживаемый протокол")
	}
	for key := range settings {
		if !contains([]string{"username", "password", "udp-relay", "encrypt-method"}, key) {
			return nil, fmt.Errorf("неподдерживаемый параметр")
		}
	}
	return server, nil
}


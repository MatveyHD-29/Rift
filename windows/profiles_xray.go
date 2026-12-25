package main

import (
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
)

func parseXrayJSONArray(raw string) []profile {
	var items []object
	if err := json.Unmarshal([]byte(raw), &items); err != nil {
		return nil
	}
	var result []profile
	for _, item := range items {
		remarks, _ := item["remarks"].(string)
		remarks = strings.TrimSpace(remarks)
		obs, _ := item["outbounds"].([]any)
		for _, entry := range obs {
			ob, _ := entry.(object)
			if ob == nil {
				continue
			}
			proto := strings.ToLower(fmt.Sprint(ob["protocol"]))
			switch proto {
			case "vless", "hysteria", "hysteria2", "trojan", "vmess", "shadowsocks":
				if p, ok := convertXrayOutbound(ob, remarks); ok {
					result = append(result, p)
				}
			default:
				continue
			}
			break
		}
	}
	return result
}

func convertXrayOutbound(ob object, remarks string) (profile, bool) {
	proto := strings.ToLower(fmt.Sprint(ob["protocol"]))
	settings, _ := ob["settings"].(object)
	stream, _ := ob["streamSettings"].(object)
	asInt := func(v any, def int) int {
		if f, ok := v.(float64); ok && int(f) > 0 {
			return int(f)
		}
		return def
	}
	asStr := func(m object, key string) string {
		if m == nil {
			return ""
		}
		s, _ := m[key].(string)
		return strings.TrimSpace(s)
	}

	var host string
	port := 443
	sb := object{}

	switch proto {
	case "vless":
		vnextList, _ := settings["vnext"].([]any)
		if len(vnextList) == 0 {
			return profile{}, false
		}
		vnext, _ := vnextList[0].(object)
		users, _ := vnext["users"].([]any)
		if len(users) == 0 {
			return profile{}, false
		}
		user, _ := users[0].(object)
		host = asStr(vnext, "address")
		port = asInt(vnext["port"], 443)
		uuid := asStr(user, "id")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || uuid == "" {
			return profile{}, false
		}
		sb["type"] = "vless"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["uuid"] = uuid
		if flow := asStr(user, "flow"); flow != "" {
			sb["flow"] = flow
		}
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "hysteria", "hysteria2":
		host = asStr(settings, "address")
		port = asInt(settings["port"], 443)
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil {
			return profile{}, false
		}
		hySettings, _ := stream["hysteriaSettings"].(object)
		auth := asStr(hySettings, "auth")
		if auth == "" {
			auth = asStr(settings, "auth")
		}
		if auth == "" {
			return profile{}, false
		}
		sb["type"] = "hysteria2"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["password"] = auth
		tlsObj, _ := stream["tlsSettings"].(object)
		sni := asStr(tlsObj, "serverName")
		if sni == "" {
			sni = host
		}
		tls := object{"enabled": true, "server_name": sni, "alpn": []string{"h3"}}
		if alpnRaw, ok := tlsObj["alpn"].([]any); ok && len(alpnRaw) > 0 {
			var alpn []string
			for _, a := range alpnRaw {
				if s, ok := a.(string); ok && s != "" {
					alpn = append(alpn, s)
				}
			}
			if len(alpn) > 0 {
				tls["alpn"] = alpn
			}
		}
		if rawIns, exists := tlsObj["allowInsecure"]; exists {
			if b, ok := rawIns.(bool); ok && b {
				tls["insecure"] = true
			}
		}
		sb["tls"] = tls
	case "trojan":
		srvs, _ := settings["servers"].([]any)
		if len(srvs) == 0 {
			return profile{}, false
		}
		srv, _ := srvs[0].(object)
		host = asStr(srv, "address")
		port = asInt(srv["port"], 443)
		password := asStr(srv, "password")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || password == "" {
			return profile{}, false
		}
		sb["type"] = "trojan"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["password"] = password
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "vmess":
		vnextList, _ := settings["vnext"].([]any)
		if len(vnextList) == 0 {
			return profile{}, false
		}
		vnext, _ := vnextList[0].(object)
		users, _ := vnext["users"].([]any)
		if len(users) == 0 {
			return profile{}, false
		}
		user, _ := users[0].(object)
		host = asStr(vnext, "address")
		port = asInt(vnext["port"], 443)
		uuid := asStr(user, "id")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || uuid == "" {
			return profile{}, false
		}
		sec := asStr(user, "security")
		if sec == "" {
			sec = "auto"
		}
		sb["type"] = "vmess"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["uuid"] = uuid
		sb["security"] = sec
		sb["alter_id"] = asInt(user["alterId"], 0)
		if !applyXrayStreamToSingBox(sb, stream, host) {
			return profile{}, false
		}
	case "shadowsocks":
		srvs, _ := settings["servers"].([]any)
		if len(srvs) == 0 {
			return profile{}, false
		}
		srv, _ := srvs[0].(object)
		host = asStr(srv, "address")
		port = asInt(srv["port"], 443)
		method := asStr(srv, "method")
		methodLower := strings.ToLower(method)
		password := asStr(srv, "password")
		srvFields, err := serverFields(host, strconv.Itoa(port))
		if err != nil || methodLower == "" || methodLower == "none" || methodLower == "plain" || password == "" {
			return profile{}, false
		}
		sb["type"] = "shadowsocks"
		sb["server"] = srvFields["server"]
		sb["server_port"] = srvFields["server_port"]
		sb["method"] = method
		sb["password"] = password
	default:
		return profile{}, false
	}

	name := remarks
	if name == "" {
		name = fmt.Sprintf("%s:%d", host, port)
	}
	return newProfile(name, sb), true
}

func applyXrayStreamToSingBox(sb object, stream object, defaultHost string) bool {
	if stream == nil {
		return true
	}
	asStr := func(m object, key string) string {
		if m == nil {
			return ""
		}
		s, _ := m[key].(string)
		return strings.TrimSpace(s)
	}
	switch strings.ToLower(asStr(stream, "security")) {
	case "reality":
		rs, _ := stream["realitySettings"].(object)
		pbk := asStr(rs, "publicKey")
		if pbk == "" {
			return false
		}
		sni := asStr(rs, "serverName")
		if sni == "" {
			sni = defaultHost
		}
		fp := asStr(rs, "fingerprint")
		if fp == "" {
			fp = "chrome"
		}
		reality := object{"enabled": true, "public_key": pbk}
		if sid := asStr(rs, "shortId"); sid != "" {
			reality["short_id"] = sid
		}
		sb["tls"] = object{
			"enabled":     true,
			"server_name": sni,
			"utls":        object{"enabled": true, "fingerprint": fp},
			"reality":     reality,
		}
	case "tls":
		ts, _ := stream["tlsSettings"].(object)
		sni := asStr(ts, "serverName")
		if sni == "" {
			sni = defaultHost
		}
		tls := object{"enabled": true, "server_name": sni}
		fp := asStr(ts, "fingerprint")
		if strings.EqualFold(fp, "none") {
			tls["utls"] = object{"enabled": false}
		} else if fp != "" {
			tls["utls"] = object{"enabled": true, "fingerprint": fp}
		}
		if alpnRaw, ok := ts["alpn"].([]any); ok && len(alpnRaw) > 0 {
			var alpn []string
			for _, a := range alpnRaw {
				if s, ok := a.(string); ok && s != "" {
					alpn = append(alpn, s)
				}
			}
			if len(alpn) > 0 {
				tls["alpn"] = alpn
			}
		}
		if ins, _ := ts["allowInsecure"].(bool); ins {
			tls["insecure"] = true
		}
		sb["tls"] = tls
	}
	switch strings.ToLower(asStr(stream, "network")) {
	case "ws":
		ws, _ := stream["wsSettings"].(object)
		tr := object{"type": "ws"}
		if path := asStr(ws, "path"); path != "" {
			tr["path"] = path
		}
		hdrs, _ := ws["headers"].(object)
		hostHdr := asStr(hdrs, "Host")
		if hostHdr == "" {
			hostHdr = asStr(ws, "host")
		}
		if hostHdr != "" {
			tr["headers"] = object{"Host": hostHdr}
		}
		sb["transport"] = tr
	case "grpc":
		grpc, _ := stream["grpcSettings"].(object)
		tr := object{"type": "grpc"}
		if svc := asStr(grpc, "serviceName"); svc != "" {
			tr["service_name"] = svc
		}
		sb["transport"] = tr
	case "httpupgrade":
		hu, _ := stream["httpupgradeSettings"].(object)
		tr := object{"type": "httpupgrade"}
		if path := asStr(hu, "path"); path != "" {
			tr["path"] = path
		}
		if hostHdr := asStr(hu, "host"); hostHdr != "" {
			tr["host"] = hostHdr
		}
		sb["transport"] = tr
	}
	return true
}

package main

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

type object = map[string]any

type profile struct {
	ID           string `json:"id"`
	Name         string `json:"name"`
	OriginalName string `json:"originalName,omitempty"`
	CustomName   bool   `json:"customName,omitempty"`
	Source       string `json:"source,omitempty"`
	Outbound     object `json:"outbound"`
}

func decodeBase64(s string) ([]byte, error) {
	s = strings.Join(strings.Fields(s), "")
	s = strings.TrimRight(s, "=")
	decoded, err := base64.RawStdEncoding.DecodeString(s)
	if err != nil {
		return base64.RawURLEncoding.DecodeString(s)
	}
	return decoded, nil
}

func parseProfile(raw string) (profile, error) {
	var result profile
	raw = strings.TrimSpace(raw)
	if strings.HasPrefix(raw, "vmess://") {
		if result, ok := parseVMess(strings.TrimPrefix(raw, "vmess://")); ok {
			return result, nil
		}
	}
	if strings.HasPrefix(raw, "ss://") {
		if result, ok := parseShadowsocks(strings.TrimPrefix(raw, "ss://")); ok {
			return result, nil
		}
	}
	if strings.HasPrefix(raw, "wg://") || strings.HasPrefix(raw, "wireguard://") {
		return parseWireGuardURL(raw)
	}
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Hostname() == "" {
		return result, fmt.Errorf("некорректная ссылка сервера")
	}
	if parsed.Scheme == "vless" && parsed.User == nil {
		return parseShadowrocketVLESS(raw)
	}
	query, err := url.ParseQuery(parsed.RawQuery)
	if err != nil {
		return result, fmt.Errorf("некорректные параметры сервера")
	}
	port := parsed.Port()
	if port == "" {
		port = map[string]string{"http": "80", "https": "443", "socks": "1080", "socks5": "1080", "naive": "443", "naive+https": "443", "naive+quic": "443"}[parsed.Scheme]
	}
	server, err := serverFields(parsed.Hostname(), port)
	if err != nil {
		return result, err
	}
	username, password := "", ""
	if parsed.User != nil {
		username = parsed.User.Username()
		password, _ = parsed.User.Password()
	}
	server["type"] = parsed.Scheme
	switch parsed.Scheme {
	case "socks", "socks5":
		server["type"], server["version"] = "socks", "5"
		if username != "" {
			server["username"], server["password"] = username, password
		}
	case "naive", "naive+https", "naive+quic":
		server["type"] = "naive"
		if username != "" {
			server["username"] = username
		}
		if password != "" {
			server["password"] = password
		}
		if parsed.Scheme == "naive+quic" || strings.EqualFold(query.Get("quic"), "true") || query.Get("quic") == "1" {
			server["quic"] = true
		}
		server["tls"] = tlsConfig(query, parsed.Hostname(), true)
		if padding := query.Get("padding"); padding == "0" || strings.EqualFold(padding, "false") {
			server["insecure_concurrency"] = 0
		}
	case "http", "https":
		server["type"] = "http"
		if username != "" {
			server["username"], server["password"] = username, password
		}
		if parsed.Scheme == "https" {
			server["tls"] = tlsConfig(query, parsed.Hostname(), true)
		}
	case "vless", "trojan", "hysteria2", "hy2", "tuic", "anytls":
		if username == "" {
			return result, fmt.Errorf("в ссылке нет идентификатора или пароля")
		}
		if parsed.Scheme == "vless" || parsed.Scheme == "tuic" {
			server["uuid"] = username
		} else {
			password = username
		}
		if password != "" {
			server["password"] = password
		}
		if parsed.Scheme == "hy2" {
			server["type"] = "hysteria2"
		}
		if parsed.Scheme == "vless" {
			flow := query.Get("flow")
			if flow != "" {
				server["flow"] = flow
			}
			if enc := query.Get("encryption"); enc != "" && enc != "none" {
				return result, fmt.Errorf("параметр VLESS encryption пока не поддерживается")
			}
			if enc := query.Get("packetEncoding"); enc != "" {
				server["packet_encoding"] = enc
			}
		}
		if parsed.Scheme == "vless" || parsed.Scheme == "trojan" {
			transportType := query.Get("type")
			if transportType == "" {
				transportType = query.Get("network")
			}
			transport, err := transportConfig(transportType, query, false)
			if err != nil {
				return result, err
			}
			if transport != nil {
				server["transport"] = transport
			}
		}
		if query.Get("security") != "" && !contains([]string{"none", "tls", "reality"}, query.Get("security")) {
			return result, fmt.Errorf("неподдерживаемый тип защиты")
		}
		if query.Get("security") == "reality" && strings.TrimSpace(query.Get("pbk")) == "" {
			return result, fmt.Errorf("для Reality требуется параметр pbk")
		}
		if tls := tlsConfig(query, parsed.Hostname(), parsed.Scheme != "vless"); tls != nil {
			server["tls"] = tls
		}
		if parsed.Scheme == "hy2" || parsed.Scheme == "hysteria2" {
			if obfs := query.Get("obfs"); obfs != "" {
				server["obfs"] = object{"type": obfs, "password": query.Get("obfs-password")}
			}
			for _, key := range []string{"upmbps", "up_mbps"} {
				if v, err := strconv.Atoi(query.Get(key)); err == nil && v > 0 {
					server["up_mbps"] = v
					break
				}
			}
			for _, key := range []string{"downmbps", "down_mbps"} {
				if v, err := strconv.Atoi(query.Get(key)); err == nil && v > 0 {
					server["down_mbps"] = v
					break
				}
			}
		}
		if parsed.Scheme == "tuic" {
			if algorithm := query.Get("congestion_control"); algorithm != "" {
				server["congestion_control"] = algorithm
			}
			if relay := query.Get("udp_relay_mode"); relay != "" {
				server["udp_relay_mode"] = relay
			}
		}
	default:
		return result, fmt.Errorf("неподдерживаемый формат ссылки")
	}
	if tfo := strings.ToLower(query.Get("tfo")); tfo == "1" || tfo == "true" {
		server["tcp_fast_open"] = true
	}
	return newProfile(parsed.Fragment, server), nil
}

func contains(values []string, element string) bool {
	for _, value := range values {
		if value == element {
			return true
		}
	}
	return false
}

func serverFields(host, rawPort string) (object, error) {
	port, err := strconv.ParseUint(rawPort, 10, 16)
	if err != nil || port == 0 || strings.TrimSpace(host) == "" || strings.ContainsAny(host, "/\\ \r\n\t") {
		return nil, fmt.Errorf("некорректный адрес или порт сервера")
	}
	return object{"server": strings.Trim(host, "[]"), "server_port": port}, nil
}

func newProfile(name string, outbound object) profile {
	if name == "" {
		name = fmt.Sprint(outbound["server"])
	}
	return profile{ID: randomID(), Name: name, Outbound: outbound}
}

func transportConfig(kind string, query url.Values, vmess bool) (object, error) {
	path, host := query.Get("path"), query.Get("host")
	switch kind {
	case "", "tcp", "raw":
		if header := query.Get("headerType"); header != "" && header != "none" {
			return nil, fmt.Errorf("неподдерживаемый заголовок TCP-транспорта")
		}
		return nil, nil
	case "ws", "websocket":
		transport := object{"type": "ws", "path": path}
		if host != "" {
			transport["headers"] = object{"Host": host}
		}
		if early := query.Get("ed"); early != "" {
			bytes, err := strconv.Atoi(early)
			if err != nil || bytes < 0 {
				return nil, fmt.Errorf("некорректный параметр ранних данных WebSocket")
			}
			transport["max_early_data"] = bytes
			transport["early_data_header_name"] = "Sec-WebSocket-Protocol"
		}
		return transport, nil
	case "grpc":
		if mode := query.Get("mode"); mode != "" && mode != "gun" {
			return nil, fmt.Errorf("поддерживается стандартный режим gRPC")
		}
		service := query.Get("serviceName")
		if vmess && service == "" {
			service = path
		}
		return object{"type": "grpc", "service_name": service}, nil
	case "http", "h2":
		transport := object{"type": "http", "path": path}
		if host != "" {
			transport["host"] = strings.Split(host, ",")
		}
		return transport, nil
	case "httpupgrade":
		return object{"type": "httpupgrade", "host": host, "path": path}, nil
	default:
		return nil, fmt.Errorf("транспорт %s пока не поддерживается", kind)
	}
}

func tlsConfig(query url.Values, host string, enabled bool) object {
	security := query.Get("security")
	if !enabled && security != "tls" && security != "reality" {
		return nil
	}
	sni := query.Get("sni")
	if sni == "" {
		sni = query.Get("peer")
	}
	if sni == "" {
		sni = host
	}
	tls := object{"enabled": true, "server_name": sni}
	if alpn := query.Get("alpn"); alpn != "" {
		tls["alpn"] = strings.Split(alpn, ",")
	}
	fingerprint := strings.TrimSpace(query.Get("fp"))
	if strings.EqualFold(fingerprint, "none") {
		tls["utls"] = object{"enabled": false}
	} else if fingerprint != "" || security == "reality" {
		if fingerprint == "" {
			fingerprint = "chrome"
		}
		tls["utls"] = object{"enabled": true, "fingerprint": fingerprint}
	}
	if security == "reality" {
		tls["reality"] = object{"enabled": true, "public_key": query.Get("pbk"), "short_id": query.Get("sid")}
	}
	if insecure := strings.ToLower(query.Get("insecure")); insecure == "1" || insecure == "true" {
		tls["insecure"] = true
	} else if allow := strings.ToLower(query.Get("allowInsecure")); allow == "1" || allow == "true" {
		tls["insecure"] = true
	}
	return tls
}

func parseVMess(value string) (profile, bool) {
	decoded, err := decodeBase64(value)
	if err != nil {
		return profile{}, false
	}
	var fields object
	decoder := json.NewDecoder(bytes.NewReader(decoded))
	decoder.UseNumber()
	if decoder.Decode(&fields) != nil {
		return profile{}, false
	}
	get := func(key string) string {
		if fields[key] == nil {
			return ""
		}
		return fmt.Sprint(fields[key])
	}
	server, err := serverFields(get("add"), get("port"))
	if err != nil || get("id") == "" {
		return profile{}, false
	}
	server["type"], server["uuid"] = "vmess", get("id")
	security := get("scy")
	if security == "" {
		security = "auto"
	}
	server["security"] = security
	if alterID, err := strconv.Atoi(get("aid")); err == nil && alterID >= 0 && alterID <= 65535 {
		server["alter_id"] = alterID
	}
	query := url.Values{}
	for _, key := range []string{"host", "path", "sni", "alpn", "fp"} {
		query.Set(key, get(key))
	}
	if get("net") == "tcp" {
		query.Set("headerType", get("type"))
	}
	transport, err := transportConfig(get("net"), query, true)
	if err != nil {
		return profile{}, false
	}
	if transport != nil {
		server["transport"] = transport
	}
	if get("tls") == "tls" {
		server["tls"] = tlsConfig(query, get("add"), true)
	}
	return newProfile(get("ps"), server), true
}

func parseShadowsocks(value string) (profile, bool) {
	body, fragment, _ := strings.Cut(value, "#")
	name, _ := url.PathUnescape(fragment)
	body, options, _ := strings.Cut(body, "?")
	user, address, ok := strings.Cut(body, "@")
	if !ok {
		decoded, err := decodeBase64(body)
		if err != nil {
			return profile{}, false
		}
		user, address, ok = cutLast(string(decoded), "@")
		if !ok {
			return profile{}, false
		}
	} else {
		user, _ = url.PathUnescape(user)
		if !strings.Contains(user, ":") {
			decoded, err := decodeBase64(user)
			if err != nil {
				return profile{}, false
			}
			user = string(decoded)
		}
	}
	host, port, err := net.SplitHostPort(strings.TrimSuffix(address, "/"))
	if err != nil {
		return profile{}, false
	}
	server, err := serverFields(host, port)
	method, password, ok := strings.Cut(user, ":")
	methodLower := strings.ToLower(strings.TrimSpace(method))
	if err != nil || !ok || methodLower == "" || methodLower == "none" || methodLower == "plain" ||
		strings.ContainsAny(method, " \t\r\n") || password == "" {
		return profile{}, false
	}
	server["type"], server["method"], server["password"] = "shadowsocks", strings.TrimSpace(method), password
	query, err := url.ParseQuery(options)
	if err != nil {
		return profile{}, false
	}
	if plugin := query.Get("plugin"); plugin != "" {
		name, opts, _ := strings.Cut(plugin, ";")
		server["plugin"], server["plugin_opts"] = name, opts
	}
	if uot := strings.ToLower(strings.TrimSpace(query.Get("uot"))); uot == "1" || uot == "true" {
		server["udp_over_tcp"] = true
	}
	return newProfile(name, server), true
}

func cutLast(value, sep string) (string, string, bool) {
	index := strings.LastIndex(value, sep)
	if index < 0 {
		return value, "", false
	}
	return value[:index], value[index+len(sep):], true
}

var allowedOutboundTypes = map[string]bool{
	"vless": true, "vmess": true, "trojan": true, "shadowsocks": true,
	"hysteria": true, "hysteria2": true, "tuic": true, "anytls": true,
	"wireguard": true, "socks": true, "http": true, "naive": true, "shadowtls": true,
}

var forbiddenOutboundKeys = map[string]bool{
	"tag":                     true,
	"certificate_path":        true,
	"key_path":                true,
	"client_certificate_path": true,
	"client_key_path":         true,
	"bind_interface":          true,
	"routing_mark":            true,
}

func stripForbiddenKeys(m object) object {
	out := make(object, len(m))
	for k, v := range m {
		if forbiddenOutboundKeys[strings.ToLower(k)] {
			continue
		}
		if sub, ok := v.(object); ok {
			out[k] = stripForbiddenKeys(sub)
		} else {
			out[k] = v
		}
	}
	return out
}

func sanitizeSingBoxOutbound(ob object) (object, bool) {
	if len(ob) == 0 {
		return nil, false
	}
	typ, _ := ob["type"].(string)
	typ = strings.ToLower(strings.TrimSpace(typ))
	if !allowedOutboundTypes[typ] {
		return nil, false
	}
	host, _ := ob["server"].(string)
	host = strings.TrimSpace(strings.Trim(host, "[]"))
	portVal := 0
	switch v := ob["server_port"].(type) {
	case float64:
		portVal = int(v)
	case int:
		portVal = v
	case uint16:
		portVal = int(v)
	case uint64:
		portVal = int(v)
	}
	if host == "" || portVal < 1 || portVal > 65535 {
		return nil, false
	}
	clean := stripForbiddenKeys(ob)
	clean["type"] = typ
	return clean, true
}

func parseSingBoxOutboundObject(ob object, fallbackName string) (profile, bool) {
	clean, ok := sanitizeSingBoxOutbound(ob)
	if !ok {
		return profile{}, false
	}
	host, _ := clean["server"].(string)
	host = strings.TrimSpace(strings.Trim(host, "[]"))
	portVal := 0
	if f, ok := clean["server_port"].(float64); ok {
		portVal = int(f)
	}
	tag, _ := ob["tag"].(string)
	tag = strings.TrimSpace(tag)
	name := fallbackName
	if name == "" && tag != "" && !strings.EqualFold(tag, "proxy") {
		name = tag
	}
	if name == "" {
		name = fmt.Sprintf("%s:%d", host, portVal)
	}
	return newProfile(name, clean), true
}

func parseJSONObjectProfiles(raw string) []profile {
	var doc object
	if err := json.Unmarshal([]byte(raw), &doc); err != nil {
		return nil
	}
	remarks, _ := doc["remarks"].(string)
	remarks = strings.TrimSpace(remarks)
	if outbounds, ok := doc["outbounds"].([]any); ok {
		var out []profile
		for _, item := range outbounds {
			ob, ok := item.(object)
			if !ok {
				continue
			}
			if _, hasType := ob["type"]; hasType {
				fb := ""
				if len(outbounds) == 1 {
					fb = remarks
				}
				if p, ok := parseSingBoxOutboundObject(ob, fb); ok {
					out = append(out, p)
				}
			} else if _, hasProto := ob["protocol"]; hasProto {
				if arr := parseXrayJSONArray("[" + raw + "]"); len(arr) > 0 {
					return arr
				}
			}
		}
		return out
	}
	if _, hasType := doc["type"]; hasType {
		if p, ok := parseSingBoxOutboundObject(doc, remarks); ok {
			return []profile{p}
		}
	}
	return nil
}

func parseProfiles(text string) ([]profile, int) {
	text = strings.TrimSpace(strings.TrimPrefix(text, "\uFEFF"))
	if strings.HasPrefix(text, "[") {
		if xray := parseXrayJSONArray(text); len(xray) > 0 {
			return xray, 0
		}
	}
	if strings.HasPrefix(text, "{") {
		if fromJSON := parseJSONObjectProfiles(text); len(fromJSON) > 0 {
			return fromJSON, 0
		}
	}
	if p, ok := parseWireGuardConf(text); ok {
		return []profile{p}, 0
	}
	if !strings.Contains(text, "://") {
		if decoded, err := decodeBase64(text); err == nil {
			text = strings.TrimSpace(string(decoded))
			if strings.HasPrefix(text, "[") {
				if xray := parseXrayJSONArray(text); len(xray) > 0 {
					return xray, 0
				}
			}
			if strings.HasPrefix(text, "{") {
				if fromJSON := parseJSONObjectProfiles(text); len(fromJSON) > 0 {
					return fromJSON, 0
				}
			}
		}
	}
	var profiles []profile
	rejected := 0
	for _, line := range strings.Fields(text) {
		p, err := parseProfile(line)
		if err != nil {
			rejected++
			continue
		}
		profiles = append(profiles, p)
	}
	return profiles, rejected
}

func parseShadowrocketVLESS(raw string) (profile, error) {
	body, options, ok := strings.Cut(strings.TrimPrefix(raw, "vless://"), "?")
	if !ok {
		return profile{}, fmt.Errorf("некорректная ссылка Shadowrocket VLESS")
	}
	text, err := decodeBase64(body)
	if err != nil {
		return profile{}, fmt.Errorf("некорректная ссылка Shadowrocket VLESS")
	}
	prefix, address, ok := strings.Cut(string(text), ":")
	if !ok || (prefix != "none" && prefix != "auto") || !strings.Contains(address, "@") || strings.HasPrefix(address, "@") {
		return profile{}, fmt.Errorf("неподдерживаемая схема Shadowrocket VLESS")
	}
	source, err := url.ParseQuery(options)
	if err != nil {
		return profile{}, fmt.Errorf("некорректные параметры Shadowrocket VLESS")
	}
	destination := url.Values{}
	for _, key := range []string{"host", "path", "alpn", "pbk", "sid", "sni", "peer"} {
		if value := source.Get(key); value != "" {
			destination.Set(key, value)
		}
	}
	if source.Get("tls") == "1" {
		destination.Set("security", "tls")
	}
	if source.Get("pbk") != "" {
		destination.Set("security", "reality")
	}
	if source.Get("xtls") == "2" {
		destination.Set("flow", "xtls-rprx-vision")
	}
	if fp := source.Get("fingerprint"); fp != "" {
		destination.Set("fp", fp)
	}
	switch source.Get("obfs") {
	case "websocket", "ws":
		destination.Set("type", "ws")
	case "grpc":
		destination.Set("type", "grpc")
	case "", "none":
	default:
		return profile{}, fmt.Errorf("неподдерживаемый транспорт Shadowrocket VLESS")
	}
	link := "vless://" + address + "?" + destination.Encode() + "#" + url.PathEscape(source.Get("remarks"))
	return parseProfile(link)
}

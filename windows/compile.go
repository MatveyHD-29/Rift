package main

import (
	"context"
	"fmt"
	"net"
	"net/netip"
	"slices"
	"strconv"
	"strings"
	"time"
)

type compiled struct {
	Config      object
	Sets        []object
	RouteLabels map[string]string
	RouteIssues []string
	Warnings    []string
}

func compile(s state, port, apiPort int, secret string) compiled {
	result := compiled{RouteLabels: map[string]string{"direct": "Напрямую", "reject": "Блокировка", "proxy": "Выбранный сервер"}}
	outbounds := []object{{"type": "direct", "tag": "direct"}}
	var endpoints []object
	tags := map[string]string{"DIRECT": "direct", "REJECT": "reject", "REJECT-DROP": "reject", "PROXY": "proxy"}
	var proxyMembers []string
	var preResolvedCIDRs []string

	for _, p := range s.Profiles {
		tag := "node-" + p.ID
		outbound := clone(p.Outbound)
		outbound["tag"] = tag
		if fmt.Sprint(outbound["type"]) == "wireguard" {
			endpoints = append(endpoints, wireguardEndpoint(tag, outbound))
		} else {
			// In Windows TUN mode, libcronet.dll (NaiveProxy) uses Chromium's native stack and does not
			// obey Go's auto_detect_interface socket binding; pre-resolving its hostname to IPv4 (while
			// preserving TLS server_name) lets route_exclude_address bypass TUN cleanly without DNS deadlock.
			if s.Capture == "tun" && secret != "preview" && strings.EqualFold(fmt.Sprint(outbound["type"]), "naive") {
				host := strings.Trim(strings.TrimSpace(fmt.Sprint(outbound["server"])), "[]")
				if host != "" {
					if _, err := netip.ParseAddr(host); err != nil {
						resolveCtx, cancel := context.WithTimeout(context.Background(), 1500*time.Millisecond)
						addrs, rErr := net.DefaultResolver.LookupNetIP(resolveCtx, "ip4", host)
						cancel()
						if rErr == nil && len(addrs) > 0 {
							resolved := addrs[0].Unmap().String()
							tlsObj, _ := outbound["tls"].(object)
							if tlsObj == nil {
								tlsObj = object{"enabled": true}
								outbound["tls"] = tlsObj
							}
							if sn, _ := tlsObj["server_name"].(string); strings.TrimSpace(sn) == "" {
								tlsObj["server_name"] = host
							}
							outbound["server"] = resolved
							for _, a := range addrs {
								a = a.Unmap()
								if a.Is4() {
									preResolvedCIDRs = append(preResolvedCIDRs, a.String()+"/32")
								}
							}
						}
					}
				}
			}
			tuneOutbound(outbound, s.UTLSFingerprint, s.TLSFragment)
			outbounds = append(outbounds, outbound)
		}
		result.RouteLabels[tag] = p.Name
		proxyMembers = append(proxyMembers, tag)
		if _, exists := tags[strings.ToUpper(p.Name)]; !exists {
			tags[strings.ToUpper(p.Name)] = tag
		}
	}

	selected := ""
	if s.ActiveProfile != "" {
		selected = "node-" + s.ActiveProfile
	}
	if !slices.Contains(proxyMembers, selected) {
		if len(proxyMembers) > 0 {
			selected = proxyMembers[0]
		} else {
			selected = ""
		}
	}

	selectedIsTCPOnly := false
	for _, p := range s.Profiles {
		if "node-"+p.ID == selected {
			if isTCPOnlyProto(fmt.Sprint(p.Outbound["type"])) {
				selectedIsTCPOnly = true
			}
			break
		}
	}

	fallbackTag := ""
	if s.FallbackProfile != "" && "node-"+s.FallbackProfile != selected && slices.Contains(proxyMembers, "node-"+s.FallbackProfile) {
		fallbackTag = "node-" + s.FallbackProfile
		outbounds = append(outbounds, object{
			"type":      "urltest",
			"tag":       "proxy-auto",
			"outbounds": []string{selected, fallbackTag},
			"url":       "https://www.gstatic.com/generate_204",
			"interval":  "1m",
			"tolerance": 2000,
		})
	}

	proxyOutbound := object{"type": "selector", "tag": "proxy", "outbounds": []string{"direct"}}
	if len(proxyMembers) > 0 {
		if fallbackTag != "" {
			proxyOutbound["outbounds"] = append([]string{"proxy-auto"}, proxyMembers...)
			proxyOutbound["default"] = "proxy-auto"
		} else {
			proxyOutbound["outbounds"] = proxyMembers
			proxyOutbound["default"] = selected
		}
	}
	outbounds = append(outbounds, proxyOutbound)

	// Compile DNS (Secure DNS DoH/DoT for remote; fast local/UDP with fallback for direct)
	dnsStrategy := s.DNSStrategy
	if dnsStrategy == "" || (selectedIsTCPOnly && s.Capture == "tun") {
		dnsStrategy = "ipv4_only"
	}
	useLocalDirectFallback := false
	if secret != "preview" {
		useLocalDirectFallback = !probeDirectDNS("77.88.8.8:53", 400*time.Millisecond)
	}
	dnsServers := []object{
		secureDirectDNSServer(useLocalDirectFallback, "dns-direct"),
	}
	// Collect all non-IP VPN server domains so libcronet (NaiveProxy) and other outbounds
	// never deadlock trying to resolve or route their own server hostname through the VPN tunnel.
	var serverDomains []string
	seenServerDomain := map[string]bool{}
	for _, p := range s.Profiles {
		host, _ := p.Outbound["server"].(string)
		host = strings.ToLower(strings.Trim(strings.TrimSpace(host), "[]"))
		if host == "" {
			continue
		}
		if _, err := netip.ParseAddr(host); err == nil {
			continue
		}
		if !seenServerDomain[host] {
			seenServerDomain[host] = true
			serverDomains = append(serverDomains, host)
		}
	}

	dnsRules := []object{}
	if dnsStrategy == "ipv4_only" {
		dnsRules = append(dnsRules, object{"query_type": []string{"AAAA"}, "action": "predefined", "rcode": "NOERROR"})
	}
	if len(serverDomains) > 0 {
		dnsRules = append(dnsRules, object{"domain": serverDomains, "action": "route", "server": "dns-direct"})
	}
	dnsFinal := "dns-direct"

	if selected != "" {
		remotePreset := s.SecureDNS
		if selectedIsTCPOnly && remotePreset == "udp" {
			remotePreset = "cloudflare-doh"
		}
		dnsServers = append(dnsServers, secureRemoteDNSServer(remotePreset, "dns-remote"))
		dnsFinal = "dns-remote"
	}

	// Build route rules from JSON routingState
	routing := s.Routing
	ensureRouting(&routing)

	var rules []object
	setsMap := map[string]object{}
	var dnsUserRules []object

	rules = append(rules, object{"action": "sniff"})
	rules = append(rules, object{"protocol": "dns", "action": "hijack-dns"})

	rules = append(rules, object{
		"type":     "logical",
		"mode":     "and",
		"outbound": "direct",
		"rules": []object{
			{"ip_is_private": true},
			{"ip_cidr": []string{"198.18.0.0/15", "fdcb:672e:9ad1::/126"}, "invert": true},
		},
	})
	if len(serverDomains) > 0 {
		rules = append(rules, object{"domain": serverDomains, "action": "route", "outbound": "direct"})
	}
	if dnsStrategy == "ipv4_only" {
		rules = append(rules, object{"ip_version": 6, "action": "reject"})
	}

	routeFinal := "proxy"
	if selected == "" {
		routeFinal = "direct"
	}

	if s.Mode == "rules" {
		if routing.DefaultPolicy == "DIRECT" {
			routeFinal = "direct"
		}
		var userRules []object
		for _, g := range routing.Groups {
			if !g.Enabled || len(g.Rules) == 0 {
				continue
			}
			polUpper := strings.ToUpper(strings.TrimSpace(g.Policy))
			target, ok := tags[polUpper]
			if !ok {
				result.Warnings = append(result.Warnings, fmt.Sprintf("Группа «%s» ссылается на удалённый сервер «%s» — используется основной VPN", g.Name, g.Policy))
				target = "proxy"
			}
			if target == "proxy" && selected == "" {
				target = "direct"
			}
			for _, entry := range g.Rules {
				kind := strings.ToUpper(strings.TrimSpace(entry.Kind))
				val := strings.TrimSpace(entry.Value)
				if kind == "" || val == "" {
					continue
				}
				var match object
				switch kind {
				case "GEOSITE":
					code := strings.ToLower(val)
					if !isValidRuleSetCode(code) {
						result.RouteIssues = append(result.RouteIssues, "Некорректный код GEOSITE: "+val)
						continue
					}
					match = listRule("geosite", code, code, "binary", "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-"+code+".srs", setsMap)
				case "GEOIP":
					code := strings.ToLower(val)
					if code == "private" || code == "lan" {
						match = object{"ip_is_private": true}
					} else {
						if !isValidRuleSetCode(code) {
							result.RouteIssues = append(result.RouteIssues, "Некорректный код GEOIP: "+val)
							continue
						}
						match = listRule("geoip", code, code, "binary", "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-"+code+".srs", setsMap)
					}
				case "IP-ASN":
					asn, err := parseASNValue(val)
					if err != nil {
						result.RouteIssues = append(result.RouteIssues, "Некорректный ASN: "+val)
						continue
					}
					match = listRule("asn", strconv.Itoa(asn), strconv.Itoa(asn), "asn", "https://stat.ripe.net/data/announced-prefixes/data.json?resource=AS"+strconv.Itoa(asn), setsMap)
				default:
					var err error
					match, err = ruleMatch(kind, val)
					if err != nil {
						result.RouteIssues = append(result.RouteIssues, err.Error())
						continue
					}
				}
				if target == "reject" {
					match["action"] = "reject"
				} else {
					match["action"] = "route"
					match["outbound"] = target
				}
				userRules = append(userRules, match)

				if target == "reject" {
					switch kind {
					case "DOMAIN":
						dnsUserRules = append(dnsUserRules, object{"domain": []string{val}, "action": "predefined", "rcode": "NXDOMAIN"})
					case "DOMAIN-SUFFIX":
						dnsUserRules = append(dnsUserRules, object{"domain_suffix": []string{strings.TrimPrefix(val, ".")}, "action": "predefined", "rcode": "NXDOMAIN"})
					case "DOMAIN-KEYWORD":
						dnsUserRules = append(dnsUserRules, object{"domain_keyword": []string{val}, "action": "predefined", "rcode": "NXDOMAIN"})
					case "GEOSITE":
						if rs, ok := match["rule_set"].([]string); ok && len(rs) > 0 {
							dnsUserRules = append(dnsUserRules, object{"rule_set": slices.Clone(rs), "action": "predefined", "rcode": "NXDOMAIN"})
						}
					}
				} else if selected != "" {
					dnsSrv := "dns-remote"
					if target == "direct" {
						dnsSrv = "dns-direct"
					}
					switch kind {
					case "DOMAIN":
						dnsUserRules = append(dnsUserRules, object{"domain": []string{val}, "action": "route", "server": dnsSrv})
					case "DOMAIN-SUFFIX":
						dnsUserRules = append(dnsUserRules, object{"domain_suffix": []string{strings.TrimPrefix(val, ".")}, "action": "route", "server": dnsSrv})
					case "DOMAIN-KEYWORD":
						dnsUserRules = append(dnsUserRules, object{"domain_keyword": []string{val}, "action": "route", "server": dnsSrv})
					case "GEOSITE":
						if rs, ok := match["rule_set"].([]string); ok && len(rs) > 0 {
							dnsUserRules = append(dnsUserRules, object{"rule_set": slices.Clone(rs), "action": "route", "server": dnsSrv})
						}
					}
				}
			}
		}
		rules = append(rules, compactRules(userRules)...)
	}

	// Place global QUIC/UDP-443 (and TCP-only proxy UDP) rejects AFTER user DIRECT/server rules so DIRECT traffic is not broken.
	if selected != "" {
		rules = append(rules, object{"network": "udp", "port": 443, "action": "reject"})
		rules = append(rules, object{"protocol": "quic", "action": "reject"})
		if selectedIsTCPOnly {
			rules = append(rules, object{"network": "udp", "action": "reject"})
		}
	}

	if len(dnsUserRules) > 0 {
		dnsRules = append(dnsRules, compactDNSRules(dnsUserRules)...)
	}
	if s.Mode == "rules" && routeFinal == "direct" && selected != "" {
		// In split/whitelist mode (default DIRECT), resolve non-matching domains via dns-direct
		dnsFinal = "dns-direct"
	}

	dns := object{
		"servers":           dnsServers,
		"rules":             dnsRules,
		"final":             dnsFinal,
		"strategy":          dnsStrategy,
		"independent_cache": true,
	}

	var sets []object
	for _, set := range setsMap {
		sets = append(sets, set)
	}
	slices.SortFunc(sets, func(a, b object) int {
		return strings.Compare(fmt.Sprint(a["tag"]), fmt.Sprint(b["tag"]))
	})
	result.Sets = sets

	inbounds := []object{
		{"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1", "listen_port": port},
	}

	if s.Capture == "tun" {
		stack := s.TUNStack
		if !contains([]string{"mixed", "system", "gvisor"}, stack) {
			stack = "mixed"
		}
		mtu := s.TUNMTU
		if mtu < 1280 || mtu > 9000 {
			mtu = 1400
		}
		excludeSet := make(map[string]bool)
		var excludeRoutes []string
		addExclude := func(cidr string) {
			if cidr != "" && !excludeSet[cidr] {
				excludeSet[cidr] = true
				excludeRoutes = append(excludeRoutes, cidr)
			}
		}
		for _, cidr := range []string{"127.0.0.0/8", "169.254.0.0/16", "::1/128", "fe80::/10"} {
			addExclude(cidr)
		}
		if !s.StrictRoute {
			for _, cidr := range []string{"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"} {
				addExclude(cidr)
			}
		}
		for _, cidr := range preResolvedCIDRs {
			addExclude(cidr)
		}
		usedServerTags := map[string]bool{}
		if selected != "" {
			usedServerTags[selected] = true
		}
		if fallbackTag != "" {
			usedServerTags[fallbackTag] = true
		}
		for _, g := range routing.Groups {
			if g.Enabled {
				if t, ok := tags[strings.ToUpper(strings.TrimSpace(g.Policy))]; ok && strings.HasPrefix(t, "node-") {
					usedServerTags[t] = true
				}
			}
		}
		for _, p := range s.Profiles {
			host, _ := p.Outbound["server"].(string)
			host = strings.TrimSpace(host)
			if host == "" {
				continue
			}
			if addr, err := netip.ParseAddr(host); err == nil {
				addr = addr.Unmap()
				if addr.Is4() {
					addExclude(addr.String() + "/32")
				} else if addr.Is6() {
					addExclude(addr.String() + "/128")
				}
				continue
			}
			if usedServerTags["node-"+p.ID] && secret != "preview" {
				resolveCtx, cancel := context.WithTimeout(context.Background(), 1200*time.Millisecond)
				addrs, err := net.DefaultResolver.LookupNetIP(resolveCtx, "ip", host)
				cancel()
				if err == nil {
					for _, a := range addrs {
						a = a.Unmap()
						if a.Is4() {
							addExclude(a.String() + "/32")
						} else if a.Is6() {
							addExclude(a.String() + "/128")
						}
					}
				}
			}
		}
		// Always bind ULA IPv6 (fc00::/7, RFC 6724 precedence 3 < IPv4 35) so Windows prefers IPv4
		// while still capturing native IPv6; use RFC 2544 IPv4 (198.19.0.1/30) so it never overlaps RFC 1918 LANs.
		tunAddr := []string{"198.19.0.1/30", "fdcb:672e:9ad1::1/126"}
		tun := object{
			"type":                  "tun",
			"tag":                   "tun-in",
			"address":               tunAddr,
			"mtu":                   mtu,
			"auto_route":            true,
			"strict_route":          s.StrictRoute,
			"stack":                 stack,
			"route_exclude_address": excludeRoutes,
		}
		inbounds = append(inbounds, tun)
	}

	if s.Mode == "proxy" && selected == "" {
		result.RouteIssues = append(result.RouteIssues, "Добавьте хотя бы один сервер")
	}

	route := object{
		"auto_detect_interface":   s.Capture == "tun",
		"default_domain_resolver": "dns-direct",
		"rules":                   rules,
		"final":                   routeFinal,
	}
	if s.Capture == "tun" && rulesUseProcess(rules) {
		route["find_process"] = true
	}
	if len(sets) > 0 {
		route["rule_set"] = sets
	}

	logLevel := "warn"
	if s.DebugLog {
		logLevel = "debug"
	}
	config := object{
		"log":       object{"level": logLevel, "timestamp": true},
		"dns":       dns,
		"inbounds":  inbounds,
		"outbounds": outbounds,
		"route":     route,
		"experimental": object{
			"clash_api": object{
				"external_controller": loopback(apiPort),
				"secret":              secret,
			},
		},
	}
	if len(endpoints) > 0 {
		config["endpoints"] = endpoints
	}
	result.Config = config
	return result
}

func isValidRuleSetCode(code string) bool {
	if len(code) == 0 || len(code) > 64 {
		return false
	}
	for i := 0; i < len(code); i++ {
		c := code[i]
		isAlphaNum := (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
		if i == 0 && !isAlphaNum {
			return false
		}
		if !isAlphaNum && c != '_' && c != '-' {
			return false
		}
	}
	return true
}

var probeDirectDNS = defaultProbeDirectDNS

func defaultProbeDirectDNS(addr string, timeout time.Duration) bool {
	conn, err := net.DialTimeout("udp4", addr, timeout)
	if err != nil {
		return false
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(timeout))
	// Minimal DNS A query for "ya.ru" with standard 512-byte RFC 1035 UDP buffer (avoids WSAEMSGSIZE on Windows)
	query := []byte{
		0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
		0x02, 'y', 'a', 0x02, 'r', 'u', 0x00, 0x00, 0x01, 0x00, 0x01,
	}
	if _, err := conn.Write(query); err != nil {
		return false
	}
	buf := make([]byte, 512)
	n, err := conn.Read(buf)
	return err == nil && n >= 12
}

func secureDirectDNSServer(useLocalFallback bool, tag string) object {
	if useLocalFallback {
		return object{"type": "local", "tag": tag}
	}
	return object{"type": "udp", "tag": tag, "server": "77.88.8.8", "server_port": 53}
}

func secureRemoteDNSServer(preset, tag string) object {
	switch preset {
	case "google-doh":
		return object{"type": "https", "tag": tag, "server": "8.8.8.8", "server_port": 443, "path": "/dns-query", "detour": "proxy"}
	case "quad9-doh":
		return object{"type": "https", "tag": tag, "server": "9.9.9.9", "server_port": 443, "path": "/dns-query", "detour": "proxy"}
	case "adguard-doh":
		return object{"type": "https", "tag": tag, "server": "94.140.14.14", "server_port": 443, "path": "/dns-query", "detour": "proxy"}
	case "cloudflare-dot":
		return object{"type": "tls", "tag": tag, "server": "1.1.1.1", "server_port": 853, "detour": "proxy"}
	case "google-dot":
		return object{"type": "tls", "tag": tag, "server": "8.8.8.8", "server_port": 853, "detour": "proxy"}
	case "udp":
		return object{"type": "udp", "tag": tag, "server": "8.8.8.8", "server_port": 53, "detour": "proxy"}
	default:
		return object{"type": "https", "tag": tag, "server": "1.1.1.1", "server_port": 443, "path": "/dns-query", "detour": "proxy"}
	}
}

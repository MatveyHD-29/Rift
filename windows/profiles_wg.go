package main

import (
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

func parseWireGuardURL(raw string) (profile, error) {
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Hostname() == "" || parsed.Port() == "" {
		return profile{}, fmt.Errorf("некорректная ссылка WireGuard")
	}
	query, err := url.ParseQuery(parsed.RawQuery)
	if err != nil {
		return profile{}, fmt.Errorf("некорректные параметры WireGuard")
	}
	privKey := ""
	if parsed.User != nil {
		privKey = parsed.User.Username()
	}
	if privKey == "" {
		privKey = query.Get("privatekey")
	}
	if privKey == "" {
		privKey = query.Get("private_key")
	}
	pubKey := query.Get("publickey")
	if pubKey == "" {
		pubKey = query.Get("public_key")
	}
	if pubKey == "" {
		pubKey = query.Get("pub")
	}
	addrRaw := query.Get("address")
	if addrRaw == "" {
		addrRaw = query.Get("ip")
	}
	if addrRaw == "" {
		addrRaw = query.Get("local_address")
	}
	if privKey == "" || pubKey == "" || addrRaw == "" {
		return profile{}, fmt.Errorf("в ссылке WireGuard нужны privateKey, publickey и address")
	}
	server, err := serverFields(parsed.Hostname(), parsed.Port())
	if err != nil {
		return profile{}, err
	}
	addrs := normalizeWireGuardAddresses(addrRaw)
	if len(addrs) == 0 {
		return profile{}, fmt.Errorf("в ссылке WireGuard не указан корректный address")
	}
	server["type"] = "wireguard"
	server["private_key"] = privKey
	server["peer_public_key"] = pubKey
	server["address"] = addrs
	if psk := query.Get("presharedkey"); psk != "" {
		server["pre_shared_key"] = psk
	} else if psk := query.Get("psk"); psk != "" {
		server["pre_shared_key"] = psk
	}
	if mtu, err := strconv.Atoi(query.Get("mtu")); err == nil && mtu >= 1280 && mtu <= 1500 {
		server["mtu"] = mtu
	}
	if resRaw := query.Get("reserved"); resRaw != "" {
		var res []int
		for _, part := range strings.Split(resRaw, ",") {
			if n, err := strconv.Atoi(strings.TrimSpace(part)); err == nil && n >= 0 && n <= 255 {
				res = append(res, n)
			}
		}
		if len(res) == 3 {
			server["reserved"] = res
		}
	}
	return newProfile(parsed.Fragment, server), nil
}

func normalizeWireGuardAddresses(raw string) []string {
	var addrs []string
	for _, a := range strings.Split(raw, ",") {
		a = strings.TrimSpace(a)
		if a == "" {
			continue
		}
		if !strings.Contains(a, "/") {
			if strings.Contains(a, ":") {
				a += "/128"
			} else {
				a += "/32"
			}
		}
		addrs = append(addrs, a)
	}
	return addrs
}

func parseWireGuardConf(text string) (profile, bool) {
	if !strings.Contains(text, "[Interface]") || !strings.Contains(text, "[Peer]") {
		return profile{}, false
	}
	section := ""
	kv := map[string]string{}
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			section = strings.ToLower(strings.TrimSpace(line[1 : len(line)-1]))
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		kv[section+"."+strings.ToLower(strings.TrimSpace(k))] = strings.TrimSpace(v)
	}
	endpoint := kv["peer.endpoint"]
	host, port, err := net.SplitHostPort(endpoint)
	if err != nil {
		return profile{}, false
	}
	server, err := serverFields(host, port)
	if err != nil {
		return profile{}, false
	}
	priv := kv["interface.privatekey"]
	pub := kv["peer.publickey"]
	addrRaw := kv["interface.address"]
	if priv == "" || pub == "" || addrRaw == "" {
		return profile{}, false
	}
	addrs := normalizeWireGuardAddresses(addrRaw)
	if len(addrs) == 0 {
		return profile{}, false
	}
	server["type"] = "wireguard"
	server["private_key"] = priv
	server["peer_public_key"] = pub
	server["address"] = addrs
	if psk := kv["peer.presharedkey"]; psk != "" {
		server["pre_shared_key"] = psk
	}
	if mtu, err := strconv.Atoi(kv["interface.mtu"]); err == nil && mtu >= 1280 && mtu <= 1500 {
		server["mtu"] = mtu
	}
	return newProfile("WireGuard "+host, server), true
}

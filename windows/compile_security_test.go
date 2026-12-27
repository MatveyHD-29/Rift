package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"
)

func runSingBoxCheck(t *testing.T, cfg object) {
	t.Helper()
	bin, err := filepath.Abs("sing-box.exe")
	if err != nil {
		t.Skip("sing-box.exe path error")
	}
	if _, err := os.Stat(bin); err != nil {
		t.Skip("sing-box.exe not present in windows/")
	}
	dir := t.TempDir()
	cfgPath := filepath.Join(dir, "config.json")
	raw, err := json.MarshalIndent(cfg, "", "  ")
	if err != nil {
		t.Fatalf("marshal config: %v", err)
	}
	if err := os.WriteFile(cfgPath, raw, 0600); err != nil {
		t.Fatalf("write config: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, "check", "-c", cfgPath)
	out, err := cmd.CombinedOutput()
	if err != nil {
		t.Fatalf("sing-box check failed: %v\n%s\nConfig:\n%s", err, string(out), string(raw))
	}
}

func TestPhaseA_DefaultRUPresetAndGroupOrdering(t *testing.T) {
	r := defaultRoutingState()
	if len(r.Groups) != 1 || r.Groups[0].Name != "RU" || r.Groups[0].Policy != "DIRECT" || !r.Groups[0].Enabled {
		t.Fatalf("unexpected default RU group: %+v", r.Groups)
	}
	ruDomains := map[string]bool{}
	for _, entry := range r.Groups[0].Rules {
		k := strings.ToUpper(entry.Kind)
		if k == "GEOSITE" || k == "GEOIP" {
			t.Fatalf("default RU group must not use %s", k)
		}
		v := strings.ToLower(strings.TrimPrefix(entry.Value, "."))
		if v == "ru" || v == "su" || v == "xn--p1ai" {
			t.Fatalf("default RU group must not use broad TLD wildcard %q", entry.Value)
		}
		ruDomains[v] = true
	}
	for _, wantDirect := range []string{"gosuslugi.ru", "sberbank.ru", "tbank.ru", "vk.com", "ok.ru", "ya.ru"} {
		if !ruDomains[wantDirect] {
			t.Errorf("expected %s in default RU group", wantDirect)
		}
	}
	for _, mustNotBeDirect := range []string{"google.ru", "googleapis.com", "gstatic.com", "youtube.com"} {
		if ruDomains[mustNotBeDirect] {
			t.Errorf("%s must NOT be in default RU group", mustNotBeDirect)
		}
	}

	// Verify user custom group placed before RU takes precedence for vk.com / ok.ru / ya.ru
	p1, _ := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=a.example#Main")
	p2, _ := parseProfile("vless://22222222-2222-2222-2222-222222222222@5.6.7.8:443?security=tls&sni=b.example#Alt")
	customGroup := ruleGroup{
		ID:      "custom-social",
		Name:    "CustomSocial",
		Policy:  "Alt",
		Enabled: true,
		Rules: []ruleEntry{
			{Kind: "DOMAIN-SUFFIX", Value: "vk.com"},
			{Kind: "DOMAIN-SUFFIX", Value: "ok.ru"},
			{Kind: "DOMAIN-SUFFIX", Value: "ya.ru"},
		},
	}
	s := state{
		Profiles:      []profile{p1, p2},
		ActiveProfile: p1.ID,
		Mode:          "rules",
		Capture:       "system",
		DNSStrategy:   "ipv4_only",
		Routing: routingState{
			DefaultPolicy: "PROXY",
			Groups:        []ruleGroup{customGroup, r.Groups[0]},
		},
	}
	compiled := compile(s, 10808, 9090, "preview")
	routeObj := compiled.Config["route"].(object)
	rules := routeObj["rules"].([]object)

	sniffIdx, hijackIdx, ipv6Idx, customIdx, ruIdx := -1, -1, -1, -1, -1
	for i, rule := range rules {
		if rule["action"] == "sniff" && sniffIdx < 0 {
			sniffIdx = i
		}
		if rule["action"] == "hijack-dns" && hijackIdx < 0 {
			hijackIdx = i
		}
		if rule["ip_version"] == 6 && rule["action"] == "reject" && ipv6Idx < 0 {
			ipv6Idx = i
		}
		if suffixes, ok := rule["domain_suffix"].([]string); ok {
			if rule["outbound"] == "node-"+p2.ID && contains(suffixes, "vk.com") && contains(suffixes, "ok.ru") && contains(suffixes, "ya.ru") && customIdx < 0 {
				customIdx = i
			}
			if rule["outbound"] == "direct" && contains(suffixes, "gosuslugi.ru") && ruIdx < 0 {
				ruIdx = i
			}
		}
	}
	if !(sniffIdx >= 0 && hijackIdx > sniffIdx && ipv6Idx > hijackIdx && customIdx > ipv6Idx && ruIdx > customIdx) {
		t.Fatalf("unexpected rule order: sniff=%d hijack=%d ipv6=%d custom=%d ru=%d", sniffIdx, hijackIdx, ipv6Idx, customIdx, ruIdx)
	}
	runSingBoxCheck(t, compiled.Config)
}

func TestPhaseA_TenProtocolsFourCombinationsSingBoxCheck(t *testing.T) {
	protocols := []struct {
		name           string
		outbound       object
		expectUTLS     bool
		expectFragment bool
		expectTimeout  string
	}{
		{
			name: "vless+tls",
			outbound: object{
				"type": "vless", "server": "1.2.3.4", "server_port": 443,
				"uuid": "11111111-1111-1111-1111-111111111111",
				"tls":  object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: true, expectFragment: true, expectTimeout: "10s",
		},
		{
			name: "vless+reality",
			outbound: object{
				"type": "vless", "server": "1.2.3.4", "server_port": 443,
				"uuid": "11111111-1111-1111-1111-111111111111",
				"tls": object{
					"enabled": true, "server_name": "www.microsoft.com",
					"reality": object{"enabled": true, "public_key": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "short_id": "abcd"},
				},
			},
			expectUTLS: true, expectFragment: false, expectTimeout: "10s",
		},
		{
			name: "vmess+tls",
			outbound: object{
				"type": "vmess", "server": "1.2.3.4", "server_port": 443,
				"uuid": "11111111-1111-1111-1111-111111111111", "security": "auto",
				"tls": object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: true, expectFragment: true, expectTimeout: "10s",
		},
		{
			name: "trojan",
			outbound: object{
				"type": "trojan", "server": "1.2.3.4", "server_port": 443,
				"password": "secret",
				"tls":      object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: true, expectFragment: true, expectTimeout: "10s",
		},
		{
			name: "http+tls",
			outbound: object{
				"type": "http", "server": "1.2.3.4", "server_port": 443,
				"username": "u", "password": "p",
				"tls": object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: true, expectFragment: true, expectTimeout: "15s",
		},
		{
			name: "anytls",
			outbound: object{
				"type": "anytls", "server": "1.2.3.4", "server_port": 443,
				"password": "secret",
				"tls":      object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: true, expectFragment: true, expectTimeout: "15s",
		},
		{
			name: "hysteria2",
			outbound: object{
				"type": "hysteria2", "server": "1.2.3.4", "server_port": 443,
				"password": "secret",
				"tls":      object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: false, expectFragment: false, expectTimeout: "",
		},
		{
			name: "tuic",
			outbound: object{
				"type": "tuic", "server": "1.2.3.4", "server_port": 443,
				"uuid": "11111111-1111-1111-1111-111111111111", "password": "secret",
				"tls": object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: false, expectFragment: false, expectTimeout: "",
		},
		{
			name: "naive",
			outbound: object{
				"type": "naive", "server": "1.2.3.4", "server_port": 443,
				"username": "u", "password": "p",
				"tls": object{"enabled": true, "server_name": "example.com"},
			},
			expectUTLS: false, expectFragment: false, expectTimeout: "10s",
		},
		{
			name: "wireguard",
			outbound: object{
				"type": "wireguard", "server": "1.2.3.4", "server_port": 51820,
				"private_key":     "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
				"peer_public_key": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
				"address":         []string{"10.0.0.2/32"},
			},
			expectUTLS: false, expectFragment: false, expectTimeout: "",
		},
	}

	combos := []struct {
		utls     string
		fragment bool
	}{
		{"chrome", false},
		{"firefox", true},
		{"off", false},
		{"off", true},
	}

	for _, proto := range protocols {
		for _, combo := range combos {
			t.Run(fmt.Sprintf("%s_utls-%s_frag-%v", proto.name, combo.utls, combo.fragment), func(t *testing.T) {
				p := profile{ID: "p1", Name: proto.name, Outbound: clone(proto.outbound)}
				s := state{
					Profiles:        []profile{p},
					ActiveProfile:   p.ID,
					Mode:            "rules",
					Capture:         "system",
					UTLSFingerprint: combo.utls,
					TLSFragment:     combo.fragment,
					Routing:         defaultRoutingState(),
				}
				compiled := compile(s, 10808, 9090, "preview")
				if proto.name != "wireguard" {
					outbounds := compiled.Config["outbounds"].([]object)
					var ob object
					for _, o := range outbounds {
						if o["tag"] == "node-p1" {
							ob = o
							break
						}
					}
					if ob == nil {
						t.Fatalf("missing compiled outbound node-p1")
					}
					if proto.expectTimeout != "" && ob["connect_timeout"] != proto.expectTimeout {
						t.Errorf("connect_timeout = %v, want %s", ob["connect_timeout"], proto.expectTimeout)
					}
					tlsObj, _ := ob["tls"].(object)
					if tlsObj != nil {
						_, hasUTLS := tlsObj["utls"]
						wantUTLS := proto.expectUTLS && combo.utls != "off"
						if hasUTLS != wantUTLS {
							t.Errorf("hasUTLS = %v, want %v (tls=%+v)", hasUTLS, wantUTLS, tlsObj)
						}
						if hasUTLS {
							u := tlsObj["utls"].(object)
							if u["fingerprint"] != combo.utls {
								t.Errorf("fingerprint = %v, want %s", u["fingerprint"], combo.utls)
							}
						}
						_, hasFrag := tlsObj["record_fragment"]
						wantFrag := proto.expectFragment && combo.fragment
						if hasFrag != wantFrag {
							t.Errorf("hasFragment = %v, want %v (tls=%+v)", hasFrag, wantFrag, tlsObj)
						}
					}
				}
				// Reality requires a valid uTLS fingerprint in sing-box; skip check only for reality+utls=off
				if proto.name == "vless+reality" && combo.utls == "off" {
					return
				}
				// Naive outbound requires optional libcronet.dll next to sing-box.exe
				if proto.name == "naive" {
					if _, err := os.Stat("libcronet.dll"); err != nil {
						t.Skip("libcronet.dll not present; skipping sing-box check for naive")
					}
				}
				runSingBoxCheck(t, compiled.Config)
			})
		}
	}

	// Also verify detour gets 15s and custom connect_timeout is preserved
	detourOb := object{"type": "vless", "server": "1.2.3.4", "server_port": 443, "detour": "node-entry"}
	tuneOutbound(detourOb, "chrome", false)
	if detourOb["connect_timeout"] != "15s" {
		t.Errorf("detour connect_timeout = %v, want 15s", detourOb["connect_timeout"])
	}
	customTimeoutOb := object{"type": "http", "server": "1.2.3.4", "server_port": 443, "connect_timeout": "25s"}
	tuneOutbound(customTimeoutOb, "chrome", false)
	if customTimeoutOb["connect_timeout"] != "25s" {
		t.Errorf("custom connect_timeout overwritten: %v", customTimeoutOb["connect_timeout"])
	}
}

func TestPhaseA_UTLSFourLevelHierarchyAndFpNonePersistence(t *testing.T) {
	pNone, err := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=a.example&fp=none#NoUTLS")
	if err != nil {
		t.Fatalf("parse fp=none: %v", err)
	}
	pCustom, err := parseProfile("vless://22222222-2222-2222-2222-222222222222@1.2.3.4:443?security=tls&sni=b.example&fp=firefox#OwnFP")
	if err != nil {
		t.Fatalf("parse fp=firefox: %v", err)
	}
	pPlain, err := parseProfile("vless://33333333-3333-3333-3333-333333333333@1.2.3.4:443?security=tls&sni=c.example#Plain")
	if err != nil {
		t.Fatalf("parse plain: %v", err)
	}

	// Verify parser stored explicit marker {"enabled": false}
	tlsNone := pNone.Outbound["tls"].(object)
	utlsMarker := tlsNone["utls"].(object)
	if utlsMarker["enabled"] != false {
		t.Fatalf("expected fp=none marker enabled=false, got %+v", utlsMarker)
	}

	findOb := func(cfg object, id string) object {
		for _, o := range cfg["outbounds"].([]object) {
			if o["tag"] == "node-"+id {
				return o
			}
		}
		return nil
	}

	// Compile with global safari + tlsFragment=true
	s := state{
		Profiles:        []profile{pNone, pCustom, pPlain},
		ActiveProfile:   pNone.ID,
		Mode:            "rules",
		Capture:         "system",
		UTLSFingerprint: "safari",
		TLSFragment:     true,
		Routing:         defaultRoutingState(),
	}
	compiled := compile(s, 10808, 9090, "preview")

	// Level 1: fp=none must NOT have utls, even with global safari
	obNone := findOb(compiled.Config, pNone.ID)
	if _, hasUTLS := obNone["tls"].(object)["utls"]; hasUTLS {
		t.Fatalf("Level 1 violated: fp=none was overridden by global setting: %+v", obNone["tls"])
	}
	if obNone["tls"].(object)["record_fragment"] != true {
		t.Fatalf("expected tls.record_fragment=true on fp=none profile when tlsFragment=true")
	}
	// Original state profile must NOT be mutated by compile()
	if pNone.Outbound["tls"].(object)["utls"].(object)["enabled"] != false {
		t.Fatalf("compile() mutated source profile fp=none marker!")
	}

	// Level 2: profile's own fp=firefox must be preserved
	obCustom := findOb(compiled.Config, pCustom.ID)
	if obCustom["tls"].(object)["utls"].(object)["fingerprint"] != "firefox" {
		t.Fatalf("Level 2 violated: expected firefox, got %+v", obCustom["tls"])
	}

	// Level 3: plain profile uses global safari
	obPlain := findOb(compiled.Config, pPlain.ID)
	if obPlain["tls"].(object)["utls"].(object)["fingerprint"] != "safari" {
		t.Fatalf("Level 3 violated: expected safari, got %+v", obPlain["tls"])
	}

	// Level 4: empty global defaults to chrome
	sDefault := s
	sDefault.UTLSFingerprint = ""
	compiledDefault := compile(sDefault, 10808, 9090, "preview")
	obPlainDef := findOb(compiledDefault.Config, pPlain.ID)
	if obPlainDef["tls"].(object)["utls"].(object)["fingerprint"] != "chrome" {
		t.Fatalf("Level 4 violated: expected chrome default, got %+v", obPlainDef["tls"])
	}

	// Verify fp=none survives multiple backup export/import round-trips without being stripped
	dir := t.TempDir()
	app := &application{dir: dir, state: s}
	for round := 1; round <= 2; round++ {
		raw, err := app.exportBackupJSON()
		if err != nil {
			t.Fatalf("round %d export: %v", round, err)
		}
		app2 := &application{dir: t.TempDir()}
		if _, err := app2.importBackupJSON(raw); err != nil {
			t.Fatalf("round %d import: %v", round, err)
		}
		app = app2
		gotMarker := app.state.Profiles[0].Outbound["tls"].(map[string]any)["utls"].(map[string]any)
		if gotMarker["enabled"] != false {
			t.Fatalf("round %d lost fp=none marker: %+v", round, gotMarker)
		}
		if app.state.UTLSFingerprint != "safari" || !app.state.TLSFragment {
			t.Fatalf("round %d lost uTLS/fragment settings: fp=%q frag=%v", round, app.state.UTLSFingerprint, app.state.TLSFragment)
		}
	}
}

func TestPhaseA_DNSAAAAAndDirectFallback(t *testing.T) {
	p, _ := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=example.com#Node")

	origProbe := probeDirectDNS
	defer func() { probeDirectDNS = origProbe }()

	// 1. TUN mode when 77.88.8.8:53 is reachable -> udp 77.88.8.8:53 (NOT DoH 1.1.1.1:443)
	probeDirectDNS = func(string, time.Duration) bool { return true }
	s := state{
		Profiles:      []profile{p},
		ActiveProfile: p.ID,
		Mode:          "rules",
		Capture:       "tun",
		DNSStrategy:   "ipv4_only",
		SecureDNS:     "cloudflare-doh",
		StrictRoute:   true,
		Routing:       defaultRoutingState(),
	}
	c1 := compile(s, 10808, 9090, "secret")
	dns1 := c1.Config["dns"].(object)
	servers1 := dns1["servers"].([]object)
	if servers1[0]["type"] != "udp" || servers1[0]["server"] != "77.88.8.8" {
		t.Fatalf("expected TUN dns-direct udp 77.88.8.8, got %+v", servers1[0])
	}
	rules1 := dns1["rules"].([]object)
	if len(rules1) == 0 || rules1[0]["action"] != "predefined" || rules1[0]["rcode"] != "NOERROR" {
		t.Fatalf("expected first DNS rule to be AAAA predefined NOERROR, got %+v", rules1)
	}
	// Verify strict_route=true and RFC 1918 subnets NOT excluded from TUN (handled by ip_is_private -> direct so router DNS cannot leak via SMHNR)
	inbounds1 := c1.Config["inbounds"].([]object)
	tunIn := inbounds1[1]
	if tunIn["strict_route"] != true {
		t.Fatalf("expected strict_route=true, got %v", tunIn["strict_route"])
	}
	excl := tunIn["route_exclude_address"].([]string)
	if contains(excl, "192.168.0.0/16") || contains(excl, "10.0.0.0/8") || contains(excl, "172.16.0.0/12") {
		t.Fatalf("RFC 1918 subnets must not be in route_exclude_address (SMHNR DNS leak): %v", excl)
	}
	if !contains(excl, "127.0.0.0/8") {
		t.Fatalf("loopback missing from route_exclude_address: %v", excl)
	}
	runSingBoxCheck(t, c1.Config)

	// 2. TUN mode when 77.88.8.8:53 is unreachable -> fallback to type: "local"
	probeDirectDNS = func(string, time.Duration) bool { return false }
	c2 := compile(s, 10808, 9090, "secret")
	servers2 := c2.Config["dns"].(object)["servers"].([]object)
	if servers2[0]["type"] != "local" {
		t.Fatalf("expected fallback dns-direct type=local when UDP/53 blocked, got %+v", servers2[0])
	}
	runSingBoxCheck(t, c2.Config)
}

func generateSelfSignedCert(t *testing.T) tls.Certificate {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("gen key: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "localhost"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
		DNSNames:     []string{"localhost"},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("create cert: %v", err)
	}
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
}

func TestPhaseA_RealTLSConnectionViaSingBox(t *testing.T) {
	bin, err := filepath.Abs("sing-box.exe")
	if err != nil {
		t.Skip("sing-box.exe path error")
	}
	if _, err := os.Stat(bin); err != nil {
		t.Skip("sing-box.exe not present in windows/")
	}

	// Start a real local TLS HTTP proxy server on 127.0.0.1
	cert := generateSelfSignedCert(t)
	tlsLn, err := tls.Listen("tcp4", "127.0.0.1:0", &tls.Config{Certificates: []tls.Certificate{cert}})
	if err != nil {
		t.Fatalf("tls listen: %v", err)
	}
	defer tlsLn.Close()

	go func() {
		for {
			conn, err := tlsLn.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				br := bufio.NewReader(c)
				req, err := http.ReadRequest(br)
				if err != nil {
					return
				}
				if req.Method == http.MethodConnect {
					_, _ = io.WriteString(c, "HTTP/1.1 200 Connection Established\r\n\r\n")
					innerReq, err := http.ReadRequest(br)
					if err != nil {
						return
					}
					_ = innerReq
				}
				resp := "HTTP/1.1 200 OK\r\nContent-Length: 7\r\nConnection: close\r\n\r\nRIFT-OK"
				_, _ = io.WriteString(c, resp)
			}(conn)
		}
	}()

	proxyAddr := tlsLn.Addr().(*net.TCPAddr)

	cases := []struct {
		name     string
		utls     string
		fragment bool
	}{
		{"utls_chrome", "chrome", false},
		{"utls_firefox", "firefox", false},
		{"utls_safari", "safari", false},
		{"utls_off", "off", false},
		{"tlsFragment_true_utls_off", "off", true},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			mixedPort, err := freePort()
			if err != nil {
				t.Fatal(err)
			}
			apiPort, err := freePort()
			if err != nil {
				t.Fatal(err)
			}
			p := profile{
				ID:   "tls1",
				Name: "LocalTLS",
				Outbound: object{
					"type":        "http",
					"server":      "127.0.0.1",
					"server_port": proxyAddr.Port,
					"tls": object{
						"enabled":     true,
						"server_name": "localhost",
						"insecure":    true,
					},
				},
			}
			s := state{
				Profiles:        []profile{p},
				ActiveProfile:   p.ID,
				Mode:            "proxy",
				Capture:         "local",
				UTLSFingerprint: tc.utls,
				TLSFragment:     tc.fragment,
				Routing:         defaultRoutingState(),
			}
			compiled := compile(s, mixedPort, apiPort, "testsecret")
			dir := t.TempDir()
			cfgPath := filepath.Join(dir, "config.json")
			raw, _ := json.Marshal(compiled.Config)
			if err := os.WriteFile(cfgPath, raw, 0600); err != nil {
				t.Fatal(err)
			}
			ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
			defer cancel()
			cmd := exec.CommandContext(ctx, bin, "run", "-c", cfgPath)
			var outBuf bytes.Buffer
			cmd.Stdout = &outBuf
			cmd.Stderr = &outBuf
			if err := cmd.Start(); err != nil {
				t.Fatalf("start sing-box: %v", err)
			}
			defer func() {
				_ = cmd.Process.Kill()
				_ = cmd.Wait()
			}()

			// Wait for mixed-in to accept connections
			ready := false
			for i := 0; i < 30; i++ {
				if c, err := net.DialTimeout("tcp4", loopback(mixedPort), 150*time.Millisecond); err == nil {
					c.Close()
					ready = true
					break
				}
				time.Sleep(100 * time.Millisecond)
			}
			if !ready {
				t.Fatalf("sing-box did not listen on %d: %s", mixedPort, outBuf.String())
			}

			proxyURL, _ := url.Parse("http://" + loopback(mixedPort))
			client := &http.Client{
				Timeout:   5 * time.Second,
				Transport: &http.Transport{Proxy: http.ProxyURL(proxyURL)},
			}
			resp, err := client.Get("http://rift.test/check")
			if err != nil {
				t.Fatalf("request through sing-box (%s) failed: %v\nlogs:\n%s", tc.name, err, outBuf.String())
			}
			defer resp.Body.Close()
			body, _ := io.ReadAll(resp.Body)
			if resp.StatusCode != 200 || string(body) != "RIFT-OK" {
				t.Fatalf("unexpected response (%s): status=%d body=%q", tc.name, resp.StatusCode, string(body))
			}
		})
	}

	// Negative test: broken/incompatible upstream (closes immediately without TLS) -> clean error, no hang
	t.Run("incompatible_tls_server_returns_error", func(t *testing.T) {
		badLn, err := net.Listen("tcp4", "127.0.0.1:0")
		if err != nil {
			t.Fatal(err)
		}
		defer badLn.Close()
		go func() {
			for {
				c, err := badLn.Accept()
				if err != nil {
					return
				}
				c.Close()
			}
		}()
		mixedPort, _ := freePort()
		apiPort, _ := freePort()
		p := profile{
			ID:   "bad1",
			Name: "BadTLS",
			Outbound: object{
				"type":            "http",
				"server":          "127.0.0.1",
				"server_port":     badLn.Addr().(*net.TCPAddr).Port,
				"connect_timeout": "2s",
				"tls":             object{"enabled": true, "server_name": "localhost", "insecure": true},
			},
		}
		s := state{Profiles: []profile{p}, ActiveProfile: p.ID, Mode: "proxy", Capture: "local", Routing: defaultRoutingState()}
		compiled := compile(s, mixedPort, apiPort, "testsecret")
		dir := t.TempDir()
		cfgPath := filepath.Join(dir, "config.json")
		raw, _ := json.Marshal(compiled.Config)
		_ = os.WriteFile(cfgPath, raw, 0600)
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		cmd := exec.CommandContext(ctx, bin, "run", "-c", cfgPath)
		if err := cmd.Start(); err != nil {
			t.Fatal(err)
		}
		defer func() {
			_ = cmd.Process.Kill()
			_ = cmd.Wait()
		}()
		for i := 0; i < 30; i++ {
			if c, err := net.DialTimeout("tcp4", loopback(mixedPort), 100*time.Millisecond); err == nil {
				c.Close()
				break
			}
			time.Sleep(100 * time.Millisecond)
		}
		proxyURL, _ := url.Parse("http://" + loopback(mixedPort))
		client := &http.Client{Timeout: 4 * time.Second, Transport: &http.Transport{Proxy: http.ProxyURL(proxyURL)}}
		start := time.Now()
		resp, err := client.Get("http://rift.test/fail")
		if err == nil && resp.StatusCode == 200 {
			t.Fatalf("expected error or non-200 for broken TLS server, got 200")
		}
		if time.Since(start) > 4*time.Second {
			t.Fatalf("broken TLS server hung too long: %v", time.Since(start))
		}
	})
}

func TestPhaseA_LegacyMigrationSchemaV1AndNoFp(t *testing.T) {
	legacyBackup := `{
		"schemaVersion": 1,
		"activeProfile": "old-1",
		"mode": "rules",
		"profiles": [
			{
				"id": "old-1",
				"name": "LegacyVLESS",
				"outboundJson": "{\"type\":\"vless\",\"server\":\"1.2.3.4\",\"server_port\":443,\"uuid\":\"11111111-1111-1111-1111-111111111111\",\"tls\":{\"enabled\":true,\"server_name\":\"legacy.example\"}}"
			}
		],
		"documents": [
			{
				"name": "default.conf",
				"text": "[Rule]\nDOMAIN-SUFFIX,sberbank.ru,DIRECT\nFINAL,PROXY\n"
			}
		],
		"activeDoc": "default.conf"
	}`

	app := &application{dir: t.TempDir()}
	res, err := app.importBackupJSON([]byte(legacyBackup))
	if err != nil {
		t.Fatalf("import legacy v1 backup: %v", err)
	}
	if res["profiles"] != 1 || len(app.state.Profiles) != 1 {
		t.Fatalf("expected 1 migrated profile, got %+v", res)
	}
	if app.state.ActiveProfile != "old-1" {
		t.Fatalf("activeProfile = %q, want old-1", app.state.ActiveProfile)
	}
	// Legacy profile without fp should compile with default uTLS chrome
	compiled := compile(app.state, 10808, 9090, "preview")
	var ob object
	for _, o := range compiled.Config["outbounds"].([]object) {
		if o["tag"] == "node-old-1" {
			ob = o
			break
		}
	}
	if ob == nil || ob["tls"].(object)["utls"].(object)["fingerprint"] != "chrome" {
		t.Fatalf("legacy profile without fp did not receive default chrome uTLS: %+v", ob)
	}
	runSingBoxCheck(t, compiled.Config)
}

func TestPhaseA_StateJsonWriteInterruption(t *testing.T) {
	dir := t.TempDir()
	initial := []byte("{\n  \"mode\": \"rules\",\n  \"activeProfile\": \"keep-me\"\n}\n")
	target := filepath.Join(dir, "state.json")
	if err := os.WriteFile(target, initial, 0600); err != nil {
		t.Fatal(err)
	}

	// 1. Failure before creating .tmp
	err := writeStateAtomically(dir, []byte(`{"mode":"proxy"}`), &stateWriteHooks{
		beforeCreateTemp: func() error { return errors.New("disk full before tmp") },
	})
	if err == nil {
		t.Fatal("expected error before tmp")
	}

	// 2. Partial write / crash mid-write
	err = writeStateAtomically(dir, []byte(`{"mode":"proxy"}`), &stateWriteHooks{
		onWrite: func(f *os.File, raw []byte) error {
			_, _ = f.Write(raw[:5]) // truncated garbage
			return errors.New("io interrupted")
		},
	})
	if err == nil {
		t.Fatal("expected error during write")
	}

	// 3. Failure before rename
	err = writeStateAtomically(dir, []byte(`{"mode":"proxy"}`), &stateWriteHooks{
		beforeRename: func(tmpPath, target string) error { return errors.New("power loss before rename") },
	})
	if err == nil {
		t.Fatal("expected error before rename")
	}

	// Verify original state.json is completely intact and valid JSON
	got, err := os.ReadFile(target)
	if err != nil {
		t.Fatalf("read state.json: %v", err)
	}
	if !bytes.Equal(got, initial) {
		t.Fatalf("state.json corrupted after interrupted writes: got %q, want %q", string(got), string(initial))
	}
	var parsed state
	if err := json.Unmarshal(got, &parsed); err != nil || parsed.ActiveProfile != "keep-me" {
		t.Fatalf("state.json unparseable: err=%v state=%+v", err, parsed)
	}
	// Verify no stale .tmp files left behind
	matches, _ := filepath.Glob(filepath.Join(dir, "state-*.tmp"))
	if len(matches) != 0 {
		t.Fatalf("stale temp files left behind: %v", matches)
	}
}

type fakeProxyRegStore struct {
	vals    map[string]proxyValue
	runOnce bool
	notifs  int
}

func (f *fakeProxyRegStore) read(name string) (proxyValue, error) {
	return f.vals[name], nil
}

func (f *fakeProxyRegStore) write(name string, value proxyValue) error {
	if value.Kind == 0 {
		delete(f.vals, name)
	} else {
		cp := make([]byte, len(value.Data))
		copy(cp, value.Data)
		f.vals[name] = proxyValue{Kind: value.Kind, Data: cp}
	}
	return nil
}

func (f *fakeProxyRegStore) setRunOnce(enabled bool) { f.runOnce = enabled }
func (f *fakeProxyRegStore) notifyChange()           { f.notifs++ }

func TestPhaseA_WindowsSystemProxyRestoreAllFourValues(t *testing.T) {
	dir := t.TempDir()
	origEnable := proxyValue{Kind: syscall.REG_DWORD, Data: []byte{0, 0, 0, 0}}
	origServer := regStringValue("corp-old.local:8080")
	origOverride := regStringValue("*.corp.local;<local>")
	origPAC := proxyValue{} // empty (deleted)

	store := &fakeProxyRegStore{
		vals: map[string]proxyValue{
			"ProxyEnable":   origEnable,
			"ProxyServer":   origServer,
			"ProxyOverride": origOverride,
		},
	}

	if err := activateSystemProxyWithStore(dir, "127.0.0.1:10808", store); err != nil {
		t.Fatalf("activateSystemProxyWithStore: %v", err)
	}
	if !bytes.Equal(store.vals["ProxyEnable"].Data, proxyEnabled.Data) {
		t.Fatalf("ProxyEnable not enabled: %+v", store.vals["ProxyEnable"])
	}
	if !bytes.Equal(store.vals["ProxyServer"].Data, regStringValue("127.0.0.1:10808").Data) {
		t.Fatalf("ProxyServer not set to endpoint")
	}
	if !bytes.Equal(store.vals["ProxyOverride"].Data, regStringValue(defaultProxyOverride).Data) {
		t.Fatalf("ProxyOverride not set to defaultProxyOverride")
	}
	if !store.runOnce {
		t.Fatalf("expected RunOnce recovery entry to be enabled")
	}

	// Simulate an unexpected AutoConfigURL value written while active, then recover
	store.vals["AutoConfigURL"] = regStringValue("http://stray.local/proxy.pac")

	if err := recoverSystemProxyWithStore(dir, store); err != nil {
		t.Fatalf("recoverSystemProxyWithStore: %v", err)
	}
	if !bytes.Equal(store.vals["ProxyEnable"].Data, origEnable.Data) {
		t.Fatalf("ProxyEnable not restored: %+v", store.vals["ProxyEnable"])
	}
	if !bytes.Equal(store.vals["ProxyServer"].Data, origServer.Data) {
		t.Fatalf("ProxyServer not restored: %+v", store.vals["ProxyServer"])
	}
	if !bytes.Equal(store.vals["ProxyOverride"].Data, origOverride.Data) {
		t.Fatalf("ProxyOverride not restored: %+v", store.vals["ProxyOverride"])
	}
	if store.vals["AutoConfigURL"].Kind != origPAC.Kind {
		t.Fatalf("AutoConfigURL not restored to original empty state: %+v", store.vals["AutoConfigURL"])
	}
	if store.runOnce {
		t.Fatalf("expected RunOnce recovery entry to be cleared")
	}
	if _, err := os.Stat(filepath.Join(dir, "system-proxy.json")); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("expected system-proxy.json to be removed after recovery")
	}
}

func TestNaiveProxyCompileAndCheck(t *testing.T) {
	prof, err := parseProfile("naive+https://alice:s3cr3tpass@example.com:443#Rift-EU")
	if err != nil {
		t.Fatalf("parseProfile(naive+https) failed: %v", err)
	}
	if prof.Outbound["type"] != "naive" {
		t.Fatalf("expected outbound type=naive, got %v", prof.Outbound["type"])
	}
	st := state{
		Capture:         "local",
		Mode:            "rules",
		Profiles:        []profile{prof},
		ActiveProfile:   prof.ID,
		UTLSFingerprint: "chrome",
		TLSFragment:     true,
	}

	res := compile(st, 18120, 18121, "preview")
	outbounds, _ := res.Config["outbounds"].([]object)
	var naiveOb object
	for _, ob := range outbounds {
		if ob["tag"] == "node-"+prof.ID {
			naiveOb = ob
			break
		}
	}
	if naiveOb == nil {
		t.Fatalf("compiled config missing naive outbound")
	}
	tlsObj, _ := naiveOb["tls"].(object)
	if tlsObj == nil || tlsObj["enabled"] != true {
		t.Fatalf("expected naive tls.enabled=true, got %#v", tlsObj)
	}
	if _, hasUTLS := tlsObj["utls"]; hasUTLS {
		t.Fatalf("naive outbound must not include utls")
	}
	if _, hasFrag := tlsObj["fragment"]; hasFrag {
		t.Fatalf("naive outbound must not include tls.fragment")
	}
	runSingBoxCheck(t, res.Config)
}

func TestDNSRulesSplitModeAndOverridePriority(t *testing.T) {
	prof, err := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=example.com#Srv")
	if err != nil {
		t.Fatalf("parseProfile: %v", err)
	}
	st := state{
		Capture:       "local",
		Mode:          "rules",
		Profiles:      []profile{prof},
		ActiveProfile: prof.ID,
		Routing: routingState{
			DefaultPolicy: "DIRECT",
			Groups: []ruleGroup{
				{
					ID: "g1", Name: "OverrideProxy", Policy: "PROXY", Enabled: true,
					Rules: []ruleEntry{
						{Kind: "DOMAIN", Value: "sub.example.ru"},
						{Kind: "DOMAIN-SUFFIX", Value: "openai.com"},
					},
				},
				{
					ID: "g2", Name: "RU", Policy: "DIRECT", Enabled: true,
					Rules: []ruleEntry{
						{Kind: "DOMAIN-SUFFIX", Value: "example.ru"},
						{Kind: "GEOSITE", Value: "category-ru"},
					},
				},
			},
		},
	}

	res := compile(st, 18130, 18131, "preview")
	dnsCfg, _ := res.Config["dns"].(object)
	if dnsCfg["final"] != "dns-direct" {
		t.Fatalf("expected dns.final=dns-direct in split mode, got %v", dnsCfg["final"])
	}
	dnsRules, _ := dnsCfg["rules"].([]object)
	idxProxyOverride, idxProxyOpenAI, idxDirectSuffix, idxDirectGeosite := -1, -1, -1, -1
	for i, r := range dnsRules {
		srv, _ := r["server"].(string)
		if ds, ok := r["domain"].([]string); ok && contains(ds, "sub.example.ru") && srv == "dns-remote" {
			idxProxyOverride = i
		}
		if ds, ok := r["domain_suffix"].([]string); ok && contains(ds, "openai.com") && srv == "dns-remote" {
			idxProxyOpenAI = i
		}
		if ds, ok := r["domain_suffix"].([]string); ok && contains(ds, "example.ru") && srv == "dns-direct" {
			idxDirectSuffix = i
		}
		if rs, ok := r["rule_set"].([]string); ok && contains(rs, "geosite-category-ru") && srv == "dns-direct" {
			idxDirectGeosite = i
		}
	}
	if idxProxyOverride < 0 || idxProxyOpenAI < 0 || idxDirectSuffix < 0 || idxDirectGeosite < 0 {
		t.Fatalf("missing expected DNS rules: override=%d openai=%d directSuffix=%d directGeosite=%d; rules=%#v",
			idxProxyOverride, idxProxyOpenAI, idxDirectSuffix, idxDirectGeosite, dnsRules)
	}
	if idxProxyOverride > idxDirectSuffix {
		t.Fatalf("DNS priority violated: PROXY override (%d) must precede DIRECT suffix (%d)", idxProxyOverride, idxDirectSuffix)
	}
}

func TestCleanupStaleTempDirsAndOldRuntimes(t *testing.T) {
	dir := t.TempDir()
	for _, name := range []string{"core-111", "probe-222", "runtime-old1", "runtime-keep", "webview2"} {
		if err := os.MkdirAll(filepath.Join(dir, name), 0700); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.WriteFile(filepath.Join(dir, "state.json"), []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	cleanupStaleTempDirs(dir)
	for _, removed := range []string{"core-111", "probe-222"} {
		if _, err := os.Stat(filepath.Join(dir, removed)); !errors.Is(err, os.ErrNotExist) {
			t.Fatalf("expected %s to be removed", removed)
		}
	}
	for _, kept := range []string{"runtime-keep", "webview2", "state.json"} {
		if _, err := os.Stat(filepath.Join(dir, kept)); err != nil {
			t.Fatalf("expected %s to be preserved: %v", kept, err)
		}
	}
}

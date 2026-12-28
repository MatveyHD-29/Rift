package main

import (
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestAuditFixes_ParsersAndProfileEditor(t *testing.T) {
	// 1. VMess
	vmessJSON, _ := json.Marshal(map[string]any{
		"v": "2", "ps": "VMess-DE", "add": "198.51.100.10", "port": 443,
		"id": "11111111-1111-1111-1111-111111111111", "aid": 0, "scy": "auto",
		"net": "ws", "host": "cdn.example.com", "path": "/ws", "tls": "tls", "sni": "cdn.example.com",
	})
	pVMess, err := parseProfile("vmess://" + base64.StdEncoding.EncodeToString(vmessJSON))
	if err != nil || pVMess.Outbound["type"] != "vmess" {
		t.Fatalf("parseVMess failed: %v %+v", err, pVMess)
	}

	// 2. Shadowsocks SIP002 & legacy & none rejection
	creds := base64.RawURLEncoding.EncodeToString([]byte("aes-256-gcm:secretPass"))
	pSS, err := parseProfile("ss://" + creds + "@198.51.100.20:8388#SS")
	if err != nil || pSS.Outbound["method"] != "aes-256-gcm" {
		t.Fatalf("parseShadowsocks failed: %v %+v", err, pSS)
	}
	badSS := base64.RawURLEncoding.EncodeToString([]byte("none:pass"))
	if _, err := parseProfile("ss://" + badSS + "@198.51.100.20:8388#BadSS"); err == nil {
		t.Fatalf("expected error for ss method=none")
	}

	// 3. Shadowrocket VLESS
	srBody := base64.RawStdEncoding.EncodeToString([]byte("none:22222222-2222-2222-2222-222222222222@198.51.100.30:443"))
	pSR, err := parseProfile("vless://" + srBody + "?tls=1&xtls=2&sni=sr.example.com&obfs=websocket&path=/v&remarks=SR")
	if err != nil || pSR.Outbound["flow"] != "xtls-rprx-vision" {
		t.Fatalf("parseShadowrocketVLESS failed: %v %+v", err, pSR)
	}

	// 4. WireGuard URL & .conf
	pWG, err := parseProfile("wg://privKey=@198.51.100.40:51820?publickey=pubKey=&address=10.0.0.2,fd00::2&mtu=1420&reserved=1,2,3#WG")
	if err != nil || pWG.Outbound["type"] != "wireguard" || pWG.Outbound["mtu"] != 1420 {
		t.Fatalf("parseWireGuardURL failed: %v %+v", err, pWG)
	}
	wgConf := "[Interface]\nPrivateKey = priv=\nAddress = 10.66.66.2/32\n[Peer]\nPublicKey = pub=\nEndpoint = 198.51.100.41:51820\n"
	if wgProfs, rej := parseProfiles(wgConf); len(wgProfs) != 1 || rej != 0 {
		t.Fatalf("parseWireGuardConf failed: len=%d rej=%d", len(wgProfs), rej)
	}

	// 5. transportConfig
	if tr, err := transportConfig("ws", url.Values{"path": {"/ws"}, "ed": {"2048"}}, false); err != nil || tr["max_early_data"] != 2048 {
		t.Fatalf("transportConfig(ws) failed: %v %+v", err, tr)
	}
	if _, err := transportConfig("grpc", url.Values{"mode": {"multi"}}, false); err == nil {
		t.Fatalf("expected grpc mode=multi rejection")
	}

	// 6. profile_editor & detour cycles
	if _, err := updateProfile(profile{}, "Edited", profileEdit{
		Type:   "vless",
		Fields: map[string]string{"server": "198.51.100.60", "server_port": "443", "uuid": "u", "flow": "xtls-rprx-vision", "multiplex": "true"},
	}); err == nil {
		t.Fatalf("expected Vision + multiplex rejection")
	}
	pA := profile{ID: "A", Outbound: object{"type": "socks", "detour": "node-B"}}
	pB := profile{ID: "B", Outbound: object{"type": "socks", "detour": "node-A"}}
	if err := validateProxyChain(pA, []profile{pA, pB}); err == nil || !strings.Contains(err.Error(), "цикл") {
		t.Fatalf("expected detour cycle detection, got: %v", err)
	}
}

func TestAuditFixes_SecurityAndRoutingCompiler(t *testing.T) {
	pHTTP := profile{ID: "http1", Name: "HTTP-Node", Outbound: object{"type": "http", "server": "198.51.100.1", "server_port": 8080}}
	pVLESS, _ := parseProfile("vless://11111111-1111-1111-1111-111111111111@198.51.100.2:443?security=tls&sni=a.example#VLESS")

	// CAN-01 (IP-ASN format="asn"), CAN-05 (GEOSITE/GEOIP traversal rejection),
	// CAN-07 (StrictRoute default true & no RFC1918 exclude), CAN-21 (udp/443 after DIRECT),
	// CAN-31 (REJECT NXDOMAIN), CAN-37 (independent_cache=true)
	s := state{
		Profiles:      []profile{pVLESS},
		ActiveProfile: pVLESS.ID,
		Mode:          "rules",
		Capture:       "tun",
		StrictRoute:   true,
		Routing: routingState{
			DefaultPolicy: "PROXY",
			Groups: []ruleGroup{
				{ID: "g1", Name: "Direct", Policy: "DIRECT", Enabled: true, Rules: []ruleEntry{
					{Kind: "DOMAIN-SUFFIX", Value: "gosuslugi.ru"},
					{Kind: "IP-ASN", Value: "AS13335"},
					{Kind: "GEOSITE", Value: "../../evil/payload"},
					{Kind: "GEOIP", Value: "../etc/passwd"},
				}},
				{ID: "g2", Name: "Block", Policy: "REJECT", Enabled: true, Rules: []ruleEntry{
					{Kind: "DOMAIN-SUFFIX", Value: "ads.example.com"},
				}},
			},
		},
	}
	c := compile(s, 10808, 9090, "preview")

	// CAN-05: traversal rejected in RouteIssues
	if len(c.RouteIssues) < 2 {
		t.Fatalf("expected GEOSITE/GEOIP traversal rejections in RouteIssues, got: %v", c.RouteIssues)
	}
	// CAN-01: IP-ASN set uses format="asn"
	foundASN := false
	for _, set := range c.Sets {
		if set["tag"] == "asn-13335" {
			foundASN = true
			if set["format"] != "asn" {
				t.Fatalf("expected asn-13335 format=asn (CAN-01), got %v", set["format"])
			}
		}
	}
	if !foundASN {
		t.Fatalf("missing asn-13335 rule-set")
	}
	// CAN-31 & CAN-37: REJECT emits NXDOMAIN and independent_cache=true
	dns := c.Config["dns"].(object)
	if dns["independent_cache"] != true {
		t.Fatalf("expected independent_cache=true")
	}
	foundNX := false
	for _, r := range dns["rules"].([]object) {
		if r["action"] == "predefined" && r["rcode"] == "NXDOMAIN" {
			foundNX = true
		}
	}
	if !foundNX {
		t.Fatalf("expected NXDOMAIN DNS rule for REJECT group (CAN-31)")
	}
	// CAN-21: user DIRECT rule must precede global udp/443 reject
	routeRules := c.Config["route"].(object)["rules"].([]object)
	directIdx, udp443Idx := -1, -1
	for i, r := range routeRules {
		if r["outbound"] == "direct" {
			if ds, ok := r["domain_suffix"].([]string); ok && contains(ds, "gosuslugi.ru") {
				directIdx = i
			}
		}
		if r["network"] == "udp" && r["port"] == 443 && r["action"] == "reject" {
			udp443Idx = i
		}
	}
	if directIdx < 0 || udp443Idx < 0 || directIdx > udp443Idx {
		t.Fatalf("expected DIRECT rule (%d) before global udp/443 reject (%d)", directIdx, udp443Idx)
	}

	// CAN-23: HTTP proxy + secureDns="udp" auto-switches remote DNS to DoH
	sHTTP := state{
		Profiles:      []profile{pHTTP},
		ActiveProfile: pHTTP.ID,
		Mode:          "proxy",
		Capture:       "local",
		SecureDNS:     "udp",
		Routing:       defaultRoutingState(),
	}
	cHTTP := compile(sHTTP, 10808, 9090, "preview")
	for _, srv := range cHTTP.Config["dns"].(object)["servers"].([]object) {
		if srv["tag"] == "dns-remote" && srv["type"] != "https" {
			t.Fatalf("expected HTTP proxy + udp DNS to auto-switch to DoH (CAN-23), got %+v", srv)
		}
	}

	// CAN-18: Outbound JSON allowlist rejects direct & strips certificate_path
	if _, ok := sanitizeSingBoxOutbound(object{"type": "direct", "server": "1.2.3.4", "server_port": 443}); ok {
		t.Fatalf("expected type=direct to be rejected by sanitizeSingBoxOutbound")
	}
	clean, ok := sanitizeSingBoxOutbound(object{
		"type": "vless", "server": "1.2.3.4", "server_port": 443,
		"tls": object{"enabled": true, "certificate_path": "C:\\Windows\\win.ini"},
	})
	if !ok {
		t.Fatalf("expected valid vless outbound to pass sanitizer")
	}
	if _, leaked := clean["tls"].(object)["certificate_path"]; leaked {
		t.Fatalf("certificate_path must be stripped by sanitizeSingBoxOutbound (CAN-18)")
	}

	// CAN-45: DPAPI encrypt/decrypt round-trip
	enc := protectSecret("super-secret-uuid-123")
	if !strings.HasPrefix(enc, dpapiPrefix) {
		t.Fatalf("expected dpapi: prefix on Windows, got %q", enc)
	}
	if dec := unprotectSecret(enc); dec != "super-secret-uuid-123" {
		t.Fatalf("DPAPI round-trip mismatch: got %q", dec)
	}
	// Plaintext backward compatibility
	if dec := unprotectSecret("legacy-plaintext"); dec != "legacy-plaintext" {
		t.Fatalf("plaintext compatibility broken: got %q", dec)
	}
}

func TestAuditFixes_APIUpdaterResilienceAndConcurrency(t *testing.T) {
	// CAN-03: Cyrillic Profile-Title >80 bytes (<80 runes) must NOT panic
	h := http.Header{}
	h.Set("Profile-Title", strings.Repeat("Я", 45))
	if got := parseProfileTitle(h); len([]rune(got)) != 45 {
		t.Fatalf("expected 45 runes without panic, got %d", len([]rune(got)))
	}
	h.Set("Profile-Title", strings.Repeat("Я", 95))
	if got := parseProfileTitle(h); len([]rune(got)) != 80 {
		t.Fatalf("expected truncation to 80 runes, got %d", len([]rune(got)))
	}

	// CAN-50: app.load() strips UTF-8 BOM & recovers from corrupt JSON
	dir := t.TempDir()
	bomJSON := append([]byte{0xEF, 0xBB, 0xBF}, []byte(`{"mode":"proxy","capture":"local"}`)...)
	_ = os.WriteFile(filepath.Join(dir, "state.json"), bomJSON, 0600)
	app := &application{dir: dir}
	if err := app.load(); err != nil || app.state.Mode != "proxy" {
		t.Fatalf("expected clean load with UTF-8 BOM, err=%v state=%+v", err, app.state)
	}
	_ = os.WriteFile(filepath.Join(dir, "state.json"), []byte(`{corrupt json`), 0600)
	if err := app.load(); err != nil || app.state.Mode != "rules" {
		t.Fatalf("expected graceful recovery from corrupt state.json, err=%v mode=%s", err, app.state.Mode)
	}

	// CAN-29 & CAN-30: API Auth, CSRF, speed-unit, perf-settings _reload
	p1, _ := parseProfile("vless://11111111-1111-1111-1111-111111111111@198.51.100.1:443?security=tls&sni=a.example#SrvA")
	apiApp := &application{
		dir:   t.TempDir(),
		base:  "http://127.0.0.1:45679",
		token: "tok_test_999",
		state: state{Mode: "rules", Capture: "local", StrictRoute: true, Profiles: []profile{p1}, ActiveProfile: p1.ID, Routing: defaultRoutingState()},
	}
	handler := apiApp.handler()
	enterReq := httptest.NewRequest(http.MethodGet, apiApp.base+"/enter?key="+apiApp.token, nil)
	enterRec := httptest.NewRecorder()
	handler.ServeHTTP(enterRec, enterReq)
	cookie := enterRec.Result().Cookies()[0]

	doPost := func(body string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodPost, apiApp.base+"/api/action", strings.NewReader(body))
		r.AddCookie(cookie)
		r.Header.Set("Origin", apiApp.base)
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		return w
	}
	if w := doPost(`{"action":"speed-unit","value":"bytes"}`); w.Code != http.StatusOK {
		t.Fatalf("expected speed-unit 200 (CAN-29), got %d %s", w.Code, w.Body.String())
	}
	if w := doPost(`{"action":"perf-settings","perf":{"dnsStrategy":"ipv4_only","secureDns":"cloudflare-doh","tlsFragment":true,"strictRoute":true}}`); w.Code != http.StatusOK || !strings.Contains(w.Body.String(), `"reloaded"`) {
		t.Fatalf("expected perf-settings 200 with reloaded (CAN-30), got %d %s", w.Code, w.Body.String())
	}

	// CAN-11: Concurrent exportBackupJSON + startConnectAsync + state mutations under -race (0 races!)
	raceApp := &application{
		dir:    t.TempDir(),
		binary: "C:\\nonexistent\\sing-box.exe",
		state:  state{Mode: "rules", Capture: "local", StrictRoute: true, Profiles: []profile{p1}, ActiveProfile: p1.ID, Routing: defaultRoutingState()},
	}
	var wg sync.WaitGroup
	wg.Add(3)
	go func() {
		defer wg.Done()
		for i := 0; i < 30; i++ {
			_, _ = raceApp.exportBackupJSON()
		}
	}()
	go func() {
		defer wg.Done()
		for i := 0; i < 10; i++ {
			raceApp.startConnectAsync()
		}
	}()
	go func() {
		defer wg.Done()
		for i := 0; i < 30; i++ {
			raceApp.mu.Lock()
			raceApp.state.Profiles[0].Name = "Srv-" + strings.Repeat("a", i%4)
			raceApp.state.Routing.Groups[0].Enabled = (i%2 == 0)
			raceApp.proxyPort = 21000 + i
			raceApp.mu.Unlock()
		}
	}()
	wg.Wait()
	raceApp.mu.Lock()
	raceApp.connEpoch++
	if raceApp.connectCancel != nil {
		raceApp.connectCancel()
	}
	raceApp.mu.Unlock()

	// CAN-02: WM_POWERBROADCAST resume must NOT deadlock app.mu!
	origRef := shutdownAppRef
	defer func() { shutdownAppRef = origRef }()
	deadlockApp := &application{
		dir:     t.TempDir(),
		binary:  "C:\\nonexistent\\sing-box.exe",
		closing: make(chan struct{}, 1),
		state:   state{Mode: "rules", Capture: "local", StrictRoute: true, Routing: defaultRoutingState()},
		core:    nil, // test unlock path cleanly without spawning external process
	}
	shutdownAppRef = deadlockApp
	if ret := shutdownWndProc(0, wmPowerBroadcast, pbtApmResumeSusp, 0); ret != 1 {
		t.Fatalf("expected shutdownWndProc=1, got %d", ret)
	}
	time.Sleep(50 * time.Millisecond)
	done := make(chan int, 1)
	go func() {
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodGet, "/api/state", nil)
		deadlockApp.getState(rec, req)
		done <- rec.Code
	}()
	select {
	case code := <-done:
		if code != 200 {
			t.Fatalf("expected 200 from /api/state, got %d", code)
		}
	case <-time.After(time.Second):
		t.Fatalf("app.mu deadlocked after WM_POWERBROADCAST")
	}

	// CAN-42 & CAN-54: compareSemver & verifyUpdateFile
	if compareSemver("1.0.0.11-beta.1", "1.0.0.11") >= 0 {
		t.Fatalf("expected 1.0.0.11-beta.1 < 1.0.0.11")
	}
	if compareSemver("1.0.0.11", "V1.0.0.12") >= 0 {
		t.Fatalf("expected 1.0.0.11 < V1.0.0.12")
	}
	fakePE := filepath.Join(t.TempDir(), "fake.exe")
	_ = os.WriteFile(fakePE, append([]byte{'M', 'Z'}, make([]byte, 2048)...), 0600)
	if err := verifyUpdateFile(fakePE, "", 1024); err == nil {
		t.Fatalf("expected verifyUpdateFile to reject empty expectedHex")
	}
	if err := verifyUpdateFile(fakePE, "deadbeef", 1024); err == nil {
		t.Fatalf("expected verifyUpdateFile to reject short expectedHex without panicking")
	}
}

func TestPostAudit_TUNNaiveProtection(t *testing.T) {
	if !isTCPOnlyProto("naive") || !isTCPOnlyProto("http") || !isTCPOnlyProto("https") {
		t.Fatalf("expected naive/http/https to be TCP-only")
	}
	if isTCPOnlyProto("hysteria2") || isTCPOnlyProto("vless") || isTCPOnlyProto("wireguard") {
		t.Fatalf("expected hysteria2/vless/wireguard to support UDP")
	}

	pNaive := profile{
		ID:   "naive1",
		Name: "Naive-DE",
		Outbound: object{
			"type":        "naive",
			"server":      "198.51.100.77",
			"server_port": 443,
			"username":    "u",
			"password":    "p",
			"tls":         object{"enabled": true, "server_name": "naive.example.com"},
		},
	}
	s := state{
		Profiles:      []profile{pNaive},
		ActiveProfile: pNaive.ID,
		Mode:          "rules",
		Capture:       "tun",
		SecureDNS:     "udp",
		DNSStrategy:   "prefer_ipv4",
		Routing: routingState{
			DefaultPolicy: "PROXY",
			Groups: []ruleGroup{
				{ID: "g1", Name: "Direct", Policy: "DIRECT", Enabled: true, Rules: []ruleEntry{
					{Kind: "DOMAIN-SUFFIX", Value: "local.example.ru"},
				}},
			},
		},
	}
	c := compile(s, 10808, 9090, "preview")

	dnsObj := c.Config["dns"].(object)
	if dnsObj["strategy"] != "ipv4_only" {
		t.Fatalf("expected ipv4_only DNS strategy for TUN+Naive, got %v", dnsObj["strategy"])
	}
	dnsServers := dnsObj["servers"].([]object)
	foundRemoteDoH := false
	for _, srv := range dnsServers {
		if srv["tag"] == "dns-remote" && srv["type"] == "https" {
			foundRemoteDoH = true
		}
	}
	if !foundRemoteDoH {
		t.Fatalf("expected dns-remote to upgrade from udp to DoH for Naive, got %+v", dnsServers)
	}

	routeRules := c.Config["route"].(object)["rules"].([]object)
	directIdx, udpRejectIdx := -1, -1
	for i, r := range routeRules {
		if r["outbound"] == "direct" {
			if ds, ok := r["domain_suffix"].([]string); ok && len(ds) > 0 && ds[0] == "local.example.ru" {
				directIdx = i
			}
		}
		if r["network"] == "udp" && r["port"] == nil && r["action"] == "reject" {
			udpRejectIdx = i
		}
	}
	if directIdx < 0 || udpRejectIdx < 0 || udpRejectIdx < directIdx {
		t.Fatalf("expected global UDP reject AFTER user DIRECT rule for Naive: directIdx=%d udpRejectIdx=%d", directIdx, udpRejectIdx)
	}

	inbounds := c.Config["inbounds"].([]object)
	foundExclude := false
	for _, inb := range inbounds {
		if inb["type"] == "tun" {
			excludes := inb["route_exclude_address"].([]string)
			for _, cidr := range excludes {
				if cidr == "198.51.100.77/32" {
					foundExclude = true
				}
			}
		}
	}
	if !foundExclude {
		t.Fatalf("expected naive server IP 198.51.100.77/32 in tun route_exclude_address")
	}

	// Verify live pre-resolve path (non-preview) preserves SNI even when tls.server_name was nil,
	// and adds the exact resolved IPv4 to tun.route_exclude_address.
	pNaiveDomain := profile{
		ID:   "naive-dom",
		Name: "Naive-Localhost",
		Outbound: object{
			"type":        "naive",
			"server":      "localhost",
			"server_port": 443,
			"username":    "u",
			"password":    "p",
			"tls":         object{"enabled": true},
		},
	}
	sDom := state{
		Profiles:      []profile{pNaiveDomain},
		ActiveProfile: pNaiveDomain.ID,
		Mode:          "rules",
		Capture:       "tun",
		Routing:       defaultRoutingState(),
	}
	cDom := compile(sDom, 10808, 9090, "live-secret")
	for _, ob := range cDom.Config["outbounds"].([]object) {
		if ob["tag"] == "node-naive-dom" {
			if ob["server"] != "127.0.0.1" {
				t.Fatalf("expected localhost naive server pre-resolved to 127.0.0.1, got %v", ob["server"])
			}
			tlsObj, _ := ob["tls"].(object)
			if tlsObj == nil || tlsObj["server_name"] != "localhost" {
				t.Fatalf("expected tls.server_name=localhost preserved when initially nil, got %+v", tlsObj)
			}
		}
	}
}

func TestPostAudit_DiscordVoiceUDPMatrix(t *testing.T) {
	// 1. VLESS & VMess default to packet_encoding="xudp" for reliable Discord Voice UDP relay
	pVLESS, err := parseProfile("vless://11111111-1111-1111-1111-111111111111@198.51.100.2:443?security=tls&sni=a.example#VLESS")
	if err != nil {
		t.Fatalf("parseProfile(vless) failed: %v", err)
	}
	vmessJSON, _ := json.Marshal(map[string]any{
		"v": "2", "ps": "VMess", "add": "198.51.100.3", "port": 443,
		"id": "11111111-1111-1111-1111-111111111111", "aid": 0, "scy": "auto", "net": "tcp",
	})
	pVMess, err := parseProfile("vmess://" + base64.StdEncoding.EncodeToString(vmessJSON))
	if err != nil {
		t.Fatalf("parseProfile(vmess) failed: %v", err)
	}
	// Explicit packetEncoding must not be overwritten
	pVLESSExplicit, err := parseProfile("vless://11111111-1111-1111-1111-111111111111@198.51.100.4:443?security=tls&sni=a.example&packetEncoding=packetaddr#VLESS-PA")
	if err != nil {
		t.Fatalf("parseProfile(vless explicit) failed: %v", err)
	}
	// 2. Shadowsocks uot=1 -> udp_over_tcp: true
	creds := base64.RawURLEncoding.EncodeToString([]byte("aes-256-gcm:secretPass"))
	pSS, err := parseProfile("ss://" + creds + "@198.51.100.5:8388?uot=1#SS-UoT")
	if err != nil || pSS.Outbound["udp_over_tcp"] != true {
		t.Fatalf("expected Shadowsocks uot=1 to set udp_over_tcp=true, err=%v ob=%+v", err, pSS.Outbound)
	}
	pSSTrue, err := parseProfile("ss://" + creds + "@198.51.100.6:8388?uot=true#SS-UoT-True")
	if err != nil || pSSTrue.Outbound["udp_over_tcp"] != true {
		t.Fatalf("expected Shadowsocks uot=true to set udp_over_tcp=true, err=%v ob=%+v", err, pSSTrue.Outbound)
	}
	// Empty packet_encoding from external JSON should also default to "xudp"
	obEmpty := object{"type": "vless", "packet_encoding": ""}
	tuneOutbound(obEmpty, "chrome", false)
	if obEmpty["packet_encoding"] != "xudp" {
		t.Fatalf("expected empty packet_encoding to default to xudp, got %v", obEmpty["packet_encoding"])
	}

	s := state{
		Profiles:      []profile{pVLESS, pVMess, pVLESSExplicit, pSS},
		ActiveProfile: pVLESS.ID,
		Mode:          "rules",
		Capture:       "tun",
		Routing:       defaultRoutingState(),
	}
	c := compile(s, 10808, 9090, "preview")

	// Verify compiled outbounds
	outbounds := c.Config["outbounds"].([]object)
	gotEnc := map[string]any{}
	for _, ob := range outbounds {
		if tag, ok := ob["tag"].(string); ok {
			gotEnc[tag] = ob["packet_encoding"]
		}
	}
	if gotEnc["node-"+pVLESS.ID] != "xudp" {
		t.Fatalf("expected compiled VLESS packet_encoding=xudp, got %v", gotEnc["node-"+pVLESS.ID])
	}
	if gotEnc["node-"+pVMess.ID] != "xudp" {
		t.Fatalf("expected compiled VMess packet_encoding=xudp, got %v", gotEnc["node-"+pVMess.ID])
	}
	if gotEnc["node-"+pVLESSExplicit.ID] != "packetaddr" {
		t.Fatalf("expected explicit packet_encoding=packetaddr preserved, got %v", gotEnc["node-"+pVLESSExplicit.ID])
	}

	// Verify VLESS in TUN does NOT add global network:udp reject (only udp/443 QUIC reject)
	for _, r := range c.Config["route"].(object)["rules"].([]object) {
		if r["network"] == "udp" && r["port"] == nil && r["action"] == "reject" {
			t.Fatalf("UDP-capable VLESS must NOT have global network:udp reject rule")
		}
	}
}

func TestPostAudit_WindowsAutostart(t *testing.T) {
	val := formatAutoStartRunValue(`C:\Program Files\Rift\Rift.exe`)
	want := `"C:\Program Files\Rift\Rift.exe" -minimized`
	if val != want {
		t.Fatalf("formatAutoStartRunValue mismatch: got %q, want %q", val, want)
	}

	rawXML := buildAutoStartTaskXML(`C:\Program Files\Rift\Rift.exe`, `C:\Program Files\Rift`, `S-1-5-21-1000`)
	if len(rawXML) < 2 || rawXML[0] != 0xFF || rawXML[1] != 0xFE {
		t.Fatalf("expected UTF-16LE BOM in Task XML")
	}
	// Decode UTF-16LE body for assertions
	u16 := make([]uint16, (len(rawXML)-2)/2)
	for i := range u16 {
		u16[i] = uint16(rawXML[2+i*2]) | uint16(rawXML[3+i*2])<<8
	}
	xmlText := string(utf16Decode(u16))
	if !strings.Contains(xmlText, `<Command>C:\Program Files\Rift\Rift.exe</Command>`) {
		t.Fatalf("expected unquoted <Command> in Task XML, got:\n%s", xmlText)
	}
	if !strings.Contains(xmlText, `<Arguments>-minimized</Arguments>`) {
		t.Fatalf("expected <Arguments>-minimized</Arguments> in Task XML")
	}
	if !strings.Contains(xmlText, `<RunLevel>LeastPrivilege</RunLevel>`) {
		t.Fatalf("expected LeastPrivilege RunLevel in Task XML")
	}
}

func utf16Decode(u []uint16) []rune {
	out := make([]rune, len(u))
	for i, v := range u {
		out[i] = rune(v)
	}
	return out
}

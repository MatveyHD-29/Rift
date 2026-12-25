package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
	"time"
)

func TestPhaseC_FallbackFailoverViaSingBox(t *testing.T) {
	bin, err := filepath.Abs("sing-box.exe")
	if err != nil {
		t.Skip("sing-box.exe path error")
	}
	if _, err := os.Stat(bin); err != nil {
		t.Skip("sing-box.exe not present in windows/")
	}

	// Primary server: dead (closes immediately)
	primaryLn, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer primaryLn.Close()
	go func() {
		for {
			c, err := primaryLn.Accept()
			if err != nil {
				return
			}
			c.Close()
		}
	}()

	// Fallback server: working HTTP proxy handling CONNECT and returning 204 / FALLBACK-OK
	fallbackLn, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer fallbackLn.Close()
	go func() {
		for {
			conn, err := fallbackLn.Accept()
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
					if innerReq.URL.Path == "/generate_204" {
						_, _ = io.WriteString(c, "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
						return
					}
					_, _ = io.WriteString(c, "HTTP/1.1 200 OK\r\nContent-Length: 11\r\nConnection: close\r\n\r\nFALLBACK-OK")
					return
				}
				if req.URL.Path == "/generate_204" {
					_, _ = io.WriteString(c, "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
					return
				}
				_, _ = io.WriteString(c, "HTTP/1.1 200 OK\r\nContent-Length: 11\r\nConnection: close\r\n\r\nFALLBACK-OK")
			}(conn)
		}
	}()

	mixedPort, _ := freePort()
	apiPort, _ := freePort()
	secret := "failoversecret"

	pPrimary := profile{
		ID:   "primary",
		Name: "PrimarySrv",
		Outbound: object{
			"type":            "http",
			"server":          "127.0.0.1",
			"server_port":     primaryLn.Addr().(*net.TCPAddr).Port,
			"connect_timeout": "2s",
		},
	}
	pFallback := profile{
		ID:   "fallback",
		Name: "FallbackSrv",
		Outbound: object{
			"type":            "http",
			"server":          "127.0.0.1",
			"server_port":     fallbackLn.Addr().(*net.TCPAddr).Port,
			"connect_timeout": "2s",
		},
	}
	s := state{
		Profiles:        []profile{pPrimary, pFallback},
		ActiveProfile:   pPrimary.ID,
		FallbackProfile: pFallback.ID,
		Mode:            "proxy",
		Capture:         "local",
		Routing:         defaultRoutingState(),
	}
	compiled := compile(s, mixedPort, apiPort, secret)

	// Point urltest healthcheck to a fast local HTTP URL handled by our mock proxy
	for _, ob := range compiled.Config["outbounds"].([]object) {
		if ob["tag"] == "proxy-auto" {
			ob["url"] = "http://health.rift.test/generate_204"
			ob["interval"] = "10s"
		}
	}

	dir := t.TempDir()
	cfgPath := filepath.Join(dir, "config.json")
	raw, _ := json.Marshal(compiled.Config)
	if err := os.WriteFile(cfgPath, raw, 0600); err != nil {
		t.Fatal(err)
	}

	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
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

	// Wait for Clash API
	apiReady := false
	for i := 0; i < 40; i++ {
		if c, err := net.DialTimeout("tcp4", loopback(apiPort), 100*time.Millisecond); err == nil {
			c.Close()
			apiReady = true
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	if !apiReady {
		t.Fatalf("sing-box API did not start: %s", outBuf.String())
	}

	// Send request through mixed-in; urltest should fail over from dead primary to working fallback
	proxyURL, _ := url.Parse("http://" + loopback(mixedPort))
	client := &http.Client{
		Timeout:   5 * time.Second,
		Transport: &http.Transport{Proxy: http.ProxyURL(proxyURL)},
	}
	var gotBody string
	for attempt := 0; attempt < 5; attempt++ {
		resp, err := client.Get("http://app.rift.test/hello")
		if err == nil {
			b, _ := io.ReadAll(resp.Body)
			resp.Body.Close()
			if resp.StatusCode == 200 && string(b) == "FALLBACK-OK" {
				gotBody = string(b)
				break
			}
		}
		time.Sleep(300 * time.Millisecond)
	}
	if gotBody != "FALLBACK-OK" {
		t.Fatalf("expected failover response FALLBACK-OK, got %q\nlogs:\n%s", gotBody, outBuf.String())
	}

	// Verify getRuntime reports fallbackActive=true and activeNodeTag="node-fallback"
	e := &engine{
		done:        make(chan struct{}),
		port:        mixedPort,
		apiPort:     apiPort,
		secret:      secret,
		routeLabels: compiled.RouteLabels,
		apiClient:   &http.Client{Timeout: 3 * time.Second},
	}
	app := &application{dir: dir, state: s, core: e, connStatus: "connected"}

	var rt struct {
		FallbackActive bool   `json:"fallbackActive"`
		ActiveNodeTag  string `json:"activeNodeTag"`
		ActiveNodeName string `json:"activeNodeName"`
	}
	for attempt := 0; attempt < 10; attempt++ {
		rec := httptest.NewRecorder()
		req := httptest.NewRequest(http.MethodGet, "/api/runtime?view=home", nil)
		app.getRuntime(rec, req)
		if rec.Code == 200 {
			_ = json.Unmarshal(rec.Body.Bytes(), &rt)
			if rt.FallbackActive && rt.ActiveNodeTag == "node-fallback" {
				break
			}
		}
		time.Sleep(250 * time.Millisecond)
	}
	if !rt.FallbackActive || rt.ActiveNodeTag != "node-fallback" || rt.ActiveNodeName != "FallbackSrv" {
		t.Fatalf("expected fallbackActive=true tag=node-fallback name=FallbackSrv, got %+v", rt)
	}
}

func TestPhaseC_RulePresetsIdempotentAndSingBoxCheck(t *testing.T) {
	r := routingState{DefaultPolicy: "PROXY", Groups: []ruleGroup{}}
	for round := 0; round < 2; round++ {
		for _, preset := range []string{"ru", "ai", "ads"} {
			if _, err := applyRulePreset(&r, preset); err != nil {
				t.Fatalf("round %d apply preset %s: %v", round, preset, err)
			}
		}
	}
	if len(r.Groups) != 3 {
		t.Fatalf("expected 3 unique preset groups after idempotent apply, got %d", len(r.Groups))
	}
	if r.Groups[0].Name != "RU" || r.Groups[0].Policy != "DIRECT" {
		t.Errorf("unexpected RU preset: %+v", r.Groups[0])
	}
	if r.Groups[1].Name != "AI" || r.Groups[1].Policy != "PROXY" {
		t.Errorf("unexpected AI preset: %+v", r.Groups[1])
	}
	if r.Groups[2].Name != "Реклама" || r.Groups[2].Policy != "REJECT" {
		t.Errorf("unexpected Ads preset: %+v", r.Groups[2])
	}
	if _, err := applyRulePreset(&r, "unknown"); err == nil {
		t.Errorf("expected error for unknown preset")
	}

	p, _ := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=example.com#Node")
	s := state{Profiles: []profile{p}, ActiveProfile: p.ID, Mode: "rules", Capture: "system", Routing: r}
	compiled := compile(s, 10808, 9090, "preview")
	runSingBoxCheck(t, compiled.Config)
}

func TestPhaseC_SeamlessMigration258ToRift(t *testing.T) {
	backup258 := `{
		"schemaVersion": 2,
		"exportedAt": "2026-12-25T10:00:00Z",
		"activeProfileId": "srv-main",
		"fallbackProfileId": "srv-fb",
		"profiles": [
			{
				"id": "srv-main",
				"name": "Main DE",
				"outbound": {
					"type": "vless",
					"server": "1.2.3.4",
					"server_port": 443,
					"uuid": "11111111-1111-1111-1111-111111111111",
					"tls": { "enabled": true, "server_name": "de.example", "utls": { "enabled": false } }
				}
			},
			{
				"id": "srv-fb",
				"name": "Backup NL",
				"outbound": {
					"type": "trojan",
					"server": "5.6.7.8",
					"server_port": 443,
					"password": "pw",
					"tls": { "enabled": true, "server_name": "nl.example" }
				}
			}
		],
		"subscriptions": [
			{ "id": "sub-1", "name": "MySub", "url": "https://example.com/sub" }
		],
		"documents": [
			{
				"name": "default.conf",
				"text": "[Rule]\n# @group name=Банки|policy=DIRECT|enabled=true|icon=bank\nDOMAIN-SUFFIX,sberbank.ru,DIRECT\nDOMAIN-SUFFIX,tbank.ru,DIRECT\n# @endgroup\nFINAL,PROXY\n"
			}
		],
		"activeDoc": "default.conf",
		"settings": {
			"mode": "rules",
			"theme": "dark",
			"secureDns": "cloudflare-doh",
			"subUpdateHours": 6
		},
		"windows": {
			"capture": "tun",
			"dnsStrategy": "ipv4_only"
		}
	}`

	app := &application{dir: t.TempDir()}
	res, err := app.importBackupJSON([]byte(backup258))
	if err != nil {
		t.Fatalf("import 2.5.8 backup: %v", err)
	}
	if res["profiles"] != 2 || res["subscriptions"] != 1 || res["groups"] != 1 {
		t.Fatalf("unexpected import counts: %+v", res)
	}
	if app.state.ActiveProfile != "srv-main" || app.state.FallbackProfile != "srv-fb" {
		t.Fatalf("active/fallback lost: active=%q fallback=%q", app.state.ActiveProfile, app.state.FallbackProfile)
	}
	if app.state.SecureDNS != "cloudflare-doh" || app.state.SubUpdateHours != 6 || app.state.Capture != "tun" {
		t.Fatalf("settings lost: dns=%q subH=%d cap=%q", app.state.SecureDNS, app.state.SubUpdateHours, app.state.Capture)
	}
	// Verify fp=none marker survived migration
	if app.state.Profiles[0].Outbound["tls"].(map[string]any)["utls"].(map[string]any)["enabled"] != false {
		t.Fatalf("fp=none marker lost during 2.5.8 migration")
	}
	// Verify migrated config passes sing-box check
	compiled := compile(app.state, 10808, 9090, "preview")
	runSingBoxCheck(t, compiled.Config)
}

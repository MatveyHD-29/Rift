package main

import (
	"encoding/json"
	"net/netip"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestRoutingGroupsLifecycle(t *testing.T) {
	r := defaultRoutingState()
	if r.DefaultPolicy != "PROXY" || len(r.Groups) != 1 {
		t.Fatalf("unexpected default routing: %+v", r)
	}

	// 1. Add custom group routing to a specific server
	if err := upsertRuleGroup(&r, "", ruleGroup{
		Name:    "AI Services",
		Policy:  "US-Server",
		Icon:    "gemini",
		Enabled: true,
		Rules: []ruleEntry{
			{Kind: "DOMAIN-SUFFIX", Value: "gemini.google.com"},
			{Kind: "DOMAIN-SUFFIX", Value: "openai.com"},
		},
	}); err != nil {
		t.Fatalf("upsertRuleGroup: %v", err)
	}
	if len(r.Groups) != 2 {
		t.Fatalf("expected 2 groups, got %d", len(r.Groups))
	}

	// 2. Toggle OFF
	if err := toggleRuleGroup(&r, "AI Services", false); err != nil {
		t.Fatalf("toggleRuleGroup: %v", err)
	}
	if r.Groups[1].Enabled {
		t.Fatalf("expected group disabled")
	}

	// 3. Add rules (with deduplication)
	if err := addRulesToGroup(&r, "AI Services", "US-Server", []ruleEntry{
		{Kind: "DOMAIN-SUFFIX", Value: "openai.com"},
		{Kind: "DOMAIN-SUFFIX", Value: "claude.ai"},
	}); err != nil {
		t.Fatalf("addRulesToGroup: %v", err)
	}
	if len(r.Groups[1].Rules) != 3 {
		t.Fatalf("expected 3 deduplicated rules, got %d", len(r.Groups[1].Rules))
	}

	// 4. Delete group
	if err := deleteRuleGroup(&r, "AI Services"); err != nil {
		t.Fatalf("deleteRuleGroup: %v", err)
	}
	if len(r.Groups) != 1 {
		t.Fatalf("expected 1 group after delete, got %d", len(r.Groups))
	}
}

func TestSmartRoutingToMultipleServersAndFallback(t *testing.T) {
	p1, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.10:443?encryption=none&security=tls&sni=us.example.com#US-Node")
	if err != nil {
		t.Fatal(err)
	}
	p2, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.20:443?encryption=none&security=tls&sni=nl.example.com#NL-Node")
	if err != nil {
		t.Fatal(err)
	}
	s := state{
		Profiles:      []profile{p1, p2},
		ActiveProfile: p1.ID,
		Mode:          "rules",
		Capture:       "system",
		Routing: routingState{
			DefaultPolicy: "DIRECT",
			Groups: []ruleGroup{
				{ID: "g1", Name: "AI", Policy: "NL-Node", Enabled: true, Rules: []ruleEntry{{Kind: "DOMAIN-SUFFIX", Value: "openai.com"}}},
				{ID: "g2", Name: "Legacy", Policy: "DeletedServer", Enabled: true, Rules: []ruleEntry{{Kind: "DOMAIN-SUFFIX", Value: "example.org"}}},
			},
		},
	}
	c := compile(s, 10808, 9090, "sec")
	if len(c.RouteIssues) != 0 {
		t.Fatalf("unexpected issues: %v", c.RouteIssues)
	}
	if len(c.Warnings) == 0 {
		t.Fatalf("expected warning for deleted server fallback")
	}
	route := c.Config["route"].(object)
	if route["final"] != "direct" {
		t.Fatalf("expected final=direct in split mode, got %v", route["final"])
	}
	rules := route["rules"].([]object)
	foundNL := false
	for _, r := range rules {
		if r["outbound"] == "node-"+p2.ID {
			foundNL = true
		}
	}
	if !foundNL {
		t.Fatalf("expected rule routed directly to NL-Node (%s)", "node-"+p2.ID)
	}

	// Rename server updates policy references in JSON routing
	app := &application{state: s}
	app.renamePolicyReferences("NL-Node", "Amsterdam")
	if app.state.Routing.Groups[0].Policy != "Amsterdam" {
		t.Fatalf("expected renamed policy Amsterdam, got %q", app.state.Routing.Groups[0].Policy)
	}
}

func TestLegacyConfBackupMigration(t *testing.T) {
	legacyConf := "[Rule]\n# @group name=AI | policy=PROXY | enabled=true | icon=gemini\nDOMAIN-SUFFIX,gemini.google.com,PROXY\n# @endgroup\nFINAL,DIRECT\n"
	r := parseLegacyConfToRouting(legacyConf)
	if r.DefaultPolicy != "DIRECT" {
		t.Fatalf("expected DefaultPolicy=DIRECT, got %q", r.DefaultPolicy)
	}
	if len(r.Groups) != 1 || r.Groups[0].Name != "AI" || r.Groups[0].Icon != "gemini" || len(r.Groups[0].Rules) != 1 {
		t.Fatalf("unexpected migrated groups: %+v", r.Groups)
	}
}

func TestBaseDomainAndRecorder(t *testing.T) {
	if got := baseDomain("api.sub.tbank.ru"); got != "tbank.ru" {
		t.Fatalf("got %q", got)
	}
	if got := baseDomain("news.bbc.co.uk"); got != "bbc.co.uk" {
		t.Fatalf("got %q", got)
	}
	rec := newDomainRecorder()
	rec.setEnabled(true)
	rec.observeLogLine("[123 0ms] outbound/direct[direct]: outbound connection to api.tbank.ru:443", map[string]string{"direct": "Напрямую"})
	snap := rec.snapshot(0)
	if len(snap) != 1 || snap[0].Base != "tbank.ru" || !strings.Contains(snap[0].Hosts[0].LastRoute, "Напрямую") {
		t.Fatalf("unexpected snapshot: %+v", snap)
	}
}

func TestSecurityPublicAddrFilter(t *testing.T) {
	if isPublicGlobalAddr(netip.MustParseAddr("127.0.0.1")) {
		t.Fatal("loopback must not be public")
	}
	if isPublicGlobalAddr(netip.MustParseAddr("100.64.0.1")) {
		t.Fatal("CGNAT must not be public")
	}
	if !isPublicGlobalAddr(netip.MustParseAddr("1.1.1.1")) {
		t.Fatal("1.1.1.1 must be public")
	}
}

func TestFallbackServerCompileAndSingBoxCheck(t *testing.T) {
	p1, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.10:443?encryption=none&security=tls&sni=primary.example.com#Primary")
	if err != nil {
		t.Fatal(err)
	}
	p2, err := parseProfile("vless://18849be5-60be-468f-ad9c-9f60b0d70555@198.51.100.20:443?encryption=none&security=tls&sni=backup.example.com#Backup")
	if err != nil {
		t.Fatal(err)
	}
	s := state{
		Profiles:        []profile{p1, p2},
		ActiveProfile:   p1.ID,
		FallbackProfile: p2.ID,
		Mode:            "rules",
		Capture:         "system",
		Routing:         defaultRoutingState(),
	}
	c := compile(s, 10808, 9090, "sec")
	if len(c.RouteIssues) != 0 {
		t.Fatalf("unexpected issues: %v", c.RouteIssues)
	}
	var foundAuto, foundProxy bool
	for _, ob := range c.Config["outbounds"].([]object) {
		if ob["tag"] == "proxy-auto" && ob["type"] == "urltest" {
			foundAuto = true
		}
		if ob["tag"] == "proxy" && ob["default"] == "proxy-auto" {
			foundProxy = true
		}
	}
	if !foundAuto || !foundProxy {
		t.Fatalf("expected proxy-auto urltest and proxy default=proxy-auto")
	}
	singBox, _ := filepath.Abs("sing-box.exe")
	if _, err := os.Stat(singBox); err == nil {
		data, err := json.MarshalIndent(c.Config, "", "  ")
		if err != nil {
			t.Fatal(err)
		}
		cfgPath := filepath.Join(t.TempDir(), "fallback.json")
		if err := os.WriteFile(cfgPath, data, 0600); err != nil {
			t.Fatal(err)
		}
		if out, err := exec.Command(singBox, "check", "-c", cfgPath).CombinedOutput(); err != nil {
			t.Fatalf("sing-box check failed: %v\n%s", err, string(out))
		}
	}
}

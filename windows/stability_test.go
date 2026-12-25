package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestPhaseB_ParseSHA256SumsAndVerifyUpdateFile(t *testing.T) {
	dir := t.TempDir()
	fakePE := append([]byte{'M', 'Z'}, make([]byte, 2048)...)
	sum := sha256.Sum256(fakePE)
	hexSum := hex.EncodeToString(sum[:])

	sumsText := "# Rift release checksums\n" +
		strings.Repeat("a", 64) + "  Rift-android.apk\n" +
		strings.ToUpper(hexSum) + " *dist/Rift.exe\n"

	got, ok := parseSHA256Sums(sumsText, "Rift.exe")
	if !ok || got != hexSum {
		t.Fatalf("parseSHA256Sums = (%q, %v), want (%q, true)", got, ok, hexSum)
	}
	if _, ok := parseSHA256Sums(sumsText, "missing.exe"); ok {
		t.Fatalf("expected missing.exe not to match")
	}

	pePath := filepath.Join(dir, "Rift.update.exe")
	if err := os.WriteFile(pePath, fakePE, 0600); err != nil {
		t.Fatal(err)
	}
	if err := verifyUpdateFile(pePath, hexSum, 1024); err != nil {
		t.Fatalf("valid PE + matching SHA256 failed: %v", err)
	}
	if err := verifyUpdateFile(pePath, strings.Repeat("0", 64), 1024); err == nil {
		t.Fatalf("expected SHA-256 mismatch error")
	}
	if err := verifyUpdateFile(pePath, hexSum, 10000); err == nil {
		t.Fatalf("expected truncated/small file error")
	}

	badPath := filepath.Join(dir, "not-pe.exe")
	if err := os.WriteFile(badPath, make([]byte, 2048), 0600); err != nil {
		t.Fatal(err)
	}
	if err := verifyUpdateFile(badPath, "", 1024); err == nil {
		t.Fatalf("expected non-PE header rejection")
	}
}

func TestPhaseB_IsAllowedUpdateURL(t *testing.T) {
	good := []string{
		"https://github.com/MatveyHD-29/Rift/releases/download/v1.0.0.0/Rift.exe",
		"https://github.com/MatveyHD-29/Rift/releases/download/v1.0.0.0/SHA256SUMS.txt",
		"https://objects.githubusercontent.com/github-production-release-asset/123",
	}
	for _, u := range good {
		if !isAllowedUpdateURL(u) {
			t.Errorf("expected allowed URL: %s", u)
		}
	}
	bad := []string{
		"http://github.com/MatveyHD-29/Rift/releases/download/v1.0.0.0/Rift.exe",
		"https://github.com/evil/Rift/releases/download/v1.0.0.0/Rift.exe",
		"https://evil.example/Rift.exe",
		"http://127.0.0.1/Rift.exe",
	}
	for _, u := range bad {
		if isAllowedUpdateURL(u) {
			t.Errorf("expected rejected URL: %s", u)
		}
	}
}

func TestPhaseB_ParsePingOutputMsAllLocales(t *testing.T) {
	cases := []struct {
		name   string
		output string
		want   int
		ok     bool
	}{
		{"en_eq", "Reply from 1.1.1.1: bytes=32 time=14ms TTL=56", 14, true},
		{"en_lt", "Reply from 127.0.0.1: bytes=32 time<1ms TTL=128", 1, true},
		{"ru_eq", "Ответ от 1.1.1.1: число байт=32 время=23мс TTL=56", 23, true},
		{"ru_lt", "Ответ от 127.0.0.1: число байт=32 время<1мс TTL=128", 1, true},
		{"de_eq", "Antwort von 1.1.1.1: Bytes=32 Zeit=19ms TTL=56", 19, true},
		{"fr_space", "Réponse de 1.1.1.1 : octets=32 temps=31 ms TTL=56", 31, true},
		{"es_eq", "Respuesta desde 1.1.1.1: bytes=32 tiempo=8ms TTL=56", 8, true},
		{"timeout", "Request timed out.", 0, false},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got, ok := parsePingOutputMs(tc.output)
			if ok != tc.ok || got != tc.want {
				t.Fatalf("parsePingOutputMs(%q) = (%d, %v), want (%d, %v)", tc.output, got, ok, tc.want, tc.ok)
			}
		})
	}
}

func TestPhaseB_GetStateExposesInsecureTLSFlag(t *testing.T) {
	pSafe, err := parseProfile("vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&sni=safe.example#Safe")
	if err != nil {
		t.Fatal(err)
	}
	pInsecure, err := parseProfile("vless://22222222-2222-2222-2222-222222222222@5.6.7.8:443?security=tls&sni=bad.example&allowInsecure=1#Insecure")
	if err != nil {
		t.Fatal(err)
	}
	app := &application{
		dir: t.TempDir(),
		state: state{
			Mode:          "rules",
			Capture:       "system",
			Profiles:      []profile{pSafe, pInsecure},
			ActiveProfile: pSafe.ID,
			Routing:       defaultRoutingState(),
		},
	}
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(http.MethodGet, "/api/state", nil)
	app.getState(rec, req)
	if rec.Code != 200 {
		t.Fatalf("status = %d", rec.Code)
	}
	var body struct {
		Settings struct {
			Profiles []struct {
				ID       string         `json:"id"`
				Outbound map[string]any `json:"outbound"`
			} `json:"profiles"`
		} `json:"settings"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &body); err != nil {
		t.Fatal(err)
	}
	if len(body.Settings.Profiles) != 2 {
		t.Fatalf("expected 2 profiles, got %d", len(body.Settings.Profiles))
	}
	if _, has := body.Settings.Profiles[0].Outbound["insecure"]; has {
		t.Errorf("safe profile should not have insecure=true")
	}
	if body.Settings.Profiles[1].Outbound["insecure"] != true {
		t.Errorf("insecure profile should expose insecure=true, got %+v", body.Settings.Profiles[1].Outbound)
	}
	if _, leaked := body.Settings.Profiles[1].Outbound["uuid"]; leaked {
		t.Errorf("getState leaked uuid in outbound projection")
	}
}

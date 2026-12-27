package main

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

const backupSchemaVersion = 2

type backupSettingsV2 struct {
	Mode            string `json:"mode,omitempty"`
	Theme           string `json:"theme,omitempty"`
	AppIcon         string `json:"appIcon,omitempty"`
	SpeedUnit       string `json:"speedUnit,omitempty"`
	TextAnimation   *bool  `json:"textAnimation,omitempty"`
	SecureDNS       string `json:"secureDns,omitempty"`
	UTLSFingerprint string `json:"utlsFingerprint,omitempty"`
	TLSFragment     bool   `json:"tlsFragment,omitempty"`
	SubUpdateHours  int    `json:"subUpdateHours,omitempty"`
}

type backupWindowsV2 struct {
	Capture     string `json:"capture,omitempty"`
	DebugLog    bool   `json:"debugLog,omitempty"`
	DNSStrategy string `json:"dnsStrategy,omitempty"`
	TUNStack    string `json:"tunStack,omitempty"`
	TUNMTU      int    `json:"tunMtu,omitempty"`
	StrictRoute bool   `json:"strictRoute,omitempty"`
	AutoStart   bool   `json:"autoStart,omitempty"`
}

type backupV2 struct {
	SchemaVersion     int              `json:"schemaVersion"`
	ExportedAt        string           `json:"exportedAt"`
	ActiveProfileID   string           `json:"activeProfileId,omitempty"`
	FallbackProfileID string           `json:"fallbackProfileId,omitempty"`
	Profiles          []profile        `json:"profiles"`
	Subscriptions   []subscription   `json:"subscriptions"`
	Routing         routingState     `json:"routing"`
	Settings        backupSettingsV2 `json:"settings"`
	Windows         backupWindowsV2  `json:"windows"`
}

func profileKey(p profile) string {
	raw, _ := json.Marshal(p.Outbound)
	return p.Name + "\n" + string(raw)
}

func (app *application) exportBackupJSON() ([]byte, error) {
	app.mu.Lock()
	s := cloneState(app.state)
	app.mu.Unlock()
	ensureRouting(&s.Routing)
	textAnim := !s.TextAnimationOff
	doc := backupV2{
		SchemaVersion:     backupSchemaVersion,
		ExportedAt:        time.Now().UTC().Format(time.RFC3339),
		ActiveProfileID:   s.ActiveProfile,
		FallbackProfileID: s.FallbackProfile,
		Profiles:          s.Profiles,
		Subscriptions:     s.Subscriptions,
		Routing:           s.Routing,
		Settings: backupSettingsV2{
			Mode:            s.Mode,
			Theme:           s.Theme,
			AppIcon:         s.AppIcon,
			SpeedUnit:       s.SpeedUnit,
			TextAnimation:   &textAnim,
			SecureDNS:       s.SecureDNS,
			UTLSFingerprint: s.UTLSFingerprint,
			TLSFragment:     s.TLSFragment,
			SubUpdateHours:  s.SubUpdateHours,
		},
		Windows: backupWindowsV2{
			Capture:     s.Capture,
			DebugLog:    s.DebugLog,
			DNSStrategy: s.DNSStrategy,
			TUNStack:    s.TUNStack,
			TUNMTU:      s.TUNMTU,
			StrictRoute: s.StrictRoute,
			AutoStart:   s.AutoStart,
		},
	}
	if doc.Profiles == nil {
		doc.Profiles = []profile{}
	}
	if doc.Subscriptions == nil {
		doc.Subscriptions = []subscription{}
	}
	return json.MarshalIndent(doc, "", "  ")
}

func (app *application) importBackupJSON(raw []byte) (object, error) {
	trimmed := strings.TrimSpace(strings.TrimPrefix(string(raw), "\uFEFF"))
	if trimmed == "" {
		return nil, fmt.Errorf("пустой файл резервной копии")
	}
	var payload map[string]json.RawMessage
	if err := json.Unmarshal([]byte(trimmed), &payload); err != nil || payload == nil {
		return nil, fmt.Errorf("некорректный JSON резервной копии")
	}
	hasKnownKey := false
	for _, k := range []string{"schemaVersion", "profiles", "subscriptions", "routing", "documents", "confText", "mode", "capture", "activeProfile", "activeProfileId"} {
		if _, ok := payload[k]; ok {
			hasKnownKey = true
			break
		}
	}
	if !hasKnownKey {
		return nil, fmt.Errorf("в файле не найдены данные резервной копии Rift")
	}

	var winState state
	if err := json.Unmarshal([]byte(trimmed), &winState); err != nil {
		return nil, fmt.Errorf("некорректная структура резервной копии: %v", err)
	}

	var settingsMap, windowsMap map[string]json.RawMessage
	var settingsV2 backupSettingsV2
	var windowsV2 backupWindowsV2
	if rawSettings, ok := payload["settings"]; ok {
		_ = json.Unmarshal(rawSettings, &settingsMap)
		_ = json.Unmarshal(rawSettings, &settingsV2)
	}
	if rawWin, ok := payload["windows"]; ok {
		_ = json.Unmarshal(rawWin, &windowsMap)
		_ = json.Unmarshal(rawWin, &windowsV2)
	}
	hasKey := func(k string) bool {
		if _, ok := payload[k]; ok {
			return true
		}
		if _, ok := settingsMap[k]; ok {
			return true
		}
		_, ok := windowsMap[k]
		return ok
	}

	// Support legacy Android v1 backup profiles with outboundJson string
	var androidProfiles []struct {
		OutboundJson string `json:"outboundJson"`
	}
	if pRaw, ok := payload["profiles"]; ok {
		_ = json.Unmarshal(pRaw, &androidProfiles)
	}
	var mergedProfiles []profile
	if _, hasProfiles := payload["profiles"]; hasProfiles {
		for i, p := range winState.Profiles {
			if len(p.Outbound) == 0 && i < len(androidProfiles) && androidProfiles[i].OutboundJson != "" {
				var ob object
				if json.Unmarshal([]byte(androidProfiles[i].OutboundJson), &ob) == nil {
					p.Outbound = ob
				}
			}
			if len(p.Outbound) == 0 {
				continue
			}
			cleanOb, ok := sanitizeSingBoxOutbound(p.Outbound)
			if !ok {
				continue
			}
			p.Outbound = cleanOb
			if p.ID == "" || strings.ContainsAny(p.ID, `/\..`) {
				p.ID = randomID()[:16]
			}
			if p.OriginalName == "" {
				p.OriginalName = p.Name
			}
			mergedProfiles = append(mergedProfiles, p)
		}
	}

	// Support native JSON routing OR seamless migration from legacy 2.5.8 documents[] / confText
	var importedRouting *routingState
	if rRaw, ok := payload["routing"]; ok {
		var r routingState
		if json.Unmarshal(rRaw, &r) == nil {
			ensureRouting(&r)
			importedRouting = &r
		}
	} else {
		var confText string
		if ct, ok := payload["confText"]; ok {
			_ = json.Unmarshal(ct, &confText)
		}
		if strings.TrimSpace(confText) == "" {
			if docsRaw, ok := payload["documents"]; ok {
				var docs []struct {
					Name string `json:"name"`
					Text string `json:"text"`
				}
				if json.Unmarshal(docsRaw, &docs) == nil && len(docs) > 0 {
					var activeDoc string
					if ad, ok := payload["activeDoc"]; ok {
						_ = json.Unmarshal(ad, &activeDoc)
					}
					chosen := docs[0].Text
					for _, d := range docs {
						if d.Name == activeDoc && strings.TrimSpace(d.Text) != "" {
							chosen = d.Text
							break
						}
					}
					confText = chosen
				}
			}
		}
		if strings.TrimSpace(confText) != "" {
			r := parseLegacyConfToRouting(confText)
			importedRouting = &r
		}
	}

	var activeProfileID, fallbackProfileID string
	if ap, ok := payload["activeProfileId"]; ok {
		_ = json.Unmarshal(ap, &activeProfileID)
	}
	if fp, ok := payload["fallbackProfileId"]; ok {
		_ = json.Unmarshal(fp, &fallbackProfileID)
	}

	app.mu.Lock()
	defer app.mu.Unlock()

	if _, ok := payload["profiles"]; ok {
		app.state.Profiles = mergedProfiles
	}
	if _, ok := payload["subscriptions"]; ok {
		app.state.Subscriptions = winState.Subscriptions
	}
	if importedRouting != nil {
		app.state.Routing = *importedRouting
	}
	if activeProfileID != "" {
		app.state.ActiveProfile = activeProfileID
	} else if _, ok := payload["activeProfile"]; ok {
		app.state.ActiveProfile = winState.ActiveProfile
	}
	if app.state.ActiveProfile == "" && len(app.state.Profiles) > 0 {
		app.state.ActiveProfile = app.state.Profiles[0].ID
	}
	if fallbackProfileID != "" && fallbackProfileID != app.state.ActiveProfile {
		app.state.FallbackProfile = fallbackProfileID
	} else if _, ok := payload["fallbackProfile"]; ok && winState.FallbackProfile != app.state.ActiveProfile {
		app.state.FallbackProfile = winState.FallbackProfile
	}

	mode := settingsV2.Mode
	if mode == "" {
		mode = winState.Mode
	}
	if mode == "rules" || mode == "proxy" {
		app.state.Mode = mode
	} else if mode != "" {
		app.state.Mode = "rules"
	}

	capture := windowsV2.Capture
	if capture == "" {
		capture = winState.Capture
	}
	if capture == "system" || capture == "tun" || capture == "local" {
		app.state.Capture = capture
	}

	if _, ok := windowsMap["debugLog"]; ok {
		app.state.DebugLog = windowsV2.DebugLog
	} else if _, ok := payload["debugLog"]; ok {
		app.state.DebugLog = winState.DebugLog
	}
	if _, ok := windowsMap["dnsStrategy"]; ok {
		app.state.DNSStrategy = windowsV2.DNSStrategy
	} else if _, ok := payload["dnsStrategy"]; ok {
		app.state.DNSStrategy = winState.DNSStrategy
	}

	secureDNS := settingsV2.SecureDNS
	if _, ok := settingsMap["secureDns"]; !ok {
		secureDNS = winState.SecureDNS
	}
	if hasKey("secureDns") && contains([]string{"auto", "cloudflare-doh", "google-doh", "quad9-doh", "adguard-doh", "cloudflare-dot", "google-dot", "udp"}, secureDNS) {
		app.state.SecureDNS = secureDNS
	}

	utlsFP := settingsV2.UTLSFingerprint
	if _, ok := settingsMap["utlsFingerprint"]; !ok {
		utlsFP = winState.UTLSFingerprint
	}
	if hasKey("utlsFingerprint") && contains([]string{"", "chrome", "firefox", "safari", "off"}, strings.ToLower(strings.TrimSpace(utlsFP))) {
		app.state.UTLSFingerprint = strings.ToLower(strings.TrimSpace(utlsFP))
	}
	if _, ok := settingsMap["tlsFragment"]; ok {
		app.state.TLSFragment = settingsV2.TLSFragment
	} else if _, ok := payload["tlsFragment"]; ok {
		app.state.TLSFragment = winState.TLSFragment
	}
	if _, ok := windowsMap["strictRoute"]; ok {
		app.state.StrictRoute = windowsV2.StrictRoute
	} else if _, ok := payload["strictRoute"]; ok {
		app.state.StrictRoute = winState.StrictRoute
	}

	if _, ok := windowsMap["tunStack"]; ok {
		app.state.TUNStack = windowsV2.TUNStack
	} else if _, ok := payload["tunStack"]; ok {
		app.state.TUNStack = winState.TUNStack
	}
	if _, ok := windowsMap["tunMtu"]; ok {
		app.state.TUNMTU = windowsV2.TUNMTU
	} else if _, ok := payload["tunMtu"]; ok {
		app.state.TUNMTU = winState.TUNMTU
	}

	theme := settingsV2.Theme
	if _, ok := settingsMap["theme"]; !ok {
		theme = winState.Theme
	}
	if hasKey("theme") && (theme == "dark" || theme == "light") {
		app.state.Theme = theme
		if ui := getActiveNativeUI(); ui != nil {
			ui.setTheme(theme == "dark")
		}
	}

	speedUnit := settingsV2.SpeedUnit
	if _, ok := settingsMap["speedUnit"]; !ok {
		speedUnit = winState.SpeedUnit
	}
	if hasKey("speedUnit") && (speedUnit == "bits" || speedUnit == "bytes") {
		app.state.SpeedUnit = speedUnit
	}

	if _, ok := windowsMap["autoStart"]; ok {
		app.state.AutoStart = windowsV2.AutoStart
	} else if _, ok := payload["autoStart"]; ok {
		app.state.AutoStart = winState.AutoStart
	}
	if _, ok := settingsMap["subUpdateHours"]; ok {
		app.state.SubUpdateHours = settingsV2.SubUpdateHours
	} else if _, ok := payload["subUpdateHours"]; ok {
		app.state.SubUpdateHours = winState.SubUpdateHours
	}

	if settingsV2.TextAnimation != nil {
		app.state.TextAnimationOff = !*settingsV2.TextAnimation
	}

	appIcon := settingsV2.AppIcon
	if _, ok := settingsMap["appIcon"]; !ok {
		appIcon = winState.AppIcon
	}
	if hasKey("appIcon") && (appIcon == "dark" || appIcon == "light") {
		app.state.AppIcon = appIcon
		if ui := getActiveNativeUI(); ui != nil {
			ui.setAppIcon(appIcon)
		}
	}

	if err := app.save(); err != nil {
		return nil, err
	}
	return object{
		"profiles":      len(app.state.Profiles),
		"subscriptions": len(app.state.Subscriptions),
		"groups":        len(app.state.Routing.Groups),
	}, nil
}

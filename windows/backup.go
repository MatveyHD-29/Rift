package main

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

const backupSchemaVersion = 2

type backupSettingsV2 struct {
	Mode           string `json:"mode,omitempty"`
	Theme          string `json:"theme,omitempty"`
	AppIcon        string `json:"appIcon,omitempty"`
	SpeedUnit      string `json:"speedUnit,omitempty"`
	SecureDNS      string `json:"secureDns,omitempty"`
	SubUpdateHours int    `json:"subUpdateHours,omitempty"`
}

type backupWindowsV2 struct {
	Capture          string            `json:"capture,omitempty"`
	DebugLog         bool              `json:"debugLog,omitempty"`
	DisableHTTPProxy bool              `json:"disableHttpProxy,omitempty"`
	DNSStrategy      string            `json:"dnsStrategy,omitempty"`
	TUNStack         string            `json:"tunStack,omitempty"`
	TUNMTU           int               `json:"tunMtu,omitempty"`
	SelectedMembers  map[string]string `json:"selectedMembers,omitempty"`
	AutoStart        bool              `json:"autoStart,omitempty"`
}

type backupV2 struct {
	SchemaVersion   int              `json:"schemaVersion"`
	ExportedAt      string           `json:"exportedAt"`
	ActiveProfileID string           `json:"activeProfileId,omitempty"`
	ActiveDoc       string           `json:"activeDoc,omitempty"`
	Profiles        []profile        `json:"profiles"`
	Subscriptions   []subscription   `json:"subscriptions"`
	Documents       []document       `json:"documents"`
	Modules         []document       `json:"modules"`
	Settings        backupSettingsV2 `json:"settings"`
	Windows         backupWindowsV2  `json:"windows"`
}

func profileKey(p profile) string {
	raw, _ := json.Marshal(p.Outbound)
	return p.Name + "\n" + string(raw)
}

func (app *application) exportBackupJSON() ([]byte, error) {
	app.mu.Lock()
	s := app.state
	app.mu.Unlock()
	doc := backupV2{
		SchemaVersion:   backupSchemaVersion,
		ExportedAt:      time.Now().UTC().Format(time.RFC3339),
		ActiveProfileID: s.ActiveProfile,
		ActiveDoc:       s.ActiveDoc,
		Profiles:        s.Profiles,
		Subscriptions:   s.Subscriptions,
		Documents:       s.Documents,
		Modules:         s.Modules,
		Settings: backupSettingsV2{
			Mode:           s.Mode,
			Theme:          s.Theme,
			AppIcon:        s.AppIcon,
			SecureDNS:      s.SecureDNS,
			SubUpdateHours: s.SubUpdateHours,
		},
		Windows: backupWindowsV2{
			Capture:          s.Capture,
			DebugLog:         s.DebugLog,
			DisableHTTPProxy: s.DisableHTTPProxy,
			DNSStrategy:      s.DNSStrategy,
			TUNStack:         s.TUNStack,
			TUNMTU:           s.TUNMTU,
			SelectedMembers:  s.SelectedMembers,
			AutoStart:        s.AutoStart,
		},
	}
	if doc.Profiles == nil {
		doc.Profiles = []profile{}
	}
	if doc.Subscriptions == nil {
		doc.Subscriptions = []subscription{}
	}
	if doc.Documents == nil {
		doc.Documents = []document{}
	}
	if doc.Modules == nil {
		doc.Modules = []document{}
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
	for _, k := range []string{"schemaVersion", "profiles", "subscriptions", "documents", "modules", "confText", "mode", "capture", "activeProfile", "activeProfileId", "activeDoc"} {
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

	// Unpack schemaVersion 2 nested settings & windows blocks (while keeping v1 flat compatibility)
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

	// Also support legacy Android v1 backup format (profiles with outboundJson string + confText/confName + activeProfileId)
	var androidProfiles []struct {
		ID           string `json:"id"`
		Name         string `json:"name"`
		OriginalName string `json:"originalName"`
		CustomName   bool   `json:"customName"`
		Source       string `json:"source"`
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
			if p.ID == "" {
				p.ID = randomID()[:16]
			}
			if p.OriginalName == "" {
				p.OriginalName = p.Name
			}
			mergedProfiles = append(mergedProfiles, p)
		}
	}

	var confText, confName, activeProfileID string
	if ct, ok := payload["confText"]; ok {
		_ = json.Unmarshal(ct, &confText)
	}
	if cn, ok := payload["confName"]; ok {
		_ = json.Unmarshal(cn, &confName)
	}
	if ap, ok := payload["activeProfileId"]; ok {
		_ = json.Unmarshal(ap, &activeProfileID)
	}

	app.mu.Lock()
	defer app.mu.Unlock()

	if _, ok := payload["profiles"]; ok {
		app.state.Profiles = mergedProfiles
	}
	if _, ok := payload["subscriptions"]; ok {
		app.state.Subscriptions = winState.Subscriptions
	}
	if _, ok := payload["documents"]; ok {
		app.state.Documents = winState.Documents
		if _, hasActive := payload["activeDoc"]; hasActive {
			app.state.ActiveDoc = winState.ActiveDoc
		} else if len(winState.Documents) > 0 {
			app.state.ActiveDoc = winState.Documents[0].Name
		} else {
			app.state.ActiveDoc = ""
		}
	} else if strings.TrimSpace(confText) != "" {
		name := strings.TrimSpace(confName)
		if name == "" {
			name = "rift.conf"
		}
		if !strings.HasSuffix(strings.ToLower(name), ".conf") {
			name += ".conf"
		}
		_ = app.putDocument(document{Name: name, Text: confText, Enabled: true})
		app.state.ActiveDoc = name
	}
	if _, ok := payload["modules"]; ok {
		app.state.Modules = winState.Modules
	}
	if activeProfileID != "" {
		app.state.ActiveProfile = activeProfileID
	} else if _, ok := payload["activeProfile"]; ok {
		app.state.ActiveProfile = winState.ActiveProfile
	}
	if app.state.ActiveProfile == "" && len(app.state.Profiles) > 0 {
		app.state.ActiveProfile = app.state.Profiles[0].ID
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
	if _, ok := windowsMap["disableHttpProxy"]; ok {
		app.state.DisableHTTPProxy = windowsV2.DisableHTTPProxy
	} else if _, ok := payload["disableHttpProxy"]; ok {
		app.state.DisableHTTPProxy = winState.DisableHTTPProxy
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
	if _, ok := windowsMap["selectedMembers"]; ok {
		app.state.SelectedMembers = windowsV2.SelectedMembers
	} else if _, ok := payload["selectedMembers"]; ok {
		app.state.SelectedMembers = winState.SelectedMembers
	}

	theme := settingsV2.Theme
	if _, ok := settingsMap["theme"]; !ok {
		theme = winState.Theme
	}
	if hasKey("theme") && (theme == "dark" || theme == "light") {
		app.state.Theme = theme
		if activeNativeUI != nil {
			activeNativeUI.setTheme(theme == "dark")
		}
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

	appIcon := settingsV2.AppIcon
	if _, ok := settingsMap["appIcon"]; !ok {
		appIcon = winState.AppIcon
	}
	if hasKey("appIcon") && contains([]string{"dark", "light", "blue", "metal"}, appIcon) {
		app.state.AppIcon = appIcon
		if activeNativeUI != nil {
			activeNativeUI.setAppIcon(appIcon)
		}
	}

	if err := app.save(); err != nil {
		return nil, err
	}
	return object{
		"profiles":      len(app.state.Profiles),
		"subscriptions": len(app.state.Subscriptions),
		"documents":     len(app.state.Documents),
	}, nil
}

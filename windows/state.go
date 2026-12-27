package main

import (
	"encoding/json"
	"slices"
)

type state struct {
	Profiles               []profile      `json:"profiles"`
	Subscriptions          []subscription `json:"subscriptions"`
	Routing                routingState   `json:"routing"`
	ActiveProfile          string         `json:"activeProfile"`
	FallbackProfile        string         `json:"fallbackProfile,omitempty"`
	Mode                   string         `json:"mode"`
	Capture                string         `json:"capture"`
	DebugLog               bool           `json:"debugLog,omitempty"`
	DNSStrategy            string         `json:"dnsStrategy,omitempty"`
	SecureDNS              string         `json:"secureDns,omitempty"`
	UTLSFingerprint        string         `json:"utlsFingerprint,omitempty"`
	TLSFragment            bool           `json:"tlsFragment,omitempty"`
	StrictRoute            bool           `json:"strictRoute"`
	TUNStack               string         `json:"tunStack,omitempty"`
	TUNMTU                 int            `json:"tunMtu,omitempty"`
	WindowWidth            int            `json:"windowWidth,omitempty"`
	WindowHeight           int            `json:"windowHeight,omitempty"`
	Theme                  string         `json:"theme,omitempty"`
	SpeedUnit              string         `json:"speedUnit,omitempty"`
	TextAnimationOff       bool           `json:"textAnimationOff,omitempty"`
	AutoStart              bool           `json:"autoStart,omitempty"`
	SubUpdateHours         int            `json:"subUpdateHours,omitempty"`
	AppIcon                string         `json:"appIcon,omitempty"`
	DesktopShortcutCreated bool           `json:"desktopShortcutCreated,omitempty"`
}

func (s *state) UnmarshalJSON(data []byte) error {
	type stateAlias state
	aux := stateAlias{
		Mode:        s.Mode,
		Capture:     s.Capture,
		Routing:     s.Routing,
		StrictRoute: true,
	}
	if err := json.Unmarshal(data, &aux); err != nil {
		return err
	}
	*s = state(aux)
	return nil
}

func cloneState(src state) state {
	cp := src
	if len(src.Profiles) > 0 {
		cp.Profiles = make([]profile, len(src.Profiles))
		for i, p := range src.Profiles {
			p.Outbound = clone(p.Outbound)
			cp.Profiles[i] = p
		}
	}
	if len(src.Subscriptions) > 0 {
		cp.Subscriptions = slices.Clone(src.Subscriptions)
	}
	if len(src.Routing.Groups) > 0 {
		cp.Routing.Groups = make([]ruleGroup, len(src.Routing.Groups))
		for i, g := range src.Routing.Groups {
			g.Rules = slices.Clone(g.Rules)
			cp.Routing.Groups[i] = g
		}
	}
	return cp
}

type subscription struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	URL     string `json:"url"`
	Usage   string `json:"usage,omitempty"`
	Updated string `json:"updated,omitempty"`
}

type ruleEntry struct {
	Kind  string `json:"kind"`
	Value string `json:"value"`
}

type ruleGroup struct {
	ID      string      `json:"id"`
	Name    string      `json:"name"`
	Icon    string      `json:"icon,omitempty"`
	Policy  string      `json:"policy"`
	Enabled bool        `json:"enabled"`
	Rules   []ruleEntry `json:"rules"`
}

type routingState struct {
	DefaultPolicy string      `json:"defaultPolicy"` // "PROXY" | "DIRECT"
	Groups        []ruleGroup `json:"groups"`
}

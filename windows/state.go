package main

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
	StrictRoute            bool           `json:"strictRoute,omitempty"`
	TUNStack               string         `json:"tunStack,omitempty"`
	TUNMTU                 int            `json:"tunMtu,omitempty"`
	WindowWidth            int            `json:"windowWidth,omitempty"`
	WindowHeight           int            `json:"windowHeight,omitempty"`
	Theme                  string         `json:"theme,omitempty"`
	TextAnimationOff       bool           `json:"textAnimationOff,omitempty"`
	AutoStart              bool           `json:"autoStart,omitempty"`
	SubUpdateHours         int            `json:"subUpdateHours,omitempty"`
	AppIcon                string         `json:"appIcon,omitempty"`
	DesktopShortcutCreated bool           `json:"desktopShortcutCreated,omitempty"`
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

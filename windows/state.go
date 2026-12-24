package main

type state struct {
	Profiles         []profile      `json:"profiles"`
	Subscriptions    []subscription `json:"subscriptions"`
	Documents        []document     `json:"documents"`
	Modules          []document     `json:"modules"`
	ActiveDoc        string         `json:"activeDoc"`
	ActiveProfile    string         `json:"activeProfile"`
	Mode             string         `json:"mode"`
	Capture          string         `json:"capture"`
	DebugLog         bool              `json:"debugLog,omitempty"`
	DisableHTTPProxy bool              `json:"disableHttpProxy,omitempty"`
	DNSStrategy      string            `json:"dnsStrategy,omitempty"`
	SecureDNS        string            `json:"secureDns,omitempty"`
	TUNStack         string            `json:"tunStack,omitempty"`
	TUNMTU           int               `json:"tunMtu,omitempty"`
	SelectedMembers  map[string]string `json:"selectedMembers,omitempty"`
	WindowWidth      int               `json:"windowWidth,omitempty"`
	WindowHeight     int               `json:"windowHeight,omitempty"`
	Theme            string            `json:"theme,omitempty"`
	AutoStart        bool              `json:"autoStart,omitempty"`
	SubUpdateHours         int               `json:"subUpdateHours,omitempty"`
	AppIcon                string            `json:"appIcon,omitempty"`
	DesktopShortcutCreated bool              `json:"desktopShortcutCreated,omitempty"`
}

type subscription struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	URL     string `json:"url"`
	Usage   string `json:"usage,omitempty"`
	Updated string `json:"updated,omitempty"`
}


package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"time"
)

func profileOutboundKey(p profile) string {
	raw, _ := json.Marshal(p.Outbound)
	return string(raw)
}

func (app *application) applySubscriptionProfiles(subID string, profiles []profile) {
	byExact := make(map[string]profile)
	byOutbound := make(map[string][]profile)
	for _, p := range app.state.Profiles {
		if p.Source == subID {
			orig := p
			if orig.OriginalName != "" {
				orig.Name = orig.OriginalName
			}
			byExact[profileKey(orig)] = p
			okKey := profileOutboundKey(p)
			byOutbound[okKey] = append(byOutbound[okKey], p)
		}
	}
	usedIDs := make(map[string]bool)
	for index := range profiles {
		p := &profiles[index]
		p.Source = subID
		p.OriginalName = p.Name
		var prev profile
		found := false
		exactKey := profileKey(*p)
		if cand, ok := byExact[exactKey]; ok && !usedIDs[cand.ID] {
			prev, found = cand, true
			delete(byExact, exactKey)
		} else {
			okKey := profileOutboundKey(*p)
			for _, cand := range byOutbound[okKey] {
				if !usedIDs[cand.ID] {
					prev, found = cand, true
					break
				}
			}
		}
		if found {
			usedIDs[prev.ID] = true
			p.ID = prev.ID
			if prev.CustomName && prev.Name != "" {
				p.Name = prev.Name
				p.CustomName = true
			}
		}
	}
	app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.Source == subID })
	app.state.Profiles = append(app.state.Profiles, profiles...)
	app.selectProfile()
}

func isDummyProfile(p profile) bool {
	host, _ := p.Outbound["server"].(string)
	host = strings.ToLower(strings.TrimSpace(host))
	nameLower := strings.ToLower(p.Name)
	return host == "0.0.0.0" ||
		host == "127.0.0.1" ||
		host == "google.com" ||
		strings.Contains(nameLower, "not supported") ||
		strings.Contains(nameLower, "обновите подписку")
}

func (app *application) activeProxyURL() string {
	if app.core != nil && app.proxyPort > 0 {
		return fmt.Sprintf("http://127.0.0.1:%d", app.proxyPort)
	}
	return ""
}

func fetchSubscriptionProfiles(ctx context.Context, subURL, proxyAddr string) ([]profile, http.Header, error) {
	agents := []string{"Happ/2.5.0", "HiddifyNext/2.5.7", "v2rayNG/1.9.16", "Shadowrocket/2100"}
	var bestProfiles []profile
	var bestHeaders http.Header
	var lastErr error
	var lastRejected int
	for _, ua := range agents {
		if ctx.Err() != nil {
			return nil, nil, ctx.Err()
		}
		text, headers, err := fetchWithOptions(ctx, subURL, ua, proxyAddr)
		if err != nil {
			lastErr = err
			continue
		}
		profiles, rejected := parseProfiles(string(text))
		lastRejected = rejected
		if len(profiles) == 0 {
			continue
		}
		var real []profile
		for _, p := range profiles {
			if !isDummyProfile(p) {
				real = append(real, p)
			}
		}
		if len(real) > 0 {
			bestProfiles = real
			bestHeaders = headers
			break
		}
		if len(bestProfiles) == 0 {
			bestProfiles = profiles
			bestHeaders = headers
		}
	}
	if len(bestProfiles) == 0 {
		if lastErr != nil {
			return nil, nil, lastErr
		}
		return nil, nil, fmt.Errorf("в подписке не найдено поддерживаемых серверов (отклонено: %d)", lastRejected)
	}
	return bestProfiles, bestHeaders, nil
}

func parseProfileTitle(headers http.Header) string {
	if headers == nil {
		return ""
	}
	raw := strings.TrimSpace(headers.Get("Profile-Title"))
	if raw == "" {
		return ""
	}
	if strings.HasPrefix(strings.ToLower(raw), "base64:") {
		encoded := strings.TrimSpace(raw[len("base64:"):])
		if decoded, err := decodeBase64(encoded); err == nil {
			raw = string(decoded)
		}
	}
	raw = strings.TrimSpace(strings.ReplaceAll(strings.ReplaceAll(raw, "\r", ""), "\n", " "))
	if runes := []rune(raw); len(runes) > 80 {
		raw = string(runes[:80])
	}
	return raw
}

func (app *application) autoRefreshLoop(stop <-chan struct{}) {
	loopCtx, loopCancel := context.WithCancel(context.Background())
	go func() {
		<-stop
		loopCancel()
	}()
	defer loopCancel()
	initial := time.NewTimer(25 * time.Second)
	ticker := time.NewTicker(10 * time.Minute)
	defer initial.Stop()
	defer ticker.Stop()
	check := func() {
		app.mu.Lock()
		hours := app.state.SubUpdateHours
		subs := slices.Clone(app.state.Subscriptions)
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		if hours <= 0 || len(subs) == 0 {
			return
		}
		interval := time.Duration(hours) * time.Hour
		for _, sub := range subs {
			if loopCtx.Err() != nil {
				return
			}
			if sub.Updated != "" {
				if ts, err := time.Parse(time.RFC3339, sub.Updated); err == nil && time.Since(ts) < interval {
					continue
				}
			}
			ctx, cancel := context.WithTimeout(loopCtx, 30*time.Second)
			profiles, headers, err := fetchSubscriptionProfiles(ctx, sub.URL, proxyAddr)
			cancel()
			if err != nil || len(profiles) == 0 {
				continue
			}
			app.mu.Lock()
			idx := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == sub.ID })
			if idx >= 0 {
				app.applySubscriptionProfiles(sub.ID, profiles)
				app.state.Subscriptions[idx].Usage = headers.Get("Subscription-Userinfo")
				app.state.Subscriptions[idx].Updated = time.Now().Format(time.RFC3339)
				_ = app.save()
			}
			app.mu.Unlock()
		}
	}
	for {
		select {
		case <-stop:
			return
		case <-initial.C:
			check()
		case <-ticker.C:
			check()
		}
	}
}



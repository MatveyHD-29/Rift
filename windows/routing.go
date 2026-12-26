package main

import (
	"fmt"
	"net/netip"
	"net/url"
	"slices"
	"strconv"
	"strings"
)

func loopback(port int) string {
	return fmt.Sprintf("127.0.0.1:%d", port)
}

func safeRemoteURL(raw string) (*url.URL, error) {
	parsed, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || parsed.Hostname() == "" || parsed.User != nil ||
		(parsed.Scheme != "https" && parsed.Scheme != "http") {
		return nil, fmt.Errorf("нужна корректная ссылка HTTPS или HTTP")
	}
	return parsed, nil
}

func defaultRoutingState() routingState {
	return routingState{
		DefaultPolicy: "PROXY",
		Groups: []ruleGroup{
			{
				ID:      "ru-direct",
				Name:    "RU",
				Icon:    "globe",
				Policy:  "DIRECT",
				Enabled: true,
				Rules: []ruleEntry{
					// Госсектор и образование
					{Kind: "DOMAIN-SUFFIX", Value: "gosuslugi.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "gu-st.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "gov.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "nalog.gov.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "nalog.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mos.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mosreg.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "emias.info"},
					{Kind: "DOMAIN-SUFFIX", Value: "mosmetro.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mosgortrans.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mcko.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "cbr.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "pochta.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rzd.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rt.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "voskhod.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "garant.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "edu.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "fipi.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "xn--80abucjiibhv9a.xn--p1ai"},
					{Kind: "DOMAIN-SUFFIX", Value: "shkolkovo.online"},
					// Банки и платежи
					{Kind: "DOMAIN-SUFFIX", Value: "sberbank.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "tbank.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "tbank-online.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "tinkoff.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "cdn-tinkoff.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "t-static.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "t-static-online.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "nspk.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mirconnect.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "vtb.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "alfabank.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "gazprombank.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "raiffeisen.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "sovcombank.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "psbank.ru"},
					// Маркетплейсы и сервисы
					{Kind: "DOMAIN-SUFFIX", Value: "ozon.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "ozon.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "ozonusercontent.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "wildberries.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "wb.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "wbbasket.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "geobasket.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "avito.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "avito.st"},
					{Kind: "DOMAIN-SUFFIX", Value: "dns-shop.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "yandex.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "yandex.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "yandex.net"},
					{Kind: "DOMAIN-SUFFIX", Value: "yastatic.net"},
					{Kind: "DOMAIN-SUFFIX", Value: "ya.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "kinopoisk.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "vk.com"},
					{Kind: "DOMAIN-SUFFIX", Value: "vk.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "vk-portal.net"},
					{Kind: "DOMAIN-SUFFIX", Value: "vkuserphoto.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "vkuser.net"},
					{Kind: "DOMAIN-SUFFIX", Value: "ok.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "okcdn.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mail.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rambler.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rutube.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rutubelist.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "rtbcdn.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "max.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "oneme.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "2gis.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "mts.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "megafon.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "beeline.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "t2.ru"},
					{Kind: "DOMAIN-SUFFIX", Value: "tele2.ru"},
				},
			},
		},
	}
}

func ensureRouting(r *routingState) {
	if r.DefaultPolicy != "DIRECT" && r.DefaultPolicy != "PROXY" {
		r.DefaultPolicy = "PROXY"
	}
	if r.Groups == nil {
		r.Groups = []ruleGroup{}
	}
}

func rulePresetGroup(preset string) (ruleGroup, error) {
	switch strings.ToLower(strings.TrimSpace(preset)) {
	case "ru":
		return defaultRoutingState().Groups[0], nil
	case "ai":
		return ruleGroup{
			ID:      "ai-proxy",
			Name:    "AI",
			Icon:    "gemini",
			Policy:  "PROXY",
			Enabled: true,
			Rules: []ruleEntry{
				{Kind: "DOMAIN-SUFFIX", Value: "gemini.google.com"},
				{Kind: "DOMAIN-SUFFIX", Value: "aistudio.google.com"},
				{Kind: "DOMAIN-SUFFIX", Value: "openai.com"},
				{Kind: "DOMAIN-SUFFIX", Value: "chatgpt.com"},
				{Kind: "DOMAIN-SUFFIX", Value: "claude.ai"},
				{Kind: "DOMAIN-SUFFIX", Value: "anthropic.com"},
				{Kind: "DOMAIN-SUFFIX", Value: "perplexity.ai"},
			},
		}, nil
	case "ads":
		return ruleGroup{
			ID:      "ads-reject",
			Name:    "Реклама",
			Icon:    "shield",
			Policy:  "REJECT",
			Enabled: true,
			Rules: []ruleEntry{
				{Kind: "GEOSITE", Value: "category-ads-all"},
			},
		}, nil
	default:
		return ruleGroup{}, fmt.Errorf("неизвестный пресет правил: %s", preset)
	}
}

func applyRulePreset(r *routingState, preset string) (ruleGroup, error) {
	g, err := rulePresetGroup(preset)
	if err != nil {
		return ruleGroup{}, err
	}
	if err := upsertRuleGroup(r, g.Name, g); err != nil {
		return ruleGroup{}, err
	}
	return g, nil
}

func sanitizeGroupIcon(name, icon string) string {
	icon = strings.TrimSpace(strings.ToLower(icon))
	if icon != "" {
		return icon
	}
	lower := strings.ToLower(name)
	switch {
	case strings.Contains(lower, "gemini"):
		return "gemini"
	case strings.Contains(lower, "google"):
		return "google"
	case strings.Contains(lower, "youtube"):
		return "youtube"
	case strings.Contains(lower, "telegram"):
		return "telegram"
	default:
		return "globe"
	}
}

func sanitizeRuleEntries(entries []ruleEntry) []ruleEntry {
	seen := make(map[string]bool)
	out := make([]ruleEntry, 0, len(entries))
	for _, e := range entries {
		kind := strings.ToUpper(strings.TrimSpace(e.Kind))
		val := strings.TrimSpace(e.Value)
		if kind == "" || val == "" {
			continue
		}
		key := kind + "\x00" + strings.ToLower(val)
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, ruleEntry{Kind: kind, Value: val})
	}
	return out
}

func upsertRuleGroup(r *routingState, originalName string, g ruleGroup) error {
	ensureRouting(r)
	name := strings.TrimSpace(g.Name)
	policy := strings.TrimSpace(g.Policy)
	if name == "" {
		return fmt.Errorf("укажите название группы")
	}
	if policy == "" {
		policy = "PROXY"
	}
	clean := ruleGroup{
		ID:      strings.TrimSpace(g.ID),
		Name:    name,
		Icon:    sanitizeGroupIcon(name, g.Icon),
		Policy:  policy,
		Enabled: g.Enabled,
		Rules:   sanitizeRuleEntries(g.Rules),
	}
	target := strings.TrimSpace(originalName)
	if target == "" {
		target = name
	}
	idx := slices.IndexFunc(r.Groups, func(item ruleGroup) bool {
		return strings.EqualFold(item.Name, target) || (clean.ID != "" && item.ID == clean.ID)
	})
	if idx >= 0 {
		if clean.ID == "" {
			clean.ID = r.Groups[idx].ID
		}
		if clean.ID == "" {
			clean.ID = randomID()[:12]
		}
		r.Groups[idx] = clean
		return nil
	}
	if clean.ID == "" {
		clean.ID = randomID()[:12]
	}
	r.Groups = append(r.Groups, clean)
	return nil
}

func toggleRuleGroup(r *routingState, name string, enabled bool) error {
	ensureRouting(r)
	idx := slices.IndexFunc(r.Groups, func(item ruleGroup) bool {
		return strings.EqualFold(item.Name, strings.TrimSpace(name))
	})
	if idx < 0 {
		return fmt.Errorf("группа «%s» не найдена", name)
	}
	r.Groups[idx].Enabled = enabled
	return nil
}

func deleteRuleGroup(r *routingState, name string) error {
	ensureRouting(r)
	idx := slices.IndexFunc(r.Groups, func(item ruleGroup) bool {
		return strings.EqualFold(item.Name, strings.TrimSpace(name))
	})
	if idx < 0 {
		return fmt.Errorf("группа «%s» не найдена", name)
	}
	r.Groups = slices.Delete(r.Groups, idx, idx+1)
	return nil
}

func addRulesToGroup(r *routingState, groupName, policy string, entries []ruleEntry) error {
	ensureRouting(r)
	name := strings.TrimSpace(groupName)
	if name == "" {
		return fmt.Errorf("укажите название группы")
	}
	cleanEntries := sanitizeRuleEntries(entries)
	if len(cleanEntries) == 0 {
		return fmt.Errorf("не выбрано ни одного правила")
	}
	idx := slices.IndexFunc(r.Groups, func(item ruleGroup) bool {
		return strings.EqualFold(item.Name, name)
	})
	if idx < 0 {
		if strings.TrimSpace(policy) == "" {
			policy = "PROXY"
		}
		r.Groups = append(r.Groups, ruleGroup{
			ID:      randomID()[:12],
			Name:    name,
			Icon:    sanitizeGroupIcon(name, ""),
			Policy:  strings.TrimSpace(policy),
			Enabled: true,
			Rules:   cleanEntries,
		})
		return nil
	}
	combined := append(slices.Clone(r.Groups[idx].Rules), cleanEntries...)
	r.Groups[idx].Rules = sanitizeRuleEntries(combined)
	return nil
}

func ruleMatch(kind, value string) (object, error) {
	switch kind {
	case "DOMAIN":
		return object{"domain": []string{value}}, nil
	case "DOMAIN-SUFFIX":
		return object{"domain_suffix": []string{strings.TrimPrefix(value, ".")}}, nil
	case "DOMAIN-KEYWORD":
		return object{"domain_keyword": []string{value}}, nil
	case "PROCESS-NAME":
		return object{"process_name": []string{value}}, nil
	case "IP-CIDR", "IP-CIDR6":
		prefix, err := netip.ParsePrefix(value)
		if err != nil {
			addr, addrErr := netip.ParseAddr(value)
			if addrErr != nil {
				return nil, fmt.Errorf("некорректный IP/CIDR: %s", value)
			}
			bits := 32
			if addr.Is6() {
				bits = 128
			}
			prefix = netip.PrefixFrom(addr, bits)
		}
		return object{"ip_cidr": []string{prefix.String()}}, nil
	default:
		return nil, fmt.Errorf("неподдерживаемый тип правила: %s", kind)
	}
}

func listRule(kind, value, name, format, address string, sets map[string]object) object {
	tag := strings.ToLower(kind) + "-" + name
	if _, exists := sets[tag]; !exists {
		sets[tag] = object{"tag": tag, "type": "remote", "format": format, "url": address}
	}
	return object{"rule_set": []string{tag}}
}

var mergeableRuleFields = []string{"domain", "domain_suffix", "domain_keyword", "ip_cidr", "process_name", "rule_set"}

func compactRules(rules []object) []object {
	if len(rules) < 2 {
		return rules
	}
	out := make([]object, 0, len(rules))
	for _, r := range rules {
		field := singleMergeableField(r)
		if field == "" || len(out) == 0 {
			out = append(out, r)
			continue
		}
		prev := out[len(out)-1]
		if prev["action"] == r["action"] && prev["outbound"] == r["outbound"] && singleMergeableField(prev) == field {
			prev[field] = append(prev[field].([]string), r[field].([]string)...)
			continue
		}
		out = append(out, r)
	}
	return out
}

func compactDNSRules(rules []object) []object {
	if len(rules) < 2 {
		return rules
	}
	out := make([]object, 0, len(rules))
	for _, r := range rules {
		field := singleMergeableDNSField(r)
		if field == "" || len(out) == 0 {
			out = append(out, r)
			continue
		}
		prev := out[len(out)-1]
		if prev["action"] == r["action"] && prev["server"] == r["server"] && singleMergeableDNSField(prev) == field {
			prev[field] = append(prev[field].([]string), r[field].([]string)...)
			continue
		}
		out = append(out, r)
	}
	return out
}

func singleMergeableDNSField(r object) string {
	found := ""
	for k, v := range r {
		if k == "action" || k == "server" {
			continue
		}
		if !slices.Contains(mergeableRuleFields, k) {
			return ""
		}
		if _, ok := v.([]string); !ok {
			return ""
		}
		if found != "" {
			return ""
		}
		found = k
	}
	return found
}

func singleMergeableField(r object) string {
	found := ""
	for k, v := range r {
		if k == "action" || k == "outbound" {
			continue
		}
		if !slices.Contains(mergeableRuleFields, k) {
			return ""
		}
		if _, ok := v.([]string); !ok {
			return ""
		}
		if found != "" {
			return ""
		}
		found = k
	}
	return found
}

// parseLegacyConfToRouting converts a legacy Shadowrocket/v2.5.8 .conf string into JSON routingState
// exclusively during backup migration.
func parseLegacyConfToRouting(text string) routingState {
	res := routingState{DefaultPolicy: "PROXY", Groups: []ruleGroup{}}
	inRule := false
	var cur *ruleGroup
	implicit := map[string]*ruleGroup{}
	var implicitOrder []string

	for _, raw := range strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n") {
		line := strings.TrimSpace(strings.TrimPrefix(raw, "\uFEFF"))
		if line == "" {
			continue
		}
		if strings.HasPrefix(line, "[") && strings.HasSuffix(line, "]") {
			inRule = strings.EqualFold(line, "[Rule]")
			continue
		}
		if !inRule {
			continue
		}
		if strings.HasPrefix(line, "# @group ") {
			meta := strings.TrimSpace(strings.TrimPrefix(line, "# @group "))
			g := ruleGroup{ID: randomID()[:12], Enabled: true, Policy: "PROXY"}
			for _, part := range strings.Split(meta, "|") {
				k, v, ok := strings.Cut(strings.TrimSpace(part), "=")
				if !ok {
					continue
				}
				switch strings.ToLower(strings.TrimSpace(k)) {
				case "name":
					g.Name = strings.TrimSpace(v)
				case "policy":
					g.Policy = strings.TrimSpace(v)
				case "enabled":
					g.Enabled = strings.TrimSpace(v) != "false"
				case "icon":
					g.Icon = strings.TrimSpace(v)
				}
			}
			if g.Name != "" {
				g.Icon = sanitizeGroupIcon(g.Name, g.Icon)
				res.Groups = append(res.Groups, g)
				cur = &res.Groups[len(res.Groups)-1]
			}
			continue
		}
		if strings.HasPrefix(line, "# @endgroup") {
			cur = nil
			continue
		}
		if strings.HasPrefix(line, "#") || strings.HasPrefix(line, ";") || strings.HasPrefix(line, "//") {
			if cur != nil {
				uncommented := strings.TrimSpace(strings.TrimPrefix(line, "#"))
				parts := strings.Split(uncommented, ",")
				if len(parts) >= 3 {
					kind := strings.ToUpper(strings.TrimSpace(parts[0]))
					val := strings.TrimSpace(parts[1])
					if kind != "" && val != "" && kind != "FINAL" && kind != "MATCH" {
						cur.Rules = append(cur.Rules, ruleEntry{Kind: kind, Value: val})
					}
				}
			}
			continue
		}
		parts := strings.Split(line, ",")
		kind := strings.ToUpper(strings.TrimSpace(parts[0]))
		if (kind == "FINAL" || kind == "MATCH") && len(parts) >= 2 {
			pol := strings.ToUpper(strings.TrimSpace(parts[1]))
			if pol == "DIRECT" {
				res.DefaultPolicy = "DIRECT"
			} else {
				res.DefaultPolicy = "PROXY"
			}
			continue
		}
		if len(parts) < 3 {
			continue
		}
		val := strings.TrimSpace(parts[1])
		pol := strings.TrimSpace(parts[2])
		if val == "" || pol == "" {
			continue
		}
		if cur != nil {
			cur.Rules = append(cur.Rules, ruleEntry{Kind: kind, Value: val})
		} else {
			key := strings.ToUpper(pol)
			g, ok := implicit[key]
			if !ok {
				label := pol
				switch key {
				case "DIRECT":
					label = "Напрямую"
				case "PROXY":
					label = "Через VPN"
				case "REJECT", "REJECT-DROP":
					label = "Блокировка"
				}
				g = &ruleGroup{ID: randomID()[:12], Name: label, Icon: sanitizeGroupIcon(label, ""), Policy: pol, Enabled: true}
				implicit[key] = g
				implicitOrder = append(implicitOrder, key)
			}
			g.Rules = append(g.Rules, ruleEntry{Kind: kind, Value: val})
		}
	}
	for _, key := range implicitOrder {
		g := implicit[key]
		g.Rules = sanitizeRuleEntries(g.Rules)
		if len(g.Rules) > 0 {
			res.Groups = append(res.Groups, *g)
		}
	}
	for i := range res.Groups {
		res.Groups[i].Rules = sanitizeRuleEntries(res.Groups[i].Rules)
	}
	if len(res.Groups) == 0 {
		return defaultRoutingState()
	}
	return res
}

func parseASNValue(value string) (int, error) {
	return strconv.Atoi(strings.TrimPrefix(strings.ToUpper(strings.TrimSpace(value)), "AS"))
}

package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"runtime"
	"slices"
	"strings"
	"time"
)

type perfEdit struct {
	DebugLog        bool   `json:"debugLog"`
	DNSStrategy     string `json:"dnsStrategy"`
	SecureDNS       string `json:"secureDns"`
	UTLSFingerprint string `json:"utlsFingerprint"`
	TLSFragment     bool   `json:"tlsFragment"`
	StrictRoute     bool   `json:"strictRoute"`
	TUNStack        string `json:"tunStack"`
	TUNMTU          int    `json:"tunMtu"`
}

type ruleGroupInput struct {
	ID       string      `json:"id,omitempty"`
	Original string      `json:"original,omitempty"`
	Name     string      `json:"name"`
	Policy   string      `json:"policy"`
	Enabled  bool        `json:"enabled"`
	Icon     string      `json:"icon,omitempty"`
	Rules    []ruleEntry `json:"rules,omitempty"`
}

type actionInput struct {
	Action    string          `json:"action"`
	Name      string          `json:"name"`
	Value     string          `json:"value"`
	Text      string          `json:"text"`
	ID        string          `json:"id"`
	Width     int             `json:"width,omitempty"`
	Height    int             `json:"height,omitempty"`
	Hours     int             `json:"hours,omitempty"`
	Enabled   bool            `json:"enabled"`
	Profile   *profileEdit    `json:"profile,omitempty"`
	Perf      *perfEdit       `json:"perf,omitempty"`
	RuleGroup *ruleGroupInput `json:"ruleGroup,omitempty"`
	Entries   []ruleEntry     `json:"entries,omitempty"`
}

func (app *application) getState(w http.ResponseWriter, _ *http.Request) {
	app.mu.Lock()
	ensureRouting(&app.state.Routing)
	if !app.previewValid || app.previewGen != app.stateGen {
		app.previewCached = compile(app.state, 10808, 9090, "preview")
		app.previewGen = app.stateGen
		app.previewValid = true
	}
	configuration := app.previewCached
	view := cloneState(app.state)
	app.mu.Unlock()

	view.AutoStart = getAutoStart()
	for index := range view.Profiles {
		p := &view.Profiles[index]
		proj := object{"type": p.Outbound["type"], "server": p.Outbound["server"], "server_port": p.Outbound["server_port"]}
		if tlsObj, ok := p.Outbound["tls"].(object); ok && tlsObj["insecure"] == true {
			proj["insecure"] = true
		}
		p.Outbound = proj
	}
	for index := range view.Subscriptions {
		view.Subscriptions[index].URL = ""
	}
	respond(w, 200, object{
		"settings":      view,
		"issues":        configuration.RouteIssues,
		"warnings":      configuration.Warnings,
		"routeLabels":   configuration.RouteLabels,
		"ruleGroups":    view.Routing.Groups,
		"defaultPolicy": view.Routing.DefaultPolicy,
	})
}

func (app *application) getRuntime(w http.ResponseWriter, r *http.Request) {
	app.mu.Lock()
	e := app.core
	status := app.connStatus
	statusErr := app.connError
	fallbackID := app.state.FallbackProfile
	if status == "" {
		if e != nil {
			status = "connected"
		} else {
			status = "disconnected"
		}
	}
	app.mu.Unlock()
	if e == nil {
		respond(w, 200, object{"running": false, "status": status, "statusError": statusErr})
		return
	}
	var connections object
	select {
	case <-e.done:
		app.mu.Lock()
		if app.core == e {
			app.core = nil
			if app.connStatus != "disconnected" {
				app.setConnStatus("error", "Ядро неожиданно остановилось")
			}
		}
		status = app.connStatus
		statusErr = app.connError
		app.mu.Unlock()
		respond(w, 200, object{"running": false, "status": status, "statusError": statusErr, "logs": e.snapshot(), "ended": true})
		return
	default:
	}
	view := r.URL.Query().Get("view")
	tab := r.URL.Query().Get("tab")
	full := view == ""

	err := e.call(r.Context(), "/connections", &connections)
	if err == nil {
		e.apiFailures.Store(0)
		if e.recorder != nil {
			e.recorder.observeConnections(connections, e.routeLabels)
		}
	} else {
		fails := e.apiFailures.Add(1)
		if fails >= 3 && !e.running() {
			app.mu.Lock()
			if app.core == e {
				app.core = nil
				app.setConnStatus("error", "Ядро перестало отвечать")
			}
			status = app.connStatus
			statusErr = app.connError
			app.mu.Unlock()
			respond(w, 200, object{"running": false, "status": status, "statusError": statusErr, "logs": e.snapshot(), "ended": true, "connectionError": true})
			return
		}
	}
	active := make(map[string]string)
	activeNodeTag := ""
	activeNodeName := ""
	fallbackActive := false
	if full || view == "routing" || view == "home" || fallbackID != "" {
		var details struct {
			Proxies map[string]struct{ Now string }
		}
		if e.call(r.Context(), "/proxies", &details) == nil {
			if p, ok := details.Proxies["proxy"]; ok && p.Now != "" {
				active["proxy"] = p.Now
				activeNodeTag = p.Now
			}
			if pa, ok := details.Proxies["proxy-auto"]; ok && pa.Now != "" {
				active["proxy-auto"] = pa.Now
				if activeNodeTag == "proxy-auto" {
					activeNodeTag = pa.Now
					if fallbackID != "" && pa.Now == "node-"+fallbackID {
						fallbackActive = true
					}
				}
			}
			if activeNodeTag != "" {
				activeNodeName = e.routeLabels[activeNodeTag]
			}
		}
	}

	connPayload := connections
	downTotal := e.downTotal.Load()
	upTotal := e.upTotal.Load()
	if connections != nil {
		if v, ok := connections["downloadTotal"].(float64); ok && int64(v) > downTotal {
			downTotal = int64(v)
		}
		if v, ok := connections["uploadTotal"].(float64); ok && int64(v) > upTotal {
			upTotal = int64(v)
		}
	}
	if !full && !(view == "traffic" && tab == "active") && connections != nil {
		connPayload = object{
			"downloadTotal": downTotal,
			"uploadTotal":   upTotal,
		}
	}
	var logsPayload []string
	if full || (view == "traffic" && (tab == "history" || tab == "dns" || tab == "core")) {
		logsPayload = e.snapshot()
	}
	var recorded []recordedDomainGroup
	var recordStarted time.Time
	recording := false
	if e.recorder != nil {
		recording = e.recorder.isEnabled()
		recordStarted = e.recorder.recordTime()
		if full || (view == "traffic" && tab == "recorded") {
			recorded = e.recorder.snapshot(0)
		}
	}
	respond(w, 200, object{
		"running": true, "status": "connected", "statusError": "", "port": e.port, "logs": logsPayload,
		"connections": connPayload, "connectionError": err != nil, "startedAt": e.startedAt, "capture": e.capture, "routeLabels": e.routeLabels,
		"downBps": e.downBps.Load(), "upBps": e.upBps.Load(), "downTotal": downTotal, "upTotal": upTotal,
		"activeMembers": active, "activeNodeTag": activeNodeTag, "activeNodeName": activeNodeName, "fallbackActive": fallbackActive,
		"recordedDomains": recorded, "recordStartedAt": recordStarted, "recording": recording,
	})
}

func (app *application) action(w http.ResponseWriter, r *http.Request) {
	raw, err := readLimited(r.Body)
	var input actionInput
	if err != nil || json.Unmarshal(raw, &input) != nil {
		respond(w, 400, object{"error": "Некорректный запрос или слишком большой файл"})
		return
	}
	if input.Action == "probe" {
		app.mu.Lock()
		e := app.core
		app.mu.Unlock()
		if e == nil || !e.running() {
			respond(w, 400, object{"error": "Сначала подключите Rift"})
			return
		}
		result, err := e.probe(r.Context(), input.Value)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, result)
		return
	}
	if input.Action == "open-github" {
		openExternalURL("https://github.com/" + githubRepo)
		respond(w, 200, object{"ok": true})
		return
	}
	if input.Action == "create-shortcut" {
		if err := createDesktopShortcut(); err != nil {
			respond(w, 400, object{"error": "Не удалось создать ярлык: " + err.Error()})
			return
		}
		respond(w, 200, object{"ok": true})
		return
	}
	if input.Action == "export-backup" {
		raw, err := app.exportBackupJSON()
		if err != nil {
			respond(w, 500, object{"error": "Не удалось подготовить резервную копию: " + err.Error()})
			return
		}
		savePath, ok, err := pickSaveFile("rift-backup.json")
		if errors.Is(err, errNativeDialogUnsupported) {
			respond(w, 200, object{"fallback": true, "name": "rift-backup.json", "text": string(raw)})
			return
		}
		if err != nil {
			respond(w, 400, object{"error": "Не удалось открыть диалог сохранения: " + err.Error()})
			return
		}
		if !ok {
			respond(w, 200, object{"cancelled": true})
			return
		}
		if err := os.WriteFile(savePath, raw, 0600); err != nil {
			respond(w, 400, object{"error": "Не удалось сохранить файл: " + err.Error()})
			return
		}
		respond(w, 200, object{"saved": true, "path": savePath})
		return
	}
	if input.Action == "import-backup-file" {
		openPath, ok, err := pickOpenFile()
		if errors.Is(err, errNativeDialogUnsupported) {
			respond(w, 200, object{"fallback": true})
			return
		}
		if err != nil {
			respond(w, 400, object{"error": "Не удалось открыть диалог выбора файла: " + err.Error()})
			return
		}
		if !ok {
			respond(w, 200, object{"cancelled": true})
			return
		}
		info, err := os.Stat(openPath)
		if err != nil {
			respond(w, 400, object{"error": "Не удалось прочитать файл: " + err.Error()})
			return
		}
		if info.Size() > maxInput {
			respond(w, 400, object{"error": "Файл резервной копии больше 8 МБ"})
			return
		}
		data, err := os.ReadFile(openPath)
		if err != nil {
			respond(w, 400, object{"error": "Не удалось прочитать файл: " + err.Error()})
			return
		}
		imported, err := app.importBackupJSON(data)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		app.mu.Lock()
		autoStart := app.state.AutoStart
		app.mu.Unlock()
		_ = setAutoStart(autoStart)
		_ = app.reloadIfRunning(r.Context())
		respond(w, 200, imported)
		return
	}
	if input.Action == "import-backup" {
		imported, err := app.importBackupJSON([]byte(input.Text))
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		app.mu.Lock()
		autoStart := app.state.AutoStart
		app.mu.Unlock()
		_ = setAutoStart(autoStart)
		_ = app.reloadIfRunning(r.Context())
		respond(w, 200, imported)
		return
	}
	if input.Action == "read-clipboard" {
		respond(w, 200, object{"text": readClipboardText()})
		return
	}
	if input.Action == "check-update" {
		info, err := checkForUpdate(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, info)
		return
	}
	if input.Action == "apply-update" {
		info, err := checkForUpdate(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		if !info.Available || info.DownloadURL == "" {
			respond(w, 400, object{"error": "Новых обновлений нет"})
			return
		}
		app.startWindowsUpdate(info)
		respond(w, 200, object{"started": true, "version": info.LatestVersion})
		return
	}
	if input.Action == "geoip" {
		host := strings.TrimSpace(input.Value)
		info, err := lookupGeoIP(r.Context(), host)
		if err != nil {
			respond(w, 200, object{"found": false})
			return
		}
		respond(w, 200, info)
		return
	}
	if input.Action == "speed-test" {
		app.mu.Lock()
		e := app.core
		app.mu.Unlock()
		if e == nil || !e.running() {
			respond(w, 400, object{"error": "Сначала подключите Rift"})
			return
		}
		result, err := e.speedTest(r.Context())
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		respond(w, 200, result)
		return
	}
	if input.Action == "delay" {
		app.mu.Lock()
		idx := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		var target profile
		if idx >= 0 {
			target = app.state.Profiles[idx]
		}
		activeCore := app.core
		app.mu.Unlock()
		if idx < 0 {
			respond(w, 400, object{"error": "Сервер не найден"})
			return
		}
		nodeTag := "node-" + target.ID
		var delay int
		var err error
		if activeCore != nil && activeCore.running() {
			delay, err = activeCore.testProxyDelay(r.Context(), nodeTag, urlTestTimeoutMs)
		} else {
			probeEng, pErr := app.ensureProbeEngine(r.Context())
			if pErr != nil {
				err = pErr
			} else {
				delay, err = probeEng.testProxyDelay(r.Context(), nodeTag, urlTestTimeoutMs)
			}
		}
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		if rtt, rErr := tcpPingProfile(r.Context(), target); rErr == nil && rtt > 0 && rtt < delay {
			delay = rtt
		}
		respond(w, 200, object{"delay": delay, "mode": "urltest"})
		return
	}
	if input.Action == "connect" {
		app.mu.Lock()
		capture := app.state.Capture
		app.mu.Unlock()
		if capture == "tun" && runtime.GOOS == "windows" && !isAdmin() {
			if err := relaunchElevated("-auto-connect"); err != nil {
				msg := "Для режима TUN требуются права администратора. Подтвердите запрос UAC или запустите Rift от имени администратора."
				app.mu.Lock()
				app.setConnStatus("error", msg)
				app.mu.Unlock()
				respond(w, 400, object{"error": msg})
				return
			}
			app.mu.Lock()
			app.setConnStatus("connecting", "")
			app.mu.Unlock()
			time.AfterFunc(120*time.Millisecond, func() {
				select {
				case app.closing <- struct{}{}:
				default:
				}
			})
			respond(w, 200, object{"status": "connecting", "elevating": true})
			return
		}
		app.startConnectAsync()
		respond(w, 200, object{"status": "connecting"})
		return
	}
	if input.Action == "disconnect" {
		app.mu.Lock()
		app.connEpoch++
		if app.connectCancel != nil {
			app.connectCancel()
			app.connectCancel = nil
		}
		old := app.core
		app.core = nil
		app.setConnStatus("disconnected", "")
		app.mu.Unlock()
		if old != nil {
			old.stop()
		}
		respond(w, 200, object{"status": "disconnected"})
		return
	}
	if input.Action == "autostart" {
		// Execute outside app.mu so UAC elevation wait never freezes the backend.
		if err := setAutoStart(input.Enabled); err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		app.mu.Lock()
		app.state.AutoStart = input.Enabled
		err := app.save()
		app.mu.Unlock()
		if err != nil {
			respond(w, 500, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{})
		return
	}
	if input.Action == "profile" {
		app.mu.Lock()
		newIdx := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		if newIdx < 0 {
			app.mu.Unlock()
			respond(w, 400, object{"error": "сервер не найден"})
			return
		}
		oldIdx := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == app.state.ActiveProfile })
		oldProto := ""
		if oldIdx >= 0 {
			oldProto = strings.ToLower(fmt.Sprint(app.state.Profiles[oldIdx].Outbound["type"]))
		}
		newProto := strings.ToLower(fmt.Sprint(app.state.Profiles[newIdx].Outbound["type"]))
		hadFallback := app.state.FallbackProfile != ""
		app.state.ActiveProfile = input.ID
		if app.state.FallbackProfile == input.ID {
			app.state.FallbackProfile = ""
		}
		capture := app.state.Capture
		core := app.core
		saveErr := app.save()
		app.mu.Unlock()
		if saveErr != nil {
			respond(w, 500, object{"error": saveErr.Error()})
			return
		}
		out := object{}
		if core != nil && core.running() {
			needsReload := hadFallback || capture == "tun" ||
				oldProto == "http" || oldProto == "https" || newProto == "http" || newProto == "https"
			if !needsReload {
				if body, err := json.Marshal(object{"name": "node-" + input.ID}); err == nil {
					if err := core.request(r.Context(), http.MethodPut, "/proxies/proxy", bytes.NewReader(body), nil); err != nil {
						needsReload = true
					} else {
						flushWindowsDNSCache()
					}
				}
			}
			if needsReload {
				out["reloaded"] = app.reloadIfRunning(r.Context()) == nil
			}
		}
		respond(w, 200, out)
		return
	}
	if input.Action == "subscription" {
		parsed, err := safeRemoteURL(input.Value)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		name := strings.TrimSpace(input.Name)
		app.mu.Lock()
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		profiles, headers, err := fetchSubscriptionProfiles(r.Context(), parsed.String(), proxyAddr)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		if name == "" {
			name = parseProfileTitle(headers)
		}
		if name == "" {
			name = parsed.Hostname()
		}
		sub := subscription{
			ID:      randomID(),
			Name:    name,
			URL:     parsed.String(),
			Usage:   headers.Get("Subscription-Userinfo"),
			Updated: time.Now().Format(time.RFC3339),
		}
		app.mu.Lock()
		app.applySubscriptionProfiles(sub.ID, profiles)
		app.state.Subscriptions = append(app.state.Subscriptions, sub)
		err = app.save()
		app.mu.Unlock()
		if err != nil {
			respond(w, 500, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"count": len(profiles), "name": sub.Name})
		return
	}
	if input.Action == "refresh" {
		app.mu.Lock()
		index := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		if index < 0 {
			app.mu.Unlock()
			respond(w, 400, object{"error": "подписка не найдена"})
			return
		}
		sub := app.state.Subscriptions[index]
		proxyAddr := app.activeProxyURL()
		app.mu.Unlock()
		profiles, headers, err := fetchSubscriptionProfiles(r.Context(), sub.URL, proxyAddr)
		if err != nil {
			respond(w, 400, object{"error": err.Error()})
			return
		}
		app.mu.Lock()
		index = slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == sub.ID })
		if index < 0 {
			app.mu.Unlock()
			respond(w, 400, object{"error": "подписка не найдена"})
			return
		}
		app.applySubscriptionProfiles(sub.ID, profiles)
		app.state.Subscriptions[index].Usage = headers.Get("Subscription-Userinfo")
		app.state.Subscriptions[index].Updated = time.Now().Format(time.RFC3339)
		updatedName := app.state.Subscriptions[index].Name
		err = app.save()
		app.mu.Unlock()
		if err != nil {
			respond(w, 500, object{"error": err.Error()})
			return
		}
		respond(w, 200, object{"count": len(profiles), "name": updatedName})
		return
	}
	app.mu.Lock()
	output, err := app.apply(r, input)
	app.mu.Unlock()
	if err != nil {
		respond(w, 400, object{"error": err.Error()})
		return
	}
	if needsReload, _ := output["_reload"].(bool); needsReload {
		delete(output, "_reload")
		output["reloaded"] = app.reloadIfRunning(r.Context()) == nil
	}
	respond(w, 200, output)
}

func (app *application) apply(r *http.Request, input actionInput) (object, error) {
	out := object{}
	switch input.Action {
	case "profile-details":
		return app.profileDetails(input.ID)
	case "save-profile", "copy-profile":
		res, err := app.saveProfile(r.Context(), input)
		if err != nil {
			return nil, err
		}
		res["_reload"] = true
		return res, nil
	case "start-domain-record":
		if app.core == nil || !app.core.running() || app.core.recorder == nil {
			return nil, fmt.Errorf("сначала подключите Rift")
		}
		started := app.core.recorder.reset()
		app.core.setDomainRecording(true)
		return object{"recordStartedAt": started, "recording": true}, nil
	case "toggle-domain-record":
		if app.core == nil || !app.core.running() || app.core.recorder == nil {
			return nil, fmt.Errorf("сначала подключите Rift")
		}
		app.core.setDomainRecording(input.Enabled)
		return object{"recording": input.Enabled}, nil
	case "routing-default":
		pol := strings.ToUpper(strings.TrimSpace(input.Value))
		if pol != "PROXY" && pol != "DIRECT" {
			return nil, fmt.Errorf("допустимые значения: PROXY или DIRECT")
		}
		app.state.Routing.DefaultPolicy = pol
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	case "save-rule-group":
		if input.RuleGroup == nil {
			return nil, fmt.Errorf("укажите параметры группы правил")
		}
		if err := upsertRuleGroup(&app.state.Routing, input.RuleGroup.Original, ruleGroup{
			ID:      input.RuleGroup.ID,
			Name:    input.RuleGroup.Name,
			Policy:  input.RuleGroup.Policy,
			Enabled: input.RuleGroup.Enabled,
			Icon:    input.RuleGroup.Icon,
			Rules:   input.RuleGroup.Rules,
		}); err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	case "toggle-rule-group":
		if err := toggleRuleGroup(&app.state.Routing, input.Name, input.Enabled); err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	case "delete-rule-group":
		if err := deleteRuleGroup(&app.state.Routing, input.Name); err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	case "apply-rule-preset":
		g, err := applyRulePreset(&app.state.Routing, input.Value)
		if err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"group": g.Name, "_reload": true}, nil
	case "add-rules-to-group":
		if input.RuleGroup == nil || strings.TrimSpace(input.RuleGroup.Name) == "" {
			return nil, fmt.Errorf("укажите группу правил")
		}
		if err := addRulesToGroup(&app.state.Routing, input.RuleGroup.Name, input.RuleGroup.Policy, input.Entries); err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"added": len(input.Entries), "_reload": true}, nil
	case "quit":
		time.AfterFunc(150*time.Millisecond, func() {
			select {
			case app.closing <- struct{}{}:
			default:
			}
		})
		return out, nil
	case "listen":
		if !contains([]string{"local", "system", "tun"}, input.Value) {
			return nil, fmt.Errorf("неизвестный режим захвата")
		}
		if input.Value == "tun" && runtime.GOOS == "windows" && !isAdmin() && app.core != nil && app.core.running() {
			return nil, fmt.Errorf("для переключения на TUN отключите VPN и запустите подключение с правами администратора")
		}
		app.state.Capture = input.Value
		if err := app.save(); err != nil {
			return nil, err
		}
		if !(input.Value == "tun" && runtime.GOOS == "windows" && !isAdmin()) {
			out["_reload"] = true
		}
		return out, nil
	case "mode":
		if !contains([]string{"proxy", "rules"}, input.Value) {
			return nil, fmt.Errorf("неизвестный режим маршрутизации")
		}
		app.state.Mode = input.Value
		if err := app.save(); err != nil {
			return nil, err
		}
		out["_reload"] = true
		return out, nil
	case "window-size":
		if input.Width >= 640 && input.Width <= 3840 && input.Height >= 480 && input.Height <= 2160 {
			if app.state.WindowWidth == input.Width && app.state.WindowHeight == input.Height {
				return out, nil
			}
			app.state.WindowWidth = input.Width
			app.state.WindowHeight = input.Height
		} else {
			return out, nil
		}
	case "theme":
		if input.Value != "light" && input.Value != "dark" {
			return nil, fmt.Errorf("неизвестная тема")
		}
		if app.state.Theme == input.Value && app.state.AppIcon == input.Value {
			return out, nil
		}
		app.state.Theme = input.Value
		app.state.AppIcon = input.Value
		if ui := getActiveNativeUI(); ui != nil {
			ui.setTheme(input.Value == "dark")
			ui.setAppIcon(input.Value)
		}
	case "speed-unit":
		if input.Value != "bits" && input.Value != "bytes" {
			return nil, fmt.Errorf("некорректная единица скорости")
		}
		app.state.SpeedUnit = input.Value
	case "sub-update-hours":
		if !contains([]string{"0", "1", "3", "6", "12", "24"}, fmt.Sprintf("%d", input.Hours)) {
			return nil, fmt.Errorf("некорректный интервал обновления")
		}
		app.state.SubUpdateHours = input.Hours
	case "text-anim":
		app.state.TextAnimationOff = !input.Enabled
	case "app-icon":
		if input.Value != "dark" && input.Value != "light" {
			return nil, fmt.Errorf("неизвестный стиль иконки")
		}
		app.state.AppIcon = input.Value
		if ui := getActiveNativeUI(); ui != nil {
			ui.setAppIcon(input.Value)
		}
	case "perf-settings":
		if input.Perf == nil {
			return nil, fmt.Errorf("не указаны параметры производительности")
		}
		if input.Perf.DNSStrategy != "" && !contains([]string{"prefer_ipv4", "ipv4_only", "prefer_ipv6"}, input.Perf.DNSStrategy) {
			return nil, fmt.Errorf("некорректная стратегия DNS")
		}
		if input.Perf.SecureDNS != "" && !contains([]string{"auto", "cloudflare-doh", "google-doh", "quad9-doh", "adguard-doh", "cloudflare-dot", "google-dot", "udp"}, input.Perf.SecureDNS) {
			return nil, fmt.Errorf("некорректный режим защищённого DNS")
		}
		utlsFP := strings.ToLower(strings.TrimSpace(input.Perf.UTLSFingerprint))
		if utlsFP != "" && !contains([]string{"chrome", "firefox", "safari", "off"}, utlsFP) {
			return nil, fmt.Errorf("некорректный uTLS fingerprint")
		}
		if input.Perf.TUNStack != "" && !contains([]string{"mixed", "system", "gvisor"}, input.Perf.TUNStack) {
			return nil, fmt.Errorf("некорректный стек TUN")
		}
		if input.Perf.TUNMTU != 0 && (input.Perf.TUNMTU < 1280 || input.Perf.TUNMTU > 9000) {
			return nil, fmt.Errorf("MTU должен быть от 1280 до 9000")
		}
		app.state.DebugLog = input.Perf.DebugLog
		app.state.DNSStrategy = input.Perf.DNSStrategy
		if input.Perf.SecureDNS != "" {
			app.state.SecureDNS = input.Perf.SecureDNS
		}
		app.state.UTLSFingerprint = utlsFP
		app.state.TLSFragment = input.Perf.TLSFragment
		app.state.StrictRoute = input.Perf.StrictRoute
		app.state.TUNStack = input.Perf.TUNStack
		app.state.TUNMTU = input.Perf.TUNMTU
		out["_reload"] = true
	case "fallback-profile":
		if input.ID != "" {
			if slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID }) < 0 {
				return nil, fmt.Errorf("запасной сервер не найден")
			}
			if input.ID == app.state.ActiveProfile {
				return nil, fmt.Errorf("запасной сервер должен отличаться от основного")
			}
		}
		app.state.FallbackProfile = input.ID
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	case "remove-profile":
		if slices.ContainsFunc(app.state.Profiles, func(p profile) bool {
			return p.Outbound["detour"] == "node-"+input.ID
		}) {
			return nil, fmt.Errorf("сервер используется в цепочке прокси")
		}
		app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		if app.state.FallbackProfile == input.ID {
			app.state.FallbackProfile = ""
		}
		app.selectProfile()
		out["_reload"] = true
	case "rename-profile":
		index := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		newName := strings.TrimSpace(input.Name)
		if index < 0 || newName == "" || strings.ContainsAny(newName, ",|\r\n") {
			return nil, fmt.Errorf("укажите корректное название сервера")
		}
		p := &app.state.Profiles[index]
		oldName := p.Name
		if p.OriginalName == "" {
			p.OriginalName = oldName
		}
		p.Name = newName
		p.CustomName = newName != p.OriginalName
		if oldName != "" && oldName != newName {
			app.renamePolicyReferences(oldName, newName)
		}
	case "reset-profile-name":
		index := slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == input.ID })
		if index < 0 {
			return nil, fmt.Errorf("сервер не найден")
		}
		p := &app.state.Profiles[index]
		if p.OriginalName == "" {
			return out, nil
		}
		oldName := p.Name
		p.Name = p.OriginalName
		p.CustomName = false
		if oldName != "" && oldName != p.Name {
			app.renamePolicyReferences(oldName, p.Name)
		}
	case "profiles":
		parsed, rejected := parseProfiles(input.Text)
		if len(parsed) == 0 {
			return nil, fmt.Errorf("поддерживаемые ссылки серверов не найдены")
		}
		app.state.Profiles = append(app.state.Profiles, parsed...)
		app.selectProfile()
		out["imported"], out["rejected"] = len(parsed), rejected
	case "socks":
		host, port, err := net.SplitHostPort(input.Value)
		if err != nil {
			return nil, fmt.Errorf("укажите адрес и порт в формате host:port")
		}
		server, err := serverFields(host, port)
		if err != nil {
			return nil, err
		}
		server["type"], server["version"] = "socks", "5"
		username, password, _ := strings.Cut(input.Text, "\n")
		if username != "" {
			server["username"], server["password"] = username, password
		}
		app.state.Profiles = append(app.state.Profiles, newProfile(input.Name, server))
		app.selectProfile()
	case "rename-subscription":
		index := slices.IndexFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		newName := strings.TrimSpace(input.Name)
		if index < 0 || newName == "" || strings.ContainsAny(newName, "\r\n") {
			return nil, fmt.Errorf("укажите корректное название подписки")
		}
		app.state.Subscriptions[index].Name = newName
	case "remove-subscription":
		app.state.Subscriptions = slices.DeleteFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == input.ID })
		app.state.Profiles = slices.DeleteFunc(app.state.Profiles, func(p profile) bool { return p.Source == input.ID })
		if app.state.FallbackProfile != "" && slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == app.state.FallbackProfile }) < 0 {
			app.state.FallbackProfile = ""
		}
		app.selectProfile()
		out["_reload"] = true
	case "quick-rule":
		fields := strings.SplitN(input.Text, "\n", 2)
		if len(fields) != 2 || strings.TrimSpace(fields[0]) == "" || strings.TrimSpace(fields[1]) == "" {
			return nil, fmt.Errorf("укажите домен и политику")
		}
		domain := strings.TrimSpace(fields[0])
		pol := strings.TrimSpace(fields[1])
		groupName := pol
		switch strings.ToUpper(pol) {
		case "DIRECT":
			groupName = "Напрямую"
		case "PROXY":
			groupName = "Через VPN"
		case "REJECT":
			groupName = "Блокировка"
		}
		if err := addRulesToGroup(&app.state.Routing, groupName, pol, []ruleEntry{{Kind: "DOMAIN-SUFFIX", Value: domain}}); err != nil {
			return nil, err
		}
		if err := app.save(); err != nil {
			return nil, err
		}
		return object{"_reload": true}, nil
	default:
		return nil, fmt.Errorf("неизвестное действие")
	}
	return out, app.save()
}



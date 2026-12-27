package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var pingMsRe = regexp.MustCompile(`(?i)[=<]\s*(\d+)\s*(?:ms|мс)`)

func parsePingOutputMs(text string) (int, bool) {
	if m := pingMsRe.FindStringSubmatch(text); len(m) == 2 {
		if n, err := strconv.Atoi(m[1]); err == nil && n > 0 {
			return n, true
		}
	}
	return 0, false
}

func (app *application) stopProbeEngine() {
	app.probeMu.Lock()
	if app.probeTimer != nil {
		app.probeTimer.Stop()
		app.probeTimer = nil
	}
	old := app.probeCore
	app.probeCore = nil
	app.probeMu.Unlock()
	if old != nil {
		old.stop()
	}
}

func cloneStateForProbe(src state) state {
	cp := src
	cp.Capture = "local"
	cp.ActiveProfile = ""
	cp.FallbackProfile = ""
	cp.Routing = routingState{}
	if len(src.Profiles) > 0 {
		cp.Profiles = make([]profile, len(src.Profiles))
		for i, p := range src.Profiles {
			p.Outbound = clone(p.Outbound)
			cp.Profiles[i] = p
		}
	}
	return cp
}

func (app *application) ensureProbeEngine(ctx context.Context) (*engine, error) {
	app.mu.Lock()
	probeState := cloneStateForProbe(app.state)
	gen := app.stateGen
	app.mu.Unlock()

	app.probeMu.Lock()
	defer app.probeMu.Unlock()

	if app.probeCore != nil && app.probeCore.running() && app.probeGen == gen {
		if app.probeTimer != nil {
			app.probeTimer.Reset(30 * time.Second)
		}
		return app.probeCore, nil
	}
	if app.probeCore != nil {
		app.probeCore.stop()
		app.probeCore = nil
	}
	if app.probeTimer != nil {
		app.probeTimer.Stop()
		app.probeTimer = nil
	}

	probeEng, err := app.startProbeOnlyEngine(ctx, probeState)
	if err != nil {
		return nil, err
	}
	app.probeCore = probeEng
	app.probeGen = gen
	app.probeTimer = time.AfterFunc(30*time.Second, func() {
		app.stopProbeEngine()
	})
	return probeEng, nil
}

func (app *application) startProbeOnlyEngine(ctx context.Context, s state) (*engine, error) {
	port, err := freePort()
	if err != nil {
		return nil, err
	}
	apiPort, err := freePort()
	if err != nil {
		return nil, err
	}
	for apiPort == port {
		apiPort, err = freePort()
		if err != nil {
			return nil, err
		}
	}
	apiDialer := &net.Dialer{Timeout: 3 * time.Second, KeepAlive: 30 * time.Second}
	e := &engine{
		done:      make(chan struct{}),
		port:      port,
		apiPort:   apiPort,
		secret:    randomID(),
		apiClient: &http.Client{Transport: &http.Transport{MaxIdleConns: 8, DialContext: apiDialer.DialContext}},
	}
	compiled := compile(s, e.port, e.apiPort, e.secret)
	if _, err := os.Stat(app.binary); err != nil {
		return nil, fmt.Errorf("рядом с Rift не найден sing-box")
	}
	e.dir, err = os.MkdirTemp(filepath.Join(app.dir), "probe-")
	if err != nil {
		return nil, err
	}
	started := false
	defer func() {
		if !started {
			_ = os.RemoveAll(e.dir)
		}
	}()
	configFile := filepath.Join(e.dir, "config.json")
	payload, err := json.Marshal(compiled.Config)
	if err != nil {
		return nil, err
	}
	if err = os.WriteFile(configFile, payload, 0600); err != nil {
		return nil, err
	}
	e.cmd = exec.Command(app.binary, "run", "-c", configFile)
	e.cmd.Dir = e.dir
	prepareCore(e.cmd)
	if err := e.cmd.Start(); err != nil {
		return nil, err
	}
	assignCoreJob(e.cmd.Process)
	go func() {
		e.err = e.cmd.Wait()
		_ = os.RemoveAll(e.dir)
		close(e.done)
	}()
	started = true
	deadline := time.NewTimer(4 * time.Second)
	ticker := time.NewTicker(80 * time.Millisecond)
	defer deadline.Stop()
	defer ticker.Stop()
	for {
		select {
		case <-e.done:
			return nil, fmt.Errorf("пробное ядро не запустилось")
		case <-ctx.Done():
			e.stop()
			return nil, ctx.Err()
		case <-deadline.C:
			e.stop()
			return nil, fmt.Errorf("пробное ядро не ответило")
		case <-ticker.C:
			var version object
			vCtx, vCancel := context.WithTimeout(ctx, time.Second)
			vErr := e.call(vCtx, "/version", &version)
			vCancel()
			if vErr == nil {
				return e, nil
			}
		}
	}
}


func tcpPingProfile(ctx context.Context, p profile) (int, error) {
	host, _ := p.Outbound["server"].(string)
	host = strings.TrimSpace(host)
	port := 0
	switch v := p.Outbound["server_port"].(type) {
	case int:
		port = v
	case int64:
		port = int(v)
	case uint16:
		port = int(v)
	case uint:
		port = int(v)
	case uint64:
		port = int(v)
	case float64:
		port = int(v)
	case json.Number:
		if n, err := v.Int64(); err == nil {
			port = int(n)
		}
	case string:
		port, _ = strconv.Atoi(strings.TrimSpace(v))
	}
	if host == "" || port <= 0 {
		return 0, errors.New("у сервера не указан адрес или порт")
	}
	proto := strings.ToLower(fmt.Sprint(p.Outbound["type"]))
	if proto == "hysteria2" || proto == "hysteria" || proto == "wireguard" {
		if ms, err := icmpPingHost(ctx, host); err == nil {
			return ms, nil
		}
	}
	dialer := &net.Dialer{Timeout: 2500 * time.Millisecond}
	addr := net.JoinHostPort(host, strconv.Itoa(port))
	best := 0
	for i := 0; i < 2; i++ {
		start := time.Now()
		conn, err := dialer.DialContext(ctx, "tcp", addr)
		if err != nil {
			continue
		}
		_ = conn.Close()
		ms := int(time.Since(start).Milliseconds())
		if ms < 1 {
			ms = 1
		}
		if best == 0 || ms < best {
			best = ms
		}
	}
	if best == 0 {
		return 0, errors.New("сервер не ответил на пинг")
	}
	return best, nil
}

func icmpPingHost(ctx context.Context, host string) (int, error) {
	host = strings.Trim(strings.TrimSpace(host), "[]")
	if host == "" || strings.HasPrefix(host, "-") || strings.HasPrefix(host, "/") {
		return 0, errors.New("некорректный хост")
	}
	if _, err := netip.ParseAddr(host); err != nil && !validHostName(host) {
		return 0, errors.New("некорректный хост")
	}
	pingCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	start := time.Now()
	cmd := exec.CommandContext(pingCtx, "ping", "-n", "1", "-w", "2500", host)
	prepareCore(cmd)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return 0, err
	}
	if n, ok := parsePingOutputMs(string(out)); ok {
		return n, nil
	}
	ms := int(time.Since(start).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms, nil
}

func (e *engine) speedTest(ctx context.Context) (object, error) {
	const testBytes = 10 * 1024 * 1024 // 10 MB
	testURL := fmt.Sprintf("https://speed.cloudflare.com/__down?bytes=%d", testBytes)
	proxy := &url.URL{Scheme: "http", Host: loopback(e.port)}
	transport := &http.Transport{
		Proxy:                 http.ProxyURL(proxy),
		DisableCompression:    true,
		DisableKeepAlives:     true,
		ResponseHeaderTimeout: 10 * time.Second,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 20 * time.Second}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, testURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "Rift/0.1")
	start := time.Now()
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("не удалось подключиться к тестовому серверу: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("тестовый сервер вернул HTTP %d", resp.StatusCode)
	}
	ttfb := time.Since(start)
	dlStart := time.Now()
	buf := make([]byte, 64*1024)
	n, err := io.CopyBuffer(io.Discard, resp.Body, buf)
	elapsed := time.Since(dlStart)
	if n == 0 && err != nil {
		return nil, fmt.Errorf("ошибка при загрузке тестового файла: %v", err)
	}
	if elapsed <= 0 {
		elapsed = time.Millisecond
	}
	mbps := (float64(n) * 8.0) / elapsed.Seconds() / 1_000_000.0
	return object{
		"mbps":      float64(int(mbps*10+0.5)) / 10,
		"bytes":     n,
		"ttfbMs":    ttfb.Milliseconds(),
		"elapsedMs": elapsed.Milliseconds(),
	}, nil
}

package main

import (
	"bufio"
	"context"
	"crypto/sha256"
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
	"runtime"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

var escapeColor = regexp.MustCompile("\x1b\\[[0-9;]*m")

type engine struct {
	cmd         *exec.Cmd
	done        chan struct{}
	port         int
	apiPort      int
	secret       string
	dir          string
	mu           sync.Mutex
	logs         []string
	startedAt    time.Time
	routeLabels  map[string]string
	recorder     *domainRecorder
	recordMu     sync.Mutex
	recordCancel context.CancelFunc
	apiClient    *http.Client
	capture      string
	err         error
	downBps     atomic.Int64
	upBps       atomic.Int64
	downTotal   atomic.Int64
	upTotal     atomic.Int64
	apiFailures atomic.Int32
	releaseSys  func()
}

const (
	urlTestEndpoint         = "http://cp.cloudflare.com/generate_204"
	urlTestFallbackEndpoint = "http://www.gstatic.com/generate_204"
	urlTestTimeoutMs        = 5000
)

func (e *engine) testProxyDelay(ctx context.Context, tag string, timeoutMs int) (int, error) {
	if timeoutMs <= 0 {
		timeoutMs = urlTestTimeoutMs
	}
	endpoints := []string{urlTestEndpoint, urlTestFallbackEndpoint}
	for _, ep := range endpoints {
		reqCtx, cancel := context.WithTimeout(ctx, time.Duration(timeoutMs+1500)*time.Millisecond)
		var resp struct {
			Delay int `json:"delay"`
		}
		path := fmt.Sprintf("/proxies/%s/delay?url=%s&timeout=%d", url.PathEscape(tag), url.QueryEscape(ep), timeoutMs)
		err := e.call(reqCtx, path, &resp)
		cancel()
		if err == nil && resp.Delay >= 0 {
			return resp.Delay, nil
		}
		if ctx.Err() != nil {
			break
		}
	}
	return 0, errors.New("сервер недоступен")
}

func (e *engine) running() bool {
	select {
	case <-e.done:
		return false
	default:
		return true
	}
}

func cleanupOrphanCore(dir string) {
	pidPath := filepath.Join(dir, "core.pid")
	raw, err := os.ReadFile(pidPath)
	if err != nil {
		return
	}
	_ = os.Remove(pidPath)
	pid, err := strconv.Atoi(strings.TrimSpace(string(raw)))
	if err != nil || pid <= 0 {
		return
	}
	killOrphanCoreProcess(pid)
}

func cleanupStaleTempDirs(dir string) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	for _, entry := range entries {
		if !entry.IsDir() {
			continue
		}
		name := entry.Name()
		if strings.HasPrefix(name, "core-") || strings.HasPrefix(name, "probe-") {
			_ = os.RemoveAll(filepath.Join(dir, name))
		}
	}
}

func prependPathEnv(extraDirs []string) []string {
	if len(extraDirs) == 0 {
		return nil
	}
	prefix := strings.Join(extraDirs, string(os.PathListSeparator))
	env := os.Environ()
	replaced := false
	for i, kv := range env {
		if len(kv) >= 5 && strings.EqualFold(kv[:5], "PATH=") {
			env[i] = kv[:5] + prefix + string(os.PathListSeparator) + kv[5:]
			replaced = true
			break
		}
	}
	if !replaced {
		env = append(env, "PATH="+prefix)
	}
	return env
}

func freePort() (int, error) {
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	defer listener.Close()
	return listener.Addr().(*net.TCPAddr).Port, nil
}

func (app *application) startEngine(ctx context.Context, s state, proxyPort int) (*engine, error) {
	if s.Capture == "tun" && runtime.GOOS == "windows" && !isAdmin() {
		return nil, fmt.Errorf("для режима TUN требуются права администратора")
	}
	var err error
	apiDialer := &net.Dialer{Timeout: 3 * time.Second, KeepAlive: 30 * time.Second}
	apiTransport := &http.Transport{
		MaxIdleConns:        8,
		MaxIdleConnsPerHost: 8,
		IdleConnTimeout:     60 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			conn, err := apiDialer.DialContext(ctx, network, addr)
			if err == nil {
				if tcp, ok := conn.(*net.TCPConn); ok {
					_ = tcp.SetNoDelay(true)
				}
			}
			return conn, err
		},
	}
	e := &engine{
		done:      make(chan struct{}),
		secret:    randomID(),
		recorder:  newDomainRecorder(),
		apiClient: &http.Client{Transport: apiTransport},
	}
	e.port = proxyPort
	if e.port == 0 {
		e.port, err = freePort()
	}
	if err != nil {
		return nil, err
	}
	for e.apiPort == 0 || e.port == e.apiPort {
		e.apiPort, err = freePort()
		if err != nil {
			return nil, err
		}
	}
	compiled := compile(s, e.port, e.apiPort, e.secret)
	e.routeLabels, e.capture = compiled.RouteLabels, s.Capture
	if len(compiled.RouteIssues) > 0 {
		return nil, fmt.Errorf("проверьте настройки: %s", strings.Join(compiled.RouteIssues[:min(5, len(compiled.RouteIssues))], "; "))
	}
	if _, err := os.Stat(app.binary); err != nil {
		return nil, fmt.Errorf("рядом с Rift не найден sing-box")
	}
	e.dir, err = os.MkdirTemp(filepath.Join(app.dir), "core-")
	if err != nil {
		return nil, err
	}
	started := false
	defer func() {
		if !started {
			e.mu.Lock()
			rel := e.releaseSys
			e.releaseSys = nil
			e.mu.Unlock()
			if rel != nil {
				rel()
			}
			_ = os.RemoveAll(e.dir)
		}
	}()
	setCtx, setCancel := context.WithTimeout(ctx, 15*time.Second)
	err = materializeSets(setCtx, e.dir, filepath.Join(app.dir, "rule-cache"), compiled)
	setCancel()
	if err != nil {
		return nil, err
	}
	cacheFile := filepath.Join(app.dir, "cache.db")
	for _, suffix := range []string{"", "-wal", "-shm"} {
		_ = os.Remove(cacheFile + suffix)
	}
	if exp, ok := compiled.Config["experimental"].(object); ok {
		exp["cache_file"] = object{
			"enabled": true,
			"path":    cacheFile,
		}
	}
	configFile := filepath.Join(e.dir, "config.json")
	payload, err := json.Marshal(compiled.Config)
	if err != nil {
		return nil, err
	}
	if err = os.WriteFile(configFile, payload, 0600); err != nil {
		return nil, err
	}
	extraPathDirs := ensureWintunDLL(app.binary)
	coreEnv := prependPathEnv(extraPathDirs)
	check := exec.CommandContext(ctx, app.binary, "check", "-c", configFile)
	check.Dir = e.dir
	if coreEnv != nil {
		check.Env = coreEnv
	}
	prepareCore(check)
	if raw, err := check.CombinedOutput(); err != nil {
		return nil, fmt.Errorf("проверка ядра: %s", strings.TrimSpace(escapeColor.ReplaceAllString(string(raw), "")))
	}
	e.cmd = exec.Command(app.binary, "run", "-c", configFile)
	e.cmd.Dir = e.dir
	if coreEnv != nil {
		e.cmd.Env = coreEnv
	}
	prepareCore(e.cmd)
	pipeR, pipeW, err := os.Pipe()
	if err != nil {
		return nil, err
	}
	e.cmd.Stdout, e.cmd.Stderr = pipeW, pipeW
	if err := e.cmd.Start(); err != nil {
		pipeR.Close()
		pipeW.Close()
		return nil, err
	}
	assignCoreJob(e.cmd.Process)
	pidFile := filepath.Join(app.dir, "core.pid")
	_ = os.WriteFile(pidFile, []byte(strconv.Itoa(e.cmd.Process.Pid)), 0600)
	_ = pipeW.Close()
	scanned := make(chan struct{})
	go func() {
		defer close(scanned)
		defer pipeR.Close()
		scanner := bufio.NewScanner(pipeR)
		scanner.Buffer(make([]byte, 16*1024), 256*1024)
		for scanner.Scan() {
			line := scanner.Text()
			if strings.ContainsRune(line, '\x1b') {
				line = escapeColor.ReplaceAllString(line, "")
			}
			e.mu.Lock()
			if len(e.logs) >= 1500 {
				copy(e.logs, e.logs[len(e.logs)-1200:])
				e.logs = e.logs[:1200]
			}
			e.logs = append(e.logs, line)
			e.mu.Unlock()
			e.recorder.observeLogLine(line, e.routeLabels)
		}
	}()
	go func() {
		e.err = e.cmd.Wait()
		_ = os.Remove(pidFile)
		select {
		case <-scanned:
		case <-time.After(time.Second):
		}
		e.mu.Lock()
		rel := e.releaseSys
		e.releaseSys = nil
		e.mu.Unlock()
		if rel != nil {
			rel()
		}
		_ = os.RemoveAll(e.dir)
		close(e.done)
	}()
	started = true
	deadline := time.NewTimer(5 * time.Second)
	ticker := time.NewTicker(120 * time.Millisecond)
	defer deadline.Stop()
	defer ticker.Stop()
	for {
		select {
		case <-e.done:
			logs := e.snapshot()
			return nil, fmt.Errorf("ядро завершилось: %s", strings.Join(logs[max(0, len(logs)-4):], "\n"))
		case <-ctx.Done():
			e.stop()
			return nil, ctx.Err()
		case <-deadline.C:
			e.stop()
			return nil, fmt.Errorf("ядро не открыло локальный интерфейс")
		case <-ticker.C:
			var version object
			vCtx, vCancel := context.WithTimeout(ctx, time.Second)
			vErr := e.call(vCtx, "/version", &version)
			vCancel()
			if vErr == nil {
				if err := e.verifyServerReachable(ctx, s); err != nil {
					e.stop()
					return nil, err
				}
				if s.Capture == "system" {
					rel, err := activateSystemProxy(app.dir, loopback(e.port))
					if err != nil {
						e.stop()
						return nil, err
					}
					e.mu.Lock()
					e.releaseSys = rel
					e.mu.Unlock()
					if !e.running() {
						e.mu.Lock()
						r := e.releaseSys
						e.releaseSys = nil
						e.mu.Unlock()
						if r != nil {
							r()
						}
						return nil, fmt.Errorf("ядро неожиданно остановилось")
					}
				}
				e.startedAt = time.Now()
				flushWindowsDNSCache()
				go e.streamTraffic()
				return e, nil
			}
		}
	}
}

func (e *engine) verifyServerReachable(ctx context.Context, s state) error {
	if len(s.Profiles) == 0 {
		return nil
	}
	selectedID := s.ActiveProfile
	foundSelected := false
	for _, p := range s.Profiles {
		if p.ID == selectedID {
			foundSelected = true
			break
		}
	}
	if !foundSelected {
		selectedID = s.Profiles[0].ID
	}
	primaryTag := "node-" + selectedID
	if _, err := e.testProxyDelay(ctx, primaryTag, urlTestTimeoutMs); err == nil {
		return nil
	}
	if s.FallbackProfile != "" && s.FallbackProfile != selectedID {
		fallbackTag := "node-" + s.FallbackProfile
		if _, err := e.testProxyDelay(ctx, fallbackTag, urlTestTimeoutMs); err == nil {
			return nil
		}
	}
	return fmt.Errorf("сервер недоступен или заблокирован (нет ответа через туннель)")
}

func (e *engine) streamTraffic() {
	streamClient := &http.Client{Transport: e.apiClient.Transport}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() {
		select {
		case <-e.done:
			cancel()
		case <-ctx.Done():
		}
	}()
	backoff := time.Second
	for {
		select {
		case <-e.done:
			return
		default:
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://"+loopback(e.apiPort)+"/traffic", nil)
		if err != nil {
			return
		}
		req.Header.Set("Authorization", "Bearer "+e.secret)
		resp, err := streamClient.Do(req)
		if err != nil {
			select {
			case <-e.done:
				return
			case <-time.After(backoff):
				backoff = min(backoff*2, 10*time.Second)
				continue
			}
		}
		backoff = time.Second
		scanner := bufio.NewScanner(resp.Body)
		for scanner.Scan() {
			var sample struct {
				Up   int64 `json:"up"`
				Down int64 `json:"down"`
			}
			if json.Unmarshal(scanner.Bytes(), &sample) == nil {
				e.downBps.Store(sample.Down)
				e.upBps.Store(sample.Up)
				e.downTotal.Add(sample.Down)
				e.upTotal.Add(sample.Up)
			}
		}
		resp.Body.Close()
		select {
		case <-e.done:
			return
		case <-time.After(backoff):
			backoff = min(backoff*2, 10*time.Second)
		}
	}
}

func (e *engine) snapshot() []string {
	e.mu.Lock()
	defer e.mu.Unlock()
	return append([]string(nil), e.logs...)
}

func (e *engine) call(ctx context.Context, path string, result any) error {
	return e.request(ctx, http.MethodGet, path, nil, result)
}

func (e *engine) request(ctx context.Context, method, path string, body io.Reader, result any) error {
	if _, hasDeadline := ctx.Deadline(); !hasDeadline {
		var cancel context.CancelFunc
		ctx, cancel = context.WithTimeout(ctx, 6*time.Second)
		defer cancel()
	}
	req, err := http.NewRequestWithContext(ctx, method, fmt.Sprintf("http://127.0.0.1:%d%s", e.apiPort, path), body)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+e.secret)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	client := http.DefaultClient
	if e.apiClient != nil {
		client = e.apiClient
	}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode == 204 && result == nil {
		return nil
	}
	if resp.StatusCode != 200 {
		return fmt.Errorf("ядро вернуло HTTP %d", resp.StatusCode)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, maxInput)).Decode(result)
}

func (e *engine) setDomainRecording(on bool) {
	if e.recorder != nil {
		e.recorder.setEnabled(on)
	}
	e.recordMu.Lock()
	if e.recordCancel != nil {
		e.recordCancel()
		e.recordCancel = nil
	}
	if !on {
		e.recordMu.Unlock()
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	e.recordCancel = cancel
	e.recordMu.Unlock()

	go func() {
		poll := func() {
			pollCtx, pollCancel := context.WithTimeout(ctx, 2*time.Second)
			defer pollCancel()
			var conns object
			if e.call(pollCtx, "/connections", &conns) == nil && e.recorder != nil {
				e.recorder.observeConnections(conns, e.routeLabels)
			}
		}
		poll()
		ticker := time.NewTicker(500 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-e.done:
				return
			case <-ticker.C:
				poll()
			}
		}
	}()
}

func (e *engine) stop() {
	// Release Windows System Proxy immediately so apps do not stall against a dying core.
	e.mu.Lock()
	rel := e.releaseSys
	e.releaseSys = nil
	e.mu.Unlock()
	if rel != nil {
		rel()
	}
	e.recordMu.Lock()
	if e.recordCancel != nil {
		e.recordCancel()
		e.recordCancel = nil
	}
	e.recordMu.Unlock()
	if e.apiClient != nil {
		e.apiClient.CloseIdleConnections()
	}
	select {
	case <-e.done:
		go flushWindowsDNSCache()
		return
	default:
	}
	if interruptCore(e.cmd.Process) == nil {
		select {
		case <-e.done:
			go flushWindowsDNSCache()
			return
		case <-time.After(1500 * time.Millisecond):
		}
	}
	_ = e.cmd.Process.Kill()
	select {
	case <-e.done:
	case <-time.After(2 * time.Second):
	}
	go flushWindowsDNSCache()
}

func materializeSets(ctx context.Context, dir, cache string, c compiled) error {
	if len(c.Sets) == 0 {
		return nil
	}
	var ready []object
	for _, set := range c.Sets {
		tag, format, address := fmt.Sprint(set["tag"]), fmt.Sprint(set["format"]), fmt.Sprint(set["url"])
		raw, err := os.ReadFile(filepath.Join(cache, fmt.Sprintf("%x", sha256.Sum256([]byte(address)))))
		if errors.Is(err, os.ErrNotExist) {
			raw, _, err = fetch(ctx, address)
		}
		if err != nil {
			return fmt.Errorf("набор правил %s: %w", tag, err)
		}
		if format == "asn" {
			var response struct {
				Data struct {
					Prefixes []struct {
						Prefix string `json:"prefix"`
					} `json:"prefixes"`
				} `json:"data"`
			}
			if err := json.Unmarshal(raw, &response); err != nil || len(response.Data.Prefixes) == 0 {
				return fmt.Errorf("для %s нет объявленных IP-префиксов", tag)
			}
			prefixes := make([]string, 0, len(response.Data.Prefixes))
			for _, item := range response.Data.Prefixes {
				if _, err := netip.ParsePrefix(item.Prefix); err != nil {
					return fmt.Errorf("некорректный IP-префикс в %s", tag)
				}
				prefixes = append(prefixes, item.Prefix)
			}
			raw, err = json.Marshal(object{"version": 3, "rules": []object{{"ip_cidr": prefixes}}})
			if err != nil {
				return err
			}
			format = "source"
		}
		path := filepath.Join(dir, fmt.Sprintf("%x.data", sha256.Sum256([]byte(tag))))
		if err := os.WriteFile(path, raw, 0600); err != nil {
			return err
		}
		ready = append(ready, object{"type": "local", "tag": tag, "format": format, "path": path})
	}
	c.Config["route"].(object)["rule_set"] = ready
	return nil
}


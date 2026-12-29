package main

import (
	"bufio"
	"context"
	"crypto/ed25519"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const (
	appVersion = "1.0.1.7"
	githubRepo = "MatveyHD-29/Rift"
)

// Optional hex-encoded Ed25519 public key (64 hex chars) for verifying SHA256SUMS.txt.sig.
// Set via -ldflags "-X main.releaseVerifyPubKeyHex=..." when release signing is enabled.
var releaseVerifyPubKeyHex = ""

func openExternalURL(rawURL string) {
	rawURL = strings.TrimSpace(rawURL)
	if !strings.HasPrefix(rawURL, "https://") {
		return
	}
	var cmd *exec.Cmd
	switch runtime.GOOS {
	case "windows":
		cmd = exec.Command("rundll32.exe", "url.dll,FileProtocolHandler", rawURL)
	case "darwin":
		cmd = exec.Command("open", rawURL)
	default:
		cmd = exec.Command("xdg-open", rawURL)
	}
	if err := cmd.Start(); err == nil && cmd.Process != nil {
		_ = cmd.Process.Release()
	}
}

type updateInfo struct {
	CurrentVersion string `json:"currentVersion"`
	LatestVersion  string `json:"latestVersion"`
	Available      bool   `json:"available"`
	ReleaseURL     string `json:"releaseUrl,omitempty"`
	DownloadURL    string `json:"downloadUrl,omitempty"`
	SHA256URL      string `json:"sha256Url,omitempty"`
	SignatureURL   string `json:"signatureUrl,omitempty"`
	Notes          string `json:"notes,omitempty"`
}

func splitSemverParts(v string) ([]int, string) {
	s := strings.TrimSpace(v)
	if len(s) > 0 && (s[0] == 'v' || s[0] == 'V') {
		s = s[1:]
	}
	// Strip build metadata (+...) before parsing core and pre-release.
	s, _, _ = strings.Cut(s, "+")
	core, pre, _ := strings.Cut(s, "-")
	raw := strings.Split(core, ".")
	nums := make([]int, len(raw))
	for i, part := range raw {
		n, _ := strconv.Atoi(part)
		nums[i] = n
	}
	return nums, pre
}

func compareSemver(a, b string) int {
	pa, preA := splitSemverParts(a)
	pb, preB := splitSemverParts(b)
	n := max(len(pa), len(pb))
	for i := 0; i < n; i++ {
		va, vb := 0, 0
		if i < len(pa) {
			va = pa[i]
		}
		if i < len(pb) {
			vb = pb[i]
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	switch {
	case preA == "" && preB == "":
		return 0
	case preA == "" && preB != "":
		return 1
	case preA != "" && preB == "":
		return -1
	default:
		return strings.Compare(preA, preB)
	}
}

func checkForUpdate(ctx context.Context) (updateInfo, error) {
	info := updateInfo{CurrentVersion: appVersion, LatestVersion: appVersion}
	reqCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, "https://api.github.com/repos/"+githubRepo+"/releases/latest", nil)
	if err != nil {
		return info, err
	}
	req.Header.Set("User-Agent", "Rift/"+appVersion)
	req.Header.Set("Accept", "application/vnd.github+json")
	resp, err := (&http.Client{Timeout: 10 * time.Second}).Do(req)
	if err != nil {
		return info, fmt.Errorf("не удалось проверить обновления: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound {
		return info, nil
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return info, fmt.Errorf("GitHub вернул статус %d", resp.StatusCode)
	}
	var release struct {
		TagName string `json:"tag_name"`
		HTMLURL string `json:"html_url"`
		Body    string `json:"body"`
		Assets  []struct {
			Name               string `json:"name"`
			BrowserDownloadURL string `json:"browser_download_url"`
		} `json:"assets"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&release); err != nil {
		return info, err
	}
	latest := strings.TrimSpace(release.TagName)
	if len(latest) > 0 && (latest[0] == 'v' || latest[0] == 'V') {
		latest = latest[1:]
	}
	if latest == "" {
		return info, nil
	}
	info.LatestVersion = latest
	info.ReleaseURL = release.HTMLURL
	info.Notes = strings.TrimSpace(release.Body)
	for _, asset := range release.Assets {
		if strings.EqualFold(asset.Name, "Rift.exe") {
			info.DownloadURL = asset.BrowserDownloadURL
		} else if strings.EqualFold(asset.Name, "SHA256SUMS.txt") {
			info.SHA256URL = asset.BrowserDownloadURL
		} else if strings.EqualFold(asset.Name, "SHA256SUMS.txt.sig") {
			info.SignatureURL = asset.BrowserDownloadURL
		}
	}
	info.Available = compareSemver(appVersion, latest) < 0 && info.DownloadURL != "" && info.SHA256URL != ""
	return info, nil
}

func isAllowedUpdateURL(raw string) bool {
	if raw == "" || strings.Contains(raw, "..") || strings.Contains(raw, "\\") {
		return false
	}
	u, err := url.Parse(raw)
	if err != nil || u.Scheme != "https" || u.User != nil || u.Opaque != "" || u.Port() != "" {
		return false
	}
	host := strings.ToLower(u.Hostname())
	cleaned := path.Clean(u.Path)
	switch host {
	case "github.com":
		prefix := "/" + githubRepo + "/releases/download/"
		return strings.HasPrefix(u.Path, prefix) && strings.HasPrefix(cleaned, prefix)
	case "objects.githubusercontent.com",
		"release-assets.githubusercontent.com",
		"github-releases.githubusercontent.com":
		return u.Path != "" && u.Path != "/" && cleaned != "/"
	default:
		return false
	}
}

func verifyReleaseSignature(sumsBody, sigBytes []byte, pubKeyHex string) error {
	pubKeyHex = strings.TrimSpace(pubKeyHex)
	if pubKeyHex == "" {
		return nil
	}
	pub, err := hex.DecodeString(pubKeyHex)
	if err != nil || len(pub) != ed25519.PublicKeySize {
		return fmt.Errorf("некорректный встроенный открытый ключ проверки подписи")
	}
	sig := sigBytes
	if len(sig) != ed25519.SignatureSize {
		trimmed := strings.TrimSpace(string(sigBytes))
		if decoded, err := hex.DecodeString(trimmed); err == nil && len(decoded) == ed25519.SignatureSize {
			sig = decoded
		} else if decoded, err := base64.StdEncoding.DecodeString(trimmed); err == nil && len(decoded) == ed25519.SignatureSize {
			sig = decoded
		} else {
			return fmt.Errorf("некорректный формат подписи SHA256SUMS.txt.sig")
		}
	}
	if !ed25519.Verify(ed25519.PublicKey(pub), sumsBody, sig) {
		return fmt.Errorf("подпись Ed25519 для SHA256SUMS.txt недействительна")
	}
	return nil
}

func parseSHA256Sums(content, filename string) (string, bool) {
	scanner := bufio.NewScanner(strings.NewReader(content))
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		digest := strings.ToLower(fields[0])
		if len(digest) != 64 {
			continue
		}
		if _, err := hex.DecodeString(digest); err != nil {
			continue
		}
		name := strings.TrimPrefix(fields[1], "*")
		if strings.EqualFold(filepath.Base(name), filepath.Base(filename)) {
			return digest, true
		}
	}
	return "", false
}

func verifyUpdateFile(path, expectedHex string, minSize int64) error {
	expectedHex = strings.TrimSpace(expectedHex)
	if len(expectedHex) != 64 {
		return fmt.Errorf("отсутствует или некорректна контрольная сумма SHA-256")
	}
	if _, err := hex.DecodeString(expectedHex); err != nil {
		return fmt.Errorf("некорректная контрольная сумма SHA-256")
	}
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		return err
	}
	if info.Size() < minSize {
		return fmt.Errorf("файл обновления повреждён или не скачан полностью")
	}
	var magic [2]byte
	if _, err := io.ReadFull(f, magic[:]); err != nil || magic[0] != 'M' || magic[1] != 'Z' {
		return fmt.Errorf("файл обновления не является исполняемым файлом Windows (PE)")
	}
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return err
	}
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return err
	}
	actual := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(actual, expectedHex) {
		return fmt.Errorf("контрольная сумма SHA-256 не совпадает (ожидалось %s, получено %s)", expectedHex[:12], actual[:12])
	}
	return nil
}

type updateProgress struct {
	Active     bool   `json:"active"`
	Version    string `json:"version,omitempty"`
	Stage      string `json:"stage,omitempty"`
	Downloaded int64  `json:"downloaded"`
	Total      int64  `json:"total"`
	Percent    int    `json:"percent"`
	Error      string `json:"error,omitempty"`
}

func (app *application) setUpdateProgress(p updateProgress) {
	app.updateMu.Lock()
	app.updateProg = p
	app.updateMu.Unlock()
}

func (app *application) getUpdateProgress() updateProgress {
	app.updateMu.Lock()
	defer app.updateMu.Unlock()
	return app.updateProg
}

type progressReader struct {
	r        io.Reader
	total    int64
	read     int64
	lastTick time.Time
	onUpdate func(read, total int64)
}

func (pr *progressReader) Read(p []byte) (int, error) {
	n, err := pr.r.Read(p)
	if n > 0 {
		pr.read += int64(n)
		if now := time.Now(); now.Sub(pr.lastTick) >= 120*time.Millisecond || err == io.EOF {
			pr.lastTick = now
			pr.onUpdate(pr.read, pr.total)
		}
	}
	return n, err
}

func (app *application) startWindowsUpdate(info updateInfo) {
	app.updateMu.Lock()
	if app.updateProg.Active {
		app.updateMu.Unlock()
		return
	}
	app.updateProg = updateProgress{
		Active:  true,
		Version: info.LatestVersion,
		Stage:   "downloading",
		Percent: 0,
	}
	app.updateMu.Unlock()

	go func() {
		if err := app.applyWindowsUpdate(context.Background(), info.LatestVersion, info.DownloadURL, info.SHA256URL); err != nil {
			app.setUpdateProgress(updateProgress{
				Active:  false,
				Version: info.LatestVersion,
				Stage:   "error",
				Error:   err.Error(),
			})
		}
	}()
}

func collectPreservedRelaunchArgs(argv []string) []string {
	var out []string
	for i := 0; i < len(argv); i++ {
		arg := argv[i]
		name, val, hasEq := strings.Cut(arg, "=")
		trimmed := strings.TrimLeft(name, "-")
		switch trimmed {
		case "data", "core", "ui":
			if hasEq {
				out = append(out, "-"+trimmed+"="+val)
			} else if i+1 < len(argv) {
				i++
				out = append(out, "-"+trimmed, argv[i])
			}
		case "minimized":
			if hasEq {
				out = append(out, "-minimized="+val)
			} else {
				out = append(out, "-minimized")
			}
		}
	}
	return out
}

func checkDirWritable(dir string) error {
	probe, err := os.CreateTemp(dir, ".rift-writecheck-*")
	if err != nil {
		return err
	}
	name := probe.Name()
	_ = probe.Close()
	_ = os.Remove(name)
	return nil
}

func (app *application) applyWindowsUpdate(ctx context.Context, version, downloadURL, sha256URL string) error {
	if runtime.GOOS != "windows" {
		return fmt.Errorf("автообновление поддерживается только на Windows")
	}
	if !isAllowedUpdateURL(downloadURL) {
		return fmt.Errorf("недопустимый источник обновления")
	}
	if sha256URL == "" {
		return fmt.Errorf("в релизе отсутствует SHA256SUMS.txt — обновление отменено для безопасности")
	}
	if !isAllowedUpdateURL(sha256URL) {
		return fmt.Errorf("недопустимый источник контрольной суммы")
	}
	exePath, err := os.Executable()
	if err != nil {
		return err
	}
	exeDir := filepath.Dir(exePath)
	stagedPath := filepath.Join(exeDir, "Rift.update.exe")

	// Verify write permission BEFORE disconnecting VPN or downloading.
	if err := checkDirWritable(exeDir); err != nil {
		return fmt.Errorf("нет прав на запись рядом с Rift.exe: %w", err)
	}

	reqCtx, cancel := context.WithTimeout(ctx, 10*time.Minute)
	defer cancel()
	updateClient := &http.Client{
		Transport: safeFetchTransport,
		CheckRedirect: func(next *http.Request, via []*http.Request) error {
			if len(via) >= 5 {
				return fmt.Errorf("слишком много перенаправлений")
			}
			if !isAllowedUpdateURL(next.URL.String()) {
				return fmt.Errorf("недопустимый источник обновления")
			}
			return nil
		},
	}

	// Download and verify SHA256SUMS.txt + binary BEFORE disconnecting VPN.
	app.setUpdateProgress(updateProgress{Active: true, Version: version, Stage: "downloading", Percent: 5})
	sumReq, err := http.NewRequestWithContext(reqCtx, http.MethodGet, sha256URL, nil)
	if err != nil {
		return err
	}
	sumReq.Header.Set("User-Agent", "Rift/"+appVersion)
	sumResp, err := updateClient.Do(sumReq)
	if err != nil {
		return fmt.Errorf("ошибка загрузки SHA256SUMS.txt: %w", err)
	}
	sumBody, readErr := io.ReadAll(io.LimitReader(sumResp.Body, 64*1024))
	_ = sumResp.Body.Close()
	if readErr != nil || sumResp.StatusCode < 200 || sumResp.StatusCode >= 300 {
		return fmt.Errorf("не удалось прочитать SHA256SUMS.txt (HTTP %d)", sumResp.StatusCode)
	}
	if strings.TrimSpace(releaseVerifyPubKeyHex) != "" {
		sigURL := sha256URL + ".sig"
		if !isAllowedUpdateURL(sigURL) {
			return fmt.Errorf("недопустимый источник подписи SHA256SUMS.txt.sig")
		}
		sigReq, err := http.NewRequestWithContext(reqCtx, http.MethodGet, sigURL, nil)
		if err != nil {
			return err
		}
		sigReq.Header.Set("User-Agent", "Rift/"+appVersion)
		sigResp, err := updateClient.Do(sigReq)
		if err != nil {
			return fmt.Errorf("ошибка загрузки SHA256SUMS.txt.sig: %w", err)
		}
		sigBody, sigReadErr := io.ReadAll(io.LimitReader(sigResp.Body, 4*1024))
		_ = sigResp.Body.Close()
		if sigReadErr != nil || sigResp.StatusCode < 200 || sigResp.StatusCode >= 300 {
			return fmt.Errorf("не удалось прочитать SHA256SUMS.txt.sig (HTTP %d)", sigResp.StatusCode)
		}
		if err := verifyReleaseSignature(sumBody, sigBody, releaseVerifyPubKeyHex); err != nil {
			return err
		}
	}
	expectedSHA256, ok := parseSHA256Sums(string(sumBody), "Rift.exe")
	if !ok {
		return fmt.Errorf("в SHA256SUMS.txt не найдена контрольная сумма для Rift.exe")
	}

	var downloadedBytes, totalBytes int64
	var dlErr error
	for attempt := 0; attempt < 2; attempt++ {
		if attempt > 0 {
			select {
			case <-reqCtx.Done():
				return reqCtx.Err()
			case <-time.After(1500 * time.Millisecond):
			}
		}
		req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, downloadURL, nil)
		if err != nil {
			return err
		}
		req.Header.Set("User-Agent", "Rift/"+appVersion)
		resp, err := updateClient.Do(req)
		if err != nil {
			dlErr = fmt.Errorf("ошибка скачивания обновления: %w", err)
			continue
		}
		if resp.StatusCode < 200 || resp.StatusCode >= 300 {
			_ = resp.Body.Close()
			dlErr = fmt.Errorf("сервер вернул HTTP %d", resp.StatusCode)
			if resp.StatusCode >= 500 {
				continue
			}
			return dlErr
		}
		out, err := os.OpenFile(stagedPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0755)
		if err != nil {
			_ = resp.Body.Close()
			return fmt.Errorf("нет прав на запись рядом с Rift.exe: %w", err)
		}
		pr := &progressReader{
			r:     io.LimitReader(resp.Body, 128<<20),
			total: resp.ContentLength,
			onUpdate: func(read, total int64) {
				pct := 5
				if total > 0 {
					pct = 5 + int((read*85)/total)
					if pct > 90 {
						pct = 90
					}
				}
				app.setUpdateProgress(updateProgress{
					Active:     true,
					Version:    version,
					Stage:      "downloading",
					Downloaded: read,
					Total:      total,
					Percent:    pct,
				})
			},
		}
		_, copyErr := io.Copy(out, pr)
		closeErr := out.Close()
		_ = resp.Body.Close()
		if copyErr != nil || closeErr != nil || (resp.ContentLength > 0 && pr.read != resp.ContentLength) {
			_ = os.Remove(stagedPath)
			dlErr = fmt.Errorf("файл обновления повреждён или не скачан полностью")
			continue
		}
		downloadedBytes, totalBytes = pr.read, pr.total
		dlErr = nil
		break
	}
	if dlErr != nil {
		return dlErr
	}

	app.setUpdateProgress(updateProgress{
		Active:     true,
		Version:    version,
		Stage:      "verifying",
		Downloaded: downloadedBytes,
		Total:      totalBytes,
		Percent:    94,
	})
	if err := verifyUpdateFile(stagedPath, expectedSHA256, 1024*1024); err != nil {
		_ = os.Remove(stagedPath)
		return err
	}

	// Disconnect VPN right before atomic replacement so system proxy/TUN are cleanly restored.
	app.setUpdateProgress(updateProgress{
		Active:     true,
		Version:    version,
		Stage:      "disconnecting",
		Downloaded: downloadedBytes,
		Total:      totalBytes,
		Percent:    96,
	})
	app.mu.Lock()
	if app.connectCancel != nil {
		app.connectCancel()
		app.connectCancel = nil
	}
	oldCore := app.core
	app.core = nil
	app.setConnStatus("disconnected", "")
	app.mu.Unlock()
	if oldCore != nil {
		oldCore.stop()
	}
	_ = recoverSystemProxy(app.dir)

	// Launch staged binary directly via CreateProcessW (no .bat, no cmd.exe, no shell quoting)
	cmd := exec.Command(stagedPath,
		"-finish-update-pid", strconv.Itoa(os.Getpid()),
		"-finish-update-target", exePath,
	)
	if preserved := collectPreservedRelaunchArgs(os.Args[1:]); len(preserved) > 0 {
		if enc, err := json.Marshal(preserved); err == nil {
			cmd.Env = append(os.Environ(), "RIFT_UPDATE_ARGS="+string(enc))
		}
	}
	prepareCore(cmd)
	if err := cmd.Start(); err != nil {
		_ = os.Remove(stagedPath)
		return err
	}
	_ = cmd.Process.Release()

	// Only mark "installing" AFTER cmd.Start() succeeds so UI never freezes if launch fails.
	app.setUpdateProgress(updateProgress{
		Active:     true,
		Version:    version,
		Stage:      "installing",
		Downloaded: downloadedBytes,
		Total:      totalBytes,
		Percent:    100,
	})

	time.AfterFunc(300*time.Millisecond, func() {
		if ui := getActiveNativeUI(); ui != nil {
			ui.terminate()
		}
		select {
		case app.closing <- struct{}{}:
		default:
		}
	})
	return nil
}

func waitForProcessExit(pid int, timeoutMs uint32) {
	if pid <= 0 {
		return
	}
	const synchronize = 0x00100000
	hProc, err := syscall.OpenProcess(synchronize, false, uint32(pid))
	if err != nil {
		return
	}
	defer syscall.CloseHandle(hProc)
	_, _ = syscall.WaitForSingleObject(hProc, timeoutMs)
}

func logUpdateFailure(targetExe string, err error) {
	if err == nil {
		return
	}
	log.Printf("finishWindowsUpdate failed: %v", err)
	logPath := filepath.Join(filepath.Dir(targetExe), "rift-update-error.log")
	line := fmt.Sprintf("[%s] update failed: %v\n", time.Now().Format(time.RFC3339), err)
	if os.WriteFile(logPath, []byte(line), 0600) != nil {
		_ = os.WriteFile(filepath.Join(os.TempDir(), "rift-update-error.log"), []byte(line), 0600)
	}
}

func copyFileSynced(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0755)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(dst)
		return err
	}
	if err := out.Sync(); err != nil {
		_ = out.Close()
		_ = os.Remove(dst)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(dst)
		return err
	}
	return nil
}

func finishWindowsUpdate(parentPID int, targetExe string) (retErr error) {
	defer func() {
		if retErr != nil {
			logUpdateFailure(targetExe, retErr)
		}
	}()
	selfPath, err := os.Executable()
	if err != nil {
		return err
	}
	absSelf, _ := filepath.Abs(selfPath)
	absTarget, _ := filepath.Abs(targetExe)
	if absSelf == "" || absTarget == "" || strings.EqualFold(absSelf, absTarget) {
		return fmt.Errorf("некорректный путь обновления")
	}
	// Trust boundary: only replace a sibling executable in the same directory
	if !strings.EqualFold(filepath.Dir(absSelf), filepath.Dir(absTarget)) {
		return fmt.Errorf("целевой файл обновления должен находиться в той же папке")
	}

	// Wait for the exiting parent process to fully terminate and release its data lock & WebView2 handles.
	waitForProcessExit(parentPID, 15000)

	newPath := absTarget + ".new"
	bakPath := absTarget + ".bak"
	_ = os.Remove(newPath)
	if err := copyFileSynced(absSelf, newPath); err != nil {
		return err
	}

	// Two-phase atomic replacement with backup & rollback so targetExe is never left truncated.
	deadline := time.Now().Add(15 * time.Second)
	var lastErr error
	movedOld := false
	for time.Now().Before(deadline) {
		_ = os.Remove(bakPath)
		if err := os.Rename(absTarget, bakPath); err == nil {
			movedOld = true
			lastErr = nil
			break
		} else {
			lastErr = err
		}
		time.Sleep(150 * time.Millisecond)
	}
	if !movedOld {
		_ = os.Remove(newPath)
		return lastErr
	}
	if err := os.Rename(newPath, absTarget); err != nil {
		// Retry rollback so targetExe is not left missing.
		for i := 0; i < 10; i++ {
			if os.Rename(bakPath, absTarget) == nil {
				break
			}
			time.Sleep(150 * time.Millisecond)
		}
		_ = os.Remove(newPath)
		return err
	}
	_ = os.Remove(bakPath)

	relaunchArgs := []string{"-cleanup-update", absSelf}
	if rawArgs := os.Getenv("RIFT_UPDATE_ARGS"); rawArgs != "" {
		var saved []string
		if json.Unmarshal([]byte(rawArgs), &saved) == nil {
			relaunchArgs = append(relaunchArgs, collectPreservedRelaunchArgs(saved)...)
		}
	}
	relaunch := exec.Command(absTarget, relaunchArgs...)
	// Strip internal handoff env var from relaunched process.
	env := os.Environ()
	filtered := env[:0]
	for _, kv := range env {
		if !strings.HasPrefix(kv, "RIFT_UPDATE_ARGS=") {
			filtered = append(filtered, kv)
		}
	}
	relaunch.Env = filtered
	if err := relaunch.Start(); err != nil {
		return err
	}
	_ = relaunch.Process.Release()
	return nil
}

func cleanupOrphanUpdateArtifacts() {
	selfPath, err := os.Executable()
	if err != nil {
		return
	}
	absSelf, _ := filepath.Abs(selfPath)
	if absSelf == "" {
		return
	}
	dir := filepath.Dir(absSelf)
	base := filepath.Base(absSelf)
	if strings.EqualFold(base, "Rift.update.exe") {
		return
	}
	for _, candidate := range []string{
		filepath.Join(dir, "Rift.update.exe"),
		absSelf + ".bak",
		absSelf + ".new",
	} {
		for i := 0; i < 6; i++ {
			if err := os.Remove(candidate); err == nil || os.IsNotExist(err) {
				break
			}
			time.Sleep(150 * time.Millisecond)
		}
	}
}

func cleanupStagedUpdate(stagedPath string) {
	if stagedPath == "" {
		return
	}
	selfPath, err := os.Executable()
	if err != nil {
		return
	}
	absSelf, _ := filepath.Abs(selfPath)
	absStaged, _ := filepath.Abs(stagedPath)
	// Trust boundary: only remove sibling Rift.update.exe
	if !strings.EqualFold(filepath.Base(absStaged), "Rift.update.exe") ||
		!strings.EqualFold(filepath.Dir(absSelf), filepath.Dir(absStaged)) {
		return
	}
	for i := 0; i < 10; i++ {
		if err := os.Remove(absStaged); err == nil || os.IsNotExist(err) {
			return
		}
		time.Sleep(150 * time.Millisecond)
	}
}

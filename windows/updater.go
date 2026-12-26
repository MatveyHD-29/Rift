package main

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
)

const (
	appVersion = "1.0.0.11"
	githubRepo = "MatveyHD-29/Rift"
)

func openExternalURL(url string) {
	url = strings.TrimSpace(url)
	if !strings.HasPrefix(url, "https://") {
		return
	}
	switch runtime.GOOS {
	case "windows":
		cmd := exec.Command("rundll32.exe", "url.dll,FileProtocolHandler", url)
		_ = cmd.Start()
	case "darwin":
		_ = exec.Command("open", url).Start()
	default:
		_ = exec.Command("xdg-open", url).Start()
	}
}

type updateInfo struct {
	CurrentVersion string `json:"currentVersion"`
	LatestVersion  string `json:"latestVersion"`
	Available      bool   `json:"available"`
	ReleaseURL     string `json:"releaseUrl,omitempty"`
	DownloadURL    string `json:"downloadUrl,omitempty"`
	SHA256URL      string `json:"sha256Url,omitempty"`
	Notes          string `json:"notes,omitempty"`
}

func compareSemver(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(strings.TrimSpace(a), "v"), ".")
	pb := strings.Split(strings.TrimPrefix(strings.TrimSpace(b), "v"), ".")
	n := max(len(pa), len(pb))
	for i := 0; i < n; i++ {
		va, vb := 0, 0
		if i < len(pa) {
			va, _ = strconv.Atoi(strings.SplitN(pa[i], "-", 2)[0])
		}
		if i < len(pb) {
			vb, _ = strconv.Atoi(strings.SplitN(pb[i], "-", 2)[0])
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	return 0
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
	latest := strings.TrimPrefix(strings.TrimSpace(release.TagName), "v")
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
		}
	}
	info.Available = compareSemver(appVersion, latest) < 0 && info.DownloadURL != ""
	return info, nil
}

func isAllowedUpdateURL(raw string) bool {
	return strings.HasPrefix(raw, "https://github.com/"+githubRepo+"/releases/download/") ||
		strings.HasPrefix(raw, "https://objects.githubusercontent.com/")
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
	if expectedHex == "" {
		return nil
	}
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return err
	}
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return err
	}
	actual := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(actual, strings.TrimSpace(expectedHex)) {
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
		Stage:   "disconnecting",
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

	// Always disconnect VPN first so system proxy/TUN are cleanly restored before downloading and replacing exe.
	app.setUpdateProgress(updateProgress{Active: true, Version: version, Stage: "disconnecting", Percent: 2})
	app.mu.Lock()
	if app.connectCancel != nil {
		app.connectCancel()
		app.connectCancel = nil
	}
	if app.core != nil {
		app.core.stop()
		app.core = nil
	}
	app.setConnStatus("disconnected", "")
	app.mu.Unlock()
	_ = recoverSystemProxy(app.dir)

	reqCtx, cancel := context.WithTimeout(ctx, 180*time.Second)
	defer cancel()
	updateClient := &http.Client{
		Timeout: 180 * time.Second,
		CheckRedirect: func(next *http.Request, via []*http.Request) error {
			if len(via) >= 5 {
				return fmt.Errorf("слишком много перенаправлений")
			}
			if next.URL.Scheme != "https" || isForbiddenFetchHost(next.URL.Hostname()) {
				return fmt.Errorf("недопустимый источник обновления")
			}
			return nil
		},
	}

	// Integrity check against corruption/truncation when SHA256SUMS.txt is published in the release.
	app.setUpdateProgress(updateProgress{Active: true, Version: version, Stage: "downloading", Percent: 5})
	expectedSHA256 := ""
	if sha256URL != "" {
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
		digest, ok := parseSHA256Sums(string(sumBody), "Rift.exe")
		if !ok {
			return fmt.Errorf("в SHA256SUMS.txt не найдена контрольная сумма для Rift.exe")
		}
		expectedSHA256 = digest
	}

	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, downloadURL, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "Rift/"+appVersion)
	resp, err := updateClient.Do(req)
	if err != nil {
		return fmt.Errorf("ошибка скачивания обновления: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("сервер вернул HTTP %d", resp.StatusCode)
	}
	out, err := os.OpenFile(stagedPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0755)
	if err != nil {
		return fmt.Errorf("нет прав на запись рядом с Rift.exe: %w", err)
	}
	pr := &progressReader{
		r:     io.LimitReader(resp.Body, 64<<20),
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
	if copyErr != nil || closeErr != nil || (resp.ContentLength > 0 && pr.read != resp.ContentLength) {
		_ = os.Remove(stagedPath)
		return fmt.Errorf("файл обновления повреждён или не скачан полностью")
	}
	app.setUpdateProgress(updateProgress{
		Active:     true,
		Version:    version,
		Stage:      "verifying",
		Downloaded: pr.read,
		Total:      pr.total,
		Percent:    94,
	})
	if err := verifyUpdateFile(stagedPath, expectedSHA256, 1024*1024); err != nil {
		_ = os.Remove(stagedPath)
		return err
	}

	app.setUpdateProgress(updateProgress{
		Active:     true,
		Version:    version,
		Stage:      "installing",
		Downloaded: pr.read,
		Total:      pr.total,
		Percent:    100,
	})

	// Launch staged binary directly via CreateProcessW (no .bat, no cmd.exe, no shell quoting)
	cmd := exec.Command(stagedPath,
		"-finish-update-pid", strconv.Itoa(os.Getpid()),
		"-finish-update-target", exePath,
	)
	prepareCore(cmd)
	if err := cmd.Start(); err != nil {
		_ = os.Remove(stagedPath)
		return err
	}
	_ = cmd.Process.Release()

	time.AfterFunc(300*time.Millisecond, func() {
		if activeNativeUI != nil {
			activeNativeUI.terminate()
		}
		select {
		case app.closing <- struct{}{}:
		default:
		}
	})
	return nil
}

func finishWindowsUpdate(parentPID int, targetExe string) error {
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
	raw, err := os.ReadFile(absSelf)
	if err != nil {
		return err
	}
	newPath := absTarget + ".new"
	bakPath := absTarget + ".bak"
	_ = os.Remove(newPath)
	nf, err := os.OpenFile(newPath, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0755)
	if err != nil {
		return err
	}
	if _, err := nf.Write(raw); err != nil {
		_ = nf.Close()
		_ = os.Remove(newPath)
		return err
	}
	if err := nf.Sync(); err != nil {
		_ = nf.Close()
		_ = os.Remove(newPath)
		return err
	}
	if err := nf.Close(); err != nil {
		_ = os.Remove(newPath)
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
		// Rollback original binary immediately.
		_ = os.Rename(bakPath, absTarget)
		_ = os.Remove(newPath)
		return err
	}
	// Let the exiting process finish releasing its WebView2 user-data lock before relaunching GUI.
	time.Sleep(500 * time.Millisecond)
	relaunch := exec.Command(absTarget, "-cleanup-update", absSelf)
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

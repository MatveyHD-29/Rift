//go:build windows && standalone

package main

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	_ "embed"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

//go:embed bundledata/runtime.zip
var windowsBundle []byte

// installBundle provisions embedded runtime files, verifying SHA-256 of runtime binaries.
// When running elevated (TUN mode), runtime binaries are placed in an Admin-ACL-protected
// %ProgramData%\Rift\runtime-<hash> directory so Medium-Integrity processes cannot tamper with them.
func installBundle(dir string) (string, error) {
	checksum := sha256.Sum256(windowsBundle)
	runtimeBase := dir
	elevated := isAdmin()
	if elevated {
		progData := os.Getenv("ProgramData")
		if progData == "" {
			progData = `C:\ProgramData`
		}
		runtimeBase = filepath.Join(progData, "Rift")
	}
	runtimeDir := filepath.Join(runtimeBase, fmt.Sprintf("runtime-%x", checksum[:8]))
	if elevated {
		if err := os.MkdirAll(runtimeDir, 0700); err != nil {
			return "", err
		}
		if err := hardenRuntimeACL(runtimeDir); err != nil {
			return "", err
		}
	}
	reader, err := zip.NewReader(bytes.NewReader(windowsBundle), int64(len(windowsBundle)))
	if err != nil {
		return "", err
	}
	for _, entry := range reader.File {
		name := entry.Name
		targetDir := runtimeDir
		verifyHash := true
		switch {
		case name == "state.json":
			targetDir = dir
			verifyHash = false
		case strings.HasPrefix(name, "rule-cache/"):
			targetDir = filepath.Join(dir, "rule-cache")
			name = strings.TrimPrefix(name, "rule-cache/")
			verifyHash = false
		}
		if name == "" || filepath.Base(name) != name || filepath.VolumeName(name) != "" ||
			strings.ContainsAny(name, `:/\`) || !entry.Mode().IsRegular() {
			return "", fmt.Errorf("некорректный файл в комплекте Rift")
		}
		if err := unpackAsset(targetDir, name, entry, verifyHash); err != nil {
			return "", err
		}
	}
	cleanupOldRuntimes(runtimeBase, filepath.Base(runtimeDir))
	return filepath.Join(runtimeDir, "sing-box.exe"), nil
}

func hardenRuntimeACL(dir string) error {
	// Grant SYSTEM & Administrators Full Control, Users Read & Execute only (SIDs are locale-independent).
	cmd := exec.Command("icacls.exe", dir,
		"/inheritance:r",
		"/grant:r", "*S-1-5-18:(OI)(CI)F",
		"/grant:r", "*S-1-5-32-544:(OI)(CI)F",
		"/grant:r", "*S-1-5-32-545:(OI)(CI)RX",
	)
	prepareCore(cmd)
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("не удалось защитить права каталога ядра: %v (%s)", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func sha256File(path string) ([32]byte, error) {
	f, err := os.Open(path)
	if err != nil {
		return [32]byte{}, err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return [32]byte{}, err
	}
	var sum [32]byte
	copy(sum[:], h.Sum(nil))
	return sum, nil
}

func sha256ZipEntry(entry *zip.File) ([32]byte, error) {
	r, err := entry.Open()
	if err != nil {
		return [32]byte{}, err
	}
	defer r.Close()
	h := sha256.New()
	if _, err := io.Copy(h, r); err != nil {
		return [32]byte{}, err
	}
	var sum [32]byte
	copy(sum[:], h.Sum(nil))
	return sum, nil
}

func cleanupOldRuntimes(dir, keepName string) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	for _, entry := range entries {
		if !entry.IsDir() {
			continue
		}
		name := entry.Name()
		if strings.HasPrefix(name, "runtime-") && name != keepName {
			_ = os.RemoveAll(filepath.Join(dir, name))
		}
	}
}

func unpackAsset(dir, name string, entry *zip.File, verifyHash bool) error {
	path := filepath.Join(dir, name)
	if !verifyHash {
		if _, err := os.Stat(path); err == nil {
			return nil
		} else if !errors.Is(err, os.ErrNotExist) {
			return err
		}
	} else {
		expected, err := sha256ZipEntry(entry)
		if err != nil {
			return err
		}
		if info, err := os.Stat(path); err == nil && info.Mode().IsRegular() && info.Size() == int64(entry.UncompressedSize64) {
			if actual, hashErr := sha256File(path); hashErr == nil && actual == expected {
				return nil
			}
		}
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		return err
	}
	input, err := entry.Open()
	if err != nil {
		return err
	}
	defer input.Close()
	output, err := os.CreateTemp(dir, "unpack-*.tmp")
	if err != nil {
		return err
	}
	defer os.Remove(output.Name())
	_, copyErr := io.Copy(output, input)
	if err := errors.Join(copyErr, output.Close()); err != nil {
		return err
	}
	return os.Rename(output.Name(), path)
}

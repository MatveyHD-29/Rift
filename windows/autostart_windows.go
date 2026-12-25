//go:build windows

package main

import (
	"bytes"
	"encoding/binary"
	"encoding/xml"
	"fmt"
	"log"
	"os"
	"os/exec"
	"os/user"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"unicode/utf16"
	"unsafe"
)

const (
	autoStartKeyPath   = `Software\Microsoft\Windows\CurrentVersion\Run`
	autoStartValueName = "Rift"
	autoStartTaskName  = "RiftAutoStart"
)

func openAutoStartKey(access uint32) (syscall.Handle, error) {
	path, _ := syscall.UTF16PtrFromString(autoStartKeyPath)
	var key syscall.Handle
	err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, access, &key)
	return key, err
}

func hasScheduledTaskByName(name string) bool {
	cmd := exec.Command("schtasks.exe", "/Query", "/TN", name)
	prepareCore(cmd)
	return cmd.Run() == nil
}

func hasScheduledTask() bool {
	return hasScheduledTaskByName(autoStartTaskName)
}

var (
	autoStartMu     sync.Mutex
	autoStartKnown  bool
	autoStartCached bool
)

func setAutoStartCache(enabled bool) {
	autoStartMu.Lock()
	autoStartCached = enabled
	autoStartKnown = true
	autoStartMu.Unlock()
}

func hasRunKey() bool {
	key, err := openAutoStartKey(syscall.KEY_QUERY_VALUE)
	if err != nil {
		return false
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	var typ uint32
	var size uint32
	err = syscall.RegQueryValueEx(key, field, nil, &typ, nil, &size)
	return err == nil && size > 2
}

func setRunKey(exePath string) error {
	key, err := openAutoStartKey(syscall.KEY_SET_VALUE)
	if err != nil {
		return err
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	val := fmt.Sprintf(`"%s" -minimized`, exePath)
	utf16Val, err := syscall.UTF16FromString(val)
	if err != nil {
		return err
	}
	r1, _, callErr := setProxyValue.Call(
		uintptr(key),
		uintptr(unsafe.Pointer(field)),
		0,
		syscall.REG_SZ,
		uintptr(unsafe.Pointer(&utf16Val[0])),
		uintptr(len(utf16Val)*2),
	)
	if r1 != 0 {
		return callErr
	}
	return nil
}

func getAutoStart() bool {
	autoStartMu.Lock()
	if autoStartKnown {
		val := autoStartCached
		autoStartMu.Unlock()
		return val
	}
	autoStartMu.Unlock()
	val := hasScheduledTask() || hasRunKey()
	setAutoStartCache(val)
	return val
}

func removeLegacyRunKey() {
	key, err := openAutoStartKey(syscall.KEY_SET_VALUE)
	if err != nil {
		return
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString(autoStartValueName)
	_, _, _ = deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
}

func xmlEscapeText(s string) string {
	var b bytes.Buffer
	_ = xml.EscapeText(&b, []byte(s))
	return b.String()
}

func currentWindowsUserID() string {
	// Prefer exact Windows SID (S-1-5-21-...) so Task Scheduler matches Microsoft Accounts and localized usernames reliably.
	if u, err := user.Current(); err == nil {
		if strings.HasPrefix(u.Uid, "S-1-") {
			return u.Uid
		}
		if u.Username != "" {
			return u.Username
		}
	}
	domain := os.Getenv("USERDOMAIN")
	name := os.Getenv("USERNAME")
	if domain != "" && name != "" {
		return domain + `\` + name
	}
	return name
}

func buildAutoStartTaskXML(exePath, workDir, userID string) []byte {
	userBlock := ""
	if userID != "" {
		userBlock = fmt.Sprintf("\n      <UserId>%s</UserId>", xmlEscapeText(userID))
	}
	xmlStr := fmt.Sprintf(`<?xml version="1.0" encoding="UTF-16"?>
<Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
  <Triggers>
    <LogonTrigger>
      <Enabled>true</Enabled>
      <Delay>PT5S</Delay>%s
    </LogonTrigger>
  </Triggers>
  <Principals>
    <Principal id="Author">%s
      <LogonType>InteractiveToken</LogonType>
      <RunLevel>HighestAvailable</RunLevel>
    </Principal>
  </Principals>
  <Settings>
    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
    <AllowHardTerminate>false</AllowHardTerminate>
    <StartWhenAvailable>true</StartWhenAvailable>
    <RunOnlyIfNetworkAvailable>false</RunOnlyIfNetworkAvailable>
    <AllowStartOnDemand>true</AllowStartOnDemand>
    <Enabled>true</Enabled>
    <Hidden>false</Hidden>
    <RunOnlyIfIdle>false</RunOnlyIfIdle>
    <WakeToRun>false</WakeToRun>
    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
    <Priority>7</Priority>
  </Settings>
  <Actions Context="Author">
    <Exec>
      <Command>"%s"</Command>
      <Arguments>-minimized</Arguments>
      <WorkingDirectory>%s</WorkingDirectory>
    </Exec>
  </Actions>
</Task>
`, userBlock, userBlock, xmlEscapeText(exePath), xmlEscapeText(workDir))

	encoded := utf16.Encode([]rune(xmlStr))
	buf := make([]byte, 2+len(encoded)*2)
	buf[0], buf[1] = 0xFF, 0xFE // UTF-16LE BOM
	for i, u := range encoded {
		binary.LittleEndian.PutUint16(buf[2+i*2:], u)
	}
	return buf
}

func setAutoStart(enabled bool) error {
	// Always remove legacy HKCU Run key so Windows never tries to launch a blocked/duplicate copy.
	removeLegacyRunKey()

	if !enabled {
		if !hasScheduledTask() {
			setAutoStartCache(false)
			return nil
		}
		if hasScheduledTaskByName(autoStartTaskName) {
			if isAdmin() {
				delCmd := exec.Command("schtasks.exe", "/Delete", "/TN", autoStartTaskName, "/F")
				prepareCore(delCmd)
				if out, err := delCmd.CombinedOutput(); err != nil {
					log.Printf("autostart: failed to delete scheduled task %s: %v (%s)", autoStartTaskName, err, strings.TrimSpace(string(out)))
					return fmt.Errorf("не удалось удалить задачу автозапуска: %w", err)
				}
			} else {
				exitCode, err := runElevated("schtasks.exe", fmt.Sprintf(`/Delete /TN "%s" /F`, autoStartTaskName), "", 0, true)
				if err != nil {
					log.Printf("autostart: elevated delete rejected/failed: %v", err)
					return fmt.Errorf("для отключения автозапуска требуются права администратора (подтвердите запрос UAC)")
				}
				if exitCode != 0 && hasScheduledTaskByName(autoStartTaskName) {
					log.Printf("autostart: elevated delete exited with code %d", exitCode)
					return fmt.Errorf("не удалось удалить задачу автозапуска (код %d)", exitCode)
				}
			}
		}
		setAutoStartCache(false)
		return nil
	}

	exe, err := os.Executable()
	if err != nil {
		return err
	}
	exe, err = filepath.Abs(exe)
	if err != nil {
		return err
	}
	workDir := filepath.Dir(exe)

	xmlFile, err := os.CreateTemp("", "rift-autostart-*.xml")
	if err != nil {
		log.Printf("autostart: failed to create temp XML: %v", err)
		return fmt.Errorf("не удалось подготовить задачу автозапуска: %w", err)
	}
	xmlPath := xmlFile.Name()
	defer os.Remove(xmlPath)
	if _, err := xmlFile.Write(buildAutoStartTaskXML(exe, workDir, currentWindowsUserID())); err != nil {
		_ = xmlFile.Close()
		log.Printf("autostart: failed to write temp XML: %v", err)
		return fmt.Errorf("не удалось записать задачу автозапуска: %w", err)
	}
	if err := xmlFile.Close(); err != nil {
		log.Printf("autostart: failed to close temp XML: %v", err)
		return fmt.Errorf("не удалось сохранить задачу автозапуска: %w", err)
	}

	if isAdmin() {
		createCmd := exec.Command("schtasks.exe", "/Create", "/F", "/TN", autoStartTaskName, "/XML", xmlPath)
		prepareCore(createCmd)
		if out, err := createCmd.CombinedOutput(); err != nil {
			log.Printf("autostart: schtasks create failed: %v (%s); falling back to HKCU Run", err, strings.TrimSpace(string(out)))
			if rkErr := setRunKey(exe); rkErr != nil {
				return fmt.Errorf("не удалось включить автозапуск: %w", rkErr)
			}
			setAutoStartCache(true)
			return nil
		}
	} else {
		args := fmt.Sprintf(`/Create /F /TN "%s" /XML "%s"`, autoStartTaskName, xmlPath)
		exitCode, err := runElevated("schtasks.exe", args, workDir, 0, true)
		if err != nil || exitCode != 0 || !hasScheduledTaskByName(autoStartTaskName) {
			log.Printf("autostart: elevated schtasks unavailable (err=%v code=%d); using HKCU Run fallback", err, exitCode)
			if rkErr := setRunKey(exe); rkErr != nil {
				return fmt.Errorf("не удалось включить автозапуск: %w", rkErr)
			}
			setAutoStartCache(true)
			return nil
		}
	}

	if !hasScheduledTaskByName(autoStartTaskName) {
		if rkErr := setRunKey(exe); rkErr != nil {
			return fmt.Errorf("задача автозапуска не появилась в планировщике Windows")
		}
	}
	setAutoStartCache(true)
	return nil
}

func createDesktopShortcut() error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	exe, err = filepath.Abs(exe)
	if err != nil {
		return err
	}
	workDir := filepath.Dir(exe)
	esc := func(s string) string { return strings.ReplaceAll(s, "'", "''") }
	ps := fmt.Sprintf(
		"$ws = New-Object -ComObject WScript.Shell; "+
			"$desk = [Environment]::GetFolderPath('Desktop'); "+
			"$lnk = $ws.CreateShortcut((Join-Path $desk 'Rift.lnk')); "+
			"$lnk.TargetPath = '%s'; "+
			"$lnk.WorkingDirectory = '%s'; "+
			"$lnk.IconLocation = '%s,0'; "+
			"$lnk.Description = 'Rift'; "+
			"$lnk.Save()",
		esc(exe), esc(workDir), esc(exe),
	)
	cmd := exec.Command("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", ps)
	prepareCore(cmd)
	return cmd.Run()
}

package main

import (
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"unsafe"
)

var setProxyValue = syscall.NewLazyDLL("advapi32.dll").NewProc("RegSetValueExW")
var deleteProxyValue = syscall.NewLazyDLL("advapi32.dll").NewProc("RegDeleteValueW")
var refreshProxy = syscall.NewLazyDLL("wininet.dll").NewProc("InternetSetOptionW")

type proxyValue struct {
	Kind uint32
	Data []byte
}

type proxyLease struct {
	Endpoint   string
	Server     proxyValue
	Enabled    proxyValue
	Override   proxyValue
	AutoConfig proxyValue
}

type proxyRegStore interface {
	read(name string) (proxyValue, error)
	write(name string, value proxyValue) error
	setRunOnce(enabled bool)
	notifyChange()
}

type winProxyRegStore struct {
	key syscall.Handle
	dir string
}

func (s *winProxyRegStore) read(name string) (proxyValue, error) {
	return readProxyValue(s.key, name)
}

func (s *winProxyRegStore) write(name string, value proxyValue) error {
	return writeProxyValue(s.key, name, value)
}

func (s *winProxyRegStore) setRunOnce(enabled bool) { setProxyRecoveryRunOnce(s.dir, enabled) }
func (s *winProxyRegStore) notifyChange()           { notifyProxyChange() }

func regStringValue(text string) proxyValue {
	chars, _ := syscall.UTF16FromString(text)
	data := make([]byte, len(chars)*2)
	for index, char := range chars {
		binary.LittleEndian.PutUint16(data[index*2:], char)
	}
	return proxyValue{syscall.REG_SZ, data}
}

const defaultProxyOverride = "localhost;127.*;10.*;172.16.*;172.17.*;172.18.*;172.19.*;172.20.*;172.21.*;172.22.*;172.23.*;172.24.*;172.25.*;172.26.*;172.27.*;172.28.*;172.29.*;172.30.*;172.31.*;169.254.*;192.168.*;<local>"

func proxySettings() (syscall.Handle, error) {
	path, _ := syscall.UTF16PtrFromString(`Software\Microsoft\Windows\CurrentVersion\Internet Settings`)
	var key syscall.Handle
	err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, syscall.KEY_QUERY_VALUE|syscall.KEY_SET_VALUE, &key)
	return key, err
}

func readProxyValue(key syscall.Handle, name string) (proxyValue, error) {
	field, _ := syscall.UTF16PtrFromString(name)
	var value proxyValue
	var size uint32
	if err := syscall.RegQueryValueEx(key, field, nil, &value.Kind, nil, &size); err != nil {
		if errors.Is(err, syscall.ERROR_FILE_NOT_FOUND) {
			return value, nil
		}
		return proxyValue{}, err
	}
	value.Data = make([]byte, size)
	err := syscall.RegQueryValueEx(key, field, nil, &value.Kind, unsafe.SliceData(value.Data), &size)
	return value, err
}

func writeProxyValue(key syscall.Handle, name string, value proxyValue) error {
	field, _ := syscall.UTF16PtrFromString(name)
	if value.Kind == 0 {
		code, _, _ := deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
		if code == 0 || code == uintptr(syscall.ERROR_FILE_NOT_FOUND) {
			return nil
		}
		return syscall.Errno(code)
	}
	code, _, _ := setProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)), 0,
		uintptr(value.Kind), uintptr(unsafe.Pointer(unsafe.SliceData(value.Data))), uintptr(len(value.Data)))
	if code != 0 {
		return syscall.Errno(code)
	}
	return nil
}

func (lease proxyLease) serverValue() proxyValue {
	return regStringValue(lease.Endpoint)
}

var proxyEnabled = proxyValue{syscall.REG_DWORD, []byte{1, 0, 0, 0}}

func activateSystemProxy(dir, endpoint string) (func(), error) {
	if err := recoverSystemProxy(dir); err != nil {
		return nil, err
	}
	key, err := proxySettings()
	if err != nil {
		return nil, err
	}
	defer syscall.RegCloseKey(key)
	store := &winProxyRegStore{key: key, dir: dir}
	if err := activateSystemProxyWithStore(dir, endpoint, store); err != nil {
		return nil, err
	}
	return func() {
		if err := recoverSystemProxy(dir); err != nil {
			log.Printf("не удалось восстановить параметры системного прокси: %v", err)
		}
	}, nil
}

func activateSystemProxyWithStore(dir, endpoint string, store proxyRegStore) error {
	server, serverErr := store.read("ProxyServer")
	enabled, enabledErr := store.read("ProxyEnable")
	override, overrideErr := store.read("ProxyOverride")
	pac, pacErr := store.read("AutoConfigURL")
	if err := errors.Join(serverErr, enabledErr, overrideErr, pacErr); err != nil {
		return err
	}
	if (enabled.Kind != 0 && (enabled.Kind != syscall.REG_DWORD || !bytes.Equal(enabled.Data, []byte{0, 0, 0, 0}))) ||
		len(bytes.Trim(pac.Data, "\x00")) != 0 {
		return fmt.Errorf("в Windows уже настроен прокси или сценарий PAC. Используйте TUN или локальный прокси")
	}
	lease := proxyLease{Endpoint: endpoint, Server: server, Enabled: enabled, Override: override, AutoConfig: pac}
	path := filepath.Join(dir, "system-proxy.json")
	raw, err := json.Marshal(lease)
	if err != nil {
		return err
	}
	if err := os.WriteFile(path, raw, 0600); err != nil {
		return err
	}
	rollback := func() {
		_ = recoverSystemProxyWithStore(dir, store)
	}
	if err := store.write("ProxyServer", lease.serverValue()); err != nil {
		rollback()
		return err
	}
	if err := store.write("ProxyOverride", regStringValue(defaultProxyOverride)); err != nil {
		rollback()
		return err
	}
	if err := store.write("ProxyEnable", proxyEnabled); err != nil {
		rollback()
		return err
	}
	store.setRunOnce(true)
	store.notifyChange()
	return nil
}

func recoverSystemProxy(dir string) error {
	path := filepath.Join(dir, "system-proxy.json")
	if _, err := os.Stat(path); errors.Is(err, os.ErrNotExist) {
		return nil
	}
	key, err := proxySettings()
	if err != nil {
		return err
	}
	defer syscall.RegCloseKey(key)
	return recoverSystemProxyWithStore(dir, &winProxyRegStore{key: key, dir: dir})
}

func recoverSystemProxyWithStore(dir string, store proxyRegStore) error {
	path := filepath.Join(dir, "system-proxy.json")
	raw, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	var lease proxyLease
	if err := json.Unmarshal(raw, &lease); err != nil {
		return err
	}
	if !strings.HasPrefix(lease.Endpoint, "127.0.0.1:") {
		return fmt.Errorf("некорректная запись о системном прокси")
	}
	current, err := store.read("ProxyServer")
	if err != nil {
		return err
	}
	owned := lease.serverValue()
	if current.Kind == owned.Kind && bytes.Equal(current.Data, owned.Data) {
		if err := store.write("ProxyEnable", lease.Enabled); err != nil {
			return err
		}
		if err := store.write("ProxyServer", lease.Server); err != nil {
			return err
		}
		if err := store.write("ProxyOverride", lease.Override); err != nil {
			return err
		}
		if err := store.write("AutoConfigURL", lease.AutoConfig); err != nil {
			return err
		}
		store.notifyChange()
	}
	store.setRunOnce(false)
	return os.Remove(path)
}

func setProxyRecoveryRunOnce(dir string, enabled bool) {
	path, _ := syscall.UTF16PtrFromString(`Software\Microsoft\Windows\CurrentVersion\RunOnce`)
	var key syscall.Handle
	if err := syscall.RegOpenKeyEx(syscall.HKEY_CURRENT_USER, path, 0, syscall.KEY_SET_VALUE, &key); err != nil {
		return
	}
	defer syscall.RegCloseKey(key)
	field, _ := syscall.UTF16PtrFromString("RiftProxyRecover")
	if !enabled {
		_, _, _ = deleteProxyValue.Call(uintptr(key), uintptr(unsafe.Pointer(field)))
		return
	}
	exe, err := os.Executable()
	if err != nil {
		return
	}
	cmdStr := `"` + exe + `" -recover-proxy`
	if dir != "" {
		cmdStr += ` -data "` + dir + `"`
	}
	val := regStringValue(cmdStr)
	_, _, _ = setProxyValue.Call(
		uintptr(key),
		uintptr(unsafe.Pointer(field)),
		0,
		uintptr(val.Kind),
		uintptr(unsafe.Pointer(&val.Data[0])),
		uintptr(len(val.Data)),
	)
}

func notifyProxyChange() {
	const settingsChanged, refresh = 39, 37
	refreshProxy.Call(0, settingsChanged, 0, 0)
	refreshProxy.Call(0, refresh, 0, 0)
}

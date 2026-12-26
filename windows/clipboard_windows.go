//go:build windows

package main

import (
	"strings"
	"syscall"
	"unicode/utf16"
	"unsafe"
)

var (
	clipKernel32         = syscall.NewLazyDLL("kernel32.dll")
	openClipboardProc    = user32.NewProc("OpenClipboard")
	closeClipboardProc   = user32.NewProc("CloseClipboard")
	getClipboardDataProc = user32.NewProc("GetClipboardData")
	globalLockProc       = clipKernel32.NewProc("GlobalLock")
	globalUnlockProc     = clipKernel32.NewProc("GlobalUnlock")
)

const cfUnicodeText = 13

func readClipboardText() string {
	r, _, _ := openClipboardProc.Call(0)
	if r == 0 {
		return ""
	}
	defer closeClipboardProc.Call()
	h, _, _ := getClipboardDataProc.Call(cfUnicodeText)
	if h == 0 {
		return ""
	}
	ptr, _, _ := globalLockProc.Call(h)
	if ptr == 0 {
		return ""
	}
	defer globalUnlockProc.Call(h)

	// Read UTF-16 null-terminated string safely up to 256K uint16 (~512 KB)
	const maxChars = 262144
	buf := make([]uint16, 0, 256)
	for i := 0; i < maxChars; i++ {
		ch := *(*uint16)(unsafe.Pointer(ptr + uintptr(i)*2))
		if ch == 0 {
			break
		}
		buf = append(buf, ch)
	}
	return strings.TrimSpace(string(utf16.Decode(buf)))
}

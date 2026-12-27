//go:build windows

package main

import (
	"runtime"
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
	lstrlenWProc         = clipKernel32.NewProc("lstrlenW")
	rtlMoveMemoryProc    = clipKernel32.NewProc("RtlMoveMemory")
)

const cfUnicodeText = 13

func readClipboardText() string {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()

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

	// Read UTF-16 null-terminated string safely up to 256K uint16 (~512 KB) without uintptr->unsafe.Pointer
	const maxChars = 262144
	n, _, _ := lstrlenWProc.Call(ptr)
	if n == 0 {
		return ""
	}
	if n > maxChars {
		n = maxChars
	}
	buf := make([]uint16, n)
	rtlMoveMemoryProc.Call(uintptr(unsafe.Pointer(&buf[0])), ptr, n*2)
	return strings.TrimSpace(string(utf16.Decode(buf)))
}

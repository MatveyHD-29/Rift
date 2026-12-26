//go:build !windows

package main

func readClipboardText() string {
	return ""
}

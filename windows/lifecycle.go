package main

import (
	"context"
	"slices"
	"strings"
	"time"
)

func (app *application) startConnectAsync() {
	app.stopProbeEngine()
	app.mu.Lock()
	if app.connectCancel != nil {
		app.connectCancel()
		app.connectCancel = nil
	}
	app.connEpoch++
	epoch := app.connEpoch
	old := app.core
	app.core = nil
	cfgState := cloneState(app.state)
	port := app.proxyPort
	connCtx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	app.connectCancel = cancel
	app.setConnStatus("connecting", "")
	app.mu.Unlock()

	go func() {
		app.reloadMu.Lock()
		defer app.reloadMu.Unlock()
		defer cancel()

		if old != nil {
			old.stop()
		}
		app.mu.Lock()
		stale := epoch != app.connEpoch || connCtx.Err() != nil
		app.mu.Unlock()
		if stale {
			return
		}
		e, err := app.startEngine(connCtx, cfgState, port)
		app.mu.Lock()
		if epoch != app.connEpoch || connCtx.Err() == context.Canceled {
			app.mu.Unlock()
			if e != nil {
				e.stop()
			}
			return
		}
		app.connectCancel = nil
		if err != nil {
			app.setConnStatus("error", err.Error())
			app.mu.Unlock()
			return
		}
		app.core, app.proxyPort = e, e.port
		app.setConnStatus("connected", "")
		app.mu.Unlock()

		app.watchEngine(e)
	}()
}

func (app *application) watchEngine(eng *engine) {
	go func() {
		<-eng.done
		app.mu.Lock()
		if app.core == eng {
			app.core = nil
			if app.connStatus != "disconnected" {
				app.setConnStatus("error", "Ядро неожиданно остановилось")
			}
		}
		app.mu.Unlock()
	}()
	// Lightweight stale-tunnel watchdog: only probes when no traffic has arrived for 60s,
	// avoiding false-positive reconnects while active connections are healthy.
	go func() {
		ticker := time.NewTicker(60 * time.Second)
		defer ticker.Stop()
		consecutiveFails := 0
		lastDown := eng.downTotal.Load()
		var lastReload time.Time
		for {
			select {
			case <-eng.done:
				return
			case <-ticker.C:
				app.mu.Lock()
				stillActive := app.core == eng && app.connStatus == "connected"
				app.mu.Unlock()
				if !stillActive {
					return
				}
				curDown := eng.downTotal.Load()
				if curDown > lastDown {
					lastDown = curDown
					consecutiveFails = 0
					continue
				}
				probeCtx, cancel := context.WithTimeout(context.Background(), 9*time.Second)
				_, err := eng.testProxyDelay(probeCtx, "proxy", 8000)
				cancel()
				if err == nil {
					consecutiveFails = 0
					continue
				}
				consecutiveFails++
				if consecutiveFails >= 3 && time.Since(lastReload) >= 120*time.Second {
					consecutiveFails = 0
					lastReload = time.Now()
					reloadCtx, rCancel := context.WithTimeout(context.Background(), 20*time.Second)
					_ = app.reloadIfRunning(reloadCtx)
					rCancel()
					return
				}
			}
		}
	}()
}

func (app *application) reloadIfRunning(ctx context.Context) error {
	app.reloadMu.Lock()
	defer app.reloadMu.Unlock()

	app.mu.Lock()
	if app.core == nil || !app.core.running() {
		app.mu.Unlock()
		return nil
	}
	epoch := app.connEpoch
	oldCore := app.core
	oldRecorder := oldCore.recorder
	snap := cloneState(app.state)
	port := app.proxyPort
	app.core = nil
	app.mu.Unlock()

	oldCore.stop()
	e, err := app.startEngine(ctx, snap, port)
	if err != nil {
		app.mu.Lock()
		if epoch == app.connEpoch {
			app.setConnStatus("error", err.Error())
		}
		app.mu.Unlock()
		return err
	}
	if oldRecorder != nil {
		e.recorder = oldRecorder
		if oldRecorder.isEnabled() {
			e.setDomainRecording(true)
		}
	}
	app.mu.Lock()
	if epoch != app.connEpoch {
		app.mu.Unlock()
		e.stop()
		return nil
	}
	app.core, app.proxyPort = e, e.port
	app.setConnStatus("connected", "")
	app.mu.Unlock()
	app.watchEngine(e)
	return nil
}

func (app *application) selectProfile() {
	if slices.IndexFunc(app.state.Profiles, func(p profile) bool { return p.ID == app.state.ActiveProfile }) >= 0 {
		return
	}
	app.state.ActiveProfile = ""
	if len(app.state.Profiles) > 0 {
		app.state.ActiveProfile = app.state.Profiles[0].ID
	}
}

func (app *application) renamePolicyReferences(oldName, newName string) {
	for i := range app.state.Routing.Groups {
		if strings.EqualFold(app.state.Routing.Groups[i].Policy, oldName) {
			app.state.Routing.Groups[i].Policy = newName
		}
	}
}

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
	old := app.core
	app.core = nil
	cfgState := app.state
	connCtx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	app.connectCancel = cancel
	app.setConnStatus("connecting", "")
	app.mu.Unlock()

	go func() {
		if old != nil {
			old.stop()
		}
		e, err := app.startEngine(connCtx, cfgState)
		app.mu.Lock()
		if connCtx.Err() == context.Canceled {
			app.mu.Unlock()
			cancel()
			if e != nil {
				e.stop()
			}
			return
		}
		app.connectCancel = nil
		if err != nil {
			app.setConnStatus("error", err.Error())
			app.mu.Unlock()
			cancel()
			return
		}
		app.core, app.proxyPort = e, e.port
		app.setConnStatus("connected", "")
		app.mu.Unlock()
		cancel()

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
}

func (app *application) reloadIfRunning(ctx context.Context) error {
	app.reloadMu.Lock()
	defer app.reloadMu.Unlock()

	app.mu.Lock()
	if app.core == nil || !app.core.running() {
		app.mu.Unlock()
		return nil
	}
	oldCore := app.core
	oldRecorder := oldCore.recorder
	snap := app.state
	if len(app.state.Profiles) > 0 {
		snap.Profiles = make([]profile, len(app.state.Profiles))
		for i, p := range app.state.Profiles {
			p.Outbound = clone(p.Outbound)
			snap.Profiles[i] = p
		}
	}
	if len(app.state.Routing.Groups) > 0 {
		snap.Routing.Groups = make([]ruleGroup, len(app.state.Routing.Groups))
		for i, g := range app.state.Routing.Groups {
			g.Rules = slices.Clone(g.Rules)
			snap.Routing.Groups[i] = g
		}
	}
	app.core = nil
	app.mu.Unlock()

	oldCore.stop()
	e, err := app.startEngine(ctx, snap)
	if err != nil {
		app.mu.Lock()
		app.setConnStatus("error", err.Error())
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

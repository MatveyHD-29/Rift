package main

import (
	"context"
	"fmt"
	"slices"
	"strings"
	"time"
)

func (app *application) ensureActiveConfig() (*document, error) {
	index := slices.IndexFunc(app.state.Documents, func(d document) bool { return d.Name == app.state.ActiveDoc })
	if index < 0 {
		if err := app.putDocument(document{Name: "local.conf", Text: "[Rule]\nFINAL,PROXY\n", Enabled: true}); err != nil {
			return nil, err
		}
		index = len(app.state.Documents) - 1
	}
	return &app.state.Documents[index], nil
}

func (app *application) startConnectAsync() {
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
	if app.core == nil || !app.core.running() {
		return nil
	}
	oldRecorder := app.core.recorder
	app.core.stop()
	app.core = nil
	e, err := app.startEngine(ctx, app.state)
	if err != nil {
		app.setConnStatus("error", err.Error())
		return err
	}
	if oldRecorder != nil {
		e.recorder = oldRecorder
		if oldRecorder.isEnabled() {
			e.setDomainRecording(true)
		}
	}
	app.core, app.proxyPort = e, e.port
	app.setConnStatus("connected", "")
	app.watchEngine(e)
	return nil
}

func (app *application) addDocument(doc document) error {
	for _, files := range [][]document{app.state.Documents, app.state.Modules} {
		if slices.ContainsFunc(files, func(file document) bool { return strings.EqualFold(file.Name, doc.Name) }) {
			return fmt.Errorf("файл с таким именем уже есть")
		}
	}
	previous := app.state
	if err := app.putDocument(doc); err != nil {
		return err
	}
	if err := app.save(); err != nil {
		app.state = previous
		return err
	}
	return nil
}

func insertInSection(text, section, entry string) string {
	lines := strings.Split(text, "\n")
	ending := "\n"
	if strings.Contains(text, "\r\n") {
		ending = "\r\n"
	}
	header := "[" + section + "]"
	for index, line := range lines {
		if strings.EqualFold(strings.TrimSpace(strings.TrimPrefix(line, "\uFEFF")), header) {
			lines[index] = strings.TrimSuffix(line, "\r") + strings.TrimSuffix(ending, "\n")
			if index == len(lines)-1 {
				lines = append(lines, "")
			}
			return strings.Join(slices.Insert(lines, index+1, entry+strings.TrimSuffix(ending, "\n")), "\n")
		}
	}
	return strings.TrimRight(text, "\r\n") + ending + ending + header + ending + entry + ending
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
	for i := range app.state.Documents {
		doc := &app.state.Documents[i]
		parsed := parseRuleGroups(doc.Text)
		for _, g := range parsed.Groups {
			if !g.Implicit && strings.EqualFold(g.Policy, oldName) {
				g.Policy = newName
				if updated, err := upsertRuleGroupText(doc.Text, g.Name, g); err == nil {
					doc.Text = updated
				}
			}
		}
	}
}



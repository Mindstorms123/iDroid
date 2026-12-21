// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"bytes"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/blacktop/go-plist"
)

func readDict(t *testing.T, path string) map[string]any {
	t.Helper()
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	doc := map[string]any{}
	if _, err := plist.Unmarshal(raw, &doc); err != nil {
		t.Fatal(err)
	}
	return doc
}

func writeUserSettingsTestPlist(t *testing.T, root string, doc map[string]any) string {
	t.Helper()
	path := filepath.Join(root, userSettingsPlist)
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	raw, err := plist.MarshalIndent(doc, plist.XMLFormat, "\t")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

func readUserSettingsTestPlist(t *testing.T, path string) (map[string]any, int, os.FileMode) {
	t.Helper()
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	st, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	doc := map[string]any{}
	format, err := plist.Unmarshal(raw, &doc)
	if err != nil {
		t.Fatal(err)
	}
	return doc, format, st.Mode().Perm()
}

func autoUpdatesEntry(t *testing.T, doc map[string]any) (map[string]any, bool) {
	t.Helper()
	rb, _ := doc["restrictedBool"].(map[string]any)
	entry, ok := rb["allowAutomaticAppUpdates"].(map[string]any)
	return entry, ok
}

func TestApplyLocale(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	global := filepath.Join(prefs, ".GlobalPreferences.plist")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(global, map[string]any{"Other": "kept"}); err != nil {
		t.Fatal(err)
	}
	want := localeSettings{Locale: "en_US", Languages: []string{"en-US", "de-DE"}, Hour24: "yes", Dark: "yes",
		TextSize: "UICTContentSizeCategoryXL", ReduceMotion: "yes", BoldText: "no",
		// Distinct Android locales (e.g. de-DE and de-DE-u-nu-latn) can request the same keyboard.
		Keyboards: []string{"en_US", "de_DE", "de_DE"}}
	if err := applyLocale(root, want); err != nil {
		t.Fatal(err)
	}
	doc := readDict(t, global)
	langs, _ := doc["AppleLanguages"].([]any)
	if doc["Other"] != "kept" || doc["AppleLocale"] != "en_US" || len(langs) != 2 || langs[1] != "de-DE" ||
		doc["AppleICUForce24HourTime"] != true || doc["AppleICUForce12HourTime"] != false {
		t.Fatalf("global preferences %#v", doc)
	}
	style := readDict(t, filepath.Join(prefs, "com.apple.uikitservices.userInterfaceStyleMode.plist"))
	if v, ok := style["UserInterfaceStyleMode"].(uint64); !ok || v != 2 {
		t.Fatalf("style %#v", style)
	}
	if kbs, _ := readDict(t, global)["AppleKeyboards"].([]any); len(kbs) != 3 || kbs[0] != "en_US" || kbs[1] != "emoji@sw=Emoji" || kbs[2] != "de_DE" {
		t.Fatalf("keyboards %#v", kbs)
	}
	if ui := readDict(t, filepath.Join(prefs, "com.apple.UIKit.plist")); ui["UIPreferredContentSizeCategoryName"] != "UICTContentSizeCategoryXL" {
		t.Fatalf("text size %#v", ui)
	}
	if ax := readDict(t, filepath.Join(prefs, "com.apple.Accessibility.plist")); ax["ReduceMotionEnabled"] != true ||
		ax["EnhancedTextLegibilityEnabled"] != false {
		t.Fatalf("accessibility %#v", ax)
	}

	// A change made in iOS stays while Android's settings are the same.
	if err := writePlist(global, map[string]any{"AppleLocale": "fr_FR"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, want); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, global); doc["AppleLocale"] != "fr_FR" {
		t.Fatalf("iOS's choice overwritten: %#v", doc)
	}
	// Android's change is written.
	want.Locale = "de_DE"
	if err := applyLocale(root, want); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, global); doc["AppleLocale"] != "de_DE" {
		t.Fatalf("Android's change not written: %#v", doc)
	}
}

func TestApplyLocaleRejects(t *testing.T) {
	for _, s := range []localeSettings{{Locale: "en US"},
		{Languages: []string{"en-US", "x;y"}}, {Hour24: "maybe"}, {Dark: "sometimes"}, {Hour24: "auto"}, {TextSize: "huge"}, {BoldText: "1"}, {Keyboards: []string{"de-DE"}}} {
		if err := applyLocale(t.TempDir(), s); err == nil {
			t.Errorf("%#v accepted", s)
		}
	}
}

// A run that names only some settings keeps the others' stamp: a choice made in iOS
// afterwards stays when the next run names them again with Android's unchanged values.
func TestApplyLocalePartialKeepsStamp(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	style := filepath.Join(prefs, "com.apple.uikitservices.userInterfaceStyleMode.plist")
	if err := applyLocale(root, localeSettings{Dark: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(style, map[string]any{"UserInterfaceStyleMode": 1}); err != nil { // light, chosen in iOS
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Locale: "de_DE"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Locale: "de_DE", Dark: "yes"}); err != nil {
		t.Fatal(err)
	}
	if v, ok := readDict(t, style)["UserInterfaceStyleMode"].(uint64); !ok || v != 1 {
		t.Fatalf("iOS's appearance overwritten: %#v", v)
	}
}

// Android's appearance on a schedule is iOS's Automatic: written once, over a fixed light or
// dark, and an Automatic iOS already has (with its own schedule) is kept.
func TestApplyLocaleDarkAuto(t *testing.T) {
	mode := func(t *testing.T, style string) uint64 {
		t.Helper()
		v, _ := readDict(t, style)["UserInterfaceStyleMode"].(uint64)
		return v
	}
	root := t.TempDir()
	style := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.uikitservices.userInterfaceStyleMode.plist")
	if err := applyLocale(root, localeSettings{Dark: "auto"}); err != nil {
		t.Fatal(err)
	}
	if v := mode(t, style); v != 100 {
		t.Fatalf("no preference: %d", v)
	}

	// Fixed dark from an earlier Android, Automatic chosen before it: Automatic again, as chosen.
	root = t.TempDir()
	style = filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.uikitservices.userInterfaceStyleMode.plist")
	if err := applyLocale(root, localeSettings{Dark: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(style, map[string]any{"UserInterfaceStyleMode": 2, "MostRecentAutomaticMode": 102}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Dark: "auto"}); err != nil {
		t.Fatal(err)
	}
	if v := mode(t, style); v != 102 {
		t.Fatalf("over fixed dark: %d", v)
	}
	// Written once: light chosen in iOS afterwards stays while Android stays on its schedule.
	if err := writePlist(style, map[string]any{"UserInterfaceStyleMode": 1, "MostRecentAutomaticMode": 102}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Dark: "auto"}); err != nil {
		t.Fatal(err)
	}
	if v := mode(t, style); v != 1 {
		t.Fatalf("iOS's light overwritten: %d", v)
	}

	// An Automatic already in iOS is left as it is.
	root = t.TempDir()
	style = filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.uikitservices.userInterfaceStyleMode.plist")
	if err := applyLocale(root, localeSettings{Dark: "no"}); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(style, map[string]any{"UserInterfaceStyleMode": 101, "MostRecentAutomaticMode": 100}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Dark: "auto"}); err != nil {
		t.Fatal(err)
	}
	if v := mode(t, style); v != 101 {
		t.Fatalf("iOS's Automatic overwritten: %d", v)
	}
}

// A preference file that cannot be read as a dictionary is left as it is.
func TestApplyLocaleUndecodableKept(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	global := filepath.Join(prefs, ".GlobalPreferences.plist")
	bad := []byte("bplist00 not really")
	if err := os.WriteFile(global, bad, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Locale: "en_US"}); err == nil {
		t.Error("an undecodable file was taken")
	}
	if raw, _ := os.ReadFile(global); string(raw) != string(bad) {
		t.Errorf("file changed: %q", raw)
	}
}

func TestApplyReduceTransparency(t *testing.T) {
	root := t.TempDir()
	ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
	apply := func(v string) {
		t.Helper()
		if err := applyLocale(root, localeSettings{ReduceTransparency: v}); err != nil {
			t.Fatal(err)
		}
	}
	// A first boot on the GPU leaves iOS's own choice alone.
	if err := os.MkdirAll(filepath.Dir(ax), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(ax, map[string]any{"EnhancedBackgroundContrastEnabled": true}); err != nil {
		t.Fatal(err)
	}
	apply("no")
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("iOS's choice overwritten: %#v", doc)
	}
	// On the CPU it is turned on, once: turned off in iOS, it stays off.
	if err := writePlist(ax, map[string]any{}); err != nil {
		t.Fatal(err)
	}
	apply("yes")
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("not turned on: %#v", doc)
	}
	if err := writePlist(ax, map[string]any{"EnhancedBackgroundContrastEnabled": false}); err != nil {
		t.Fatal(err)
	}
	apply("yes")
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != false {
		t.Fatalf("iOS's choice overwritten: %#v", doc)
	}
	// Back on the GPU, what the CPU turned on is undone.
	if err := writePlist(ax, map[string]any{"EnhancedBackgroundContrastEnabled": true}); err != nil {
		t.Fatal(err)
	}
	apply("no")
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != false {
		t.Fatalf("not undone: %#v", doc)
	}
}

func TestApplyPerformanceModeLifecycle(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               false,
		"EnhancedBackgroundContrastEnabled": false,
		"UnrelatedAX":                       "kept",
	}); err != nil {
		t.Fatal(err)
	}
	us := writeUserSettingsTestPlist(t, root, map[string]any{
		"restrictedBool": map[string]any{
			"allowAutomaticAppDownloads": map[string]any{"value": true},
		},
		"intersection": map[string]any{"kept": true},
	})

	// ON -> OFF -> ON cycle.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	usDoc, format, mode := readUserSettingsTestPlist(t, us)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true || axDoc["UnrelatedAX"] != "kept" {
		t.Fatalf("performance mode ON ax=%#v", axDoc)
	}
	entry, ok := autoUpdatesEntry(t, usDoc)
	if !ok || entry["ask"] != false || entry["value"] != false || format != plist.XMLFormat || mode != 0o600 {
		t.Fatalf("performance mode ON us=%#v format=%d mode=%o", usDoc, format, mode)
	}

	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	usDoc, format, mode = readUserSettingsTestPlist(t, us)
	if axDoc["ReduceMotionEnabled"] != false || axDoc["EnhancedBackgroundContrastEnabled"] != false || axDoc["UnrelatedAX"] != "kept" {
		t.Fatalf("performance mode OFF ax=%#v", axDoc)
	}
	if _, present := autoUpdatesEntry(t, usDoc); present || format != plist.XMLFormat || mode != 0o600 {
		t.Fatalf("performance mode OFF did not remove previously absent allowAutomaticAppUpdates: %#v format=%d mode=%o",
			usDoc, format, mode)
	}

	// Re-enabling works cleanly.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	usDoc, _, _ = readUserSettingsTestPlist(t, us)
	entry, ok = autoUpdatesEntry(t, usDoc)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true || !ok || entry["value"] != false {
		t.Fatalf("performance mode re-enabled ax=%#v us=%#v", axDoc, usDoc)
	}
}

func TestApplyPerformanceModePreservesUserChoices(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	// User turned on Reduce Motion and Reduce Transparency in iOS Settings, and kept
	// Background App Refresh enabled explicitly.
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               true,
		"EnhancedBackgroundContrastEnabled": true,
	}); err != nil {
		t.Fatal(err)
	}
	us := writeUserSettingsTestPlist(t, root, map[string]any{
		"restrictedBool": map[string]any{
			"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
		},
	})

	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	usDoc, _, _ := readUserSettingsTestPlist(t, us)
	if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != false || entry["ask"] != false {
		t.Fatalf("allowAutomaticAppUpdates not disabled: %#v", usDoc)
	}
	// Steady-state reboot while still ON keeps manual in-iOS tweaks untouched.
	writeUserSettingsTestPlist(t, root, map[string]any{
		"restrictedBool": map[string]any{
			"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
		},
	})
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	usDoc, _, _ = readUserSettingsTestPlist(t, us)
	if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
		t.Fatalf("steady-state boot overwrote in-iOS setting: %#v", usDoc)
	}

	// Turning OFF restores the exact pre-performance user values when still false,
	// or keeps true if the user turned it back on in iOS.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	usDoc, _, _ = readUserSettingsTestPlist(t, us)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("user accessibility choices lost: %#v", axDoc)
	}
	if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
		t.Fatalf("user Background App Refresh choice lost: %#v", usDoc)
	}
}

func TestApplyPerformanceModeInterruptedWrite(t *testing.T) {
	// Crash after PerfSaved was recorded and Accessibility was updated, before UserSettings.plist
	// and before locale.json committed Performance="yes".
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               true,
		"EnhancedBackgroundContrastEnabled": true,
	}); err != nil {
		t.Fatal(err)
	}
	us := writeUserSettingsTestPlist(t, root, map[string]any{
		"restrictedBool": map[string]any{
			"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
		},
	})
	raw, err := json.Marshal(localeSettings{
		ReduceMotion: "no",
		PerfSaved: &perfSavedState{
			ReduceMotion:       prefSavedTrue,
			ReduceTransparency: prefSavedFalse,
			BackgroundRefresh:  prefSavedTrue,
			BackgroundPending:  true,
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	stamp := filepath.Join(root, localeStamp)
	if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(stamp, raw, 0o644); err != nil {
		t.Fatal(err)
	}

	// Recovery path A: next boot completes enabling, then turning OFF restores original values.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	usDoc, _, _ := readUserSettingsTestPlist(t, us)
	if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != false {
		t.Fatalf("interrupted enable not completed: %#v", usDoc)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	usDoc, _, _ = readUserSettingsTestPlist(t, us)
	entry, ok := autoUpdatesEntry(t, usDoc)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false || !ok || entry["value"] != true {
		t.Fatalf("interrupted baseline lost: ax=%#v us=%#v", axDoc, usDoc)
	}

	// Recovery path B: crash while pending, user disables before next boot.
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               true,
		"EnhancedBackgroundContrastEnabled": true,
	}); err != nil {
		t.Fatal(err)
	}
	writeUserSettingsTestPlist(t, root, map[string]any{
		"restrictedBool": map[string]any{
			"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
		},
	})
	if err := os.WriteFile(stamp, raw, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	usDoc, _, _ = readUserSettingsTestPlist(t, us)
	entry, ok = autoUpdatesEntry(t, usDoc)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false || !ok || entry["value"] != true {
		t.Fatalf("interrupted abort did not restore baseline: ax=%#v us=%#v", axDoc, usDoc)
	}

	// Corrupt UserSettings.plist fails cleanly without rewriting the corrupt file.
	bad := []byte("bplist00 corrupt")
	if err := os.WriteFile(us, bad, 0o600); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
		t.Fatal("accepted undecodable UserSettings.plist")
	}
	if got, _ := os.ReadFile(us); string(got) != string(bad) {
		t.Fatalf("corrupt UserSettings.plist modified: %q", got)
	}
}

func TestApplyPerformanceModeInteractions(t *testing.T) {
	root := t.TempDir()
	ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")

	// Android "Remove animations" ON + Performance ON -> Performance OFF keeps ReduceMotionEnabled.
	if err := applyLocale(root, localeSettings{ReduceMotion: "yes", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "yes", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["ReduceMotionEnabled"] != true {
		t.Fatalf("Remove animations overridden on perf OFF: %#v", doc)
	}

	// Remove animations turns OFF while Performance is ON: stays true until Performance turns OFF.
	if err := applyLocale(root, localeSettings{ReduceMotion: "yes", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["ReduceMotionEnabled"] != true {
		t.Fatalf("ReduceMotion dropped while Performance still ON: %#v", doc)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["ReduceMotionEnabled"] != false {
		t.Fatalf("ReduceMotion stayed true after both OFF: %#v", doc)
	}

	// CPU rendering (partial Locales.reduceTransparency calls) + Performance mode.
	if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceTransparency: "yes"}); err != nil {
		t.Fatal(err)
	}
	// Switching back to GPU while Performance is still ON keeps Reduce Transparency ON.
	if err := applyLocale(root, localeSettings{ReduceTransparency: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("ReduceTransparency turned off while Performance ON: %#v", doc)
	}
	// Turning Performance OFF afterwards restores off (not stuck on from CPU rendering).
	if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != false {
		t.Fatalf("ReduceTransparency stayed true after GPU + Performance OFF: %#v", doc)
	}

	// Turning Performance OFF while CPU rendering is still active keeps Reduce Transparency ON,
	// until CPU rendering also switches back to GPU.
	if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceTransparency: "yes"}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("CPU rendering lost ReduceTransparency on Performance OFF: %#v", doc)
	}
	if err := applyLocale(root, localeSettings{ReduceTransparency: "no"}); err != nil {
		t.Fatal(err)
	}
	if doc := readDict(t, ax); doc["EnhancedBackgroundContrastEnabled"] != false {
		t.Fatalf("ReduceTransparency not undone when CPU rendering ended: %#v", doc)
	}
}

func TestApplyPerformanceModeIgnoresOtherDevices(t *testing.T) {
	setup := func(t *testing.T, kind string) string {
		t.Helper()
		root := t.TempDir()
		switch kind {
		case "watch":
			p := filepath.Join(root, "System/Library/CoreServices/SystemVersion.plist")
			if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := writePlist(p, map[string]any{"ProductName": "Watch OS"}); err != nil {
				t.Fatal(err)
			}
		case "mac":
			p := filepath.Join(root, "System/Library/CoreServices/SystemVersion.plist")
			if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := writePlist(p, map[string]any{"ProductName": "macOS"}); err != nil {
				t.Fatal(err)
			}
		case "ipad":
			id := filepath.Join(root, registryDir, identityFile)
			if err := os.MkdirAll(filepath.Dir(id), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(id, []byte("machine=iPad14,1\n"), 0o644); err != nil {
				t.Fatal(err)
			}
		}
		return root
	}

	for _, kind := range []string{"watch", "ipad", "mac"} {
		t.Run(kind, func(t *testing.T) {
			root := setup(t, kind)
			if err := applyLocale(root, localeSettings{Locale: "en_US", Performance: "yes"}); err != nil {
				t.Fatal(err)
			}
			prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
			if _, err := os.Stat(filepath.Join(prefs, "com.apple.Accessibility.plist")); !os.IsNotExist(err) {
				t.Fatalf("%s Accessibility.plist created unexpectedly", kind)
			}
			if _, err := os.Stat(filepath.Join(root, userSettingsPlist)); !os.IsNotExist(err) {
				t.Fatalf("%s UserSettings.plist created unexpectedly", kind)
			}
			raw, err := os.ReadFile(filepath.Join(root, localeStamp))
			if err != nil {
				t.Fatal(err)
			}
			var saved localeSettings
			if err := json.Unmarshal(raw, &saved); err != nil {
				t.Fatal(err)
			}
			if saved.Performance != "" || saved.PerfSaved != nil {
				t.Fatalf("%s stamp recorded performance mode: %#v", kind, saved)
			}
		})
	}
}

func TestApplyPerformanceModeOverrideAndCombinedExit(t *testing.T) {
	runCases := func(t *testing.T, key string, makeWant func(val, perf string) localeSettings) {
		t.Helper()

		t.Run("unchanged_yes_user_false", func(t *testing.T) {
			root := t.TempDir()
			ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
			if err := applyLocale(root, makeWant("yes", "")); err != nil {
				t.Fatal(err)
			}
			// User turns off the setting inside iOS.
			if err := writePlist(ax, map[string]any{key: false}); err != nil {
				t.Fatal(err)
			}
			// Turning performance mode ON, staying ON, then turning OFF preserves user's false.
			if err := applyLocale(root, makeWant("yes", "yes")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("perf ON did not enable %s: %#v", key, doc)
			}
			if err := applyLocale(root, makeWant("yes", "yes")); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("perf OFF overwrote user false for %s: %#v", key, doc)
			}
			// Subsequent normal boot leaves user's false untouched.
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("subsequent boot overwrote user false for %s: %#v", key, doc)
			}
		})

		t.Run("yes_to_no_on_exit", func(t *testing.T) {
			root := t.TempDir()
			ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
			if err := applyLocale(root, makeWant("yes", "yes")); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("no", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("simultaneous yes->no and perf OFF left %s=true: %#v", key, doc)
			}
			if err := applyLocale(root, makeWant("no", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("subsequent boot changed %s: %#v", key, doc)
			}
		})

		t.Run("no_to_yes_during_perf", func(t *testing.T) {
			root := t.TempDir()
			ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
			if err := applyLocale(root, makeWant("no", "yes")); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("yes", "yes")); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("no->yes during perf not kept on exit for %s: %#v", key, doc)
			}
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("subsequent boot lost %s: %#v", key, doc)
			}
		})

		t.Run("no_to_yes_on_exit", func(t *testing.T) {
			root := t.TempDir()
			ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
			if err := applyLocale(root, makeWant("no", "yes")); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("no->yes on exit failed for %s: %#v", key, doc)
			}
			if err := applyLocale(root, makeWant("yes", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("subsequent boot lost %s: %#v", key, doc)
			}
		})

		t.Run("absent_key", func(t *testing.T) {
			root := t.TempDir()
			ax := filepath.Join(root, "private/var/mobile/Library/Preferences/com.apple.Accessibility.plist")
			if err := os.MkdirAll(filepath.Dir(ax), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := writePlist(ax, map[string]any{"Unrelated": "kept"}); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != true {
				t.Fatalf("perf ON did not set %s: %#v", key, doc)
			}
			if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc["Unrelated"] != "kept" {
				t.Fatalf("unrelated key lost: %#v", doc)
			} else if _, present := doc[key]; present {
				t.Fatalf("absent key %s not removed on perf OFF: %#v", key, doc)
			}
			// Subsequent boot without changing the setting leaves the key absent.
			if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); func() bool { _, present := doc[key]; return present }() {
				t.Fatalf("absent key %s reappeared on subsequent boot: %#v", key, doc)
			}
		})

		t.Run("interrupted_write", func(t *testing.T) {
			for _, completeFirst := range []bool{true, false} {
				root := t.TempDir()
				prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
				ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
				if err := os.MkdirAll(prefs, 0o755); err != nil {
					t.Fatal(err)
				}
				if err := writePlist(ax, map[string]any{
					"ReduceMotionEnabled":               true,
					"EnhancedBackgroundContrastEnabled": true,
				}); err != nil {
					t.Fatal(err)
				}
				us := writeUserSettingsTestPlist(t, root, map[string]any{
					"restrictedBool": map[string]any{
						"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
					},
				})
				_ = us
				pending := makeWant("yes", "")
				pending.PerfSaved = &perfSavedState{
					ReduceMotion:       prefSavedFalse,
					ReduceTransparency: prefSavedFalse,
					BackgroundRefresh:  prefSavedTrue,
				}
				raw, err := json.Marshal(pending)
				if err != nil {
					t.Fatal(err)
				}
				stamp := filepath.Join(root, localeStamp)
				if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(stamp, raw, 0o644); err != nil {
					t.Fatal(err)
				}
				if completeFirst {
					if err := applyLocale(root, makeWant("yes", "yes")); err != nil {
						t.Fatal(err)
					}
				}
				if err := applyLocale(root, makeWant("yes", "no")); err != nil {
					t.Fatal(err)
				}
				if doc := readDict(t, ax); doc[key] != false {
					t.Fatalf("interrupted write (completeFirst=%v) did not restore false for %s: %#v",
						completeFirst, key, doc)
				}
				if err := applyLocale(root, makeWant("yes", "no")); err != nil {
					t.Fatal(err)
				}
				if doc := readDict(t, ax); doc[key] != false {
					t.Fatalf("subsequent boot after interrupted write overwrote %s: %#v", key, doc)
				}
			}
			// Crash mid-enable with pre-perf true, then exit while Android switches yes -> no.
			root := t.TempDir()
			prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
			ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
			if err := os.MkdirAll(prefs, 0o755); err != nil {
				t.Fatal(err)
			}
			if err := writePlist(ax, map[string]any{
				"ReduceMotionEnabled":               true,
				"EnhancedBackgroundContrastEnabled": true,
			}); err != nil {
				t.Fatal(err)
			}
			pending := makeWant("yes", "")
			pending.PerfSaved = &perfSavedState{
				ReduceMotion:       prefSavedTrue,
				ReduceTransparency: prefSavedTrue,
				BackgroundRefresh:  prefSavedAbsent,
			}
			raw, err := json.Marshal(pending)
			if err != nil {
				t.Fatal(err)
			}
			stamp := filepath.Join(root, localeStamp)
			if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(stamp, raw, 0o644); err != nil {
				t.Fatal(err)
			}
			if err := applyLocale(root, makeWant("no", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("interrupted abort with yes->no did not clear %s: %#v", key, doc)
			}
			if err := applyLocale(root, makeWant("no", "no")); err != nil {
				t.Fatal(err)
			}
			if doc := readDict(t, ax); doc[key] != false {
				t.Fatalf("subsequent boot changed %s: %#v", key, doc)
			}
		})
	}

	t.Run("ReduceMotion", func(t *testing.T) {
		runCases(t, "ReduceMotionEnabled", func(val, perf string) localeSettings {
			return localeSettings{ReduceMotion: val, Performance: perf}
		})
	})
	t.Run("ReduceTransparency", func(t *testing.T) {
		runCases(t, "EnhancedBackgroundContrastEnabled", func(val, perf string) localeSettings {
			return localeSettings{ReduceTransparency: val, Performance: perf}
		})
	})

	t.Run("exiting_without_perf_saved_keeps_last_yes", func(t *testing.T) {
		root := t.TempDir()
		prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
		ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
		if err := os.MkdirAll(prefs, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               true,
			"EnhancedBackgroundContrastEnabled": true,
		}); err != nil {
			t.Fatal(err)
		}
		raw, err := json.Marshal(localeSettings{
			Performance:        "yes",
			ReduceMotion:       "yes",
			ReduceTransparency: "yes",
		})
		if err != nil {
			t.Fatal(err)
		}
		stamp := filepath.Join(root, localeStamp)
		if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(stamp, raw, 0o644); err != nil {
			t.Fatal(err)
		}
		// Exiting with omitted flags (as Locales.apply runs before Locales.reduceTransparency)
		// must keep both settings enabled based on last.
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		if doc := readDict(t, ax); doc["ReduceMotionEnabled"] != true || doc["EnhancedBackgroundContrastEnabled"] != true {
			t.Fatalf("exiting without perf_saved lost last=yes: %#v", doc)
		}
	})
}

func TestApplyPerformanceModeBackgroundRefresh(t *testing.T) {
	t.Run("untouched_without_perf_mode", func(t *testing.T) {
		root := t.TempDir()
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
			"extra": "keep",
		})
		before, err := os.ReadFile(us)
		if err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Locale: "en_US", ReduceMotion: "no"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Locale: "de_DE", Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		after, err := os.ReadFile(us)
		if err != nil {
			t.Fatal(err)
		}
		if !bytes.Equal(before, after) {
			t.Fatalf("UserSettings.plist touched without performance mode")
		}
	})

	t.Run("preserves_ask_entries_xml_mode", func(t *testing.T) {
		root := t.TempDir()
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"assignedObject": map[string]any{},
			"restrictedBool": map[string]any{
				"allowAutomaticAppDownloads": map[string]any{"value": true},
				"allowAutomaticAppUpdates":   map[string]any{"ask": false, "value": true},
			},
		})
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		doc, format, mode := readUserSettingsTestPlist(t, us)
		if format != plist.XMLFormat || mode != 0o600 {
			t.Fatalf("unexpected format=%d mode=%o", format, mode)
		}
		if _, ok := doc["assignedObject"].(map[string]any); !ok {
			t.Fatalf("top-level entry lost: %#v", doc)
		}
		rb, _ := doc["restrictedBool"].(map[string]any)
		dl, _ := rb["allowAutomaticAppDownloads"].(map[string]any)
		entry, ok := autoUpdatesEntry(t, doc)
		if !ok || entry["ask"] != false || entry["value"] != false || dl["value"] != true {
			t.Fatalf("unexpected entries after enable: %#v", doc)
		}

		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, format, mode = readUserSettingsTestPlist(t, us)
		if format != plist.XMLFormat || mode != 0o600 {
			t.Fatalf("unexpected format=%d mode=%o after disable", format, mode)
		}
		entry, ok = autoUpdatesEntry(t, doc)
		if !ok || entry["ask"] != false || entry["value"] != true {
			t.Fatalf("unexpected entries after disable: %#v", doc)
		}
	})

	t.Run("missing_file_deferred_catchup_without_touching_ax_saved", func(t *testing.T) {
		root := t.TempDir()
		prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
		ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
		if err := os.MkdirAll(prefs, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               false,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}

		// Boot 1: UserSettings.plist does not exist yet (unbooted iOS). Must not be created.
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		us := filepath.Join(root, userSettingsPlist)
		if _, err := os.Stat(us); !os.IsNotExist(err) {
			t.Fatalf("missing UserSettings.plist was created")
		}

		// User turns ReduceMotion back off inside iOS while perf mode is ON; meanwhile first
		// iOS boot creates UserSettings.plist with allowAutomaticAppUpdates enabled.
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               false,
			"EnhancedBackgroundContrastEnabled": true,
		}); err != nil {
			t.Fatal(err)
		}
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})

		// Boot 2: catches up UserSettings.plist once without modifying ax or its saved baseline.
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		usDoc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != false || entry["ask"] != false {
			t.Fatalf("delayed catchup did not disable allowAutomaticAppUpdates: %#v", usDoc)
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != false {
			t.Fatalf("delayed catchup touched Accessibility.plist: %#v", axDoc)
		}

		// Boot 3: user turns Background App Refresh on in iOS; steady-state boot keeps it on.
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		usDoc, _, _ = readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
			t.Fatalf("steady-state boot overwrote user choice: %#v", usDoc)
		}

		// Also verify restore when still false, plus ax baseline preserved across catchup.
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		usDoc, _, _ = readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
			t.Fatalf("exit after delayed catchup did not restore true: %#v", usDoc)
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != false || axDoc["EnhancedBackgroundContrastEnabled"] != false {
			t.Fatalf("ax baseline corrupted by delayed catchup: %#v", axDoc)
		}
	})

	t.Run("user_reenabled_before_exit_with_saved_false_or_absent", func(t *testing.T) {
		for _, initial := range []string{prefSavedFalse, prefSavedAbsent} {
			root := t.TempDir()
			rb := map[string]any{"other": map[string]any{"value": true}}
			if initial == prefSavedFalse {
				rb["allowAutomaticAppUpdates"] = map[string]any{"ask": false, "value": false}
			}
			us := writeUserSettingsTestPlist(t, root, map[string]any{"restrictedBool": rb})
			if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
				t.Fatal(err)
			}
			// User turns Background App Refresh ON inside iOS while perf is active.
			writeUserSettingsTestPlist(t, root, map[string]any{
				"restrictedBool": map[string]any{
					"other":                    map[string]any{"value": true},
					"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
				},
			})
			if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
				t.Fatal(err)
			}
			doc, _, _ := readUserSettingsTestPlist(t, us)
			entry, ok := autoUpdatesEntry(t, doc)
			if !ok || entry["value"] != true {
				t.Fatalf("exit overwrote user's in-iOS enable (initial=%s): %#v", initial, doc)
			}
		}
	})

	t.Run("interrupted_delayed_catchup", func(t *testing.T) {
		root := t.TempDir()
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		raw, err := json.Marshal(localeSettings{
			Performance: "yes",
			PerfSaved: &perfSavedState{
				ReduceMotion:       prefSavedFalse,
				ReduceTransparency: prefSavedFalse,
				BackgroundRefresh:  prefSavedTrue,
				BackgroundPending:  true,
			},
		})
		if err != nil {
			t.Fatal(err)
		}
		stamp := filepath.Join(root, localeStamp)
		if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(stamp, raw, 0o644); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		doc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, doc); !ok || entry["value"] != false {
			t.Fatalf("interrupted delayed catchup did not disable: %#v", doc)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, _, _ = readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, doc); !ok || entry["value"] != true {
			t.Fatalf("exit after interrupted delayed catchup did not restore true: %#v", doc)
		}
	})

	t.Run("missing_file_on_exit_not_created", func(t *testing.T) {
		root := t.TempDir()
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		if _, err := os.Stat(filepath.Join(root, userSettingsPlist)); !os.IsNotExist(err) {
			t.Fatalf("missing UserSettings.plist created on exit")
		}
	})

	t.Run("corrupt_plist_on_catchup_and_exit", func(t *testing.T) {
		root := t.TempDir()
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		us := filepath.Join(root, userSettingsPlist)
		if err := os.MkdirAll(filepath.Dir(us), 0o755); err != nil {
			t.Fatal(err)
		}
		bad := []byte("<not valid plist")
		if err := os.WriteFile(us, bad, 0o600); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
			t.Fatal("accepted corrupt UserSettings.plist on catchup")
		}
		if got, _ := os.ReadFile(us); !bytes.Equal(got, bad) {
			t.Fatalf("corrupt file modified on catchup")
		}
	})

	t.Run("preserves_metadata_when_value_absent", func(t *testing.T) {
		root := t.TempDir()
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{
					"ask":   false,
					"extra": "kept",
				},
			},
		})
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		doc, format, mode := readUserSettingsTestPlist(t, us)
		entry, ok := autoUpdatesEntry(t, doc)
		if !ok || entry["ask"] != false || entry["extra"] != "kept" || entry["value"] != false ||
			format != plist.XMLFormat || mode != 0o600 {
			t.Fatalf("unexpected entry after enable: %#v format=%d mode=%o", doc, format, mode)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, format, mode = readUserSettingsTestPlist(t, us)
		entry, ok = autoUpdatesEntry(t, doc)
		if !ok || entry["ask"] != false || entry["extra"] != "kept" ||
			format != plist.XMLFormat || mode != 0o600 {
			t.Fatalf("metadata lost on disable: %#v format=%d mode=%o", doc, format, mode)
		}
		if _, hasValue := entry["value"]; hasValue {
			t.Fatalf("value was not removed on disable: %#v", entry)
		}

		// User turns value on in iOS while perf mode is active: keep user's choice and metadata.
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{
					"ask":   false,
					"extra": "kept",
					"value": true,
				},
			},
		})
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, _, _ = readUserSettingsTestPlist(t, us)
		entry, ok = autoUpdatesEntry(t, doc)
		if !ok || entry["value"] != true || entry["ask"] != false || entry["extra"] != "kept" {
			t.Fatalf("user override lost metadata or value: %#v", doc)
		}

		// Old stamp format with "absent" still removes the entire dictionary.
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		stamp := filepath.Join(root, localeStamp)
		raw, err := json.Marshal(localeSettings{
			Performance: "yes",
			PerfSaved: &perfSavedState{
				ReduceMotion:       prefSavedFalse,
				ReduceTransparency: prefSavedFalse,
				BackgroundRefresh:  prefSavedAbsent,
			},
		})
		if err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(stamp, raw, 0o644); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, _, _ = readUserSettingsTestPlist(t, us)
		if _, present := autoUpdatesEntry(t, doc); present {
			t.Fatalf("legacy absent stamp did not delete whole entry: %#v", doc)
		}
	})

	t.Run("failed_exit_does_not_replay_accessibility", func(t *testing.T) {
		root := t.TempDir()
		prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
		ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
		if err := os.MkdirAll(prefs, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               false,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}

		// Corrupt UserSettings.plist before disabling performance mode.
		bad := []byte("<not valid plist")
		if err := os.WriteFile(us, bad, 0o600); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err == nil {
			t.Fatal("expected error for corrupt UserSettings.plist on exit")
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != false || axDoc["EnhancedBackgroundContrastEnabled"] != false {
			t.Fatalf("accessibility not restored on failed exit: %#v", axDoc)
		}

		// User turns both accessibility settings on inside iOS while UserSettings.plist is still corrupt.
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               true,
			"EnhancedBackgroundContrastEnabled": true,
		}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err == nil {
			t.Fatal("expected error while UserSettings.plist is still corrupt")
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true {
			t.Fatalf("failed retry replayed old accessibility values: %#v", axDoc)
		}

		// Repair UserSettings.plist (still carrying our false): next boot finishes only Background App Refresh.
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true {
			t.Fatalf("completed retry overwrote in-iOS accessibility choices: %#v", axDoc)
		}
		usDoc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true || entry["ask"] != false {
			t.Fatalf("Background App Refresh not restored after repair: %#v", usDoc)
		}
		var saved localeSettings
		raw, err := os.ReadFile(filepath.Join(root, localeStamp))
		if err != nil {
			t.Fatal(err)
		}
		if err := json.Unmarshal(raw, &saved); err != nil {
			t.Fatal(err)
		}
		if saved.Performance != "no" || saved.PerfSaved != nil {
			t.Fatalf("stamp not cleared after completed exit: %#v", saved)
		}
	})

	t.Run("reenable_while_background_restore_pending", func(t *testing.T) {
		root := t.TempDir()
		prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
		ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
		if err := os.MkdirAll(prefs, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               false,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(us, []byte("<bad"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err == nil {
			t.Fatal("expected error for corrupt UserSettings.plist on exit")
		}

		// User enables ReduceMotion in iOS, repairs UserSettings.plist (still false),
		// and re-enables performance mode while BackgroundRefresh=true is still pending.
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               true,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false {
			t.Fatalf("re-enable lost updated accessibility baseline: %#v", axDoc)
		}
		usDoc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
			t.Fatalf("re-enable lost original Background App Refresh value: %#v", usDoc)
		}
	})

	t.Run("reenable_while_still_corrupt_and_partial_cpu_toggle", func(t *testing.T) {
		root := t.TempDir()
		prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
		ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
		if err := os.MkdirAll(prefs, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               false,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(us, []byte("<bad"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err == nil {
			t.Fatal("expected error for corrupt UserSettings.plist on exit")
		}

		// Partial CPU rendering toggle while BackgroundRefresh restore is pending must not
		// resurrect saved accessibility state.
		if err := applyLocale(root, localeSettings{ReduceTransparency: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceTransparency: "no"}); err != nil {
			t.Fatal(err)
		}
		if axDoc := readDict(t, ax); axDoc["EnhancedBackgroundContrastEnabled"] != false {
			t.Fatalf("CPU rendering toggle did not undo ReduceTransparency: %#v", axDoc)
		}

		// User turns ReduceMotion on in iOS and re-enables perf mode while UserSettings.plist
		// is still corrupt; repairing it and completing ON->OFF preserves both baselines.
		if err := writePlist(ax, map[string]any{
			"ReduceMotionEnabled":               true,
			"EnhancedBackgroundContrastEnabled": false,
		}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err == nil {
			t.Fatal("expected error while UserSettings.plist is still corrupt on re-enable")
		}
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		if axDoc := readDict(t, ax); axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false {
			t.Fatalf("accessibility baseline lost after corrupt re-enable: %#v", axDoc)
		}
		usDoc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, usDoc); !ok || entry["value"] != true {
			t.Fatalf("original Background App Refresh value lost after corrupt re-enable: %#v", usDoc)
		}
	})

	t.Run("reenable_after_failed_exit_user_settings_changed", func(t *testing.T) {
		newEntry := func(withValue bool, val bool) map[string]any {
			e := map[string]any{"ask": false, "extra": "kept"}
			if withValue {
				e["value"] = val
			}
			return e
		}
		cases := []struct {
			name             string
			initial          map[string]any
			repaired         map[string]any // nil means omit allowAutomaticAppUpdates
			corruptOnReenter bool
			wantSavedOnErr   string
			wantPresent      bool
			wantHasValue     bool
			wantValue        bool
			wantAskAndExtra  bool
		}{
			{
				name:            "false_then_user_enabled",
				initial:         newEntry(true, false),
				repaired:        newEntry(true, true),
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       true,
				wantAskAndExtra: true,
			},
			{
				name:            "true_still_false",
				initial:         newEntry(true, true),
				repaired:        newEntry(true, false),
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       true,
				wantAskAndExtra: true,
			},
			{
				name:            "value_absent_still_false",
				initial:         newEntry(false, false),
				repaired:        newEntry(true, false),
				wantPresent:     true,
				wantHasValue:    false,
				wantAskAndExtra: true,
			},
			{
				name:             "true_still_corrupt_on_reenable",
				initial:          newEntry(true, true),
				repaired:         newEntry(true, false),
				corruptOnReenter: true,
				wantSavedOnErr:   prefSavedTrue,
				wantPresent:      true,
				wantHasValue:     true,
				wantValue:        true,
				wantAskAndExtra:  true,
			},
			{
				name:             "value_absent_still_corrupt_on_reenable",
				initial:          newEntry(false, false),
				repaired:         newEntry(true, false),
				corruptOnReenter: true,
				wantSavedOnErr:   prefSavedValueAbsent,
				wantPresent:      true,
				wantHasValue:     false,
				wantAskAndExtra:  true,
			},
			{
				name:            "true_value_missing_now",
				initial:         newEntry(true, true),
				repaired:        newEntry(false, false),
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       true,
				wantAskAndExtra: true,
			},
			{
				name:            "true_entry_missing_now",
				initial:         newEntry(true, true),
				repaired:        nil,
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       true,
				wantAskAndExtra: false,
			},
			{
				name:            "false_value_missing_now",
				initial:         newEntry(true, false),
				repaired:        newEntry(false, false),
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       false,
				wantAskAndExtra: true,
			},
			{
				name:            "false_entry_missing_now",
				initial:         newEntry(true, false),
				repaired:        nil,
				wantPresent:     true,
				wantHasValue:    true,
				wantValue:       false,
				wantAskAndExtra: false,
			},
		}
		for _, tc := range cases {
			t.Run(tc.name, func(t *testing.T) {
				root := t.TempDir()
				us := writeUserSettingsTestPlist(t, root, map[string]any{
					"restrictedBool": map[string]any{
						"allowAutomaticAppUpdates": tc.initial,
					},
				})
				if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(us, []byte("<bad"), 0o600); err != nil {
					t.Fatal(err)
				}
				if err := applyLocale(root, localeSettings{Performance: "no"}); err == nil {
					t.Fatal("expected error for corrupt UserSettings.plist on exit")
				}
				if tc.corruptOnReenter {
					if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
						t.Fatal("expected error while UserSettings.plist is still corrupt on re-enable")
					}
					raw, err := os.ReadFile(filepath.Join(root, localeStamp))
					if err != nil {
						t.Fatal(err)
					}
					var st localeSettings
					if err := json.Unmarshal(raw, &st); err != nil {
						t.Fatal(err)
					}
					if st.PerfSaved == nil || st.PerfSaved.BackgroundRefresh != tc.wantSavedOnErr {
						t.Fatalf("saved baseline lost while still corrupt: %#v (want %q)", st.PerfSaved, tc.wantSavedOnErr)
					}
				}
				rb := map[string]any{}
				if tc.repaired != nil {
					rb["allowAutomaticAppUpdates"] = tc.repaired
				}
				writeUserSettingsTestPlist(t, root, map[string]any{"restrictedBool": rb})
				if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
					t.Fatal(err)
				}
				doc, _, _ := readUserSettingsTestPlist(t, us)
				if entry, ok := autoUpdatesEntry(t, doc); !ok || entry["value"] != false {
					t.Fatalf("re-enable did not set value=false: %#v", doc)
				}
				if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
					t.Fatal(err)
				}
				doc, _, _ = readUserSettingsTestPlist(t, us)
				entry, ok := autoUpdatesEntry(t, doc)
				if ok != tc.wantPresent {
					t.Fatalf("entry presence=%v want=%v doc=%#v", ok, tc.wantPresent, doc)
				}
				if tc.wantAskAndExtra && (entry["ask"] != false || entry["extra"] != "kept") {
					t.Fatalf("metadata lost: %#v", entry)
				}
				if !tc.wantAskAndExtra && entry["ask"] != false {
					t.Fatalf("recreated ask field missing: %#v", entry)
				}
				val, hasValue := entry["value"]
				if hasValue != tc.wantHasValue || (hasValue && val != tc.wantValue) {
					t.Fatalf("value=%v (present=%v) want=%v (present=%v) entry=%#v",
						val, hasValue, tc.wantValue, tc.wantHasValue, entry)
				}
			})
		}
	})

	t.Run("user_sets_true_after_corrupt_reenable", func(t *testing.T) {
		newEntry := func(withValue bool, val bool) map[string]any {
			e := map[string]any{"ask": false, "extra": "kept"}
			if withValue {
				e["value"] = val
			}
			return e
		}
		cases := []struct {
			name         string
			initial      map[string]any
			corruptTries int
		}{
			{name: "false_one_corrupt_reenable", initial: newEntry(true, false), corruptTries: 1},
			{name: "false_three_corrupt_reenables", initial: newEntry(true, false), corruptTries: 3},
			{name: "value_absent_then_true", initial: newEntry(false, false), corruptTries: 2},
		}
		for _, tc := range cases {
			t.Run(tc.name, func(t *testing.T) {
				root := t.TempDir()
				us := writeUserSettingsTestPlist(t, root, map[string]any{
					"restrictedBool": map[string]any{
						"allowAutomaticAppUpdates": tc.initial,
					},
				})
				if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(us, []byte("<bad"), 0o600); err != nil {
					t.Fatal(err)
				}
				if err := applyLocale(root, localeSettings{Performance: "no"}); err == nil {
					t.Fatal("expected error for corrupt UserSettings.plist on exit")
				}
				for i := 0; i < tc.corruptTries; i++ {
					if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
						t.Fatalf("expected error on corrupt re-enable %d", i+1)
					}
				}

				// iOS repairs UserSettings.plist with value=true before the next boot.
				writeUserSettingsTestPlist(t, root, map[string]any{
					"restrictedBool": map[string]any{
						"allowAutomaticAppUpdates": newEntry(true, true),
					},
				})
				if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
					t.Fatal(err)
				}
				doc, _, _ := readUserSettingsTestPlist(t, us)
				if entry, ok := autoUpdatesEntry(t, doc); !ok || entry["value"] != false {
					t.Fatalf("boot after repair did not set value=false: %#v", doc)
				}
				if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
					t.Fatal(err)
				}
				doc, _, _ = readUserSettingsTestPlist(t, us)
				entry, ok := autoUpdatesEntry(t, doc)
				if !ok || entry["value"] != true || entry["ask"] != false || entry["extra"] != "kept" {
					t.Fatalf("final exit did not restore true with metadata: %#v", doc)
				}

				// Subsequent normal cycle works cleanly with fresh baseline.
				if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
					t.Fatal(err)
				}
				writeUserSettingsTestPlist(t, root, map[string]any{
					"restrictedBool": map[string]any{
						"allowAutomaticAppUpdates": newEntry(true, false),
					},
				})
				if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
					t.Fatal(err)
				}
				doc, _, _ = readUserSettingsTestPlist(t, us)
				entry, ok = autoUpdatesEntry(t, doc)
				if !ok || entry["value"] != true {
					t.Fatalf("subsequent normal cycle did not restore true: %#v", doc)
				}
			})
		}
	})

	t.Run("interrupted_between_stamp_and_disable_write", func(t *testing.T) {
		if os.Geteuid() == 0 {
			t.Skip("read-only directory does not block root")
		}
		root := t.TempDir()
		us := writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(us, []byte("<bad"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err == nil {
			t.Fatal("expected error on corrupt exit")
		}
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
			t.Fatal("expected error on corrupt re-enable")
		}

		// File is readable with value=true, but directory is read-only so disableBackgroundRefresh fails
		// right after the updated stamp (BackgroundRefresh="true") is written.
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": true},
			},
		})
		usDir := filepath.Dir(us)
		if err := os.Chmod(usDir, 0o555); err != nil {
			t.Fatal(err)
		}
		defer os.Chmod(usDir, 0o755)
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
			t.Fatal("expected write error with read-only UserSettings directory")
		}
		raw, err := os.ReadFile(filepath.Join(root, localeStamp))
		if err != nil {
			t.Fatal(err)
		}
		var st localeSettings
		if err := json.Unmarshal(raw, &st); err != nil {
			t.Fatal(err)
		}
		if st.PerfSaved == nil || st.PerfSaved.BackgroundRefresh != prefSavedTrue || !st.PerfSaved.BackgroundPending {
			t.Fatalf("stamp did not persist true+pending before failed write: %#v", st.PerfSaved)
		}

		// Even if iOS writes value=false before the directory is writable again, final exit restores true.
		if err := os.Chmod(usDir, 0o755); err != nil {
			t.Fatal(err)
		}
		writeUserSettingsTestPlist(t, root, map[string]any{
			"restrictedBool": map[string]any{
				"allowAutomaticAppUpdates": map[string]any{"ask": false, "value": false},
			},
		})
		if err := applyLocale(root, localeSettings{Performance: "yes"}); err != nil {
			t.Fatal(err)
		}
		if err := applyLocale(root, localeSettings{Performance: "no"}); err != nil {
			t.Fatal(err)
		}
		doc, _, _ := readUserSettingsTestPlist(t, us)
		if entry, ok := autoUpdatesEntry(t, doc); !ok || entry["value"] != true {
			t.Fatalf("final exit after interrupted write did not restore true: %#v", doc)
		}
	})
}

func TestUKLocale(t *testing.T) {
	for _, locale := range []string{"en_GB", "cy-GB", "gd_Latn_GB", "en_gb@calendar=gregorian"} {
		if !ukLocale(locale) {
			t.Errorf("missed %s", locale)
		}
	}
	for _, locale := range []string{"en", "GB", "en_US", "en_IE", "en_GBR", "en_US@rg=GB", "en-US-u-rg-gbzzzz"} {
		if ukLocale(locale) {
			t.Errorf("unexpected match for %s", locale)
		}
	}
}

func TestPhoneSalesRegion(t *testing.T) {
	root := t.TempDir()
	path := filepath.Join(root, registryDir, registryFile)
	cache := filepath.Join(root, "private/var/containers/Shared/SystemGroup/systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist")
	write := func(path string, data []byte) {
		t.Helper()
		if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, data, 0644); err != nil {
			t.Fatal(err)
		}
	}
	registry := func(model, region, number string) []byte {
		tree := identityTree(map[string]string{"model": model})
		for _, key := range []string{"model-number", "region-info", "regulatory-model-number", "serial-number"} {
			tree.props = append(tree.props, dtProp{name: key, placeholder: true})
		}
		reg := buildRegistry(tree, false)
		props := &reg.children[1].props
		props.set("region-info", vData(region+"\x00"))
		props.set("regulatory-model-number", vData(number+"\x00"))
		return serializeRegistry(nodeValue(reg))
	}
	check := func(want []byte, invalidated bool) {
		t.Helper()
		got, err := os.ReadFile(path)
		if err != nil || !bytes.Equal(got, want) {
			t.Fatalf("unexpected registry (%v)", err)
		}
		if _, err := os.Stat(cache); invalidated && !os.IsNotExist(err) || !invalidated && err != nil {
			t.Fatalf("cache invalidation wanted %v, stat returned %v", invalidated, err)
		}
	}
	apply := func(locale string) {
		t.Helper()
		if err := applyLocale(root, localeSettings{Locale: locale}); err != nil {
			t.Fatal(err)
		}
	}
	stock := registry(phoneModel, "CH/A", "A2649")
	uk := registry(phoneModel, "B/A", "A2882")
	apply("en_GB") // already set on an older install, without a registry yet
	write(path, stock)
	write(cache, []byte("old"))
	apply("en_GB")
	check(uk, true)
	write(cache, []byte("rebuilt"))
	apply("en_GB")
	apply("")
	check(uk, false)
	write(path, stock) // fwprep rebuilt from the retained tree
	apply("en_GB")
	check(uk, true)
	write(cache, []byte("UK"))
	apply("en_US")
	check(stock, true)
	// Rebuilding the registry and leaving GB in one boot must also clear the cache.
	apply("en_GB")
	write(cache, []byte("UK"))
	write(path, stock)
	apply("en_US")
	check(stock, true)

	// Interrupt the switch after ownership is recorded, before registry
	// replacement. A nonempty directory makes cache invalidation fail.
	blocker := filepath.Join(cache, "keep")
	write(blocker, []byte("block"))
	if err := applyLocale(root, localeSettings{Locale: "en_GB"}); err == nil {
		t.Fatal("expected cache invalidation failure")
	}
	check(stock, false)
	stamp := filepath.Join(root, localeStamp)
	raw, err := os.ReadFile(stamp)
	var pending localeSettings
	if err != nil || json.Unmarshal(raw, &pending) != nil || !pending.UKPhone || pending.Locale != "en_GB" {
		t.Fatalf("ownership was not recorded before the switch: %s (%v)", raw, err)
	}
	if err := os.Remove(blocker); err != nil {
		t.Fatal(err)
	}
	if err := os.Remove(cache); err != nil {
		t.Fatal(err)
	}
	// The preferences were already applied. Switching straight back to
	// the previous locale must restore them, even without a GB retry.
	apply("en_US")
	check(stock, true)
	global := filepath.Join(root, "private/var/mobile/Library/Preferences/.GlobalPreferences.plist")
	if got := readDict(t, global)["AppleLocale"]; got != "en_US" {
		t.Fatalf("locale after interrupted UK switch = %v", got)
	}
	write(stamp, raw)
	if err := mergePlist(global, map[string]any{"AppleLocale": "en_GB"}); err != nil {
		t.Fatal(err)
	}
	// Also model interruption after the registry was replaced but before
	// committing the new locale stamp. Retry must retain ownership.
	write(path, uk)
	apply("en_GB")
	check(uk, true)
	apply("en_US")
	check(stock, true)
	for _, other := range [][]byte{
		uk, // A UK registry that fwprep did not set.
		registry("iPad14,1", "CH/A", "A2649"),
		registry(phoneModel, "LL/A", "A2649"),
		registry(phoneModel, "CH/A", "A2884"),
	} {
		write(path, other)
		write(cache, []byte("keep"))
		apply("cy_GB")
		apply("zh_CN")
		check(other, false)
	}
}

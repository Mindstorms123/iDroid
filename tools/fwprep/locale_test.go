// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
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
	mt := filepath.Join(prefs, "com.apple.mt.plist")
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
	if err := writePlist(mt, map[string]any{"UnrelatedMT": 7}); err != nil {
		t.Fatal(err)
	}

	// ON -> OFF -> ON cycle.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	mtDoc := readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true || axDoc["UnrelatedAX"] != "kept" {
		t.Fatalf("performance mode ON ax=%#v", axDoc)
	}
	if mtDoc["KeepAppsUpToDate"] != false || mtDoc["UnrelatedMT"] != uint64(7) {
		t.Fatalf("performance mode ON mt=%#v", mtDoc)
	}

	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	mtDoc = readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != false || axDoc["EnhancedBackgroundContrastEnabled"] != false || axDoc["UnrelatedAX"] != "kept" {
		t.Fatalf("performance mode OFF ax=%#v", axDoc)
	}
	if _, present := mtDoc["KeepAppsUpToDate"]; present || mtDoc["UnrelatedMT"] != uint64(7) {
		t.Fatalf("performance mode OFF did not remove previously absent KeepAppsUpToDate: %#v", mtDoc)
	}

	// Re-enabling works cleanly.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	mtDoc = readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true || mtDoc["KeepAppsUpToDate"] != false {
		t.Fatalf("performance mode re-enabled ax=%#v mt=%#v", axDoc, mtDoc)
	}
}

func TestApplyPerformanceModePreservesUserChoices(t *testing.T) {
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
	mt := filepath.Join(prefs, "com.apple.mt.plist")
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
	if err := writePlist(mt, map[string]any{"KeepAppsUpToDate": true}); err != nil {
		t.Fatal(err)
	}

	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if mtDoc := readDict(t, mt); mtDoc["KeepAppsUpToDate"] != false {
		t.Fatalf("KeepAppsUpToDate not disabled: %#v", mtDoc)
	}
	// Steady-state reboot while still ON keeps manual in-iOS tweaks untouched.
	if err := writePlist(mt, map[string]any{"KeepAppsUpToDate": true}); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "yes"}); err != nil {
		t.Fatal(err)
	}
	if mtDoc := readDict(t, mt); mtDoc["KeepAppsUpToDate"] != true {
		t.Fatalf("steady-state boot overwrote in-iOS setting: %#v", mtDoc)
	}

	// Turning OFF restores the exact pre-performance user values.
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	mtDoc := readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != true {
		t.Fatalf("user accessibility choices lost: %#v", axDoc)
	}
	if mtDoc["KeepAppsUpToDate"] != true {
		t.Fatalf("user Background App Refresh choice lost: %#v", mtDoc)
	}
}

func TestApplyPerformanceModeInterruptedWrite(t *testing.T) {
	// Crash after PerfSaved was recorded and Accessibility was updated, before mt.plist
	// and before locale.json committed Performance="yes".
	root := t.TempDir()
	prefs := filepath.Join(root, "private/var/mobile/Library/Preferences")
	ax := filepath.Join(prefs, "com.apple.Accessibility.plist")
	mt := filepath.Join(prefs, "com.apple.mt.plist")
	if err := os.MkdirAll(prefs, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               true,
		"EnhancedBackgroundContrastEnabled": true,
	}); err != nil {
		t.Fatal(err)
	}
	if err := writePlist(mt, map[string]any{"KeepAppsUpToDate": true}); err != nil {
		t.Fatal(err)
	}
	raw, err := json.Marshal(localeSettings{
		ReduceMotion: "no",
		PerfSaved: &perfSavedState{
			ReduceMotion:       prefSavedTrue,
			ReduceTransparency: prefSavedFalse,
			BackgroundRefresh:  prefSavedTrue,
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
	if mtDoc := readDict(t, mt); mtDoc["KeepAppsUpToDate"] != false {
		t.Fatalf("interrupted enable not completed: %#v", mtDoc)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc := readDict(t, ax)
	mtDoc := readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false || mtDoc["KeepAppsUpToDate"] != true {
		t.Fatalf("interrupted baseline lost: ax=%#v mt=%#v", axDoc, mtDoc)
	}

	// Recovery path B: crash while pending, user disables before next boot.
	if err := writePlist(ax, map[string]any{
		"ReduceMotionEnabled":               true,
		"EnhancedBackgroundContrastEnabled": true,
	}); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(stamp, raw, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{ReduceMotion: "no", Performance: "no"}); err != nil {
		t.Fatal(err)
	}
	axDoc = readDict(t, ax)
	mtDoc = readDict(t, mt)
	if axDoc["ReduceMotionEnabled"] != true || axDoc["EnhancedBackgroundContrastEnabled"] != false || mtDoc["KeepAppsUpToDate"] != true {
		t.Fatalf("interrupted abort did not restore baseline: ax=%#v mt=%#v", axDoc, mtDoc)
	}

	// Corrupt plist fails cleanly without rewriting the corrupt file.
	bad := []byte("bplist00 corrupt")
	if err := os.WriteFile(mt, bad, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := applyLocale(root, localeSettings{Performance: "yes"}); err == nil {
		t.Fatal("accepted undecodable com.apple.mt.plist")
	}
	if got, _ := os.ReadFile(mt); string(got) != string(bad) {
		t.Fatalf("corrupt mt.plist modified: %q", got)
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
			if _, err := os.Stat(filepath.Join(prefs, "com.apple.mt.plist")); !os.IsNotExist(err) {
				t.Fatalf("%s mt.plist created unexpectedly", kind)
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

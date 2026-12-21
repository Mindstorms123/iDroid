// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"github.com/blacktop/go-plist"
)

// The app runs `fwprep locale` before each boot with Android's settings, so that iOS keeps
// this device's language, region and clock format (prepareData leaves en-US; the time zone
// is GuestFiles'). Each setting is written only when Android's has changed since it was
// last written (localeStamp), so a choice made in iOS's own Settings stays until Android's
// changes.

const (
	localeStamp       = "private/var/idroid/locale.json"
	userSettingsPlist = "private/var/containers/Shared/SystemGroup/systemgroup.com.apple.configurationprofiles/Library/ConfigurationProfiles/UserSettings.plist"
)

type localeSettings struct {
	// Only undo a UK sales region set by fwprep, never a pre-existing one.
	UKPhone   bool     `json:"ukPhone,omitempty"`
	Locale    string   `json:"locale,omitempty"`
	Languages []string `json:"languages,omitempty"`
	Hour24    string   `json:"hour24,omitempty"` // "yes", "no", "": not said
	Dark      string   `json:"dark,omitempty"`   // "yes", "no", "auto": by the time of day, "": not said
	// Accessibility, from Android's display and accessibility settings.
	TextSize     string `json:"textsize,omitempty"`     // a UIContentSizeCategory name; "": not said
	ReduceMotion string `json:"reducemotion,omitempty"` // "yes", "no", "": not said
	BoldText     string `json:"boldtext,omitempty"`     // "yes", "no", "": not said
	// Not Android's: "yes" while the boot draws on the CPU (Locales.java), "no" on the GPU.
	ReduceTransparency string `json:"reducetransparency,omitempty"` // "yes", "no", "": not said
	// iPhone Performance mode: "yes", "no", "": not said. PerfSaved preserves pre-mode
	// values in iOS (including "absent") across toggles and interrupted writes.
	Performance string          `json:"performance,omitempty"`
	PerfSaved   *perfSavedState `json:"perf_saved,omitempty"`
	// Keyboards for Android's languages (input modes such as de_DE), added to iOS's.
	Keyboards []string `json:"keyboards,omitempty"`
}

const (
	prefSavedAbsent      = "absent"
	prefSavedValueAbsent = "value_absent"
	prefSavedTrue        = "true"
	prefSavedFalse       = "false"
)

type perfSavedState struct {
	ReduceMotion       string `json:"reducemotion,omitempty"`
	ReduceTransparency string `json:"reducetransparency,omitempty"`
	BackgroundRefresh  string `json:"backgroundrefresh,omitempty"`
	BackgroundPending  bool   `json:"backgroundpending,omitempty"`
}

func (s *perfSavedState) hasAccessibility() bool {
	return s != nil && (s.ReduceMotion != "" || s.ReduceTransparency != "")
}

var kbName = regexp.MustCompile(`^[a-z]{2,3}_[A-Z]{2}$`)

// textSizes are the content size categories iOS's Text Size and Larger Text settings choose
// from (UIKit's preferred content size category, as com.apple.UIKit keeps it).
var textSizes = map[string]bool{
	"UICTContentSizeCategoryXS": true, "UICTContentSizeCategoryS": true, "UICTContentSizeCategoryM": true,
	"UICTContentSizeCategoryL": true, "UICTContentSizeCategoryXL": true, "UICTContentSizeCategoryXXL": true,
	"UICTContentSizeCategoryXXXL": true, "UICTContentSizeCategoryAccessibilityM": true,
	"UICTContentSizeCategoryAccessibilityL": true, "UICTContentSizeCategoryAccessibilityXL": true,
	"UICTContentSizeCategoryAccessibilityXXL": true, "UICTContentSizeCategoryAccessibilityXXXL": true,
}

var (
	locName  = regexp.MustCompile(`^[A-Za-z]{2,8}([_-][A-Za-z0-9]{1,8})*(@[A-Za-z0-9=;\-]+)?$`)
	langName = regexp.MustCompile(`^[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*$`)
)

func (s localeSettings) valid() error {
	if s.Locale != "" && !locName.MatchString(s.Locale) {
		return fmt.Errorf("locale %q", s.Locale)
	}
	for _, l := range s.Languages {
		if !langName.MatchString(l) {
			return fmt.Errorf("language %q", l)
		}
	}
	for _, k := range s.Keyboards {
		if !kbName.MatchString(k) {
			return fmt.Errorf("keyboard %q", k)
		}
	}
	if s.TextSize != "" && !textSizes[s.TextSize] {
		return fmt.Errorf("text size %q", s.TextSize)
	}
	if s.Dark == "auto" {
		s.Dark = "" // checked with the rest without its third value
	}
	for _, v := range []string{s.Hour24, s.Dark, s.ReduceMotion, s.BoldText, s.ReduceTransparency, s.Performance} {
		if v != "" && v != "yes" && v != "no" {
			return fmt.Errorf("%q is not yes or no", v)
		}
	}
	return nil
}

// applyLocale writes what differs between want and the stamp's last, then the stamp.
func applyLocale(root string, want localeSettings) error {
	if err := want.valid(); err != nil {
		return err
	}
	if !isPhone(root) {
		want.Performance = ""
	}
	var last localeSettings
	stamp := filepath.Join(root, localeStamp)
	if raw, err := os.ReadFile(stamp); err == nil {
		json.Unmarshal(raw, &last) // a bad stamp: everything is written again
	}
	v := filepath.Join(root, "private/var")
	global := map[string]any{}
	changed := false
	if want.Locale != "" && want.Locale != last.Locale {
		global["AppleLocale"] = want.Locale
		changed = true
	}
	if len(want.Languages) > 0 && strings.Join(want.Languages, ",") != strings.Join(last.Languages, ",") {
		langs := make([]any, len(want.Languages))
		for i, l := range want.Languages {
			langs[i] = l
		}
		global["AppleLanguages"] = langs
		changed = true
	}
	if want.Hour24 != "" && want.Hour24 != last.Hour24 {
		global["AppleICUForce24HourTime"] = want.Hour24 == "yes"
		global["AppleICUForce12HourTime"] = want.Hour24 == "no"
		changed = true
	}
	prefs := filepath.Join(v, "mobile/Library/Preferences")
	globalPath := filepath.Join(prefs, ".GlobalPreferences.plist")
	if len(want.Keyboards) > 0 && strings.Join(want.Keyboards, ",") != strings.Join(last.Keyboards, ",") {
		// Settings > General > Keyboard > Keyboards: the ones there stay, Android's are added.
		var have []any
		if raw, err := os.ReadFile(globalPath); err == nil {
			doc := map[string]any{}
			if _, err := plist.Unmarshal(raw, &doc); err == nil {
				have, _ = doc["AppleKeyboards"].([]any)
			}
		}
		seeded := len(have) == 0
		if seeded {
			// None set yet: iOS's own defaults, which a list replaces, come first.
			have = []any{"en_US", "emoji@sw=Emoji"}
		}
		kbs := append([]any{}, have...)
		for _, k := range want.Keyboards {
			found := false
			for _, h := range kbs {
				if hs, ok := h.(string); ok && (hs == k || strings.HasPrefix(hs, k+"@")) {
					found = true
					break
				}
			}
			if !found {
				kbs = append(kbs, k)
			}
		}
		if seeded || len(kbs) != len(have) {
			global["AppleKeyboards"] = kbs
			global["AppleKeyboardsExpanded"] = 1
			changed = true
		}
	}
	if changed {
		if err := mergePlist(globalPath, global); err != nil {
			return err
		}
	}
	if want.Dark != "" && want.Dark != last.Dark {
		// UIKit's appearance setting (Settings > Display & Brightness): 1 light, 2 dark,
		// Automatic from 100 (the one last chosen kept as MostRecentAutomaticMode).
		stylePath := filepath.Join(prefs, "com.apple.uikitservices.userInterfaceStyleMode.plist")
		var mode any
		switch want.Dark {
		case "no":
			mode = 1
		case "yes":
			mode = 2
		default: // auto: an Automatic already there stays, with whatever schedule it has
			style := map[string]any{}
			if raw, err := os.ReadFile(stylePath); err == nil {
				plist.Unmarshal(raw, &style) // one that cannot be read: mergePlist says so
			}
			if m, ok := style["UserInterfaceStyleMode"].(uint64); !ok || m == 1 || m == 2 {
				mode = uint64(100)
				if m, ok := style["MostRecentAutomaticMode"].(uint64); ok {
					mode = m
				}
			}
		}
		if mode != nil {
			if err := mergePlist(stylePath, map[string]any{"UserInterfaceStyleMode": mode}); err != nil {
				return err
			}
		}
	}
	if want.TextSize != "" && want.TextSize != last.TextSize {
		// Settings > Display & Brightness > Text Size, and Accessibility's Larger Text.
		if err := mergePlist(filepath.Join(prefs, "com.apple.UIKit.plist"),
			map[string]any{"UIPreferredContentSizeCategoryName": want.TextSize}); err != nil {
			return err
		}
	}
	axPath := filepath.Join(prefs, "com.apple.Accessibility.plist")
	usPath := filepath.Join(root, userSettingsPlist)
	enteringPerf := want.Performance == "yes" && last.Performance != "yes"
	exitingPerf := want.Performance == "no" && (last.Performance == "yes" || last.PerfSaved != nil)
	perfActive := want.Performance == "yes" || (want.Performance == "" && last.Performance == "yes")

	saved := last.PerfSaved
	if enteringPerf && !saved.hasAccessibility() {
		rm, err := readPlistBoolState(axPath, "ReduceMotionEnabled")
		if err != nil {
			return err
		}
		rt, err := readPlistBoolState(axPath, "EnhancedBackgroundContrastEnabled")
		if err != nil {
			return err
		}
		// Keep an already saved BackgroundRefresh baseline if re-enabling while its restore is pending.
		bg := ""
		if saved != nil {
			bg = saved.BackgroundRefresh
		}
		if bg == "" {
			bg, err = readUserSettingsBoolState(usPath)
			if err != nil {
				return err
			}
		}
		saved = &perfSavedState{
			ReduceMotion:       rm,
			ReduceTransparency: rt,
			BackgroundRefresh:  bg,
			BackgroundPending:  bg != "",
		}
		// Persist the pre-performance baseline before modifying any plist so an
		// interrupted write cannot overwrite the user's prior iOS settings.
		pending := last
		pending.PerfSaved = saved
		if err := writeStamp(stamp, pending); err != nil {
			return err
		}
	} else if perfActive && saved != nil && saved.BackgroundRefresh == "" {
		// UserSettings.plist is created on first iOS boot; capture and apply once it appears.
		bg, err := readUserSettingsBoolState(usPath)
		if err != nil {
			return err
		}
		if bg != "" {
			saved.BackgroundRefresh = bg
			saved.BackgroundPending = true
			pending := last
			pending.PerfSaved = saved
			if err := writeStamp(stamp, pending); err != nil {
				return err
			}
		}
	}

	if saved.hasAccessibility() {
		updatePerfSavedBool(&saved.ReduceMotion, want.ReduceMotion, last.ReduceMotion)
		updatePerfSavedBool(&saved.ReduceTransparency, want.ReduceTransparency, last.ReduceTransparency)
	}

	restoreAx := saved == nil || saved.hasAccessibility()
	ax := map[string]any{}
	var axRemove []string
	if want.BoldText != "" && want.BoldText != last.BoldText {
		ax["EnhancedTextLegibilityEnabled"] = want.BoldText == "yes"
	}
	if perfActive {
		if enteringPerf {
			ax["ReduceMotionEnabled"] = true
			ax["EnhancedBackgroundContrastEnabled"] = true
		} else {
			if want.ReduceMotion != "" && want.ReduceMotion != last.ReduceMotion {
				ax["ReduceMotionEnabled"] = true
			}
			if want.ReduceTransparency != "" && want.ReduceTransparency != last.ReduceTransparency &&
				(want.ReduceTransparency == "yes" || last.ReduceTransparency == "yes") {
				ax["EnhancedBackgroundContrastEnabled"] = true
			}
		}
	} else if exitingPerf && restoreAx {
		if saved != nil {
			restorePlistBool(saved, func(s *perfSavedState) string { return s.ReduceMotion },
				"ReduceMotionEnabled", true, ax, &axRemove)
			restorePlistBool(saved, func(s *perfSavedState) string { return s.ReduceTransparency },
				"EnhancedBackgroundContrastEnabled", true, ax, &axRemove)
		} else {
			ax["ReduceMotionEnabled"] = want.ReduceMotion == "yes" || (want.ReduceMotion == "" && last.ReduceMotion == "yes")
			ax["EnhancedBackgroundContrastEnabled"] = want.ReduceTransparency == "yes" || (want.ReduceTransparency == "" && last.ReduceTransparency == "yes")
		}
	} else {
		if want.ReduceMotion != "" && want.ReduceMotion != last.ReduceMotion {
			ax["ReduceMotionEnabled"] = want.ReduceMotion == "yes"
		}
		// Reduce Transparency (Settings > Accessibility > Display & Text Size), the key beside
		// ReduceMotionEnabled in libAccessibility's. "no" is written only to undo a "yes" of
		// this: off is iOS's default, and a first "no" would turn off one chosen in iOS.
		if want.ReduceTransparency != "" && want.ReduceTransparency != last.ReduceTransparency &&
			(want.ReduceTransparency == "yes" || last.ReduceTransparency == "yes") {
			ax["EnhancedBackgroundContrastEnabled"] = want.ReduceTransparency == "yes"
		}
	}
	if len(ax) > 0 || len(axRemove) > 0 {
		if err := applyPlistKeys(axPath, ax, axRemove); err != nil {
			return err
		}
	}
	if exitingPerf && saved != nil && saved.BackgroundRefresh != "" {
		// Record completed accessibility restoration before touching UserSettings.plist
		// so a failure or kill there does not replay old accessibility values on later boots.
		saved.ReduceMotion = ""
		saved.ReduceTransparency = ""
		saved.BackgroundPending = false
		pending := stampAfter(last, want)
		pending.Performance = "no"
		pending.PerfSaved = saved
		if err := writeStamp(stamp, pending); err != nil {
			return err
		}
	}

	if perfActive && saved != nil && saved.BackgroundRefresh != "" && (enteringPerf || saved.BackgroundPending) {
		// Performance mode only writes false, so a true is the user's: also one set in iOS since
		// an earlier try failed, however often. Keep it before it is overwritten.
		now, err := readUserSettingsBoolState(usPath)
		if err != nil {
			return err
		}
		if now == prefSavedTrue && saved.BackgroundRefresh != now {
			saved.BackgroundRefresh = now
			saved.BackgroundPending = true
			pending := last
			pending.PerfSaved = saved
			if err := writeStamp(stamp, pending); err != nil {
				return err
			}
		}
		if err := disableBackgroundRefresh(usPath); err != nil {
			return err
		}
		saved.BackgroundPending = false
	} else if exitingPerf && saved != nil && saved.BackgroundRefresh != "" {
		if err := restoreBackgroundRefresh(usPath, saved.BackgroundRefresh); err != nil {
			return err
		}
	}

	next := stampAfter(last, want)
	if exitingPerf {
		next.Performance = "no"
		next.PerfSaved = nil
	} else if perfActive {
		next.Performance = "yes"
		next.PerfSaved = saved
	}
	// A registry refresh can restore the original sales region even when the
	// locale stamp is current. Partial updates (e.g. transparency) leave it alone.
	if uk := ukLocale(want.Locale); want.Locale != "" && (uk || last.UKPhone) {
		owned, err := syncPhoneRegion(root, uk, next)
		if err != nil {
			return fmt.Errorf("phone sales region: %w", err)
		}
		next.UKPhone = owned
	}
	return writeStamp(stamp, next)
}

func boolState(val any) string {
	switch v := val.(type) {
	case bool:
		if v {
			return prefSavedTrue
		}
		return prefSavedFalse
	case uint64:
		if v != 0 {
			return prefSavedTrue
		}
		return prefSavedFalse
	case int64:
		if v != 0 {
			return prefSavedTrue
		}
		return prefSavedFalse
	default:
		return prefSavedAbsent
	}
}

func readPlistBoolState(path, key string) (string, error) {
	raw, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		return prefSavedAbsent, nil
	}
	if err != nil {
		return "", err
	}
	doc := map[string]any{}
	if _, err := plist.Unmarshal(raw, &doc); err != nil {
		return "", fmt.Errorf("%s: %v", path, err)
	}
	if doc == nil {
		return "", fmt.Errorf("%s: not a dictionary", path)
	}
	val, ok := doc[key]
	if !ok {
		return prefSavedAbsent, nil
	}
	return boolState(val), nil
}

func readUserSettings(path string) (doc map[string]any, format int, mode os.FileMode, exists bool, err error) {
	raw, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		return nil, 0, 0, false, nil
	}
	if err != nil {
		return nil, 0, 0, false, err
	}
	st, err := os.Stat(path)
	if err != nil {
		return nil, 0, 0, false, err
	}
	format, err = plist.Unmarshal(raw, &doc)
	if err != nil {
		return nil, 0, 0, false, fmt.Errorf("%s: %v", path, err)
	}
	if doc == nil {
		return nil, 0, 0, false, fmt.Errorf("%s: not a dictionary", path)
	}
	if format != plist.BinaryFormat && format != plist.XMLFormat {
		format = plist.XMLFormat
	}
	perm := st.Mode().Perm()
	if perm == 0 {
		perm = 0o600
	}
	return doc, format, perm, true, nil
}

func userSettingsBoolState(doc map[string]any) string {
	rb, _ := doc["restrictedBool"].(map[string]any)
	entry, ok := rb["allowAutomaticAppUpdates"].(map[string]any)
	if !ok {
		return prefSavedAbsent
	}
	val, ok := entry["value"]
	if !ok {
		return prefSavedValueAbsent
	}
	return boolState(val)
}

func readUserSettingsBoolState(path string) (string, error) {
	doc, _, _, exists, err := readUserSettings(path)
	if err != nil || !exists {
		return "", err
	}
	return userSettingsBoolState(doc), nil
}

func writeUserSettings(path string, doc map[string]any, format int, mode os.FileMode) error {
	var out []byte
	var err error
	if format == plist.XMLFormat {
		out, err = plist.MarshalIndent(doc, format, "\t")
	} else {
		out, err = plist.Marshal(doc, format)
	}
	if err != nil {
		return err
	}
	return writeFileAtomicMode(path, out, mode)
}

func disableBackgroundRefresh(path string) error {
	doc, format, mode, exists, err := readUserSettings(path)
	if err != nil || !exists {
		return err
	}
	rb, _ := doc["restrictedBool"].(map[string]any)
	if rb == nil {
		rb = map[string]any{}
		doc["restrictedBool"] = rb
	}
	entry, _ := rb["allowAutomaticAppUpdates"].(map[string]any)
	if entry == nil {
		rb["allowAutomaticAppUpdates"] = map[string]any{"ask": false, "value": false}
	} else if v, ok := entry["value"].(bool); ok && !v {
		return nil
	} else {
		entry["value"] = false
	}
	return writeUserSettings(path, doc, format, mode)
}

func restoreBackgroundRefresh(path, savedState string) error {
	doc, format, mode, exists, err := readUserSettings(path)
	if err != nil || !exists {
		return err
	}
	// Keep the user's in-iOS choice if allowAutomaticAppUpdates is no longer our false.
	if userSettingsBoolState(doc) != prefSavedFalse {
		return nil
	}
	rb, _ := doc["restrictedBool"].(map[string]any)
	entry, _ := rb["allowAutomaticAppUpdates"].(map[string]any)
	switch savedState {
	case prefSavedTrue:
		entry["value"] = true
	case prefSavedValueAbsent:
		delete(entry, "value")
	case prefSavedAbsent:
		delete(rb, "allowAutomaticAppUpdates")
	default:
		return nil
	}
	return writeUserSettings(path, doc, format, mode)
}

func updatePerfSavedBool(saved *string, want, last string) {
	if want == "yes" && last != "yes" {
		*saved = prefSavedTrue
	} else if want == "no" && last == "yes" {
		*saved = prefSavedFalse
	}
}

func restorePlistBool(saved *perfSavedState, pick func(*perfSavedState) string,
	key string, removeIfAbsent bool, set map[string]any, remove *[]string) {
	state := prefSavedAbsent
	if saved != nil {
		state = pick(saved)
	}
	switch state {
	case prefSavedTrue:
		set[key] = true
	case prefSavedFalse:
		set[key] = false
	default:
		if removeIfAbsent {
			*remove = append(*remove, key)
		} else {
			set[key] = false
		}
	}
}

func writeStamp(stamp string, s localeSettings) error {
	if err := os.MkdirAll(filepath.Dir(stamp), 0o755); err != nil {
		return err
	}
	raw, err := json.Marshal(s)
	if err != nil {
		return err
	}
	return writeFileAtomic(stamp, raw)
}

func writeLocaleStamp(root string, settings localeSettings) error {
	return writeStamp(filepath.Join(root, localeStamp), settings)
}

// The first country subtag follows the language and optional script.
// Locales.iosLocale uses an underscore, while the CLI also accepts BCP 47.
func ukLocale(locale string) bool {
	base, _, _ := strings.Cut(locale, "@")
	parts := strings.Split(strings.ReplaceAll(base, "-", "_"), "_")
	if len(parts) > 2 && len(parts[1]) == 4 {
		parts = parts[1:]
	}
	return len(parts) > 1 && strings.EqualFold(parts[1], "GB")
}

// Settings and the emoji keyboard use the iPhone's sales region even with
// AppleLocale set. Only switch between our stock MPUX3 and its UK variant.
// Leave other devices and custom model/region combinations alone.
func syncPhoneRegion(root string, uk bool, next localeSettings) (bool, error) {
	path := filepath.Join(root, registryDir, registryFile)
	reg, err := readRegistry(path)
	if os.IsNotExist(err) {
		return next.UKPhone, nil
	}
	if err != nil {
		return false, err
	}
	_, nodes, _ := registryNodes(reg)
	for _, child := range nodes {
		node, _, _ := registryNodes(child)
		if name, _ := node.get("name"); name != vStr("device-tree") {
			continue
		}
		raw, _ := node.get("props")
		props, _ := raw.(vDict)
		data := func(key string) string {
			v, _ := props.get(key)
			b, _ := v.(vData)
			return string(b)
		}
		if data("model") != phoneModel+"\x00" || data("model-number") != string(fills["model-number"]) {
			return false, nil
		}
		from, to := string(fills["region-info"]), "B/A\x00"
		oldModel, newModel := string(fills["regulatory-model-number"]), "A2882\x00"
		if !uk {
			from, to = to, from
			oldModel, newModel = newModel, oldModel
		}
		atTarget := data("region-info") == to && data("regulatory-model-number") == newModel
		if atTarget && uk {
			return next.UKPhone, nil
		}
		if !atTarget && (data("region-info") != from || data("regulatory-model-number") != oldModel) {
			return false, nil
		}
		// Preferences already match next. Keep that fact and ownership
		// together through either transition, so retrying with the previous
		// locale also restores its preferences after an interruption.
		next.UKPhone = true
		if err := writeLocaleStamp(root, next); err != nil {
			return false, err
		}
		// A registry rebuild may have restored the stock pair on this very
		// boot. Its cached UK answers still need invalidating before we forget
		// ownership. Leave the registry intact if invalidation fails.
		cache := filepath.Join(root, "private/var/containers/Shared/SystemGroup/systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist")
		if err := os.Remove(cache); err != nil && !os.IsNotExist(err) {
			return false, err
		}
		if atTarget {
			return false, nil
		}
		props.set("region-info", vData(to))
		props.set("regulatory-model-number", vData(newModel))
		return uk, writeFileAtomic(path, serializeRegistry(reg))
	}
	return false, nil
}

// mergePlist sets keys in the dictionary plist at path (made where there is none; one that
// cannot be read is made anew), keeping its other keys.
func mergePlist(path string, keys map[string]any) error {
	return applyPlistKeys(path, keys, nil)
}

func applyPlistKeys(path string, set map[string]any, remove []string) error {
	doc := map[string]any{}
	if raw, err := os.ReadFile(path); err == nil {
		// A file this cannot read as a dictionary is left as it is: rewriting it with only
		// these keys would lose the rest of its preferences.
		if _, err := plist.Unmarshal(raw, &doc); err != nil {
			return fmt.Errorf("%s: %v", path, err)
		}
		if doc == nil {
			return fmt.Errorf("%s: not a dictionary", path)
		}
	} else if !os.IsNotExist(err) {
		return err
	} else if len(set) == 0 {
		return nil
	}
	for k, val := range set {
		doc[k] = val
	}
	for _, k := range remove {
		delete(doc, k)
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := writePlist(tmp, doc); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func localeCmd(args []string) error {
	fl := flag.NewFlagSet("locale", flag.ExitOnError)
	root := fl.String("root", "", "the root")
	var s localeSettings
	fl.StringVar(&s.Locale, "locale", "", "ICU locale, e.g. en_US")
	langs := fl.String("languages", "", "BCP 47 languages, most wanted first, comma-separated")
	fl.StringVar(&s.Hour24, "hour24", "", "yes or no: the clock's format; empty: leave it")
	fl.StringVar(&s.Dark, "dark", "", "yes, no or auto: dark appearance, or iOS's Automatic; empty: leave it")
	fl.StringVar(&s.TextSize, "textsize", "", "UIContentSizeCategory name, e.g. UICTContentSizeCategoryXL; empty: leave it")
	fl.StringVar(&s.ReduceMotion, "reducemotion", "", "yes or no: Reduce Motion; empty: leave it")
	fl.StringVar(&s.BoldText, "boldtext", "", "yes or no: Bold Text; empty: leave it")
	fl.StringVar(&s.ReduceTransparency, "reducetransparency", "", "yes or no: Reduce Transparency; empty: leave it")
	fl.StringVar(&s.Performance, "performance", "", "yes or no: iPhone performance mode; empty: leave it")
	kbs := fl.String("keyboards", "", "input modes to add to iOS's keyboards, e.g. en_US,de_DE")
	fl.Parse(args)
	if *root == "" || fl.NArg() != 0 {
		usage()
	}
	if *langs != "" {
		s.Languages = strings.Split(*langs, ",")
	}
	if *kbs != "" {
		s.Keyboards = strings.Split(*kbs, ",")
	}
	return applyLocale(*root, s)
}

// stampAfter is the stamp once want is written over last: each setting want names replaces
// last's, and a setting it leaves out keeps last's value, so a later run that names it again
// with the same value does not overwrite what was chosen in iOS meanwhile.
func stampAfter(last, want localeSettings) localeSettings {
	next := last
	if want.Locale != "" {
		next.Locale = want.Locale
	}
	if len(want.Languages) > 0 {
		next.Languages = want.Languages
	}
	if want.Hour24 != "" {
		next.Hour24 = want.Hour24
	}
	if want.Dark != "" {
		next.Dark = want.Dark
	}
	if want.TextSize != "" {
		next.TextSize = want.TextSize
	}
	if want.ReduceMotion != "" {
		next.ReduceMotion = want.ReduceMotion
	}
	if want.BoldText != "" {
		next.BoldText = want.BoldText
	}
	if want.ReduceTransparency != "" {
		next.ReduceTransparency = want.ReduceTransparency
	}
	if len(want.Keyboards) > 0 {
		next.Keyboards = want.Keyboards
	}
	return next
}

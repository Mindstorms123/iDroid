// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Opt-in iPhone performance mode: off by default, shown and applied only for the phone
 * (never Watch, iPad, or Mac). Combines iOS accessibility/background-refresh preferences
 * via {@code fwprep locale} with non-destructive runtime overrides for refresh rate (60 Hz
 * ceiling), display scale (2x), and motion sensor polling (5 Hz, keeping screen rotation
 * untouched).
 */
final class PerformanceMode {
    /** The preference key, in the app's panel preferences. */
    static final String KEY = "performance_mode";
    static final String PHONE_MODEL = "iPhone14,7";
    static final int REFRESH_CAP_HZ = 60;
    static final int SCALE_OVERRIDE = 2;

    private PerformanceMode() { }

    static boolean isPhone(String model) {
        return PHONE_MODEL.equals(model);
    }

    static boolean effective(String model, boolean enabled) {
        return isPhone(model) && enabled;
    }

    static boolean shouldShowSetting(String model) {
        return isPhone(model);
    }

    /** Adds {@code -performance yes|no} for {@code fwprep locale} on the phone only. */
    static void appendLocaleArgs(List<String> cmd, String model, boolean enabled) {
        if (!isPhone(model)) return;
        cmd.add("-performance");
        cmd.add(enabled ? "yes" : "no");
    }

    /** Rendering quality override: 2x when performance mode is active on the phone. */
    static int effectiveQuality(int configuredQuality, String model, boolean enabled) {
        return effective(model, enabled) ? SCALE_OVERRIDE : configuredQuality;
    }

    static boolean overridesQuality(int configuredQuality, String model, boolean enabled) {
        return effective(model, enabled) && configuredQuality != SCALE_OVERRIDE;
    }

    /** Refresh rate ceiling: at most 60 Hz when active on the phone, keeping 30 Hz if chosen. */
    static int effectiveRefreshHz(int configuredHz, String model, boolean enabled) {
        if (!effective(model, enabled)) return configuredHz;
        return configuredHz == 0 || configuredHz > REFRESH_CAP_HZ ? REFRESH_CAP_HZ : configuredHz;
    }

    static boolean overridesRefresh(int configuredHz, String model, boolean enabled) {
        return effective(model, enabled) && (configuredHz == 0 || configuredHz > REFRESH_CAP_HZ);
    }

    /**
     * Motion sensor interval override: caps accelerometer, gyro, magnetometer, and device
     * motion at 5 Hz ({@link MotionAxes#IDLE_US}) while keeping orientation and ambient
     * light untouched so screen rotation continues normally.
     */
    static int effectiveSensorIntervalUs(int sensor, int requestedUs, String model, boolean enabled) {
        if (requestedUs <= 0 || !effective(model, enabled)) return requestedUs;
        if (sensor == PanelOutbox.ORIENTATION || sensor == PanelOutbox.AMBIENT_LIGHT) return requestedUs;
        return Math.max(requestedUs, MotionAxes.IDLE_US);
    }

    /** On-demand MotionLink sampling period when performance mode is active on the phone. */
    static int effectiveMotionLinkPeriodUs(String model, boolean enabled) {
        return effective(model, enabled) ? MotionAxes.IDLE_US : 20_000;
    }

    /**
     * Latches the effective performance mode once per guest boot across Activity reconnects and
     * app process restarts while the guest stays alive.
     */
    static final class Session {
        static final String FILE = "perf-mode";
        private Boolean latched;
        private File lastHome;

        synchronized boolean beginBoot(File home, String model, boolean configured) {
            if (!isPhone(model)) {
                clear();
                latched = false;
                return false;
            }
            latched = configured;
            lastHome = home;
            writeState(home, configured);
            return configured;
        }

        synchronized boolean reattach(File home, String model, boolean configured) {
            if (!isPhone(model)) {
                latched = false;
                return false;
            }
            lastHome = home;
            if (latched == null) {
                Boolean saved = readState(home);
                latched = saved != null ? saved : configured;
            }
            return latched;
        }

        synchronized boolean effective(File home, String model, boolean configured) {
            if (!isPhone(model)) return false;
            if (latched != null) return latched;
            Boolean saved = readState(home);
            if (saved != null) {
                lastHome = home;
                latched = saved;
                return saved;
            }
            return configured;
        }

        synchronized void clear() {
            latched = null;
            if (lastHome != null) {
                new File(lastHome, FILE).delete();
                lastHome = null;
            }
        }

        private static Boolean readState(File home) {
            if (home == null) return null;
            File file = new File(home, FILE);
            if (!file.isFile()) return null;
            try {
                String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
                if ("1".equals(text)) return true;
                if ("0".equals(text)) return false;
            } catch (IOException ignored) {
            }
            return null;
        }

        private static void writeState(File home, boolean active) {
            if (home == null) return;
            File file = new File(home, FILE);
            File tmp = new File(home, FILE + ".tmp");
            try {
                Files.write(tmp.toPath(), (active ? "1\n" : "0\n").getBytes(StandardCharsets.UTF_8));
                try {
                    Files.move(tmp.toPath(), file.toPath(),
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ignored) {
                tmp.delete();
            }
        }
    }
}

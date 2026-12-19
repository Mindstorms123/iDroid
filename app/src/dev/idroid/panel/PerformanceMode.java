// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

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

    /** Effective iOS Reduce Motion combining Android's animation toggle and performance mode. */
    static boolean effectiveReduceMotion(boolean removeAnimations, String model, boolean perfEnabled) {
        return removeAnimations || effective(model, perfEnabled);
    }

    /** Effective iOS Reduce Transparency combining CPU rendering and performance mode. */
    static boolean effectiveReduceTransparency(boolean cpuRendering, String model, boolean perfEnabled) {
        return cpuRendering || effective(model, perfEnabled);
    }
}

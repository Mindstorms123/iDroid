// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PerformanceModeTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        String phone = PerformanceMode.PHONE_MODEL;
        String[] others = {"Watch7,1", "iPad14,1", "MacBookAir10,1"};

        // Shown and effective only on iPhone.
        check(PerformanceMode.shouldShowSetting(phone), "phone must show setting");
        check(!PerformanceMode.effective(phone, false), "off by default");
        check(PerformanceMode.effective(phone, true), "effective when on for phone");
        for (String model : others) {
            check(!PerformanceMode.shouldShowSetting(model), model + " must not show setting");
            check(!PerformanceMode.effective(model, true), model + " must ignore performance mode");
            check(!PerformanceMode.effective(model, false), model + " off");
        }

        // Part (A): ON -> OFF -> ON for phone locale arguments; other devices untouched.
        List<String> localeCmd = new ArrayList<>();
        PerformanceMode.appendLocaleArgs(localeCmd, phone, true);
        check(localeCmd.equals(Arrays.asList("-performance", "yes")), "locale ON: " + localeCmd);

        localeCmd.clear();
        PerformanceMode.appendLocaleArgs(localeCmd, phone, false);
        check(localeCmd.equals(Arrays.asList("-performance", "no")), "locale OFF: " + localeCmd);

        localeCmd.clear();
        PerformanceMode.appendLocaleArgs(localeCmd, phone, true);
        check(localeCmd.equals(Arrays.asList("-performance", "yes")), "locale re-ON: " + localeCmd);

        for (String model : others) {
            for (boolean enabled : new boolean[]{false, true}) {
                localeCmd.clear();
                PerformanceMode.appendLocaleArgs(localeCmd, model, enabled);
                check(localeCmd.isEmpty(), model + " locale args not empty: " + localeCmd);
            }
        }

        // Part (B): non-destructive overrides for quality, refresh rate, and motion sensors.
        // Quality: 3x and Auto override to 2x while ON; 2x not reported as overridden; restored when OFF.
        check(PerformanceMode.effectiveQuality(3, phone, false) == 3, "quality 3x off");
        check(PerformanceMode.effectiveQuality(3, phone, true) == 2, "quality 3x -> 2x on");
        check(PerformanceMode.effectiveQuality(-1, phone, true) == 2, "quality Auto -> 2x on");
        check(PerformanceMode.effectiveQuality(2, phone, true) == 2, "quality 2x stays 2x");
        check(PerformanceMode.overridesQuality(3, phone, true), "3x overridden");
        check(PerformanceMode.overridesQuality(-1, phone, true), "Auto overridden");
        check(!PerformanceMode.overridesQuality(2, phone, true), "2x not overridden");
        check(!PerformanceMode.overridesQuality(3, phone, false), "not overridden when off");

        // Refresh rate: Auto (0) and >60 cap at 60 Hz; 30 Hz stays 30 Hz; restored when OFF.
        check(PerformanceMode.effectiveRefreshHz(0, phone, false) == 0, "refresh Auto off");
        check(PerformanceMode.effectiveRefreshHz(0, phone, true) == 60, "refresh Auto -> 60 on");
        check(PerformanceMode.effectiveRefreshHz(120, phone, true) == 60, "refresh 120 -> 60 on");
        check(PerformanceMode.effectiveRefreshHz(60, phone, true) == 60, "refresh 60 stays 60");
        check(PerformanceMode.effectiveRefreshHz(30, phone, true) == 30, "refresh 30 stays 30");
        check(PerformanceMode.overridesRefresh(0, phone, true), "Auto refresh overridden");
        check(!PerformanceMode.overridesRefresh(60, phone, true), "60 Hz not overridden");
        check(!PerformanceMode.overridesRefresh(30, phone, true), "30 Hz not overridden");
        check(!PerformanceMode.overridesRefresh(0, phone, false), "not overridden when off");

        // Motion sensors: accel/gyro/mag/device-motion throttled to 5 Hz (200_000 us);
        // orientation and ambient light stay untouched; 0 (off) stays 0.
        check(PerformanceMode.effectiveSensorIntervalUs(1, 10_000, phone, false) == 10_000, "accel off");
        check(PerformanceMode.effectiveSensorIntervalUs(1, 10_000, phone, true) == MotionAxes.IDLE_US, "accel on");
        check(PerformanceMode.effectiveSensorIntervalUs(2, 5_000, phone, true) == MotionAxes.IDLE_US, "gyro on");
        check(PerformanceMode.effectiveSensorIntervalUs(3, 50_000, phone, true) == MotionAxes.IDLE_US, "mag on");
        check(PerformanceMode.effectiveSensorIntervalUs(4, 10_000, phone, true) == MotionAxes.IDLE_US, "device motion on");
        check(PerformanceMode.effectiveSensorIntervalUs(4, 500_000, phone, true) == 500_000, "slower rate kept");
        check(PerformanceMode.effectiveSensorIntervalUs(4, 0, phone, true) == 0, "off sensor stays off");
        check(PerformanceMode.effectiveSensorIntervalUs(PanelOutbox.ORIENTATION, 10_000, phone, true) == 10_000,
                "orientation untouched for screen rotation");
        check(PerformanceMode.effectiveSensorIntervalUs(PanelOutbox.AMBIENT_LIGHT, 10_000, phone, true) == 10_000,
                "ambient light untouched");
        check(PerformanceMode.effectiveMotionLinkPeriodUs(phone, false) == 20_000, "MotionLink normal");
        check(PerformanceMode.effectiveMotionLinkPeriodUs(phone, true) == MotionAxes.IDLE_US, "MotionLink perf");

        // Watch, iPad, and Mac remain untouched for Part (B) too.
        for (String model : others) {
            check(PerformanceMode.effectiveQuality(3, model, true) == 3, model + " quality untouched");
            check(!PerformanceMode.overridesQuality(3, model, true), model + " quality not overridden");
            check(PerformanceMode.effectiveRefreshHz(0, model, true) == 0, model + " refresh untouched");
            check(!PerformanceMode.overridesRefresh(0, model, true), model + " refresh not overridden");
            check(PerformanceMode.effectiveSensorIntervalUs(4, 10_000, model, true) == 10_000,
                    model + " sensor untouched");
            check(PerformanceMode.effectiveMotionLinkPeriodUs(model, true) == 20_000,
                    model + " MotionLink untouched");
        }

        // Interaction with Android "Remove animations" and CPU rendering.
        check(!PerformanceMode.effectiveReduceMotion(false, phone, false), "motion both off");
        check(PerformanceMode.effectiveReduceMotion(true, phone, false), "motion Android on");
        check(PerformanceMode.effectiveReduceMotion(false, phone, true), "motion perf on");
        check(PerformanceMode.effectiveReduceMotion(true, phone, true), "motion both on");

        check(!PerformanceMode.effectiveReduceTransparency(false, phone, false), "transparency both off");
        check(PerformanceMode.effectiveReduceTransparency(true, phone, false), "transparency CPU on");
        check(PerformanceMode.effectiveReduceTransparency(false, phone, true), "transparency perf on");
        check(PerformanceMode.effectiveReduceTransparency(true, phone, true), "transparency both on");

        for (String model : others) {
            check(!PerformanceMode.effectiveReduceMotion(false, model, true), model + " motion");
            check(PerformanceMode.effectiveReduceMotion(true, model, true), model + " Android motion");
            check(!PerformanceMode.effectiveReduceTransparency(false, model, true), model + " transparency");
            check(PerformanceMode.effectiveReduceTransparency(true, model, true), model + " CPU transparency");
        }
    }
}

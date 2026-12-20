// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
        check(PerformanceMode.effectiveSensorIntervalUs(PanelOutbox.COMPASS_MOTION, 10_000, phone, false) == 10_000,
                "compass motion off");
        check(PerformanceMode.effectiveSensorIntervalUs(PanelOutbox.COMPASS_MOTION, 10_000, phone, true)
                == MotionAxes.IDLE_US, "compass motion on");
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
            check(PerformanceMode.effectiveSensorIntervalUs(PanelOutbox.COMPASS_MOTION, 10_000, model, true) == 10_000,
                    model + " compass untouched");
            check(PerformanceMode.effectiveMotionLinkPeriodUs(model, true) == 20_000,
                    model + " MotionLink untouched");
        }

        try {
            testSessionLatchAndRestart(phone, others);
        } catch (Exception e) {
            throw new AssertionError("session test failed", e);
        }
    }

    private static void testSessionLatchAndRestart(String phone, String[] others) throws Exception {
        File home = Files.createTempDirectory("perf-session").toFile();
        try {
            PerformanceMode.Session session = new PerformanceMode.Session();
            // Boot with performance mode OFF, then toggle setting ON while guest stays alive.
            check(!session.beginBoot(home, phone, false), "boot off");
            check(!session.effective(home, phone, true), "reconnect keeps latched off");
            check(!session.reattach(home, phone, true), "reattach in same process keeps off");

            // Process restart while guest is still running: reattach first, then effective.
            PerformanceMode.Session restartedA = new PerformanceMode.Session();
            check(!restartedA.reattach(home, phone, true), "restarted reattach keeps persisted off");
            check(!restartedA.effective(home, phone, true), "restarted effective keeps persisted off");

            // Shutdown and new boot with performance mode ON; toggle OFF while running.
            restartedA.clear();
            check(!new File(home, PerformanceMode.Session.FILE).exists(), "clear removes state file");
            check(restartedA.beginBoot(home, phone, true), "boot on");
            check(restartedA.effective(home, phone, false), "reconnect keeps latched on");

            // Process restart where sensor request arrives BEFORE Kernel.boot reattaches.
            PerformanceMode.Session restartedB = new PerformanceMode.Session();
            check(restartedB.effective(home, phone, false), "early sensor request keeps persisted on");
            check(restartedB.reattach(home, phone, false), "late reattach keeps persisted on");

            // Concurrent sensor and boot threads on a restarted process agree on the latched state.
            PerformanceMode.Session concurrent = new PerformanceMode.Session();
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                CountDownLatch gate = new CountDownLatch(1);
                List<Future<Boolean>> futures = new ArrayList<>();
                for (int i = 0; i < 8; i++) {
                    final boolean doReattach = (i & 1) == 0;
                    futures.add(pool.submit(() -> {
                        gate.await();
                        return doReattach
                                ? concurrent.reattach(home, phone, false)
                                : concurrent.effective(home, phone, false);
                    }));
                }
                gate.countDown();
                for (Future<Boolean> f : futures) {
                    check(f.get(), "concurrent thread must observe latched on");
                }
            } finally {
                pool.shutdownNow();
            }

            // Other devices stay off even if a phone file exists.
            for (String model : others) {
                PerformanceMode.Session other = new PerformanceMode.Session();
                check(!other.beginBoot(home, model, true), model + " boot off");
                check(!other.effective(home, model, true), model + " effective off");
            }

            // After clear, a fresh boot picks up the newly configured value.
            restartedB.clear();
            check(!restartedB.beginBoot(home, phone, false), "new boot picks up false");
        } finally {
            deleteTree(home);
        }
    }

    private static void deleteTree(File f) throws IOException {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteTree(c);
        }
        Files.deleteIfExists(f.toPath());
    }
}

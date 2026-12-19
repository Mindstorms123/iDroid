// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public final class PhantomGuideTest {
    private static void check(PhantomGuide guide, boolean steps, boolean commandsWithoutAsk, boolean commandsWhenAsked) {
        if (guide.steps() != steps
                || guide.commands(false) != commandsWithoutAsk
                || guide.commands(true) != commandsWhenAsked) {
            throw new AssertionError("unexpected behavior for " + guide
                    + ": steps=" + guide.steps()
                    + " commands(false)=" + guide.commands(false)
                    + " commands(true)=" + guide.commands(true));
        }
    }

    private static void expect(boolean limited, boolean developerOptions, int sdk, PhantomGuide expected) {
        PhantomGuide actual = PhantomGuide.of(limited, developerOptions, sdk);
        if (actual != expected) {
            throw new AssertionError("of(" + limited + ", " + developerOptions + ", " + sdk + ") = "
                    + actual + ", want " + expected);
        }
    }

    public static void main(String[] args) {
        if (PhantomGuide.values().length != 4) {
            throw new AssertionError("untested PhantomGuide constants");
        }

        check(PhantomGuide.NOTHING, false, false, false);
        check(PhantomGuide.SHOW_DEVELOPER_OPTIONS, true, false, true);
        check(PhantomGuide.TURN_SWITCH_ON, true, false, true);
        check(PhantomGuide.COMPUTER, false, true, true);

        // No limit or already lifted: no guide on any Android version, even if ADB was opened before.
        for (int sdk : new int[]{30, 31, 32, 33, 34, 35, 36}) {
            for (boolean devOpts : new boolean[]{false, true}) {
                expect(false, devOpts, sdk, PhantomGuide.NOTHING);
            }
        }

        // Android 12 and 12L (API 31, 32): no switch, ADB commands immediately, no steps.
        for (int sdk : new int[]{30, 31, 32}) {
            for (boolean devOpts : new boolean[]{false, true}) {
                expect(true, devOpts, sdk, PhantomGuide.COMPUTER);
            }
        }

        // Android 13+ (API 33+): always both steps, ADB only after tapping the fallback button.
        for (int sdk : new int[]{33, 34, 35, 36}) {
            expect(true, false, sdk, PhantomGuide.SHOW_DEVELOPER_OPTIONS);
            expect(true, true, sdk, PhantomGuide.TURN_SWITCH_ON);
        }

        // Typical Android 13+ progression: hidden dev options -> dev options shown -> limit lifted.
        PhantomGuide step1 = PhantomGuide.of(true, false, 34);
        PhantomGuide step2 = PhantomGuide.of(true, true, 34);
        PhantomGuide done = PhantomGuide.of(false, true, 34);
        if (step1 != PhantomGuide.SHOW_DEVELOPER_OPTIONS || !step1.steps() || step1.commands(false))
            throw new AssertionError("step 1");
        if (step2 != PhantomGuide.TURN_SWITCH_ON || !step2.steps() || step2.commands(false) || !step2.commands(true))
            throw new AssertionError("step 2");
        if (done != PhantomGuide.NOTHING || done.steps() || done.commands(true))
            throw new AssertionError("lifted");
    }
}

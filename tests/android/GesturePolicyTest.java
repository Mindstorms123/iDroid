// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public final class GesturePolicyTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void checkClose(float actual, float expected, String what) {
        if (Math.abs(actual - expected) > 1e-5f)
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
    }

    private static void testRightEdgeAndPinScope() {
        check(GesturePolicy.resolveRightEdge(null, false) == GesturePolicy.RightEdge.BACK, "default is Back");
        check(GesturePolicy.resolveRightEdge(null, true) == GesturePolicy.RightEdge.HOME, "legacy home pref migrates");
        check(GesturePolicy.resolveRightEdge("BACK", true) == GesturePolicy.RightEdge.BACK, "saved Back overrides legacy");
        check(GesturePolicy.resolveRightEdge("FORWARD", false) == GesturePolicy.RightEdge.FORWARD, "saved Forward");
        check(GesturePolicy.resolveRightEdge("HOME", false) == GesturePolicy.RightEdge.HOME, "saved Home");
        check(GesturePolicy.resolveRightEdge("BOGUS", true) == GesturePolicy.RightEdge.HOME, "invalid saved falls back to legacy");
        check(GesturePolicy.resolveRightEdge("BOGUS", false) == GesturePolicy.RightEdge.BACK, "invalid saved falls back to Back");

        check(GesturePolicy.rightEdgeAction(true, GesturePolicy.RightEdge.BACK) == GesturePolicy.RightEdge.BACK, "phone Back");
        check(GesturePolicy.rightEdgeAction(true, GesturePolicy.RightEdge.FORWARD) == GesturePolicy.RightEdge.FORWARD, "phone Forward");
        check(GesturePolicy.rightEdgeAction(true, GesturePolicy.RightEdge.HOME) == GesturePolicy.RightEdge.HOME, "phone Home");
        check(GesturePolicy.rightEdgeAction(false, GesturePolicy.RightEdge.BACK) == GesturePolicy.RightEdge.HOME, "non-phone preserves Home");
        check(GesturePolicy.rightEdgeAction(false, GesturePolicy.RightEdge.FORWARD) == GesturePolicy.RightEdge.HOME, "non-phone Forward preserves Home");
        check(GesturePolicy.rightEdgeAction(false, null) == GesturePolicy.RightEdge.HOME, "non-phone null preserves Home");

        check(GesturePolicy.rightEdgeForwardsToIos(GesturePolicy.RightEdge.BACK), "Back uses iOS edge");
        check(GesturePolicy.rightEdgeForwardsToIos(GesturePolicy.RightEdge.FORWARD), "Forward uses iOS edge");
        check(!GesturePolicy.rightEdgeForwardsToIos(GesturePolicy.RightEdge.HOME), "Home stays Android Back");

        check(GesturePolicy.wantsWholeEdge(true, true), "phone with whole-edge pref");
        check(!GesturePolicy.wantsWholeEdge(true, false), "phone without whole-edge pref");
        check(!GesturePolicy.wantsWholeEdge(false, true), "non-phone never follows whole-edge pref");
        check(!GesturePolicy.wantsWholeEdge(false, false), "non-phone without whole-edge pref");

        check(GesturePolicy.wantsScreenPin(true, true), "phone with pin pref");
        check(!GesturePolicy.wantsScreenPin(true, false), "phone without pin pref");
        check(!GesturePolicy.wantsScreenPin(false, true), "non-phone never auto-pins");
    }

    private static void testBottomRoom() {
        check(GesturePolicy.leavesRoomAtBottom(30, true, false, true), "API 30 phone without navbar");
        check(!GesturePolicy.leavesRoomAtBottom(29, true, false, true), "API 29 unsupported");
        check(!GesturePolicy.leavesRoomAtBottom(34, false, false, true), "non-phone unsupported");
        check(!GesturePolicy.leavesRoomAtBottom(34, true, true, true), "hidden when navbar kept");
        check(!GesturePolicy.leavesRoomAtBottom(34, true, false, false), "disabled when pref off");

        check(GesturePolicy.bottomGestureRoomPx(0, 3.0f) == 48, "fallback 16dp at 3x");
        check(GesturePolicy.bottomGestureRoomPx(50, 3.0f) == 50, "uses mandatory inset within cap");
        check(GesturePolicy.bottomGestureRoomPx(156, 3.25f) == 78, "caps at 24dp (78px at 3.25x)");
    }

    private static void testExclusionGeometry() {
        check(GesturePolicy.edgeExclusionWidthPx(0, 100, 3f) == 0, "zero width");
        check(GesturePolicy.edgeExclusionWidthPx(1080, 0, 3f) == 144, "min 48dp at 3x");
        check(GesturePolicy.edgeExclusionWidthPx(1080, 180, 3f) == 180, "grows to system gesture inset");
        check(GesturePolicy.edgeExclusionWidthPx(200, 180, 3f) == 100, "clamped to half view width");

        check(GesturePolicy.edgeExclusionTopPx(0, 600) == 0, "zero height");
        check(GesturePolicy.edgeExclusionTopPx(1000, 0) == 0, "zero exclHeight");
        check(GesturePolicy.edgeExclusionTopPx(2400, 600) == 1020, "55% lower-middle thumb band");
        check(GesturePolicy.edgeExclusionTopPx(500, 600) == 0, "clamped to top when taller than view");
    }

    private static void testBackTargets() {
        checkClose(GesturePolicy.backStartX(false, GesturePolicy.RightEdge.BACK), 0f, "left start");
        checkClose(GesturePolicy.backStartX(true, GesturePolicy.RightEdge.BACK), 0f, "right Back starts mirrored at 0");
        checkClose(GesturePolicy.backStartX(true, GesturePolicy.RightEdge.FORWARD), 1f, "right Forward starts at 1");

        checkClose(GesturePolicy.backMoveX(0.25f, false, GesturePolicy.RightEdge.BACK), 0.25f, "left move unchanged");
        checkClose(GesturePolicy.backMoveX(1.0f, true, GesturePolicy.RightEdge.BACK), 0f, "right Back at edge is 0");
        checkClose(GesturePolicy.backMoveX(0.8f, true, GesturePolicy.RightEdge.BACK), 0.2f, "right Back mirrors drag");
        checkClose(GesturePolicy.backMoveX(0.0f, true, GesturePolicy.RightEdge.BACK), 1f, "right Back full drag is 1");
        checkClose(GesturePolicy.backMoveX(1.2f, true, GesturePolicy.RightEdge.BACK), 0f, "right Back clamps high");
        checkClose(GesturePolicy.backMoveX(-0.2f, true, GesturePolicy.RightEdge.BACK), 1f, "right Back clamps low");
        checkClose(GesturePolicy.backMoveX(0.8f, true, GesturePolicy.RightEdge.FORWARD), 0.8f, "right Forward unmirrored");

        checkClose(GesturePolicy.backEndTargetX(false, GesturePolicy.RightEdge.BACK, 0.2f, true), 0.6f, "left commit minimum");
        checkClose(GesturePolicy.backEndTargetX(false, GesturePolicy.RightEdge.BACK, 0.8f, true), 0.8f, "left commit preserves further drag");
        checkClose(GesturePolicy.backEndTargetX(false, GesturePolicy.RightEdge.BACK, 0.4f, false), 0f, "left cancel returns to 0");

        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.BACK, 0.2f, true), 0.6f, "right Back commit minimum");
        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.BACK, 0.8f, true), 0.8f, "right Back commit preserves drag");
        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.BACK, 0.4f, false), 0f, "right Back cancel returns to 0");

        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.FORWARD, 0.8f, true), 0.4f, "right Forward commit minimum");
        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.FORWARD, 0.2f, true), 0.2f, "right Forward commit preserves drag");
        checkClose(GesturePolicy.backEndTargetX(true, GesturePolicy.RightEdge.FORWARD, 0.6f, false), 1f, "right Forward cancel returns to 1");
    }

    private static void testDirectRightEdgeSwipe() {
        final float density = 2.625f; // Pixel 8a: 1080x2400 @ 420dpi
        final float slop = 21f;       // 8dp
        final float width = 1080f;
        GesturePolicy.RightEdgeSwipe swipe = new GesturePolicy.RightEdgeSwipe();

        // Tap near right edge: armed, slight jitter stays NONE, never triggers Back
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm tap");
        check(swipe.isArmed(), "tap armed");
        check(swipe.move(0, 1050f, 1852f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "tap jitter");
        check(!swipe.isActive(), "tap does not activate");

        // Long press: small tremor stays NONE, never disarms or triggers
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1060f, 1200f, 0f, width, width, density), "arm long press");
        for (int i = 0; i < 5; i++) {
            check(swipe.move(0, 1058f, 1201f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "long press stays normal");
        }
        check(!swipe.isActive(), "long press never activates");

        // Vertical swipe (Control Center from top-right, Contacts index bar, scrollbar): disarms and stays off
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1050f, 30f, 0f, width, width, density), "arm top-right");
        check(swipe.move(0, 1045f, 55f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.DISARM, "vertical down disarms");
        check(!swipe.isArmed() && !swipe.isActive(), "vertical disarmed");
        check(swipe.move(0, 990f, 120f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "later drift stays passed to iOS");

        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1060f, 1300f, 0f, width, width, density), "arm contacts bar");
        check(swipe.move(0, 1045f, 1275f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.DISARM, "vertical up with inward drift disarms");

        // Diagonal 45-degree swipe is not clearly horizontal
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1060f, 1850f, 0f, width, width, density), "arm diagonal");
        check(swipe.move(0, 1025f, 1815f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.DISARM, "45deg diagonal disarms");

        // Outward swipe disarms
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1050f, 1850f, 0f, width, width, density), "arm outward");
        check(swipe.move(0, 1075f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.DISARM, "outward swipe disarms");

        // Clear horizontal inward swipe across entire edge height (bottom, middle, top)
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm bottom horizontal");
        check(swipe.move(0, 1020f, 1855f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "horizontal triggers");
        check(swipe.isActive(), "active after trigger");
        check(swipe.move(0, 900f, 1860f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "subsequent move tracks");
        check(swipe.shouldCommitOnUp(0.16f), "inward swipe commits");

        // Natural slight thumb arc (~26 deg) still triggers, and pulling back cancels
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1060f, 100f, 0f, width, width, density), "arm top horizontal");
        check(swipe.move(0, 1020f, 120f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "top edge arc triggers");
        check(swipe.move(0, 800f, 120f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "drag inward");
        check(swipe.move(0, 1045f, 120f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "pull back to edge");
        check(!swipe.shouldCommitOnUp(0.03f), "pulling back to edge cancels");
        check(swipe.shouldCommitOnUp(0.55f), "deep drag >50% commits");

        // ACTION_UP passes (density=0, slop=0) into move() before checking shouldCommitOnUp(backX).
        // 1) Move inward, then lift further outward while still >= 0.04 -> must not commit.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm up outward");
        check(swipe.move(0, 1000f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger up outward");
        check(swipe.move(0, 1020f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "up moves outward");
        float upOutwardX = GesturePolicy.backMoveX(1020f / width, true, GesturePolicy.RightEdge.BACK);
        check(upOutwardX >= GesturePolicy.DIRECT_BACK_COMMIT_MIN_X && upOutwardX < GesturePolicy.DIRECT_BACK_COMMIT_DEEP_X,
                "outward up remains in shallow commit band");
        check(!swipe.shouldCommitOnUp(upOutwardX), "inward move followed by outward up cancels");

        // Even a 1px outward reversal on UP cancels when shallow.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm up 1px outward");
        check(swipe.move(0, 1000f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger up 1px outward");
        check(swipe.move(0, 1001f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "up reverses 1px");
        check(!swipe.shouldCommitOnUp(GesturePolicy.backMoveX(1001f / width, true, GesturePolicy.RightEdge.BACK)),
                "1px outward up cancels when shallow");

        // 2) UP at the exact same X as last MOVE preserves inward direction and commits as before.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm up same x");
        check(swipe.move(0, 1000f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger up same x");
        check(swipe.move(0, 1000f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "up at same x");
        check(swipe.shouldCommitOnUp(GesturePolicy.backMoveX(1000f / width, true, GesturePolicy.RightEdge.BACK)),
                "up at same x commits");

        // 3) Reversing outward on MOVE then nudging inward again on UP commits.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm up inward again");
        check(swipe.move(0, 980f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger inward again");
        check(swipe.move(0, 1010f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "pull back");
        check(swipe.move(0, 1005f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "nudge inward on up");
        check(swipe.shouldCommitOnUp(GesturePolicy.backMoveX(1005f / width, true, GesturePolicy.RightEdge.BACK)),
                "inward nudge on up commits");

        // 4) Deep drag (>= 0.5) commits even with slight outward lift; crossing below 0.5 outward cancels.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm deep up outward");
        check(swipe.move(0, 400f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger deep");
        check(swipe.move(0, 420f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "deep outward up");
        check(swipe.shouldCommitOnUp(GesturePolicy.backMoveX(420f / width, true, GesturePolicy.RightEdge.BACK)),
                "deep drag commits despite outward up");
        check(swipe.move(0, 560f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "outward past halfway");
        check(!swipe.shouldCommitOnUp(GesturePolicy.backMoveX(560f / width, true, GesturePolicy.RightEdge.BACK)),
                "outward up below 0.5 cancels");

        // 5) Commit thresholds and UP beyond panel edge.
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm thresholds");
        check(swipe.move(0, 1000f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.TRIGGER, "trigger thresholds");
        check(swipe.shouldCommitOnUp(GesturePolicy.DIRECT_BACK_COMMIT_MIN_X), "exact 0.04 inward commits");
        check(!swipe.shouldCommitOnUp(GesturePolicy.DIRECT_BACK_COMMIT_MIN_X - 0.0001f), "below 0.04 inward cancels");
        check(swipe.move(0, 1020f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "reverse for deep check");
        check(swipe.shouldCommitOnUp(GesturePolicy.DIRECT_BACK_COMMIT_DEEP_X), "exact 0.5 outward commits");
        check(!swipe.shouldCommitOnUp(GesturePolicy.DIRECT_BACK_COMMIT_DEEP_X - 0.0001f), "below 0.5 outward cancels");
        check(swipe.move(0, 1120f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.MOVE, "up beyond right edge");
        check(!swipe.shouldCommitOnUp(GesturePolicy.backMoveX(1120f / width, true, GesturePolicy.RightEdge.BACK)),
                "up beyond right edge clamps to 0 and cancels");

        // 6) UP-style move(0, 0) on inactive/wrong pointer stays NONE.
        check(swipe.move(1, 1000f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "up move ignores wrong pointer");
        swipe.reset();
        check(swipe.move(0, 1000f, 1850f, 0f, 0f) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "up move when idle");

        // Narrow edge-zone boundaries (24dp * 2.625 = 63px -> x >= 1017)
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1017f, 1850f, 0f, width, width, density), "exact zone inner edge arms");
        check(!swipe.start(GesturePolicy.RightEdge.BACK, 0, 1016.9f, 1850f, 0f, width, width, density), "outside narrow zone does not arm");
        check(!swipe.start(GesturePolicy.RightEdge.BACK, 0, 1085f, 1850f, 0f, width, width, density), "beyond view width does not arm");
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 977f, 1850f, 40f, 1040f, width, density), "letterboxed panel edge boundary");
        check(!swipe.start(GesturePolicy.RightEdge.BACK, 0, 976f, 1850f, 40f, 1040f, width, density), "letterboxed panel outside edge");

        // Two fingers: disarms candidate and ignores wrong pointer IDs
        check(swipe.start(GesturePolicy.RightEdge.BACK, 0, 1055f, 1850f, 0f, width, width, density), "arm before 2nd finger");
        swipe.onSecondaryPointerDown();
        check(!swipe.isArmed(), "second finger disarms");
        check(swipe.move(0, 950f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "disarmed by 2nd finger");

        check(swipe.start(GesturePolicy.RightEdge.BACK, 1, 1055f, 1850f, 0f, width, width, density), "arm pointer 1");
        check(swipe.move(0, 950f, 1850f, density, slop) == GesturePolicy.RightEdgeSwipe.MoveOutcome.NONE, "ignores other pointer");

        // Mode & non-phone checks
        check(!swipe.start(GesturePolicy.RightEdge.FORWARD, 0, 1055f, 1850f, 0f, width, width, density), "Forward mode does not intercept direct touch");
        check(!swipe.start(GesturePolicy.RightEdge.HOME, 0, 1055f, 1850f, 0f, width, width, density), "Home mode does not intercept direct touch");
        GesturePolicy.RightEdge ipadAction = GesturePolicy.rightEdgeAction(false, GesturePolicy.RightEdge.BACK);
        check(!swipe.start(ipadAction, 0, 1055f, 1850f, 0f, width, width, density), "non-phone does not intercept direct touch");
    }

    private static void testNavigationModesAndAutoPin() {
        check(GesturePolicy.unpinMethod(28, 2) == GesturePolicy.UnpinMethod.THREE_BUTTON, "API < 29 uses buttons");
        check(GesturePolicy.unpinMethod(37, 2) == GesturePolicy.UnpinMethod.GESTURE, "mode 2 is gesture");
        check(GesturePolicy.unpinMethod(37, 0) == GesturePolicy.UnpinMethod.THREE_BUTTON, "mode 0 is 3-button");
        check(GesturePolicy.unpinMethod(37, 1) == GesturePolicy.UnpinMethod.TWO_BUTTON, "mode 1 is 2-button");
        check(GesturePolicy.unpinMethod(37, -1) == GesturePolicy.UnpinMethod.GENERIC, "unknown mode");

        check(GesturePolicy.hasBackButton(28, 2), "API < 29 always has back button");
        check(GesturePolicy.hasBackButton(37, 0), "3-button has back button");
        check(GesturePolicy.hasBackButton(37, 1), "2-button has back button");
        check(!GesturePolicy.hasBackButton(37, 2), "gesture nav has no back button");
        check(!GesturePolicy.hasBackButton(37, -1), "unknown mode is not known to have back button");

        check(GesturePolicy.shouldAutoPinOnFocus(true, false, false, false, false), "auto-pin fires once");
        check(!GesturePolicy.shouldAutoPinOnFocus(false, false, false, false, false), "skip when pref off");
        check(!GesturePolicy.shouldAutoPinOnFocus(true, true, false, false, false), "skip if attempted this resume");
        check(!GesturePolicy.shouldAutoPinOnFocus(true, false, true, false, false), "skip if already pinned");
        check(!GesturePolicy.shouldAutoPinOnFocus(true, false, false, true, false), "skip in PiP");
        check(!GesturePolicy.shouldAutoPinOnFocus(true, false, false, false, true), "skip while hint dialog shown");
    }

    private static void testBackHandoff() {
        GesturePolicy.BackHandoff h = new GesturePolicy.BackHandoff();

        // Idle state: nothing to resume, abandon, end, or wait for.
        check(!h.isWaiting() && !h.isEnding(), "idle initial state");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "idle resume false");
        check(!h.abandon(), "idle abandon false");
        check(h.end(false) == 0, "idle end returns 0");
        h.waitForCallback();
        check(!h.isWaiting(), "waitForCallback when not held stays false");

        // 1) Waiting -> abandon() returns true once, followed by exactly one end.
        h.start(true, GesturePolicy.RightEdge.BACK);
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "active non-waiting resume false");
        h.waitForCallback();
        check(h.isWaiting(), "waiting after cancel");
        check(h.abandon(), "abandon while waiting returns true");
        check(!h.isWaiting(), "not waiting after abandon");
        check(!h.abandon(), "second abandon returns false");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "abandoned swipe does not resume");
        int abandonRun = h.end(false);
        check(abandonRun != 0, "first end after abandon returns run");
        check(h.isEnding() && h.stepValid(abandonRun), "abandon end step is valid");
        check(h.end(false) == 0, "second end returns 0");
        h.released();
        check(!h.stepValid(abandonRun), "released invalidates abandon end step");

        // 2) Waiting -> matching callback resumes the held finger.
        h.start(true, GesturePolicy.RightEdge.BACK);
        h.waitForCallback();
        check(h.resume(true, GesturePolicy.RightEdge.BACK), "waiting swipe resumes on matching edge");
        check(!h.isWaiting() && !h.isEnding(), "resumed swipe is active again");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "already resumed swipe does not resume again");
        int resumedRun = h.end(false);
        check(resumedRun != 0 && h.stepValid(resumedRun), "resumed swipe ends cleanly");
        h.released();

        // 3) gaveUp end -> late callback revives, old steps become invalid, new end is valid.
        h.start(true, GesturePolicy.RightEdge.BACK);
        h.waitForCallback();
        int gaveUpRun = h.end(true);
        check(gaveUpRun != 0, "gaveUp end returns run");
        check(!h.isWaiting() && h.isEnding(), "gaveUp end clears waiting and marks ending");
        check(h.stepValid(gaveUpRun), "gaveUp step valid before revive");
        check(h.resume(true, GesturePolicy.RightEdge.BACK), "late callback revives gaveUp swipe");
        check(!h.isEnding(), "revived swipe is no longer ending");
        check(!h.stepValid(gaveUpRun), "revive invalidates old gaveUp steps");
        int afterReviveRun = h.end(false);
        check(afterReviveRun != 0 && afterReviveRun != gaveUpRun, "new end after revive gets fresh run");
        check(!h.stepValid(gaveUpRun), "old gaveUp run stays invalid after new end");
        check(h.stepValid(afterReviveRun), "new run after revive is valid");
        h.released();

        // 4) gaveUp end -> abandon() (new finger / cancelContacts) -> late callback must NOT revive, old end continues.
        h.start(true, GesturePolicy.RightEdge.BACK);
        h.waitForCallback();
        int abandonedGaveUpRun = h.end(true);
        check(abandonedGaveUpRun != 0, "gaveUp end before abandon");
        check(!h.abandon(), "abandon on gaveUp end returns false (already ending)");
        check(h.isEnding() && h.stepValid(abandonedGaveUpRun), "abandoned gaveUp end keeps running");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "late callback after abandon must not revive");
        check(h.isEnding() && h.stepValid(abandonedGaveUpRun), "end continues after rejected revive");
        h.released();

        // 5) Wrong direction / wrong mode never resumes (while waiting or while gaveUp-ending).
        h.start(true, GesturePolicy.RightEdge.BACK);
        h.waitForCallback();
        check(!h.resume(false, GesturePolicy.RightEdge.BACK), "waiting rejects wrong direction");
        check(!h.resume(true, GesturePolicy.RightEdge.FORWARD), "waiting rejects wrong mode");
        check(h.isWaiting(), "rejected resume leaves waiting intact");
        int wrongEdgeRun = h.end(true);
        check(!h.resume(false, GesturePolicy.RightEdge.BACK), "gaveUp rejects wrong direction");
        check(!h.resume(true, GesturePolicy.RightEdge.FORWARD), "gaveUp rejects wrong mode");
        check(h.isEnding() && h.stepValid(wrongEdgeRun), "rejected gaveUp resume leaves end running");
        h.released();

        // 6) Normal (non-gaveUp) end is never revived.
        h.start(true, GesturePolicy.RightEdge.BACK);
        int normalRun = h.end(false);
        check(normalRun != 0, "normal end returns run");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "normal end never revives");
        check(h.isEnding() && h.stepValid(normalRun), "normal end continues");
        h.waitForCallback();
        check(!h.isWaiting(), "waitForCallback during ending stays false");
        h.released();

        // 7) released() invalidates steps and clears all state.
        h.start(false, GesturePolicy.RightEdge.BACK);
        int relRun = h.end(false);
        check(h.stepValid(relRun), "step valid before release");
        h.released();
        check(!h.stepValid(relRun), "released invalidates step");
        check(!h.isWaiting() && !h.isEnding(), "released clears flags");
        check(!h.resume(false, GesturePolicy.RightEdge.BACK), "released cannot resume");
        check(h.end(false) == 0, "released cannot end");
        check(!h.abandon(), "released cannot abandon");

        // 8) Double end() returns 0 and preserves gaveUp from the first end.
        h.start(true, GesturePolicy.RightEdge.BACK);
        int firstGaveUp = h.end(true);
        check(firstGaveUp != 0, "first gaveUp end");
        check(h.end(false) == 0, "second end(false) returns 0");
        check(h.end(true) == 0, "second end(true) returns 0");
        check(h.resume(true, GesturePolicy.RightEdge.BACK), "second end(false) did not clear gaveUp");
        h.released();

        // 9) After released(), a new start() works cleanly and previous runs stay invalid.
        h.start(true, GesturePolicy.RightEdge.FORWARD);
        check(!h.stepValid(firstGaveUp), "old run invalid after new start");
        int freshRun = h.end(false);
        check(freshRun != 0 && freshRun != firstGaveUp, "new start gets distinct run");
        check(h.stepValid(freshRun) && !h.stepValid(firstGaveUp), "only new run valid");
        check(!h.resume(true, GesturePolicy.RightEdge.FORWARD), "fresh normal end does not revive");
        h.released();
        check(!h.stepValid(freshRun), "final release invalidates fresh run");

        // 10) finish(): false when not held / active / waiting / already released.
        check(!h.finish(), "finish when idle returns false");
        h.start(true, GesturePolicy.RightEdge.BACK);
        check(!h.finish(), "finish when active returns false");
        h.waitForCallback();
        check(!h.finish(), "finish when waiting returns false");
        check(h.isWaiting(), "rejected finish leaves waiting intact");

        // New finger while waiting (PanelView calls abandon -> end(false) -> finish()).
        check(h.abandon(), "abandon before finish while waiting");
        int waitEndRun = h.end(false);
        check(waitEndRun != 0 && h.stepValid(waitEndRun), "end after abandon while waiting");
        check(h.finish(), "finish ends waiting-cancelled swipe immediately");
        check(!h.isWaiting() && !h.isEnding() && !h.stepValid(waitEndRun), "finish clears state and invalidates steps");
        check(!h.finish(), "second finish returns false");
        check(!h.resume(true, GesturePolicy.RightEdge.BACK), "late callback after finish does not revive");

        // New finger during a normal (non-gaveUp) end.
        h.start(false, GesturePolicy.RightEdge.BACK);
        int midEndRun = h.end(false);
        check(midEndRun != 0 && h.stepValid(midEndRun), "normal end running");
        check(h.finish(), "finish during normal end returns true");
        check(!h.isEnding() && !h.stepValid(midEndRun), "finish invalidates normal end steps");
        check(!h.resume(false, GesturePolicy.RightEdge.BACK), "late callback after normal finish does not revive");
        // Immediate new start() succeeds and old run stays invalid.
        h.start(true, GesturePolicy.RightEdge.FORWARD);
        check(!h.stepValid(midEndRun), "old run stays invalid after immediate start");

        // New finger during a gaveUp end.
        h.waitForCallback();
        int gaveUpFinishRun = h.end(true);
        check(gaveUpFinishRun != 0 && h.stepValid(gaveUpFinishRun), "gaveUp end running");
        check(!h.abandon(), "abandon on gaveUp before finish returns false");
        check(h.finish(), "finish during gaveUp end returns true");
        check(!h.isEnding() && !h.stepValid(gaveUpFinishRun), "finish invalidates gaveUp steps");
        check(!h.resume(true, GesturePolicy.RightEdge.FORWARD), "late callback after gaveUp finish does not revive");

        // Immediate new start() after finish() works; finish() after released() is false.
        h.start(true, GesturePolicy.RightEdge.BACK);
        int nextRun = h.end(false);
        check(nextRun != 0 && nextRun != gaveUpFinishRun && h.stepValid(nextRun), "new swipe after finish works");
        h.released();
        check(!h.finish(), "finish after released returns false");
    }

    public static void main(String[] args) {
        testRightEdgeAndPinScope();
        testBottomRoom();
        testExclusionGeometry();
        testBackTargets();
        testDirectRightEdgeSwipe();
        testNavigationModesAndAutoPin();
        testBackHandoff();
    }
}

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

    public static void main(String[] args) {
        testRightEdgeAndPinScope();
        testBottomRoom();
        testExclusionGeometry();
        testBackTargets();
        testDirectRightEdgeSwipe();
        testNavigationModesAndAutoPin();
    }
}

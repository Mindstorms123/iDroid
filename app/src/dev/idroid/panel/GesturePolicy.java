// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Pure policy and geometry calculations for Android edge-gesture handling and screen pinning. */
final class GesturePolicy {
    static final float MIN_EXCLUSION_WIDTH_DP = 48f;
    static final float BACK_COMMIT_X = 0.6f;
    static final float RIGHT_EDGE_ZONE_DP = 24f;
    static final float RIGHT_EDGE_MIN_SWIPE_DP = 12f;
    static final float RIGHT_EDGE_HORIZONTAL_RATIO = 1.5f;
    static final float DIRECT_BACK_COMMIT_MIN_X = 0.04f;
    static final float DIRECT_BACK_COMMIT_DEEP_X = 0.5f;
    private static final float BOTTOM_ROOM_CAP_DP = 24f;
    private static final float BOTTOM_ROOM_FALLBACK_DP = 16f;
    private static final float EXCLUSION_CENTER_Y_FRACTION = 0.55f;

    enum RightEdge {
        BACK,
        FORWARD,
        HOME
    }

    enum UnpinMethod {
        GESTURE,
        THREE_BUTTON,
        TWO_BUTTON,
        GENERIC
    }

    private GesturePolicy() {}

    /**
     * Resolves the stored right-edge preference with migration from the legacy boolean
     * {@code right-edge-home}: an explicit saved value wins; otherwise {@code legacyHome=true}
     * preserves {@link RightEdge#HOME} and the default is {@link RightEdge#BACK}.
     */
    static RightEdge resolveRightEdge(String saved, boolean legacyHome) {
        if (saved != null) {
            try { return RightEdge.valueOf(saved); }
            catch (IllegalArgumentException ignored) {}
        }
        return legacyHome ? RightEdge.HOME : RightEdge.BACK;
    }

    /** Only iPhone guests forward or mirror right-edge swipes; other devices always go Home. */
    static RightEdge rightEdgeAction(boolean isPhone, RightEdge configured) {
        return isPhone && configured != null ? configured : RightEdge.HOME;
    }

    static boolean rightEdgeForwardsToIos(RightEdge action) {
        return action == RightEdge.BACK || action == RightEdge.FORWARD;
    }

    /** Only iPhone guests show the whole-edge setting, so only they follow it. */
    static boolean wantsWholeEdge(boolean isPhone, boolean wholeEdgePref) {
        return isPhone && wholeEdgePref;
    }

    static boolean wantsScreenPin(boolean isPhone, boolean pinScreenPref) {
        return isPhone && pinScreenPref;
    }

    static boolean leavesRoomAtBottom(int sdkInt, boolean isPhone, boolean keepsNavBar, boolean bottomRoomPref) {
        return sdkInt >= 30 && isPhone && !keepsNavBar && bottomRoomPref;
    }

    static int bottomGestureRoomPx(int mandatoryBottomPx, float density) {
        int cap = Math.round(BOTTOM_ROOM_CAP_DP * density);
        return mandatoryBottomPx > 0
                ? Math.min(mandatoryBottomPx, cap)
                : Math.round(BOTTOM_ROOM_FALLBACK_DP * density);
    }

    static int edgeExclusionWidthPx(int viewWidth, int systemGestureInsetPx, float density) {
        if (viewWidth <= 0) return 0;
        int minW = (int) Math.ceil(MIN_EXCLUSION_WIDTH_DP * density);
        return Math.min(viewWidth / 2, Math.max(minW, systemGestureInsetPx));
    }

    static int edgeExclusionTopPx(int viewHeight, int exclHeight) {
        if (viewHeight <= 0 || exclHeight <= 0) return 0;
        return Math.max(0, Math.min(viewHeight - exclHeight,
                Math.round(viewHeight * EXCLUSION_CENTER_Y_FRACTION - exclHeight / 2f)));
    }

    static float rightEdgeZonePx(float panelWidth, float density) {
        if (panelWidth <= 0f || density <= 0f) return 0f;
        return Math.min(panelWidth / 4f, RIGHT_EDGE_ZONE_DP * density);
    }

    private static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }

    static float backStartX(boolean fromRight, RightEdge rightEdge) {
        return fromRight && rightEdge == RightEdge.FORWARD ? 1f : 0f;
    }

    /**
     * Maps normalized panel X (0..1 left-to-right) to the synthetic iOS back touch X.
     * Right-edge {@link RightEdge#BACK} mirrors leftward inward movement to iOS's left edge.
     */
    static float backMoveX(float normX, boolean fromRight, RightEdge rightEdge) {
        float clamped = clamp01(normX);
        return fromRight && rightEdge == RightEdge.BACK ? 1f - clamped : clamped;
    }

    static float backEndTargetX(boolean fromRight, RightEdge rightEdge, float backX, boolean commit) {
        if (fromRight && rightEdge == RightEdge.FORWARD) {
            return commit ? Math.min(backX, 1f - BACK_COMMIT_X) : 1f;
        }
        return commit ? Math.max(backX, BACK_COMMIT_X) : 0f;
    }

    /**
     * Direct-touch recognizer for inward horizontal swipes from the narrow right-edge zone.
     * Taps, long presses, vertical drags, outward drags, and multi-finger touches pass to iOS
     * unchanged; only a clearly horizontal inward single-finger swipe transitions to synthetic Back.
     */
    static final class RightEdgeSwipe {
        enum MoveOutcome {
            NONE,
            TRIGGER,
            MOVE,
            DISARM
        }

        private static final int IDLE = 0;
        private static final int ARMED = 1;
        private static final int ACTIVE = 2;

        private int state = IDLE;
        private int pointerId = -1;
        private float downX, downY, prevX, lastMoveInward;

        void reset() {
            state = IDLE;
            pointerId = -1;
            downX = downY = prevX = lastMoveInward = 0f;
        }

        boolean isArmed() {
            return state == ARMED;
        }

        boolean isActive() {
            return state == ACTIVE;
        }

        int pointerId() {
            return pointerId;
        }

        boolean start(RightEdge action, int pointerId, float x, float y,
                      float panelLeft, float panelRight, float viewWidth, float density) {
            reset();
            if (action != RightEdge.BACK || density <= 0f || viewWidth <= 0f) return false;
            float panelWidth = panelRight - panelLeft;
            float zone = rightEdgeZonePx(panelWidth, density);
            if (zone <= 0f) return false;
            if (x < panelRight - zone || x > Math.max(viewWidth, panelRight)) return false;
            state = ARMED;
            this.pointerId = pointerId;
            downX = prevX = x;
            downY = y;
            return true;
        }

        void onSecondaryPointerDown() {
            if (state == ARMED) reset();
        }

        MoveOutcome move(int pointerId, float x, float y, float density, float touchSlopPx) {
            if (state == IDLE || pointerId != this.pointerId) return MoveOutcome.NONE;
            if (state == ACTIVE) {
                float deltaInward = prevX - x;
                if (deltaInward != 0f) lastMoveInward = deltaInward;
                prevX = x;
                return MoveOutcome.MOVE;
            }
            float inward = downX - x;
            float absDy = Math.abs(y - downY);
            float slop = Math.max(1f, touchSlopPx);
            float minSwipe = Math.max(slop, RIGHT_EDGE_MIN_SWIPE_DP * density);
            if (inward >= minSwipe && inward >= RIGHT_EDGE_HORIZONTAL_RATIO * absDy) {
                state = ACTIVE;
                float deltaInward = prevX - x;
                lastMoveInward = deltaInward != 0f ? deltaInward : inward;
                prevX = x;
                return MoveOutcome.TRIGGER;
            }
            if ((absDy > slop && inward < RIGHT_EDGE_HORIZONTAL_RATIO * absDy) || -inward > slop) {
                reset();
                return MoveOutcome.DISARM;
            }
            prevX = x;
            return MoveOutcome.NONE;
        }

        boolean shouldCommitOnUp(float backX) {
            return backX >= DIRECT_BACK_COMMIT_DEEP_X
                    || (backX >= DIRECT_BACK_COMMIT_MIN_X && lastMoveInward >= 0f);
        }
    }

    /**
     * Who tells of the synthetic back finger, and when it may be let go: the touch itself, then
     * Android's callback, for which a cancelled touch waits a moment, then the way to its end.
     */
    static final class BackHandoff {
        private boolean held, waiting, ending, gaveUp;
        private boolean fromRight;
        private RightEdge rightEdge = RightEdge.BACK;
        private int run;

        /** The finger went down. */
        void start(boolean fromRight, RightEdge rightEdge) {
            held = true;
            waiting = ending = gaveUp = false;
            this.fromRight = fromRight;
            this.rightEdge = rightEdge;
        }

        /** The finger is up, or the link that held it is gone. */
        void released() {
            held = waiting = ending = gaveUp = false;
            ++run;
        }

        /** Android cancelled the touch: its callback may come. */
        void waitForCallback() {
            waiting = held && !ending;
        }

        boolean isWaiting() {
            return waiting;
        }

        boolean isEnding() {
            return ending;
        }

        /**
         * A callback comes for a swipe from this edge. True if it goes on with the finger that
         * is down: one that waits, or one already on its way back because the callback was late.
         */
        boolean resume(boolean fromRight, RightEdge rightEdge) {
            if (!held || this.fromRight != fromRight || this.rightEdge != rightEdge) return false;
            if (!waiting && !(ending && gaveUp)) return false;
            waiting = ending = gaveUp = false;
            ++run;
            return true;
        }

        /** No callback may go on with this swipe any more. True if its finger still has to be let go. */
        boolean abandon() {
            boolean pending = waiting;
            waiting = gaveUp = false;
            return pending;
        }

        /**
         * The finger starts to move to its end; gaveUp: only because no callback came.
         * The number its steps ask stepValid with, 0 if there is nothing to end.
         */
        int end(boolean gaveUp) {
            waiting = false;
            if (!held || ending) return 0;
            ending = true;
            this.gaveUp = gaveUp;
            return ++run;
        }

        boolean stepValid(int run) {
            return held && ending && run == this.run;
        }

        /** A new finger comes down: true if one is still on its way to its end, which is now. */
        boolean finish() {
            if (!held || !ending) return false;
            released();
            return true;
        }
    }

    /** Matches Android's config_navBarInteractionMode (0=3-button, 1=2-button, 2=gestural). */
    static UnpinMethod unpinMethod(int sdkInt, int navBarInteractionMode) {
        if (sdkInt < 29) return UnpinMethod.THREE_BUTTON;
        if (navBarInteractionMode == 2) return UnpinMethod.GESTURE;
        if (navBarInteractionMode == 0) return UnpinMethod.THREE_BUTTON;
        if (navBarInteractionMode == 1) return UnpinMethod.TWO_BUTTON;
        return UnpinMethod.GENERIC;
    }

    static boolean hasBackButton(int sdkInt, int navBarInteractionMode) {
        return sdkInt < 29 || (navBarInteractionMode >= 0 && navBarInteractionMode != 2);
    }

    static boolean shouldAutoPinOnFocus(boolean wantsPin, boolean pinAttemptedThisResume,
                                        boolean alreadyPinned, boolean inPip, boolean hintDialogShowing) {
        return wantsPin && !pinAttemptedThisResume && !alreadyPinned && !inPip && !hintDialogShowing;
    }
}

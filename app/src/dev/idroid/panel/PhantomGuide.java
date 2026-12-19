// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/**
 * What the setup's background page tells the user to do about Android's child process limit.
 * Where Android has a switch for it, that takes two steps in Android's settings: showing
 * Developer options, and turning the switch on there. The first alone changes nothing, so the
 * page always shows both. Holds nothing of Android's, for the tests.
 */
enum PhantomGuide {
    /** Nothing to do: there is no limit, or it is lifted. */
    NOTHING,
    /** Step 1 of 2: Developer options are hidden. */
    SHOW_DEVELOPER_OPTIONS,
    /** Step 2 of 2: the switch in Developer options is off. */
    TURN_SWITCH_ON,
    /** This Android has no switch: only a computer lifts the limit. */
    COMPUTER;

    /** Android 14 has the switch in Developer options, some 13s too; 12 does not. */
    private static final int FIRST_WITH_SWITCH = 33;

    /**
     * @param limited whether Android may still stop the app's processes, as far as it is known
     * @param developerOptions whether Developer options are shown
     * @param sdk the Android version's API level
     */
    static PhantomGuide of(boolean limited, boolean developerOptions, int sdk) {
        if (!limited) return NOTHING;
        if (sdk < FIRST_WITH_SWITCH) return COMPUTER;
        return developerOptions ? TURN_SWITCH_ON : SHOW_DEVELOPER_OPTIONS;
    }

    /** Whether the page shows the two steps. */
    boolean steps() {
        return this == SHOW_DEVELOPER_OPTIONS || this == TURN_SWITCH_ON;
    }

    /** Whether the ADB commands are on the page: a fallback behind a button where steps() are. */
    boolean commands(boolean asked) {
        return this == COMPUTER || steps() && asked;
    }
}

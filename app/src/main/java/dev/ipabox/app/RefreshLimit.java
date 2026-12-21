// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

/**
 * Tells when Android holds the screen below the mode the window asked for (upstream #3529).
 *
 * <p>Only the active display mode counts, not the live render rate: an LTPO panel lowers its
 * render rate when nothing moves while its mode stays. A verdict requires the same reading for
 * {@link #SUSTAIN_MS} so transient mode switches do not trigger false warnings.</p>
 */
final class RefreshLimit {
    /** How long the mode has to stay below or at the ask before a verdict. */
    static final long SUSTAIN_MS = 5000;
    /** Returned while there is no verdict yet. */
    static final int NONE = -1;
    /** Returned once the screen has refreshed as asked for {@link #SUSTAIN_MS}: no limit. */
    static final int FULL = 0;

    private static final float MIN_HZ = 30f;
    /** 120 Hz on 144/165 Hz panels is sufficient and should not be flagged as system-limited. */
    static final float SUFFICIENT_HZ = 120f;
    /** A mode within this of the ask counts as full (59.94 for 60, 90.0001 for 90). */
    private static final float SLACK_HZ = 1f;

    private int state = NONE;
    private long sinceMs;

    int update(long nowMs, float askedHz, float modeHz, boolean showing, boolean capped) {
        int reading = read(askedHz, modeHz, showing, capped);
        if (reading != state) {
            state = reading;
            sinceMs = nowMs;
            return NONE;
        }
        if (state == NONE || nowMs - sinceMs < SUSTAIN_MS) return NONE;
        return state;
    }

    void reset() {
        state = NONE;
    }

    private static int read(float askedHz, float modeHz, boolean showing, boolean capped) {
        if (!showing || capped) return NONE;
        if (!(askedHz >= MIN_HZ) || !(modeHz >= MIN_HZ)) return NONE;
        float targetHz = Math.min(askedHz, SUFFICIENT_HZ);
        if (modeHz >= targetHz - SLACK_HZ) return FULL;
        return Math.round(modeHz);
    }
}

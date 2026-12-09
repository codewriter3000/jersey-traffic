package com.micharski.jerseytraffic.game;

/** The pass/fail rule for a level. Kept separate so later levels can add conditions in one place. */
public final class WinCheck {

    /** What gets rubber-stamped on the report card. */
    public enum Verdict { PASS, FAIL }

    private WinCheck() {
    }

    /**
     * PASS when the favorability shown to the player (a whole number) reaches the pass mark.
     * Comparing the rounded value means the stamp can never disagree with the number under it.
     */
    public static Verdict evaluate(double favorability, double passMark) {
        return displayed(favorability) >= passMark ? Verdict.PASS : Verdict.FAIL;
    }

    /** Favorability as printed: rounded to a whole number and kept within 0..100. */
    public static int displayed(double favorability) {
        return (int) Math.max(0, Math.min(100, Math.round(favorability)));
    }
}

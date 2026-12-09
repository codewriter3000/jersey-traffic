package com.micharski.jerseytraffic.game;

/**
 * Pause and the three steady play speeds. Simulation ticks per real second scale with the
 * multiplier. The fastest way through the week is the fast-forward button ({@link FastForward}).
 */
public enum PlaySpeed {
    PAUSED(0, "II"),
    X1(1, "1x"),
    X2(2, "2x"),
    X4(4, "4x");

    /**
     * Traffic seconds simulated per real second at 1x. At 6, a 60 s signal cycle takes 10 real
     * seconds at 1x and a Monday-to-Friday contract about 56 minutes (28 at 2x, 14 at 4x).
     */
    public static final double TICKS_PER_SECOND_AT_1X = 6.0;

    private final int multiplier;
    private final String label;

    PlaySpeed(int multiplier, String label) {
        this.multiplier = multiplier;
        this.label = label;
    }

    public int multiplier() {
        return multiplier;
    }

    public String label() {
        return label;
    }
}

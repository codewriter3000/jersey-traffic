package com.micharski.jerseytraffic.game;

/** Pause and the three play speeds. Simulation ticks per real second scale with the multiplier. */
public enum PlaySpeed {
    PAUSED(0, "II"),
    X1(1, "1x"),
    X2(2, "2x"),
    X4(4, "4x");

    /** Traffic seconds simulated per real second at 1x. */
    public static final double TICKS_PER_SECOND_AT_1X = 12.0;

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

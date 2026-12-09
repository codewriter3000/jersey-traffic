package com.micharski.jerseytraffic.sim;

/** The four demand regimes of a day. Each has its own curve in the level file. */
public enum DayPeriod {
    AM_RUSH("am", "AM RUSH"),
    MIDDAY("midday", "MIDDAY"),
    PM_RUSH("pm", "PM RUSH"),
    OVERNIGHT("overnight", "OVERNIGHT");

    private final String key;
    private final String label;

    DayPeriod(String key, String label) {
        this.key = key;
        this.label = label;
    }

    /** Key used in level files, e.g. {@code curve.am}. */
    public String key() {
        return key;
    }

    public String label() {
        return label;
    }
}

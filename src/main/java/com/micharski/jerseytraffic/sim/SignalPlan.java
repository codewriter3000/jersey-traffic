package com.micharski.jerseytraffic.sim;

/**
 * Timing of one two-phase signal, the three things the player retimes.
 *
 * <p>New Jersey arterials send left turns through jughandles, so the mainline runs a simple
 * two-phase signal: phase A serves the state route, phase B serves the cross street
 * (including jughandle traffic).
 *
 * @param cycleSeconds  full cycle length
 * @param mainSplit     share of the cycle given to the main-road phase, including its clearance
 * @param offsetSeconds start of main green relative to the corridor's master clock
 */
public record SignalPlan(int cycleSeconds, double mainSplit, int offsetSeconds) {

    public SignalPlan {
        if (cycleSeconds <= 0) {
            throw new IllegalArgumentException("cycle must be positive");
        }
        if (!(mainSplit > 0 && mainSplit < 1)) {
            throw new IllegalArgumentException("split must be between 0 and 1");
        }
        offsetSeconds = Math.floorMod(offsetSeconds, cycleSeconds);
    }

    /** Seconds allotted to the main phase (green plus clearance). */
    public int mainPhaseSeconds() {
        return (int) Math.round(cycleSeconds * mainSplit);
    }

    public int crossPhaseSeconds() {
        return cycleSeconds - mainPhaseSeconds();
    }

    public SignalPlan withCycle(int cycle) {
        return new SignalPlan(cycle, mainSplit, Math.floorMod(offsetSeconds, cycle));
    }

    public SignalPlan withSplit(double split) {
        return new SignalPlan(cycleSeconds, split, offsetSeconds);
    }

    public SignalPlan withOffset(int offset) {
        return new SignalPlan(cycleSeconds, mainSplit, offset);
    }

    /** Clamps to the configured limits and guarantees each phase keeps some green. */
    public SignalPlan clamped(SimConfig cfg) {
        int cycle = Math.max(cfg.minCycleSeconds(), Math.min(cfg.maxCycleSeconds(), cycleSeconds));
        double split = Math.max(cfg.minSplit(), Math.min(cfg.maxSplit(), mainSplit));
        return new SignalPlan(cycle, split, Math.floorMod(offsetSeconds, cycle));
    }

    public boolean isValid(SimConfig cfg) {
        return cycleSeconds >= cfg.minCycleSeconds() && cycleSeconds <= cfg.maxCycleSeconds()
                && mainSplit >= cfg.minSplit() - 1e-9 && mainSplit <= cfg.maxSplit() + 1e-9
                && mainPhaseSeconds() > cfg.clearanceSeconds()
                && crossPhaseSeconds() > cfg.clearanceSeconds();
    }
}

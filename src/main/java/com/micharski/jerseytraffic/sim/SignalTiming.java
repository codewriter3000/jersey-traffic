package com.micharski.jerseytraffic.sim;

/** Pure functions that turn a {@link SignalPlan} and a tick into what the signal shows. */
public final class SignalTiming {

    /** What a two-phase signal is displaying. */
    public enum Phase {
        MAIN_GREEN, MAIN_YELLOW, ALL_RED_AFTER_MAIN, CROSS_GREEN, CROSS_YELLOW, ALL_RED_AFTER_CROSS;

        public boolean mainDischarges() {
            return this == MAIN_GREEN;
        }

        public boolean crossDischarges() {
            return this == CROSS_GREEN;
        }
    }

    /** Colour of one signal head. */
    public enum Aspect { GREEN, YELLOW, RED }

    private SignalTiming() {
    }

    /** Seconds since this signal's main green last started. */
    public static int secondsIntoCycle(SignalPlan plan, long tick) {
        return (int) Math.floorMod(tick - plan.offsetSeconds(), (long) plan.cycleSeconds());
    }

    public static Phase phaseAt(SignalPlan plan, SimConfig cfg, long tick) {
        int local = secondsIntoCycle(plan, tick);
        int mainPhase = plan.mainPhaseSeconds();
        int mainGreen = mainGreenSeconds(plan, cfg);
        if (local < mainGreen) {
            return Phase.MAIN_GREEN;
        }
        if (local < mainPhase) {
            return local < mainGreen + Math.min(cfg.yellowSeconds(), mainPhase - mainGreen)
                    ? Phase.MAIN_YELLOW : Phase.ALL_RED_AFTER_MAIN;
        }
        int crossLocal = local - mainPhase;
        int crossGreen = crossGreenSeconds(plan, cfg);
        if (crossLocal < crossGreen) {
            return Phase.CROSS_GREEN;
        }
        return crossLocal < crossGreen + Math.min(cfg.yellowSeconds(), plan.crossPhaseSeconds() - crossGreen)
                ? Phase.CROSS_YELLOW : Phase.ALL_RED_AFTER_CROSS;
    }

    public static int mainGreenSeconds(SignalPlan plan, SimConfig cfg) {
        return Math.max(0, plan.mainPhaseSeconds() - cfg.clearanceSeconds());
    }

    public static int crossGreenSeconds(SignalPlan plan, SimConfig cfg) {
        return Math.max(0, plan.crossPhaseSeconds() - cfg.clearanceSeconds());
    }

    /** Share of the cycle the main road is discharging (g/C). */
    public static double mainGreenRatio(SignalPlan plan, SimConfig cfg) {
        return mainGreenSeconds(plan, cfg) / (double) plan.cycleSeconds();
    }

    public static double crossGreenRatio(SignalPlan plan, SimConfig cfg) {
        return crossGreenSeconds(plan, cfg) / (double) plan.cycleSeconds();
    }

    public static Aspect mainAspect(Phase phase) {
        return switch (phase) {
            case MAIN_GREEN -> Aspect.GREEN;
            case MAIN_YELLOW -> Aspect.YELLOW;
            default -> Aspect.RED;
        };
    }

    public static Aspect crossAspect(Phase phase) {
        return switch (phase) {
            case CROSS_GREEN -> Aspect.GREEN;
            case CROSS_YELLOW -> Aspect.YELLOW;
            default -> Aspect.RED;
        };
    }

    /**
     * Offset at a downstream signal that lets a platoon released at the start of the upstream
     * main green arrive exactly as the downstream main green starts.
     */
    public static int progressionOffset(int upstreamOffset, int travelSeconds, int cycleSeconds) {
        return Math.floorMod(upstreamOffset + travelSeconds, cycleSeconds);
    }
}

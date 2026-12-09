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

    /** What a pedestrian signal shows (MUTCD 4E): WALK, flashing DON'T WALK, steady DON'T WALK. */
    public enum Walk { WALK, FLASHING_DONT_WALK, DONT_WALK }

    /**
     * A pedestrian signal and its countdown (seconds left to cross, 0 when none is shown).
     */
    public record PedSignal(Walk walk, int countdown) {
    }

    /** Walking speed for the pedestrian clearance interval, MUTCD 4E.06: 3.5 ft/s. */
    public static final double WALK_SPEED_MPS = 3.5 * 0.3048;
    /** Shortest WALK interval, MUTCD 4E.06. */
    public static final int MIN_WALK_SECONDS = 4;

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

    /**
     * The pedestrian signal for a crosswalk. Pedestrians walk with the traffic beside them, so a
     * crosswalk over the cross street runs with the main street's green and one over the main
     * street with the cross street's. WALK shows from the start of that green for as long as
     * still leaves time to cross at 3.5 ft/s before the yellow ends (at least 4 s), then the
     * flashing DON'T WALK counts down to the end of the yellow.
     *
     * @param withMain     true for a crosswalk over the cross street (it runs with the main green)
     * @param crossingM    curb-to-curb length of the crosswalk
     */
    public static PedSignal pedSignal(SignalPlan plan, SimConfig cfg, long tick, boolean withMain, double crossingM) {
        int local = secondsIntoCycle(plan, tick);
        int start = withMain ? 0 : plan.mainPhaseSeconds();
        int green = withMain ? mainGreenSeconds(plan, cfg) : crossGreenSeconds(plan, cfg);
        int phase = withMain ? plan.mainPhaseSeconds() : plan.crossPhaseSeconds();
        int end = green + Math.min(cfg.yellowSeconds(), phase - green);
        int into = Math.floorMod(local - start, plan.cycleSeconds());
        if (green <= 0 || into >= end) {
            return new PedSignal(Walk.DONT_WALK, 0);
        }
        int clearance = (int) Math.ceil(crossingM / WALK_SPEED_MPS);
        int walk = Math.min(green, Math.max(MIN_WALK_SECONDS, end - clearance));
        if (into < walk) {
            return new PedSignal(Walk.WALK, 0);
        }
        return new PedSignal(Walk.FLASHING_DONT_WALK, end - into);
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

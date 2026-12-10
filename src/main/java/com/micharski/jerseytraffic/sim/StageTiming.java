package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;

import java.util.List;

/**
 * Pure functions that turn an {@link IntersectionDesign}, a {@link SignalPlan} and a tick into
 * what each movement's signal shows.
 *
 * <p>The plan's cycle, split and offset mean what they always do: the stages that serve the
 * state route share the main-street part of the cycle in proportion to their weights, the
 * stages that serve only the cross street share the rest, and the offset is when the first
 * stage starts. Each stage ends with the yellow and all-red of {@link SimConfig}; a group that
 * is green in the next stage as well stays green through them.
 */
public final class StageTiming {

    /** Shortest green a stage may have, seconds. */
    public static final int MIN_STAGE_GREEN = 4;

    private StageTiming() {
    }

    /** Seconds of each stage, green plus clearance. They add up to the cycle. */
    public static int[] stageSeconds(SignalPlan plan, List<Stage> stages) {
        int[] out = new int[stages.size()];
        boolean anyMain = false;
        boolean anyCross = false;
        for (Stage s : stages) {
            anyMain |= s.mainSide();
            anyCross |= !s.mainSide();
        }
        for (int side = 0; side < 2; side++) {
            boolean main = side == 0;
            int total = main ? plan.mainPhaseSeconds() : plan.crossPhaseSeconds();
            if (main && !anyCross || !main && !anyMain) {
                total = plan.cycleSeconds();        // a one-sided signal: validation rejects it, but keep the sum right
            }
            int weights = 0;
            for (Stage s : stages) {
                weights += s.mainSide() == main ? s.weight() : 0;
            }
            if (weights == 0) {
                continue;
            }
            int given = 0;
            int heaviest = -1;
            for (int k = 0; k < out.length; k++) {
                Stage s = stages.get(k);
                if (s.mainSide() != main) {
                    continue;
                }
                out[k] = total * s.weight() / weights;
                given += out[k];
                if (heaviest < 0 || s.weight() > stages.get(heaviest).weight()) {
                    heaviest = k;
                }
            }
            out[heaviest] += total - given;
        }
        return out;
    }

    /** True if every stage has room for its clearance and a few seconds of green. */
    public static boolean valid(IntersectionDesign design, SignalPlan plan, SimConfig cfg) {
        for (int s : stageSeconds(plan, design.stages())) {
            if (s < cfg.clearanceSeconds() + MIN_STAGE_GREEN) {
                return false;
            }
        }
        return true;
    }

    /**
     * Every group's colour at a tick, as two 12-bit masks: the groups showing green in the low
     * bits, the groups showing yellow in bits 12 to 23. The rest are red.
     */
    public static int masks(IntersectionDesign design, SignalPlan plan, SimConfig cfg, long tick) {
        List<Stage> stages = design.stages();
        int[] seconds = stageSeconds(plan, stages);
        int local = SignalTiming.secondsIntoCycle(plan, tick);
        int k = 0;
        while (k < seconds.length - 1 && local >= seconds[k]) {
            local -= seconds[k];
            k++;
        }
        int now = stages.get(k).greens();
        int green = Math.max(0, seconds[k] - cfg.clearanceSeconds());
        if (local < green) {
            return now;
        }
        // Clearance: a group that is green in the next stage as well stays green through it.
        int carried = now & stages.get((k + 1) % stages.size()).greens();
        boolean yellow = local < green + Math.min(cfg.yellowSeconds(), seconds[k] - green);
        return carried | (yellow ? (now & ~carried) << 12 : 0);
    }

    /** Colour of one signal group, from {@link #masks}. */
    public static SignalTiming.Aspect aspect(int masks, int bit) {
        if ((masks & bit) != 0) {
            return SignalTiming.Aspect.GREEN;
        }
        return (masks >> 12 & bit) != 0 ? SignalTiming.Aspect.YELLOW : SignalTiming.Aspect.RED;
    }

    /** Colour of one signal group at a tick. */
    public static SignalTiming.Aspect groupAspect(IntersectionDesign design, SignalPlan plan, SimConfig cfg,
                                                  long tick, int bit) {
        return aspect(masks(design, plan, cfg, tick), bit);
    }

    /** What the signal tells one movement, from {@link #masks}. */
    public static Indication indication(IntersectionDesign design, int masks, Direction d, Turn turn) {
        ApproachDesign a = design.approach(d);
        if (turn == Turn.RIGHT && a.slip()) {
            return Indication.GREEN_PERMITTED;
        }
        SignalTiming.Aspect aspect = aspect(masks, turn.bit(d));
        if (aspect == SignalTiming.Aspect.RED) {
            return Indication.RED;
        }
        if (aspect == SignalTiming.Aspect.YELLOW) {
            return Indication.YELLOW;
        }
        if (turn == Turn.LEFT) {
            Direction opp = IntersectionDesign.opposite(d);
            boolean oncoming = aspect(masks, Turn.THROUGH.bit(opp)) != SignalTiming.Aspect.RED;
            return oncoming ? Indication.GREEN_PERMITTED : Indication.GREEN_PROTECTED;
        }
        return Indication.GREEN_PROTECTED;
    }

    /** What the signal tells one movement at a tick. */
    public static Indication indication(IntersectionDesign design, SignalPlan plan, SimConfig cfg, long tick,
                                        Direction d, Turn turn) {
        return indication(design, masks(design, plan, cfg, tick), d, turn);
    }

    /** Share of the cycle a group shows green. */
    public static double greenRatio(IntersectionDesign design, SignalPlan plan, SimConfig cfg, Direction d, Turn turn) {
        int on = 0;
        int cycle = plan.cycleSeconds();
        for (int t = 0; t < cycle; t++) {
            if (groupAspect(design, plan, cfg, plan.offsetSeconds() + t, turn.bit(d)) == SignalTiming.Aspect.GREEN) {
                on++;
            }
        }
        return on / (double) cycle;
    }

    /**
     * The longest unbroken green of a group in the cycle: seconds after the start of the first
     * stage that it begins, and how long it lasts. {0, 0} if the group never has a green.
     */
    public static int[] window(IntersectionDesign design, SignalPlan plan, SimConfig cfg, Direction d, Turn turn) {
        int cycle = plan.cycleSeconds();
        boolean[] on = new boolean[cycle];
        boolean all = true;
        for (int t = 0; t < cycle; t++) {
            on[t] = groupAspect(design, plan, cfg, plan.offsetSeconds() + t, turn.bit(d)) == SignalTiming.Aspect.GREEN;
            all &= on[t];
        }
        if (all) {
            return new int[] {0, cycle};
        }
        int bestStart = 0;
        int bestLength = 0;
        for (int t = 0; t < cycle; t++) {
            if (on[t] && !on[Math.floorMod(t - 1, cycle)]) {
                int length = 0;
                while (on[(t + length) % cycle]) {
                    length++;
                }
                if (length > bestLength) {
                    bestLength = length;
                    bestStart = t;
                }
            }
        }
        return new int[] {bestStart, bestLength};
    }

    /** The old two-phase picture of a staged signal, for whatever only needs "main or cross". */
    public static SignalTiming.Phase phase(IntersectionDesign design, SignalPlan plan, SimConfig cfg, long tick) {
        SignalTiming.Aspect main = best(design, plan, cfg, tick, Direction.EB, Direction.WB);
        SignalTiming.Aspect cross = best(design, plan, cfg, tick, Direction.NB, Direction.SB);
        if (main == SignalTiming.Aspect.GREEN) {
            return SignalTiming.Phase.MAIN_GREEN;
        }
        if (cross == SignalTiming.Aspect.GREEN) {
            return SignalTiming.Phase.CROSS_GREEN;
        }
        if (main == SignalTiming.Aspect.YELLOW) {
            return SignalTiming.Phase.MAIN_YELLOW;
        }
        if (cross == SignalTiming.Aspect.YELLOW) {
            return SignalTiming.Phase.CROSS_YELLOW;
        }
        return SignalTiming.Phase.ALL_RED_AFTER_MAIN;
    }

    private static SignalTiming.Aspect best(IntersectionDesign design, SignalPlan plan, SimConfig cfg, long tick,
                                            Direction a, Direction b) {
        SignalTiming.Aspect x = groupAspect(design, plan, cfg, tick, Turn.THROUGH.bit(a));
        SignalTiming.Aspect y = groupAspect(design, plan, cfg, tick, Turn.THROUGH.bit(b));
        return x.ordinal() <= y.ordinal() ? x : y;
    }
}

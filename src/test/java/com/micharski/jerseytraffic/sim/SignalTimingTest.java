package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.SignalTiming.Phase;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignalTimingTest {

    private final SimConfig cfg = SimConfig.load();

    private Map<Phase, Integer> countPhases(SignalPlan plan, long from) {
        Map<Phase, Integer> counts = new EnumMap<>(Phase.class);
        for (long t = from; t < from + plan.cycleSeconds(); t++) {
            counts.merge(SignalTiming.phaseAt(plan, cfg, t), 1, Integer::sum);
        }
        return counts;
    }

    @Test
    void phasesFillExactlyOneCycle() {
        SignalPlan plan = new SignalPlan(90, 0.60, 0);
        Map<Phase, Integer> c = countPhases(plan, 0);
        assertEquals(54 - 5, c.get(Phase.MAIN_GREEN));
        assertEquals(cfg.yellowSeconds(), c.get(Phase.MAIN_YELLOW));
        assertEquals(cfg.allRedSeconds(), c.get(Phase.ALL_RED_AFTER_MAIN));
        assertEquals(36 - 5, c.get(Phase.CROSS_GREEN));
        assertEquals(cfg.yellowSeconds(), c.get(Phase.CROSS_YELLOW));
        assertEquals(cfg.allRedSeconds(), c.get(Phase.ALL_RED_AFTER_CROSS));
        assertEquals(90, c.values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void phasesComeInOrder() {
        SignalPlan plan = new SignalPlan(60, 0.5, 0);
        Phase[] expected = {Phase.MAIN_GREEN, Phase.MAIN_YELLOW, Phase.ALL_RED_AFTER_MAIN,
                Phase.CROSS_GREEN, Phase.CROSS_YELLOW, Phase.ALL_RED_AFTER_CROSS};
        int index = 0;
        Phase previous = SignalTiming.phaseAt(plan, cfg, 0);
        assertEquals(Phase.MAIN_GREEN, previous);
        for (long t = 1; t < 60; t++) {
            Phase p = SignalTiming.phaseAt(plan, cfg, t);
            if (p != previous) {
                index++;
                assertEquals(expected[index], p);
                previous = p;
            }
        }
        assertEquals(expected.length - 1, index);
    }

    @Test
    void offsetShiftsTheStartOfMainGreen() {
        SignalPlan plan = new SignalPlan(80, 0.55, 23);
        assertEquals(Phase.ALL_RED_AFTER_CROSS, SignalTiming.phaseAt(plan, cfg, 22));
        assertEquals(Phase.MAIN_GREEN, SignalTiming.phaseAt(plan, cfg, 23));
        assertEquals(Phase.MAIN_GREEN, SignalTiming.phaseAt(plan, cfg, 23 + 80 * 7));
        assertEquals(0, SignalTiming.secondsIntoCycle(plan, 103));
        // Same pattern, just shifted.
        assertEquals(countPhases(plan.withOffset(0), 0), countPhases(plan, 1000));
    }

    @Test
    void offsetWrapsIntoTheCycle() {
        assertEquals(10, new SignalPlan(60, 0.5, 70).offsetSeconds());
        assertEquals(50, new SignalPlan(60, 0.5, -10).offsetSeconds());
        assertEquals(5, new SignalPlan(60, 0.5, 45).withCycle(40).offsetSeconds());
    }

    @Test
    void splitMovesGreenBetweenMainAndCrossStreet() {
        SignalPlan even = new SignalPlan(100, 0.50, 0);
        SignalPlan mainHeavy = even.withSplit(0.70);
        assertEquals(45, SignalTiming.mainGreenSeconds(even, cfg));
        assertEquals(45, SignalTiming.crossGreenSeconds(even, cfg));
        assertEquals(65, SignalTiming.mainGreenSeconds(mainHeavy, cfg));
        assertEquals(25, SignalTiming.crossGreenSeconds(mainHeavy, cfg));
        assertEquals(0.65, SignalTiming.mainGreenRatio(mainHeavy, cfg), 1e-12);
    }

    @Test
    void longerCycleLosesASmallerShareToClearance() {
        double shortCycle = SignalTiming.mainGreenRatio(new SignalPlan(50, 0.6, 0), cfg)
                + SignalTiming.crossGreenRatio(new SignalPlan(50, 0.6, 0), cfg);
        double longCycle = SignalTiming.mainGreenRatio(new SignalPlan(120, 0.6, 0), cfg)
                + SignalTiming.crossGreenRatio(new SignalPlan(120, 0.6, 0), cfg);
        assertEquals(1.0 - 10.0 / 50, shortCycle, 1e-12);
        assertEquals(1.0 - 10.0 / 120, longCycle, 1e-12);
    }

    @Test
    void headsShowTheRightColour() {
        SignalPlan plan = new SignalPlan(60, 0.5, 0);
        assertEquals(SignalTiming.Aspect.GREEN, SignalTiming.mainAspect(SignalTiming.phaseAt(plan, cfg, 0)));
        assertEquals(SignalTiming.Aspect.RED, SignalTiming.crossAspect(SignalTiming.phaseAt(plan, cfg, 0)));
        assertEquals(SignalTiming.Aspect.YELLOW, SignalTiming.mainAspect(SignalTiming.phaseAt(plan, cfg, 25)));
        assertEquals(SignalTiming.Aspect.RED, SignalTiming.mainAspect(SignalTiming.phaseAt(plan, cfg, 29)));
        assertEquals(SignalTiming.Aspect.RED, SignalTiming.crossAspect(SignalTiming.phaseAt(plan, cfg, 29)));
        assertEquals(SignalTiming.Aspect.GREEN, SignalTiming.crossAspect(SignalTiming.phaseAt(plan, cfg, 30)));
        assertEquals(SignalTiming.Aspect.RED, SignalTiming.mainAspect(SignalTiming.phaseAt(plan, cfg, 30)));
    }

    @Test
    void neverGreenForBothStreetsAtOnce() {
        SignalPlan plan = new SignalPlan(73, 0.41, 17);
        for (long t = 0; t < 500; t++) {
            Phase p = SignalTiming.phaseAt(plan, cfg, t);
            assertFalse(p.mainDischarges() && p.crossDischarges());
        }
    }

    @Test
    void limitsAreEnforced() {
        assertTrue(new SignalPlan(60, 0.5, 0).isValid(cfg));
        assertFalse(new SignalPlan(20, 0.5, 0).isValid(cfg));
        assertFalse(new SignalPlan(400, 0.5, 0).isValid(cfg));
        assertFalse(new SignalPlan(60, 0.95, 0).isValid(cfg));
        SignalPlan clamped = new SignalPlan(400, 0.95, 390).clamped(cfg);
        assertTrue(clamped.isValid(cfg));
        assertEquals(cfg.maxCycleSeconds(), clamped.cycleSeconds());
        assertEquals(cfg.maxSplit(), clamped.mainSplit(), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> new SignalPlan(0, 0.5, 0));
        assertThrows(IllegalArgumentException.class, () -> new SignalPlan(60, 1.0, 0));
    }

    @Test
    void everyPlanInsideTheLimitsKeepsSomeGreenOnBothStreets() {
        for (int cycle = cfg.minCycleSeconds(); cycle <= cfg.maxCycleSeconds(); cycle += 5) {
            for (double split = cfg.minSplit(); split <= cfg.maxSplit() + 1e-9; split += 0.01) {
                SignalPlan plan = new SignalPlan(cycle, split, 0);
                assertTrue(plan.isValid(cfg), plan.toString());
                assertTrue(SignalTiming.mainGreenSeconds(plan, cfg) >= 5, plan.toString());
                assertTrue(SignalTiming.crossGreenSeconds(plan, cfg) >= 5, plan.toString());
            }
        }
    }

    @Test
    void progressionOffsetAddsTravelTimeModuloCycle() {
        assertEquals(28, SignalTiming.progressionOffset(0, 28, 60));
        assertEquals(22, SignalTiming.progressionOffset(50, 32, 60));
    }
}

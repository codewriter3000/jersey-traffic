package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.GameCommand.Redesign;
import com.micharski.jerseytraffic.game.GameCommand.Retime;
import com.micharski.jerseytraffic.game.WinCheck.Verdict;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.Indication;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.Turn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract 3: Route 58, five signals out of step, a one-lane pinch at Mill Lane, left turns with
 * no lane at Ferry Rd, trucks turning out of Depot Rd. Proves the answer the briefing describes
 * renews the contract, that no part of it does on its own, and that rebuild orders behave: priced
 * from the changes, 24 hours of work zone, in the field when it clears.
 */
class ContractThreeTest {

    private static final int SEEDS = 5;

    private final Level level = Level.load("level3");
    private final GameConfig config = GameConfig.load();

    private GameSession play(long seed, List<GameCommand> orders) {
        GameSession s = GameSession.start(level, config, seed);
        for (GameCommand c : orders) {
            GameCommand.Result r = s.apply(c);
            assertTrue(r.accepted(), c + ": " + r.message());
        }
        s.runToEnd();
        return s;
    }

    private IntersectionDesign startDesign(int i) {
        return level.corridor().intersections().get(i).design();
    }

    @Test
    void contractThreeFollowsContractTwoAndOpensTheEditor() {
        assertEquals("level3", Level.load("level2").next());
        assertEquals(3, level.number());
        assertTrue(level.editing());
        assertTrue(level.corridor().designed());
        assertFalse(Level.load("level1").editing());
        assertEquals(Set.of(MeasureType.SIGNAL_RETIMING, MeasureType.REBUILD), level.offeredMeasures());
    }

    @Test
    void theSignalsStartOutOfStepAndMillLaneIsOneLane() {
        Set<Integer> cycles = new HashSet<>();
        for (var spec : level.corridor().intersections()) {
            cycles.add(spec.defaultPlan().cycleSeconds());
        }
        assertEquals(level.intersectionCount(), cycles.size(), "no two signals share a cycle length");
        assertEquals(1, startDesign(Solutions3.MILL).eb().lanes());
        assertEquals(1, startDesign(Solutions3.MILL).wb().lanes());
        assertEquals(2, startDesign(Solutions3.FERRY).eb().lanes());
        assertFalse(startDesign(Solutions3.FERRY).eb().leftBay());
        GameSession s = GameSession.start(level, config, level.seed());
        assertEquals(1, s.sim().approach(Solutions3.MILL, Direction.EB).lanes());
    }

    @Test
    void doingNothingIsNotRenewed() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, List.of()).report();
            assertEquals(Verdict.FAIL, r.verdict());
            assertTrue(r.favorability() <= r.passMark() - 20, "doing nothing fails badly: " + r.favorability());
        }
    }

    @Test
    void puttingTheSignalsInStepHelpsButIsNotEnough() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard nothing = play(level.seed() + k, List.of()).report();
            ReportCard r = play(level.seed() + k, Solutions3.sync(level)).report();
            assertEquals(Verdict.FAIL, r.verdict(), "seed " + k + " scored " + r.favorability());
            assertTrue(r.favorability() >= nothing.favorability() + 4, "but it is a step: " + r.favorability());
            assertTrue(r.hitRateAfter() > r.hitRateBefore() * 2, "platoons now meet green");
            assertTrue(r.favorability() <= r.passMark() - 10);
        }
    }

    @Test
    void rebuildingWithoutSyncingMakesNoHeadway() {
        List<GameCommand> orders = List.of(
                new Redesign(Solutions3.MILL, Solutions3.millLanes(startDesign(Solutions3.MILL))),
                new Redesign(Solutions3.DEPOT, Solutions3.depotSlip(startDesign(Solutions3.DEPOT))));
        for (int k = 0; k < 2; k++) {
            ReportCard r = play(level.seed() + k, orders).report();
            assertEquals(Verdict.FAIL, r.verdict(), "seed " + k + " scored " + r.favorability());
        }
    }

    @Test
    void syncAndTheMissingLanesStillFallShort() {
        for (int k = 0; k < SEEDS; k++) {
            List<GameCommand> orders = new ArrayList<>(Solutions3.sync(level));
            orders.add(new Redesign(Solutions3.MILL, Solutions3.millLanes(startDesign(Solutions3.MILL))));
            ReportCard r = play(level.seed() + k, orders).report();
            assertEquals(Verdict.FAIL, r.verdict(), "seed " + k + " scored " + r.favorability());
            assertTrue(r.favorability() <= r.passMark() - 3, "Ferry Rd's left turns still jam: " + r.favorability());
        }
    }

    @Test
    void syncLanesLeftTurnLanesAndASlipLaneGetTheContractRenewed() {
        for (int k = 0; k < SEEDS; k++) {
            GameSession s = play(level.seed() + k, Solutions3.full(level));
            ReportCard r = s.report();
            assertEquals(Verdict.PASS, r.verdict(), "seed " + k + " scored " + r.favorability());
            assertTrue(r.favorability() >= r.passMark() + 4, "with room to spare: " + r.favorability());
            assertTrue(r.expenses() < level.budget() * 0.6, "and well inside the budget: " + r.expenses());
            assertTrue(s.sim().design(Solutions3.DEPOT).nb().slip());
            assertEquals(2, s.sim().approach(Solutions3.MILL, Direction.WB).lanes());
            assertEquals(3, s.sim().design(Solutions3.FERRY).stages().size());
        }
    }

    @Test
    void theSlipLaneIsTheMargin() {
        int without = 0;
        int with = 0;
        for (int k = 0; k < SEEDS; k++) {
            without += play(level.seed() + k, Solutions3.withoutSlip(level)).report().favorability();
            with += play(level.seed() + k, Solutions3.full(level)).report().favorability();
        }
        assertTrue(with >= without + 4 * SEEDS, "the slip lane is worth points: " + without + " -> " + with);
        assertTrue(without >= (level.passFavorability() - 2) * SEEDS, "without it the contract is on the line");
    }

    @Test
    void aRebuildIsPricedFromTheChangesAndTakesADay() {
        GameSession s = GameSession.start(level, config, level.seed());
        int i = Solutions3.MILL;
        IntersectionDesign target = Solutions3.millLanes(s.sim().design(i));
        DesignPricing.Quote q = s.quote(i, target);
        assertTrue(q.construction());
        assertEquals(3, q.lines().size(), "mobilisation and a lane each way: " + q.lines());
        DesignPricing p = config.risk().designPricing();
        double[] lengths = level.corridor().approachLengthsM(i);
        double expected = config.risk().rule(MeasureType.REBUILD).cost()
                + (lengths[0] + lengths[1]) / 100.0 * p.addLanePer100m();
        assertEquals(expected, q.total(), 0.01);

        assertFalse(s.apply(new Build(MeasureType.REBUILD, i)).accepted(), "a rebuild needs a design");
        assertFalse(s.apply(new Redesign(i, s.sim().design(i))).accepted(), "nothing to build");
        assertTrue(s.apply(new Redesign(i, target)).accepted());
        assertEquals(expected, s.ledger().netSpend(), 0.01);
        assertEquals(MeasureType.REBUILD, s.underConstruction(i));
        assertEquals(target, s.pendingDesign(i));
        assertEquals(1, s.sim().approach(i, Direction.EB).lanes(), "still one lane while it is built");
        assertTrue(s.sim().capacityFactor(i) < 1.0, "the work zone slows the intersection");
        assertFalse(s.apply(new Retime(i, new SignalPlan(60, 0.6, 0))).accepted(), "no retiming in a work zone");
        assertFalse(s.apply(new Redesign(i, target)).accepted(), "one job at a time");

        long hour = config.sim().secondsPerClockHour();
        s.run(12 * hour);
        assertEquals(0.5, s.constructionProgress(i), 0.01);
        assertEquals(12, s.constructionHoursLeft(i), 0.01);
        s.run(12 * hour - 1);
        assertNotNull(s.underConstruction(i));
        s.run(1);
        assertNull(s.underConstruction(i));
        assertNull(s.pendingDesign(i));
        assertEquals(2, s.sim().approach(i, Direction.EB).lanes());
        assertEquals(2, s.sim().approach(i, Direction.WB).lanes());
        assertEquals(1.0, s.sim().capacityFactor(i), 0.0);
        assertEquals(target, s.sim().design(i));
    }

    @Test
    void changingOnlyTheStagesIsAControllerJobWithNoWorkZone() {
        GameSession s = GameSession.start(level, config, level.seed());
        int i = Solutions3.DEPOT;
        IntersectionDesign now = s.sim().design(i);
        // Split the cross street: northbound alone, then southbound alone.
        List<Stage> stages = List.of(new Stage(0x3F, 1),
                new Stage(Turn.THROUGH.bit(Direction.NB), 2), new Stage(Turn.THROUGH.bit(Direction.SB), 1));
        IntersectionDesign split = now.withStages(stages);
        DesignPricing.Quote q = s.quote(i, split);
        assertFalse(q.construction());
        assertEquals(config.risk().designPricing().phasing(), q.total(), 0.01);
        assertTrue(s.apply(new Redesign(i, split)).accepted());
        assertNull(s.underConstruction(i));
        assertEquals(3, s.sim().design(i).stages().size());
        assertEquals(q.total(), s.ledger().netSpend(), 0.01);
    }

    @Test
    void designsThatCannotBeBuiltAreRefusedWithTheReason() {
        GameSession s = GameSession.start(level, config, level.seed());
        int i = Solutions3.FERRY;
        IntersectionDesign now = s.sim().design(i);
        IntersectionDesign headNoBay = now.with(Direction.EB, now.eb().withLeftHead(LeftHead.DOGHOUSE));
        GameCommand.Result r = s.apply(new Redesign(i, headNoBay));
        assertFalse(r.accepted());
        assertTrue(r.message().contains("left-turn bay"), r.message());

        // Three stages do not fit a cycle this short once each has its clearance.
        assertTrue(s.apply(new Retime(i, new SignalPlan(40, 0.5, 0))).accepted());
        IntersectionDesign lefts = Solutions3.ferryLefts(now);
        List<Stage> four = new ArrayList<>(lefts.stages());
        four.add(new Stage(Turn.THROUGH.bit(Direction.NB), 1));
        four.set(2, new Stage(Turn.THROUGH.bit(Direction.SB), 1));
        r = s.apply(new Redesign(i, lefts.withStages(four)));
        assertFalse(r.accepted());
        assertTrue(r.message().contains("cycle"), r.message());

        // A fifth lane, and money that is not there.
        r = s.apply(new Redesign(i, now.with(Direction.EB, now.eb().withLanes(5))));
        assertFalse(r.accepted());
        assertEquals(0, s.sim().design(i).eb().leftBayM());
    }

    @Test
    void aDoghouseShowsItsArrowThenGivesWay() {
        GameSession s = GameSession.start(level, config, level.seed());
        int i = Solutions3.FERRY;
        assertTrue(s.apply(new Retime(i, new SignalPlan(60, 0.62, 0))).accepted());
        assertTrue(s.apply(new Redesign(i, Solutions3.ferryLefts(s.sim().design(i)))).accepted());
        s.run(24L * config.sim().secondsPerClockHour());
        boolean arrow = false;
        boolean giveWay = false;
        boolean red = false;
        for (int t = 0; t < 60; t++) {
            Indication left = s.sim().indication(i, Direction.EB, Turn.LEFT);
            Indication through = s.sim().indication(i, Direction.EB, Turn.THROUGH);
            arrow |= left == Indication.GREEN_PROTECTED && through == Indication.RED;
            giveWay |= left == Indication.GREEN_PERMITTED && through.green();
            red |= left == Indication.RED;
            s.tick();
        }
        assertTrue(arrow, "the arrow leads");
        assertTrue(giveWay, "then left turns give way on the green");
        assertTrue(red, "and stop for the cross street");
    }
}

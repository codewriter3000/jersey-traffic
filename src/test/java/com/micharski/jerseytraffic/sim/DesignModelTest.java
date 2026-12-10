package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.RightHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Intersections the player can rebuild: stages, signal indications, and the lane-group flow model. */
class DesignModelTest {

    private static final SimConfig CFG = TestCorridors.quiet();
    private static final SignalPlan PLAN = new SignalPlan(90, 0.6, 0);
    private static final double[] LENGTHS = {400, 400, 300, 300};

    private static int bits(Direction d, Turn... turns) {
        int m = 0;
        for (Turn t : turns) {
            m |= t.bit(d);
        }
        return m;
    }

    /** Both left turns first on green arrows, then the route's through traffic, then the cross street. */
    private static IntersectionDesign leadingLefts(LeftHead head) {
        IntersectionDesign d = IntersectionDesign.standard(2, 1);
        d = d.with(Direction.EB, d.eb().withLeftBay(60).withLeftHead(head));
        d = d.with(Direction.WB, d.wb().withLeftBay(60).withLeftHead(head));
        return d.withStages(List.of(
                new Stage(bits(Direction.EB, Turn.LEFT) | bits(Direction.WB, Turn.LEFT), 1),
                new Stage(bits(Direction.EB, Turn.THROUGH) | bits(Direction.WB, Turn.THROUGH), 3),
                new Stage(bits(Direction.NB, Turn.THROUGH) | bits(Direction.SB, Turn.THROUGH), 1)));
    }

    @Test
    void theStandardDesignIsTheOldTwoPhaseSignal() {
        IntersectionDesign d = IntersectionDesign.standard(2, 1);
        assertTrue(d.problems(LENGTHS, 1).isEmpty(), d.problems(LENGTHS, 1).toString());
        assertArrayEquals(new int[] {54, 36}, StageTiming.stageSeconds(PLAN, d.stages()));
        for (long t = 0; t < 90; t++) {
            SignalTiming.Phase old = SignalTiming.phaseAt(PLAN, CFG, t);
            SignalTiming.Phase staged = StageTiming.phase(d, PLAN, CFG, t);
            assertEquals(SignalTiming.mainAspect(old), SignalTiming.mainAspect(staged), "main at tick " + t);
            assertEquals(SignalTiming.crossAspect(old), SignalTiming.crossAspect(staged), "cross at tick " + t);
        }
        // Left turns have no arrow: they go with the circular green and give way.
        assertEquals(Indication.GREEN_PERMITTED, StageTiming.indication(d, PLAN, CFG, 5, Direction.EB, Turn.LEFT));
        assertEquals(Indication.GREEN_PROTECTED, StageTiming.indication(d, PLAN, CFG, 5, Direction.EB, Turn.THROUGH));
        assertEquals(Indication.RED, StageTiming.indication(d, PLAN, CFG, 5, Direction.NB, Turn.THROUGH));
    }

    @Test
    void stagesShareTheirSideOfTheCycleByWeight() {
        IntersectionDesign d = leadingLefts(LeftHead.PROTECTED);
        assertTrue(d.problems(LENGTHS, 1).isEmpty(), d.problems(LENGTHS, 1).toString());
        // Main side 54 s split 1 : 3; cross side 36 s.
        assertArrayEquals(new int[] {13, 41, 36}, StageTiming.stageSeconds(PLAN, d.stages()));
        assertEquals(Indication.GREEN_PROTECTED, StageTiming.indication(d, PLAN, CFG, 2, Direction.EB, Turn.LEFT));
        assertEquals(Indication.RED, StageTiming.indication(d, PLAN, CFG, 2, Direction.EB, Turn.THROUGH));
        // A protected-only head stays red while the through traffic runs.
        assertEquals(Indication.RED, StageTiming.indication(d, PLAN, CFG, 20, Direction.EB, Turn.LEFT));
        assertEquals(Indication.GREEN_PROTECTED, StageTiming.indication(d, PLAN, CFG, 20, Direction.EB, Turn.THROUGH));
        int[] window = StageTiming.window(d, PLAN, CFG, Direction.EB, Turn.THROUGH);
        assertArrayEquals(new int[] {13, 41 - CFG.clearanceSeconds()}, window);
    }

    @Test
    void aDoghouseGivesAnArrowThenLetsLeftTurnersGiveWay() {
        IntersectionDesign d = leadingLefts(LeftHead.DOGHOUSE);
        assertEquals(Indication.GREEN_PROTECTED, StageTiming.indication(d, PLAN, CFG, 2, Direction.EB, Turn.LEFT));
        assertEquals(Indication.GREEN_PERMITTED, StageTiming.indication(d, PLAN, CFG, 20, Direction.EB, Turn.LEFT));
        // The left group is green in both stages, so it stays green through the clearance between them.
        assertEquals(Indication.GREEN_PROTECTED, StageTiming.indication(d, PLAN, CFG, 10, Direction.EB, Turn.LEFT));
    }

    @Test
    void designsThatCannotWorkAreRefusedInWords() {
        IntersectionDesign plain = IntersectionDesign.standard(2, 1);
        // An arrow head with no bay to hold the left-turners.
        IntersectionDesign noBay = plain.with(Direction.EB, plain.eb().withLeftHead(LeftHead.PROTECTED));
        assertTrue(noBay.problems(LENGTHS, 1).toString().contains("needs a left-turn bay"));
        // The route and the cross street green together.
        IntersectionDesign clash = plain.withStages(List.of(new Stage(0xFFF, 1)));
        assertTrue(clash.problems(LENGTHS, 1).toString().contains("green together"));
        // A stage removed: the cross street never goes.
        IntersectionDesign starved = plain.withStages(List.of(plain.stages().get(0)));
        assertTrue(starved.problems(LENGTHS, 1).toString().contains("NB through traffic never gets a green"));
        // Protected-only lefts against oncoming through traffic.
        IntersectionDesign against = leadingLefts(LeftHead.PROTECTED);
        List<Stage> stages = new ArrayList<>(against.stages());
        stages.set(1, stages.get(1).with(Direction.EB, Turn.LEFT, true));
        assertTrue(against.withStages(stages).problems(LENGTHS, 1).toString().contains("protected-only"));
        // A right arrow needs a bay.
        IntersectionDesign arrow = plain.with(Direction.EB, plain.eb().withRightHead(RightHead.ARROW));
        assertTrue(arrow.problems(LENGTHS, 1).toString().contains("right arrow needs"));
        // Cross-street lanes are fixed.
        IntersectionDesign cross = plain.with(Direction.NB, plain.nb().withLanes(2));
        assertTrue(cross.problems(LENGTHS, 1).toString().contains("cannot be changed"));
        // Too many stages for the cycle.
        FlowSimulation sim = TestCorridors.sim(CFG, TestCorridors.designed(2, 400, new SignalPlan(40, 0.5, 0),
                300, 300, 100, 0.1, 0.1, 0.2, 0.2));
        assertTrue(sim.designProblems(0, leadingLefts(LeftHead.PROTECTED)).toString().contains("cycle is too short"));
        assertThrows(IllegalArgumentException.class, () -> sim.setDesign(0, leadingLefts(LeftHead.PROTECTED)));
    }

    @Test
    void vehiclesAreConservedThroughBaysSlipLanesAndARebuild() {
        CorridorSpec spec = TestCorridors.designed(3, 400, PLAN, 1300, 1100, 350, 0.12, 0.15, 0.3, 0.25);
        FlowSimulation sim = TestCorridors.sim(CFG, spec);
        sim.run(900);
        IntersectionDesign d = leadingLefts(LeftHead.DOGHOUSE);
        d = d.with(Direction.EB, d.eb().withSlip(true).withRightBay(40));
        d = d.with(Direction.NB, d.nb().withSlip(true));
        sim.setDesign(1, d);
        sim.run(2700);
        assertEquals(sim.totalEntered(), sim.totalExited() + sim.totalInNetwork(), 1e-6);
        for (Link l : sim.links()) {
            assertEquals(l.queue(), l.groupQueue(Turn.LEFT) + l.groupQueue(Turn.THROUGH) + l.groupQueue(Turn.RIGHT),
                    1e-9, "queue is the sum of its lane groups");
            assertTrue(l.queue() >= 0);
        }
    }

    /** Vehicles an approach serves in an hour of steady demand. */
    private static double served(IntersectionDesign design, double ebVph, double wbVph, double left, double right,
                                 Direction d) {
        CorridorSpec spec = TestCorridors.designed(2, 600, PLAN, ebVph, wbVph, 200, right, left, 0.2, 0.2);
        FlowSimulation sim = TestCorridors.sim(CFG, spec);
        if (design != null) {
            sim.setDesign(0, design);
        }
        sim.run(600);
        double before = sim.approach(0, d).cumulativeServed();
        sim.run(3600);
        return sim.approach(0, d).cumulativeServed() - before;
    }

    @Test
    void leftTurnersSharingALaneHoldItUpAndABayGetsThemOutOfTheWay() {
        // One in ten turns left across a busy road the other way. Without a bay each turner sits
        // in the inside lane until the light changes, and the traffic behind it sits there too.
        double shared = served(null, 1400, 1700, 0.10, 0.05, Direction.EB);
        IntersectionDesign bays = IntersectionDesign.standard(2, 1);
        bays = bays.with(Direction.EB, bays.eb().withLeftBay(80));
        bays = bays.with(Direction.WB, bays.wb().withLeftBay(80));
        double withBay = served(bays, 1400, 1700, 0.10, 0.05, Direction.EB);
        assertTrue(shared < 1200, "sharing a lane with left-turners costs capacity (" + shared + ")");
        assertTrue(withBay > shared * 1.15, "a bay gets the left-turners out of the way (" + shared + " -> "
                + withBay + ")");
        assertTrue(withBay > 1350, "and passes nearly everyone (" + withBay + ")");
    }

    @Test
    void anArrowServesTheLeftTurnsThatFindNoGaps() {
        // More left turns than get through as the light changes: the bay overflows into the lane
        // beside it. A green arrow of their own clears them, at the cost of some through green.
        IntersectionDesign bays = IntersectionDesign.standard(2, 1);
        bays = bays.with(Direction.EB, bays.eb().withLeftBay(80));
        bays = bays.with(Direction.WB, bays.wb().withLeftBay(80));
        double shared = served(null, 1400, 1700, 0.15, 0.05, Direction.EB);
        double bayOnly = served(bays, 1400, 1700, 0.15, 0.05, Direction.EB);
        IntersectionDesign arrows = leadingLefts(LeftHead.DOGHOUSE);
        List<Stage> stages = new ArrayList<>(arrows.stages());
        stages.set(0, stages.get(0).withWeight(1));
        stages.set(1, stages.get(1).withWeight(3));
        double withArrow = served(arrows.withStages(stages), 1400, 1700, 0.15, 0.05, Direction.EB);
        assertTrue(shared < bayOnly * 0.8, "no bay at all is far worse (" + shared + ")");
        assertTrue(bayOnly < 1100, "a bay alone cannot pass heavy left turns (" + bayOnly + ")");
        assertTrue(withArrow > bayOnly * 1.03, "a green arrow serves more of them (" + bayOnly + " -> " + withArrow + ")");
    }

    @Test
    void leftTurnersOnAPlainGreenOnlySneakThroughWhileTheOncomingQueueDischarges() {
        IntersectionDesign bays = IntersectionDesign.standard(2, 1);
        bays = bays.with(Direction.EB, bays.eb().withLeftBay(80));
        bays = bays.with(Direction.WB, bays.wb().withLeftBay(80));
        CorridorSpec spec = TestCorridors.designed(2, 600, PLAN, 1500, 1500, 200, 0.05, 0.10, 0.2, 0.2);
        FlowSimulation sim = TestCorridors.sim(CFG, spec);
        sim.setDesign(0, bays);
        sim.run(900);
        Link eb = sim.approach(0, Direction.EB);
        Link wb = sim.approach(0, Direction.WB);
        boolean sawBlocked = false;
        boolean sawGaps = false;
        boolean sawSneakers = false;
        for (int t = 0; t < 360; t++) {
            Indication left = sim.indication(0, Direction.EB, Turn.LEFT);
            boolean oncomingQueue = wb.groupQueue(Turn.THROUGH) > CFG.gapQueueVehicles();
            sim.tick();
            // What the bay could pass in that second (less if the queue beside it cut it off).
            double cap = eb.groupCapacity[Turn.LEFT.ordinal()];
            double gaps = CFG.saturationFlowVpsPerLane() / CFG.permittedLeftEquivalent();
            if (left == Indication.GREEN_PERMITTED && oncomingQueue) {
                sawBlocked = true;
                assertEquals(0, cap, 1e-9, "no gaps while the oncoming queue discharges");
            } else if (left == Indication.GREEN_PERMITTED) {
                sawGaps = true;
                assertTrue(cap > gaps * 0.49 && cap <= gaps + 1e-9, "gaps once it has cleared: " + cap);
            } else if (left == Indication.YELLOW && cap > 0) {
                sawSneakers = true;
                assertTrue(cap >= CFG.sneakersPerCycle() * 0.49 && cap <= CFG.sneakersPerCycle(), "sneakers: " + cap);
            } else {
                assertEquals(0, cap, 1e-9);
            }
        }
        assertTrue(sawBlocked, "no gaps while the oncoming queue discharges");
        assertTrue(sawGaps, "gaps once it has cleared");
        assertTrue(sawSneakers, "and two turn as the light changes");
    }

    @Test
    void aSlipLaneServesRightTurnsWhateverTheSignalShows() {
        // A third of eastbound traffic turns right, with only 30% of the cycle green for the route.
        SignalPlan tight = new SignalPlan(90, 0.3, 0);
        CorridorSpec spec = TestCorridors.designed(2, 600, tight, 1200, 300, 200, 0.35, 0.02, 0.2, 0.2);
        FlowSimulation plain = TestCorridors.sim(CFG, spec);
        FlowSimulation slip = TestCorridors.sim(CFG, spec);
        IntersectionDesign d = slip.design(0);
        slip.setDesign(0, d.with(Direction.EB, d.eb().withSlip(true).withRightBay(60)));
        assertEquals(Indication.GREEN_PERMITTED, slip.indication(0, Direction.EB, Turn.RIGHT));
        plain.run(3600);
        slip.run(3600);
        double a = plain.approach(0, Direction.EB).cumulativeServed();
        double b = slip.approach(0, Direction.EB).cumulativeServed();
        assertTrue(b > a * 1.25, "the slip lane takes the right turns off the signal (" + a + " -> " + b + ")");
        assertTrue(slip.exitedSouth(0) > plain.exitedSouth(0) * 1.25, "and they leave to the south");
    }

    @Test
    void aBayShorterThanTheQueueBesideItIsCutOff() {
        IntersectionDesign shortBay = leadingLefts(LeftHead.PROTECTED);
        shortBay = shortBay.with(Direction.EB, shortBay.eb().withLeftBay(15));
        IntersectionDesign longBay = leadingLefts(LeftHead.PROTECTED);
        longBay = longBay.with(Direction.EB, longBay.eb().withLeftBay(120));
        double a = served(shortBay, 1300, 600, 0.1, 0.05, Direction.EB);
        double b = served(longBay, 1300, 600, 0.1, 0.05, Direction.EB);
        assertTrue(b > a * 1.05, "a longer bay serves more (" + a + " -> " + b + ")");
    }

    @Test
    void aFixedLayoutHasNoDesignAndItsLeftTurnsGiveWay() {
        FlowSimulation sim = TestCorridors.sim(CFG, TestCorridors.build(2, 400, PLAN, 500, 500, 100, 0.1, 0.1, 0.2, 0.2));
        assertEquals(null, sim.design(0));
        assertFalse(sim.designProblems(0, IntersectionDesign.standard(2, 1)).isEmpty());
        assertEquals(Indication.GREEN_PROTECTED, sim.indication(0, Direction.EB, Turn.THROUGH));
        assertEquals(Indication.RED, sim.indication(0, Direction.NB, Turn.LEFT));
        assertEquals(new ApproachDesign(2, 0, 0, false, LeftHead.SHARED, RightHead.SHARED), ApproachDesign.plain(2));
    }
}

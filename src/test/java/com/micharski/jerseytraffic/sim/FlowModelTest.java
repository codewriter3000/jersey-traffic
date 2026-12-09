package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.game.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowModelTest {

    private static final SignalPlan HALF = new SignalPlan(60, 0.5, 0);
    private static final long HOUR = 3600;

    @Test
    void vehiclesAreConserved() {
        Level level = Level.load("level1");
        FlowSimulation sim = new FlowSimulation(SimConfig.load(), level.corridor(), level.startHour(), 7L);
        sim.run(SimConfig.load().ticksPerDay());
        double accounted = sim.totalExited() + sim.totalInNetwork();
        assertTrue(sim.totalEntered() > 1000, "a day of demand should enter");
        assertEquals(sim.totalEntered(), accounted, sim.totalEntered() * 1e-9);
    }

    @Test
    void queuesStayNonNegativeAndInternalSegmentsNeverOverfill() {
        Level level = Level.load("level1");
        SimConfig cfg = SimConfig.load();
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), level.startHour(), 7L);
        for (int t = 0; t < cfg.ticksPerDay(); t++) {
            sim.tick();
            for (Link l : sim.links()) {
                assertTrue(l.queue() >= 0, "negative queue");
                assertTrue(l.inTransit() >= -1e-9, "negative in-transit volume");
                if (l.hasFiniteStorage()) {
                    assertTrue(l.occupancy() <= l.storageVehicles(cfg.jamSpacingMeters()) + 1e-6,
                            "segment holds more vehicles than fit");
                }
            }
        }
    }

    @Test
    void undersaturatedApproachServesItsDemand() {
        FlowSimulation sim = TestCorridors.sim(TestCorridors.quiet(),
                TestCorridors.straight(2, 600, HALF, 600, 0, 0));
        sim.run(HOUR);
        double served = sim.approach(0, Direction.EB).cumulativeOut();
        assertEquals(600, served, 600 * 0.03);
        assertTrue(sim.approach(0, Direction.EB).queue() < 15, "no standing queue should build");
    }

    @Test
    void oversaturatedApproachServesSaturationFlowTimesGreenRatio() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 3000, 0, 0));
        sim.run(HOUR);
        double expected = 2 * cfg.saturationFlowVphPerLane() * SignalTiming.mainGreenRatio(HALF, cfg);
        assertEquals(1500, expected, 1e-9);
        assertEquals(expected, sim.approach(0, Direction.EB).cumulativeOut(), expected * 0.02);
        assertTrue(sim.approach(0, Direction.EB).queue() > 1000, "excess demand should be queued");
    }

    @Test
    void nothingDischargesOnRed() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 1200, 0, 300));
        Link eb = sim.approach(0, Direction.EB);
        Link nb = sim.approach(0, Direction.NB);
        for (int t = 0; t < 600; t++) {
            SignalTiming.Phase phase = sim.phase(0);
            double ebBefore = eb.cumulativeOut();
            double nbBefore = nb.cumulativeOut();
            sim.tick();
            if (!phase.mainDischarges()) {
                assertEquals(ebBefore, eb.cumulativeOut(), 0.0, "main road moved on " + phase);
            }
            if (!phase.crossDischarges()) {
                assertEquals(nbBefore, nb.cumulativeOut(), 0.0, "cross street moved on " + phase);
            }
        }
        assertTrue(eb.cumulativeOut() > 0 && nb.cumulativeOut() > 0);
    }

    @Test
    void queueSpillsBackAndThrottlesTheUpstreamSignal() {
        SimConfig cfg = TestCorridors.quiet();
        CorridorSpec spec = TestCorridors.straight(2, 300, new SignalPlan(60, 0.7, 0), 2400, 0, 0);
        FlowSimulation sim = TestCorridors.sim(cfg, spec);
        // Downstream signal gets very little green: it becomes the bottleneck.
        sim.setPlan(1, new SignalPlan(60, 0.25, 0));
        sim.run(HOUR);
        Link internal = sim.approach(1, Direction.EB);
        double storage = internal.storageVehicles(cfg.jamSpacingMeters());
        assertTrue(internal.occupancy() > storage * 0.9, "segment should be full");

        double before = sim.approach(0, Direction.EB).cumulativeOut();
        sim.run(HOUR);
        double upstreamFlow = sim.approach(0, Direction.EB).cumulativeOut() - before;
        double downstreamCapacity = sim.approachCapacityVph(1, Direction.EB);
        double upstreamCapacity = sim.approachCapacityVph(0, Direction.EB);
        assertTrue(upstreamCapacity > downstreamCapacity * 2);
        assertEquals(downstreamCapacity, upstreamFlow, downstreamCapacity * 0.05,
                "a full segment should hold the upstream signal to the downstream rate");
    }

    @Test
    void delayPerVehicleRisesWithDemand() {
        double light = averageDelay(500);
        double heavy = averageDelay(1400);
        double jammed = averageDelay(1800);
        assertTrue(light > 0);
        assertTrue(heavy > light, "more traffic, more delay");
        assertTrue(jammed > heavy * 2, "past capacity delay should climb steeply");
    }

    private static double averageDelay(double vph) {
        FlowSimulation sim = TestCorridors.sim(TestCorridors.quiet(), TestCorridors.straight(2, 600, HALF, vph, 0, 0));
        sim.run(HOUR);
        return Bucket.Aggregate.of(sim.stats().history()).avgDelay();
    }

    @Test
    void sameSeedSameResultDifferentSeedDifferentResult() {
        Level level = Level.load("level1");
        SimConfig cfg = SimConfig.load();
        FlowSimulation a = new FlowSimulation(cfg, level.corridor(), level.startHour(), 11L);
        FlowSimulation b = new FlowSimulation(cfg, level.corridor(), level.startHour(), 11L);
        FlowSimulation c = new FlowSimulation(cfg, level.corridor(), level.startHour(), 12L);
        a.run(cfg.ticksPerDay());
        b.run(cfg.ticksPerDay());
        c.run(cfg.ticksPerDay());
        assertEquals(a.stats().history().size(), b.stats().history().size());
        for (int i = 0; i < a.stats().history().size(); i++) {
            assertEquals(a.stats().history().get(i).delayVehSec(), b.stats().history().get(i).delayVehSec(), 0.0);
            assertEquals(a.stats().history().get(i).served(), b.stats().history().get(i).served(), 0.0);
        }
        assertEquals(a.totalEntered(), b.totalEntered(), 0.0);
        assertNotEquals(a.totalEntered(), c.totalEntered());
    }

    @Test
    void offsetEqualToTravelTimeProducesAGreenWave() {
        SimConfig cfg = TestCorridors.quiet();
        CorridorSpec spec = TestCorridors.straight(2, 600, HALF, 900, 0, 0);
        int travel = spec.segmentTravelSeconds(0);
        assertEquals(30, travel);

        FlowSimulation tuned = TestCorridors.sim(cfg, spec);
        tuned.setPlan(1, HALF.withOffset(SignalTiming.progressionOffset(0, travel, 60)));
        tuned.run(HOUR);

        FlowSimulation mistimed = TestCorridors.sim(cfg, spec);
        mistimed.setPlan(1, HALF.withOffset(SignalTiming.progressionOffset(0, travel + 30, 60)));
        mistimed.run(HOUR);

        double good = Bucket.Aggregate.of(tuned.stats().history()).hitRate();
        double bad = Bucket.Aggregate.of(mistimed.stats().history()).hitRate();
        assertTrue(good > 0.95, "platoon should arrive on green, hit rate was " + good);
        assertTrue(bad < 0.10, "platoon should arrive on red, hit rate was " + bad);
        assertTrue(Bucket.Aggregate.of(tuned.stats().history()).avgDelay()
                < Bucket.Aggregate.of(mistimed.stats().history()).avgDelay());
    }

    @Test
    void inducedDemandFollowsCapacityButOnlyPartly() {
        SimConfig cfg = TestCorridors.config("demand.noiseSigma", "0", "induced.elasticity", "0.30",
                "induced.lagClockHours", "2");
        FlowSimulation sim = TestCorridors.sim(cfg, TestCorridors.straight(3, 600, HALF, 900, 900, 0));
        double before = sim.bottleneckCapacityVph(Direction.EB);
        for (int i = 0; i < 3; i++) {
            sim.setMainLanes(i, 3);
        }
        double after = sim.bottleneckCapacityVph(Direction.EB);
        assertEquals(1.5, after / before, 1e-9);

        sim.run(HOUR);
        double early = sim.inducedMultiplier(Direction.EB);
        sim.run(cfg.ticksPerDay());
        double late = sim.inducedMultiplier(Direction.EB);

        assertTrue(early > 1.0 && early < late, "demand should rise gradually, not at once");
        assertEquals(1.0 + 0.30 * 0.5, late, 0.005);
        assertTrue(late - 1.0 < after / before - 1.0, "induced demand must be smaller than the capacity added");
        assertEquals(900 * late, sim.currentDemandVph(0, Direction.EB), 1.0);
    }

    @Test
    void inducedDemandIsCappedAndCanBeSwitchedOff() {
        SimConfig off = TestCorridors.quiet();
        FlowSimulation a = TestCorridors.sim(off, TestCorridors.straight(2, 600, HALF, 900, 900, 0));
        a.setMainLanes(0, 4);
        a.setMainLanes(1, 4);
        a.run(off.ticksPerDay());
        assertEquals(1.0, a.inducedMultiplier(Direction.EB), 1e-12);

        SimConfig capped = TestCorridors.config("demand.noiseSigma", "0", "induced.elasticity", "0.9",
                "induced.lagClockHours", "1", "induced.maxMultiplier", "1.2");
        FlowSimulation b = TestCorridors.sim(capped, TestCorridors.straight(2, 600, HALF, 900, 900, 0));
        b.setMainLanes(0, 4);
        b.setMainLanes(1, 4);
        b.run(capped.ticksPerDay());
        assertEquals(1.2, b.inducedMultiplier(Direction.EB), 0.005);
    }

    @Test
    void wideningHasDiminishingReturnsOnceDemandResponds() {
        // Three signals at 127 % of capacity. A third lane everywhere adds 50 % capacity.
        double congested = runWidening(false, "0")[0];
        double[] fixedDemand = runWidening(true, "0");
        double[] responsiveDemand = runWidening(true, "0.30");

        assertTrue(fixedDemand[0] < congested / 3, "extra lanes should help a lot when demand is fixed");
        // Demand grows, so most of the new headroom is used up again ...
        assertEquals(1900, fixedDemand[1], 1.0);
        assertEquals(1900 * 1.15, responsiveDemand[1], 5.0);
        double capacity = 3 * 1800 * SignalTiming.mainGreenRatio(HALF, SimConfig.load());
        double headroomFixed = capacity - fixedDemand[1];
        double headroomResponsive = capacity - responsiveDemand[1];
        assertTrue(headroomResponsive < headroomFixed * 0.25,
                "induced demand should use up most of the spare capacity");
        // ... and delay ends up clearly worse than the fixed-demand forecast, yet still better than before.
        assertTrue(responsiveDemand[0] > fixedDemand[0] * 1.10,
                "induced demand should eat part of the gain: " + fixedDemand[0] + " vs " + responsiveDemand[0]);
        assertTrue(responsiveDemand[0] < congested, "widening should still be a net improvement");
    }

    /** Returns {average delay over the second half of a day, final eastbound demand in veh/h}. */
    private static double[] runWidening(boolean widen, String elasticity) {
        SimConfig cfg = TestCorridors.config("induced.elasticity", elasticity,
                "induced.lagClockHours", "2", "induced.maxMultiplier", "1.5", "demand.noiseSigma", "0.08");
        FlowSimulation sim = TestCorridors.sim(cfg, TestCorridors.straight(3, 600, HALF, 1900, 1900, 200));
        if (widen) {
            for (int i = 0; i < 3; i++) {
                sim.setMainLanes(i, 3);
            }
        }
        sim.run(cfg.ticksPerDay());
        int n = sim.stats().history().size();
        double delay = Bucket.Aggregate.of(sim.stats().history().subList(n / 2, n)).avgDelay();
        double noiseFreeDemand = 1900 * sim.inducedMultiplier(Direction.EB);
        return new double[] {delay, noiseFreeDemand};
    }

    @Test
    void roundaboutFlowsWithoutRedButYieldsToConflictingTraffic() {
        SimConfig cfg = TestCorridors.quiet();
        // Saturated eastbound entry, no side-street traffic: capacity is the full entry capacity.
        // (Both nodes are roundabouts so nothing downstream holds the first one back.)
        FlowSimulation free = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 4000, 0, 0));
        free.setControl(0, FlowSimulation.Control.ROUNDABOUT);
        free.setControl(1, FlowSimulation.Control.ROUNDABOUT);
        free.run(HOUR);
        double freeFlow = free.approach(0, Direction.EB).cumulativeOut();
        assertEquals(2 * cfg.roundaboutCapacityVphPerLane(), freeFlow, freeFlow * 0.02);

        // Heavy southbound traffic circulates in front of the eastbound entry.
        FlowSimulation busy = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 4000, 0, 700));
        busy.setControl(0, FlowSimulation.Control.ROUNDABOUT);
        busy.setControl(1, FlowSimulation.Control.ROUNDABOUT);
        busy.run(HOUR);
        double yielding = busy.approach(0, Direction.EB).cumulativeOut();
        assertTrue(yielding < freeFlow * 0.9, "entry capacity should drop under conflicting flow");
        assertTrue(yielding > freeFlow * 0.5);

        // Light traffic at a roundabout barely waits; at a signal it waits for red.
        FlowSimulation quietRoundabout = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 300, 300, 100));
        quietRoundabout.setControl(0, FlowSimulation.Control.ROUNDABOUT);
        quietRoundabout.run(HOUR);
        FlowSimulation quietSignal = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 300, 300, 100));
        quietSignal.run(HOUR);
        double roundaboutDelay = StatsCollector.nodeAvgDelay(quietRoundabout.stats().history(), 0);
        double signalDelay = StatsCollector.nodeAvgDelay(quietSignal.stats().history(), 0);
        assertTrue(roundaboutDelay < 2.0, "light traffic should not queue at a roundabout: " + roundaboutDelay);
        assertTrue(signalDelay > roundaboutDelay + 5.0);
    }

    @Test
    void workZoneCutsCapacity() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, TestCorridors.straight(2, 600, HALF, 3000, 0, 0));
        sim.setCapacityFactor(0, 0.5);
        sim.run(HOUR);
        assertEquals(750, sim.approach(0, Direction.EB).cumulativeOut(), 750 * 0.02);
    }

    @Test
    void jughandleTrafficLeavesTheMainlineAndWaitsWithTheSideStreet() {
        SimConfig cfg = TestCorridors.quiet();
        CorridorSpec spec = TestCorridors.build(2, 600, HALF, 1000, 0, 0, 0.0, 0.10, 0, 0);
        FlowSimulation sim = TestCorridors.sim(cfg, spec);
        sim.run(HOUR);
        Link nb = sim.approach(0, Direction.NB);
        double arrived = sim.approach(0, Direction.EB).cumulativeIn()
                - sim.approach(0, Direction.EB).inTransit();
        assertEquals(arrived * 0.10, nb.cumulativeSideIn(), 1e-6);
        assertTrue(sim.exitedNorth(0) > 0, "jughandle traffic should cross with the side-street phase");
        assertEquals(sim.totalEntered(), sim.totalExited() + sim.totalInNetwork(), 1e-6);
    }

    @Test
    void levelOneDemandHasFourDistinctPeriods() {
        Level level = Level.load("level1");
        CorridorSpec c = level.corridor();
        double amEb = c.demandVph(c.eastboundVph(), 8.0);
        double amWb = c.demandVph(c.westboundVph(), 8.0);
        double middayEb = c.demandVph(c.eastboundVph(), 12.0);
        double pmEb = c.demandVph(c.eastboundVph(), 17.5);
        double pmWb = c.demandVph(c.westboundVph(), 17.5);
        double nightEb = c.demandVph(c.eastboundVph(), 3.0);
        assertTrue(amEb > middayEb * 1.5, "AM rush should stand well above midday");
        assertTrue(amEb > amWb * 1.4, "AM rush is eastbound-heavy");
        assertTrue(pmWb > pmEb * 1.4, "PM rush is westbound-heavy");
        assertTrue(pmWb > middayEb * 1.5);
        assertTrue(nightEb < middayEb * 0.2, "overnight should be nearly empty");
        assertEquals(DayPeriod.AM_RUSH, c.periodAt(8.0));
        assertEquals(DayPeriod.MIDDAY, c.periodAt(12.0));
        assertEquals(DayPeriod.PM_RUSH, c.periodAt(17.5));
        assertEquals(DayPeriod.OVERNIGHT, c.periodAt(3.0));
    }
}

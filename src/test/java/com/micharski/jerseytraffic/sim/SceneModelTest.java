package com.micharski.jerseytraffic.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The undivided state route (left turns from the inside lane) and the crash scene's timetable and flow. */
class SceneModelTest {

    private static final SignalPlan PLAN = new SignalPlan(80, 0.5, 0);

    /** As {@link TestCorridors#build} but undivided and without jughandles. */
    private static CorridorSpec undivided(double ebVph, double wbVph, double crossVph, double leftShare) {
        CorridorSpec c = TestCorridors.build(2, 600, PLAN, ebVph, wbVph, crossVph, 0.0, leftShare, 0, 0);
        return new CorridorSpec(c.routeName(), c.freeSpeedMps(), c.entryLengthM(), c.crossLengthM(),
                c.segmentLengthsM(), c.intersections(), c.curves(), c.eastboundVph(), c.westboundVph(), false, false);
    }

    @Test
    void withoutJughandlesLeftTurnsAreMadeAtTheIntersection() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, undivided(1000, 0, 0, 0.10));
        assertFalse(sim.hasJughandles(0));
        assertEquals(0.10, sim.movementShare(0, Direction.EB, Movement.LEFT), 1e-12);
        assertEquals(0.0, sim.movementShare(0, Direction.EB, Movement.JUGHANDLE), 1e-12);
        assertEquals(0.90, sim.movementShare(0, Direction.EB, Movement.THROUGH), 1e-12);
        sim.run(3600);
        Link eb = sim.approach(0, Direction.EB);
        // Left-turners leave north straight from the state route: nobody joins the side street's queue.
        assertEquals(0.0, sim.approach(0, Direction.NB).cumulativeSideIn(), 1e-9);
        assertEquals(eb.cumulativeOut() * 0.10, sim.exitedNorth(0), 1e-6);
        assertEquals(sim.totalEntered(), sim.totalExited() + sim.totalInNetwork(), 1e-6);
    }

    @Test
    void leftTurnersWaitingInTheInsideLaneCostCapacity() {
        SimConfig cfg = TestCorridors.quiet();
        double withJughandles = TestCorridors.sim(cfg, TestCorridors.build(2, 600, PLAN, 1000, 0, 0, 0.0, 0.10, 0, 0))
                .approachCapacityVph(0, Direction.EB);
        double shared = TestCorridors.sim(cfg, undivided(1000, 0, 0, 0.10)).approachCapacityVph(0, Direction.EB);
        double expected = withJughandles / (1 + 0.10 * (cfg.permittedLeftEquivalent() - 1));
        assertEquals(expected, shared, 1e-6);
        assertTrue(shared < withJughandles * 0.8, "one driver in ten turning left costs over a fifth of the capacity");
    }

    @Test
    void theCrashComesEarlyInAMainGreenAndTheRestRunsToTheClock() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, undivided(600, 600, 100, 0.05));
        assertNull(sim.scene());
        sim.run(40);
        long latest = sim.now() + 170;
        sim.scheduleScene(0, latest);
        Scene s = sim.scene();
        assertFalse(s.live(), "a forecast until shortly before");
        assertEquals(0, s.intersection());
        assertTrue(s.crashTick() <= latest && s.crashTick() > latest - PLAN.cycleSeconds(),
                "in the last green that starts in time: " + s.crashTick());
        assertEquals(cfg.sceneGreenLeadSeconds(), SignalTiming.secondsIntoCycle(PLAN, s.crashTick()));
        assertEquals(SignalTiming.Phase.MAIN_GREEN, SignalTiming.phaseAt(PLAN, cfg, s.crashTick()));
        // 3 traffic seconds to the clock minute: police after 10 minutes, the tow truck after 30.
        assertEquals(cfg.ticksForClockMinutes(10), s.policeTick() - s.crashTick());
        assertEquals(cfg.ticksForClockMinutes(30), s.towTick() - s.crashTick());
        assertEquals(s.towTick() - cfg.sceneHoldLeadSeconds(), s.holdTick());
        assertEquals(s.towTick() + cfg.ticksForClockMinutes(cfg.sceneLoadMinutes()), s.loadedTick());
        assertEquals(s.loadedTick() + cfg.sceneReopenSeconds(), s.clearTick());
        assertThrows(IllegalStateException.class, () -> {
            sim.run(s.crashTick() - sim.now());
            sim.scheduleScene(1, sim.now() + 500);
        }, "one scene at a time");
    }

    @Test
    void theForecastFollowsTheSignalUntilItIsFixed() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, undivided(600, 600, 100, 0.05));
        sim.scheduleScene(0, 400);
        long first = sim.scene().crashTick();
        SignalPlan shifted = new SignalPlan(80, 0.5, 30);
        sim.setPlan(0, shifted);
        Scene moved = sim.scene();
        assertTrue(moved.crashTick() != first, "retiming the signal moves the forecast");
        assertEquals(cfg.sceneGreenLeadSeconds(), SignalTiming.secondsIntoCycle(shifted, moved.crashTick()));
        assertEquals(Scene.Stage.PENDING, sim.sceneStage(0));

        sim.run(moved.crashTick() - cfg.sceneNoticeSeconds() - sim.now() - 1);
        assertFalse(sim.scene().live());
        sim.run(2);
        Scene fixed = sim.scene();
        assertTrue(fixed.live(), "fixed " + cfg.sceneNoticeSeconds() + " s ahead, so the picture can set it up");
        assertEquals(moved.crashTick(), fixed.crashTick());
        sim.setPlan(0, PLAN);
        assertEquals(fixed, sim.scene(), "once fixed, retiming no longer moves it");
        assertEquals(Scene.Stage.PENDING, sim.sceneStage(0), "still to come");
    }

    @Test
    void stagesFollowOneAnotherAndPoliceTakeOverFromTheSignal() {
        SimConfig cfg = TestCorridors.quiet();
        FlowSimulation sim = TestCorridors.sim(cfg, undivided(600, 600, 100, 0.05));
        sim.scheduleScene(0, 300);
        Scene s = sim.scene();
        sim.run(s.crashTick() - sim.now());
        assertEquals(Scene.Stage.CRASH, sim.sceneStage(0));
        assertEquals(Scene.Stage.PENDING, sim.sceneStage(1), "only where it happened");
        assertEquals(0.0, sim.movementShare(0, Direction.EB, Movement.LEFT), 1e-12, "no left turns past the wrecks");
        assertEquals(0.05, sim.movementShare(1, Direction.EB, Movement.LEFT), 1e-12);
        assertEquals(SignalTiming.phaseAt(PLAN, cfg, sim.now()), sim.phase(0), "the signal still runs until police arrive");

        sim.run(s.policeTick() - sim.now());
        assertEquals(Scene.Stage.POLICE, sim.sceneStage(0));
        assertTrue(sim.sceneStage(0).policeInCharge());
        assertEquals(SignalTiming.Phase.MAIN_GREEN, sim.phase(0), "the officers send the state route first");
        assertEquals(PLAN, sim.plan(0), "the player's plan is untouched");

        sim.run(s.holdTick() - sim.now());
        assertEquals(Scene.Stage.HOLD, sim.sceneStage(0));
        double out = served(sim, 0);
        sim.run(s.clearTick() - sim.now());
        assertEquals(out, served(sim, 0), 1e-9, "nobody moves while the tow truck works");

        assertEquals(Scene.Stage.CLEARED, sim.sceneStage(0));
        assertEquals(SignalTiming.phaseAt(PLAN, cfg, sim.now()), sim.phase(0), "the signal is back in control");
        assertEquals(0.05, sim.movementShare(0, Direction.EB, Movement.LEFT), 1e-12);
        sim.run(600);
        assertTrue(served(sim, 0) > out + 100, "and traffic flows again");
        assertEquals(sim.totalEntered(), sim.totalExited() + sim.totalInNetwork(), 1e-6);
    }

    @Test
    void theWrecksBackTrafficUpAndItDrainsAfterwards() {
        SimConfig cfg = TestCorridors.quiet();
        CorridorSpec spec = undivided(900, 900, 100, 0.05);
        FlowSimulation calm = TestCorridors.sim(cfg, spec);
        FlowSimulation sim = TestCorridors.sim(cfg, spec);
        sim.scheduleScene(0, 300);
        Scene s = sim.scene();
        calm.run(s.clearTick());
        sim.run(s.policeTick() - sim.now());
        double atPolice = sim.approach(0, Direction.EB).queue();
        sim.run(s.clearTick() - sim.now());
        double atClear = sim.approach(0, Direction.EB).queue();
        double normal = calm.approach(0, Direction.EB).queue();
        assertTrue(atPolice > normal + 5, "one lane at walking pace cannot carry 900 an hour: " + atPolice);
        assertTrue(atClear > atPolice, "and it grows while police direct traffic and the road is held: " + atClear);
        assertTrue(atClear > normal + 15, "a long queue by the time the wrecks are gone: " + atClear + " against " + normal);
        calm.run(1800);
        sim.run(1800);
        assertEquals(calm.approach(0, Direction.EB).queue(), sim.approach(0, Direction.EB).queue(), 3.0,
                "half an hour later the queue is gone");
    }

    private static double served(FlowSimulation sim, int i) {
        double total = 0;
        for (Direction d : Direction.values()) {
            total += sim.approach(i, d).cumulativeOut();
        }
        return total;
    }
}

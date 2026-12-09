package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Link;
import com.micharski.jerseytraffic.sim.SimConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The drawing model runs headless: no JavaFX, no display. */
class VisualizationTest {

    private final Level level = Level.load("level1");
    private final SimConfig cfg = SimConfig.load();

    private List<VehicleVisualizer.Symbol> symbolsAfter(long seed, int ticks) {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.0, seed);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int i = 0; i < ticks; i++) {
            sim.tick();
            viz.update();
        }
        return List.copyOf(viz.symbols());
    }

    @Test
    void carsAreDrawnBetweenTicks() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.0, 5);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int i = 0; i < 300; i++) {
            sim.tick();
            viz.update();
        }
        java.util.Map<Long, VehicleVisualizer.Symbol> before = new java.util.HashMap<>();
        for (VehicleVisualizer.Symbol s : viz.symbols()) {
            before.put(s.id(), s);
        }
        sim.tick();
        viz.update();
        List<VehicleVisualizer.Symbol> now = viz.symbols();
        assertEquals(now, viz.symbols(1.0), "alpha 1 is the current tick");
        List<VehicleVisualizer.Symbol> start = viz.symbols(0.0);
        List<VehicleVisualizer.Symbol> half = viz.symbols(0.5);
        assertEquals(now.size(), half.size(), "every car is drawn, new ones included");
        int moving = 0;
        for (int k = 0; k < now.size(); k++) {
            VehicleVisualizer.Symbol cur = now.get(k);
            VehicleVisualizer.Symbol mid = half.get(k);
            assertEquals(cur.id(), mid.id(), "same order as symbols()");
            VehicleVisualizer.Symbol old = before.get(cur.id());
            if (old == null) {
                assertEquals(cur, mid, "a car new this tick is drawn where it is");
                continue;
            }
            assertEquals(old.x(), start.get(k).x(), 1e-9, "alpha 0 is the previous tick");
            assertEquals(old.y(), start.get(k).y(), 1e-9);
            assertEquals((old.x() + cur.x()) / 2, mid.x(), 1e-9);
            assertEquals((old.y() + cur.y()) / 2, mid.y(), 1e-9);
            double turn = Math.abs(((mid.headingDeg() - old.headingDeg()) % 360 + 540) % 360 - 180);
            double total = Math.abs(((cur.headingDeg() - old.headingDeg()) % 360 + 540) % 360 - 180);
            assertEquals(total / 2, turn, 1e-6, "heading turns the short way, halfway");
            if (Math.hypot(cur.x() - old.x(), cur.y() - old.y()) > 1) {
                moving++;
            }
        }
        assertTrue(moving > 10, "the check saw cars moving (" + moving + ")");
    }

    @Test
    void intersectionsRunWestToEastAndCanBeHit() {
        MapGeometry geo = new MapGeometry(level.corridor());
        for (int i = 0; i < geo.size(); i++) {
            if (i > 0) {
                assertTrue(geo.nodeX(i) > geo.nodeX(i - 1));
            }
            assertEquals(i, geo.hitTest(geo.nodeX(i), 0, 10));
            assertEquals(i, geo.hitTest(geo.nodeX(i) + 60, 30, 80), "a generous radius still finds the nearest");
            assertTrue(geo.ramp(i, Direction.EB, 2).length() > MapGeometry.RAMP_DIVERGE,
                    "the jughandle is a real loop, not a shortcut");
        }
        assertEquals(-1, geo.hitTest(geo.nodeX(0) - 400, 0, 20));
        assertTrue(geo.bounds().contains(geo.nodeX(0), 0));
    }

    @Test
    void approachPosesStartUpstreamAndEndAtTheStopLine() {
        MapGeometry geo = new MapGeometry(level.corridor());
        MapGeometry.Pose stop = geo.onApproach(1, Direction.EB, 0, 2, 0);
        MapGeometry.Pose upstream = geo.onApproach(1, Direction.EB, 0, 2, 1);
        assertTrue(upstream.x() < stop.x(), "eastbound traffic arrives from the west");
        assertTrue(stop.x() < geo.nodeX(1));
        assertTrue(stop.y() > 0, "eastbound keeps to the south half (drive on the right)");
        MapGeometry.Pose nb = geo.onApproach(1, Direction.NB, 0, 2, 1);
        assertTrue(nb.y() > geo.onApproach(1, Direction.NB, 0, 2, 0).y(), "northbound arrives from the south");
    }

    @Test
    void rushHourProducesSymbolsInsideTheMap() {
        List<VehicleVisualizer.Symbol> symbols = symbolsAfter(7, 1200);
        assertFalse(symbols.isEmpty());
        MapGeometry.Bounds b = new MapGeometry(level.corridor()).bounds();
        for (VehicleVisualizer.Symbol s : symbols) {
            assertTrue(b.contains(s.x(), s.y()), "symbol off the sheet: " + s);
        }
    }

    @Test
    void symbolsAreDeterministic() {
        assertEquals(symbolsAfter(7, 900), symbolsAfter(7, 900));
    }

    /**
     * The bug this class was rewritten for: car symbols vanished when they stopped in a queue,
     * and again in the middle of intersections. A symbol may now only disappear by driving off
     * the edge of the map. Runs a morning rush, converts an intersection to a roundabout and
     * widens another mid-run, and checks every disappearance.
     */
    @Test
    void symbolsOnlyDisappearAtTheEdgeOfTheMap() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.5, 21);
        MapGeometry geo = new MapGeometry(level.corridor());
        VehicleVisualizer viz = new VehicleVisualizer(sim, geo);
        int n = geo.size();
        double west = geo.nodeX(0) - geo.boxHalfX(0) - geo.entryStub();
        double east = geo.nodeX(n - 1) + geo.boxHalfX(n - 1) + geo.entryStub();
        double edgeY = geo.mainHalfWidth(2) + geo.crossLeg();
        double oneTick = level.corridor().freeSpeedMps() * MapGeometry.WORLD_PER_METER + 1;

        java.util.Map<Long, VehicleVisualizer.Symbol> previous = new java.util.HashMap<>();
        int disappeared = 0;
        int queuedSeen = 0;
        int crossingSeen = 0;
        for (int t = 0; t < 3600; t++) {
            if (t == 900) {
                sim.setControl(1, FlowSimulation.Control.ROUNDABOUT);
            }
            if (t == 1500) {
                sim.setMainLanes(3, 3);
            }
            sim.tick();
            viz.update();
            java.util.Map<Long, VehicleVisualizer.Symbol> current = new java.util.HashMap<>();
            for (VehicleVisualizer.Symbol s : viz.symbols()) {
                assertTrue(current.put(s.id(), s) == null, "two symbols share id " + s.id());
                queuedSeen += s.queued() ? 1 : 0;
                for (int i = 0; i < n; i++) {
                    if (Math.abs(s.x() - geo.nodeX(i)) < geo.boxHalfX(i) - 1 && Math.abs(s.y()) < geo.mainHalfWidth(2) - 1) {
                        crossingSeen++;
                    }
                }
            }
            for (VehicleVisualizer.Symbol gone : previous.values()) {
                if (current.containsKey(gone.id())) {
                    continue;
                }
                disappeared++;
                boolean atEdge = gone.x() <= west + oneTick || gone.x() >= east - oneTick
                        || Math.abs(gone.y()) >= edgeY - oneTick;
                assertTrue(atEdge, "symbol " + gone.id() + " vanished at tick " + t + " away from the map edge: " + gone);
            }
            previous = current;
        }
        assertTrue(disappeared > 100, "traffic should be leaving the map");
        assertTrue(queuedSeen > 1000, "the rush should queue traffic at the signals");
        assertTrue(crossingSeen > 100, "symbols should be seen inside intersections");
    }

    @Test
    void symbolCountTracksTheModel() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.5, 4);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 1; t <= 2400; t++) {
            sim.tick();
            viz.update();
            if (t % 600 == 0) {
                double hidden = viz.overflows().stream().mapToDouble(VehicleVisualizer.Overflow::hiddenVehicles).sum();
                double drawn = viz.symbols().size() * VehicleVisualizer.VEHICLES_PER_SYMBOL + hidden;
                double model = sim.totalInNetwork();
                // Drawn traffic also includes vehicles still driving off along the exit legs.
                assertTrue(drawn > model * 0.85 && drawn < model * 1.25 + 60,
                        "at tick " + t + ": " + drawn + " vehicles drawn, " + model + " in the model");
            }
        }
    }

    @Test
    void queuedSymbolsNeverOverlapInALane() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 7.0, 3);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 0; t < 1500; t++) {
            sim.tick();
            viz.update();
        }
        List<VehicleVisualizer.Symbol> all = viz.symbols();
        for (int a = 0; a < all.size(); a++) {
            for (int b = a + 1; b < all.size(); b++) {
                VehicleVisualizer.Symbol p = all.get(a);
                VehicleVisualizer.Symbol q = all.get(b);
                boolean horizontal = Math.abs(Math.cos(Math.toRadians(p.headingDeg()))) > 0.5;
                double across = horizontal ? Math.abs(p.y() - q.y()) : Math.abs(p.x() - q.x());
                if (p.queued() && q.queued() && p.headingDeg() == q.headingDeg() && across < MapGeometry.LANE / 2) {
                    double d = Math.hypot(p.x() - q.x(), p.y() - q.y());
                    assertTrue(d >= (length(p) + length(q)) / 2 + VehicleVisualizer.MIN_GAP * 0.5,
                            "queued vehicles overlap or touch: " + p + " / " + q);
                }
            }
        }
    }

    private static double length(VehicleVisualizer.Symbol s) {
        return Footprints.length(s);
    }

    private static boolean overlap(VehicleVisualizer.Symbol p, VehicleVisualizer.Symbol q, double shrink) {
        return Footprints.overlap(p, q, shrink);
    }

    /** Drives a morning rush and hands each tick's state to a check. */
    private VehicleVisualizer drive(double hour, long seed, int ticks, java.util.function.BiConsumer<Integer, VehicleVisualizer> each,
                                    java.util.function.Consumer<FlowSimulation> setup) {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), hour, seed);
        setup.accept(sim);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 0; t < ticks; t++) {
            sim.tick();
            viz.update();
            each.accept(t, viz);
        }
        return viz;
    }

    @Test
    void carsSlowDownBeforeTurning() {
        VehicleVisualizer viz = drive(7.0, 5, 2400, (t, v) -> { }, sim -> { });
        double right = viz.fastestEntry[com.micharski.jerseytraffic.sim.Movement.RIGHT.ordinal()];
        double left = viz.fastestEntry[com.micharski.jerseytraffic.sim.Movement.LEFT.ordinal()];
        double through = viz.fastestEntry[com.micharski.jerseytraffic.sim.Movement.THROUGH.ordinal()];
        assertTrue(right > 0 && right <= VehicleVisualizer.RIGHT_TURN_SPEED + 1e-6,
                "right turns are entered at turning speed, not at " + right);
        assertTrue(left > 0 && left <= VehicleVisualizer.CREEP_SPEED + 1e-6,
                "left-turners creep into the intersection, not at " + left);
        assertTrue(through > 3 * VehicleVisualizer.RIGHT_TURN_SPEED,
                "through traffic on a green does not slow down: " + through);
    }

    /**
     * A left-turner pulls into the middle of the intersection and waits there for oncoming
     * traffic, then goes; it never waits a whole cycle and more.
     */
    @Test
    void leftTurnersWaitInTheMiddleOfTheIntersection() {
        MapGeometry geo = new MapGeometry(level.corridor());
        int[] waits = new int[1];
        drive(7.0, 8, 3000, (t, viz) -> {
            for (MapGeometry.Pose p : viz.waitingLeftTurners()) {
                waits[0]++;
                int node = geo.hitTest(p.x(), p.y(), 1);
                assertTrue(node >= 0, "waiting left-turner outside an intersection: " + p);
                assertTrue(Math.abs(p.x() - geo.nodeX(node)) < geo.boxHalfX(node), "waits in its own half: " + p);
                // Just past the middle: a car by half a lane, a truck far enough that its tail is clear.
                assertTrue(Math.abs(p.y()) < MapGeometry.TRUCK_LENGTH / 2, "waits at the middle of the intersection: " + p);
            }
        }, sim -> { });
        assertTrue(waits[0] > 50, "rush-hour left-turners should have to wait for oncoming traffic: " + waits[0]);
    }

    @Test
    void roundaboutTrafficDrivesRoundTheIsland() {
        MapGeometry geo = new MapGeometry(level.corridor());
        double island = geo.islandRadius(2);
        double outer = geo.roundaboutRadius(2);
        int[] circulating = new int[1];
        drive(7.0, 9, 2400, (t, viz) -> {
            for (VehicleVisualizer.Symbol s : viz.symbols()) {
                double r = Math.hypot(s.x() - geo.nodeX(1), s.y());
                if (r < outer) {
                    circulating[0]++;
                    assertTrue(r > island, "symbol drove across the island: " + s);
                }
            }
        }, sim -> sim.setControl(1, FlowSimulation.Control.ROUNDABOUT));
        assertTrue(circulating[0] > 100, "traffic should be using the roundabout");
    }

    /**
     * No two vehicles' footprints (true length and width, less a little for the curves being
     * drawn as chords) ever overlap: no crashes in queues, intersections, jughandles or merges.
     */
    @Test
    void carsNeverCollide() {
        drive(7.0, 6, 2400, (t, viz) -> {
            List<VehicleVisualizer.Symbol> all = viz.symbols();
            for (int a = 0; a < all.size(); a++) {
                for (int b = a + 1; b < all.size(); b++) {
                    VehicleVisualizer.Symbol p = all.get(a);
                    VehicleVisualizer.Symbol q = all.get(b);
                    if (Math.abs(p.x() - q.x()) < 20 && Math.abs(p.y() - q.y()) < 20) {
                        assertFalse(overlap(p, q, 0.9), "tick " + t + ": vehicles collide: " + p + " / " + q);
                    }
                }
            }
        }, sim -> { });
    }

    /**
     * At a green the queue moves off as a start-up wave and keeps rolling: cars do not creep up
     * a car length and stop again (the "inchworm" the three-vehicle symbols used to show).
     */
    @Test
    void queuesDischargeSmoothlyAtAGreen() {
        VehicleVisualizer viz = drive(7.5, 12, 2400, (t, v) -> { }, sim -> { });
        assertTrue(viz.signalDepartures > 2000, "rush-hour traffic should cross the signals: " + viz.signalDepartures);
        assertTrue(viz.stopsOnGreen < viz.signalDepartures * 0.05,
                viz.stopsOnGreen + " stop-and-go stops on green for " + viz.signalDepartures + " departures");
    }

    @Test
    void watchingDoesNotChangeTheSimulation() {
        FlowSimulation watched = new FlowSimulation(cfg, level.corridor(), 6.0, 11);
        FlowSimulation alone = new FlowSimulation(cfg, level.corridor(), 6.0, 11);
        VehicleVisualizer viz = new VehicleVisualizer(watched, new MapGeometry(level.corridor()));
        for (int i = 0; i < 2000; i++) {
            watched.tick();
            viz.update();
            alone.tick();
        }
        assertEquals(alone.totalExited(), watched.totalExited());
        assertEquals(alone.totalInNetwork(), watched.totalInNetwork());
    }
}

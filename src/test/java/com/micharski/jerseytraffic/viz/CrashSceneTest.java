package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.game.GameConfig;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Scene;
import com.micharski.jerseytraffic.viz.VehicleVisualizer.Kind;
import com.micharski.jerseytraffic.viz.VehicleVisualizer.Symbol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The crash scene in the picture: Contract 2's demonstration crash, played as the game plays
 * it. Two cars already on the road collide; police and a tow truck come and go; everyone else
 * goes round, one at a time, and nobody drives through anybody.
 */
class CrashSceneTest {

    private static final double FT = 0.3048 * MapGeometry.WORLD_PER_METER;

    private final Level level = Level.load("level2");
    private final GameConfig config = GameConfig.load();
    private final int site = level.incidentSite();

    /** One run of the scene, with what the picture showed at every tick. */
    private final class Run {
        final GameSession session;
        final FlowSimulation sim;
        final MapGeometry geo = new MapGeometry(level.corridor());
        final VehicleVisualizer viz;
        final Scene scene;
        final long start;
        /** Symbols at each sim tick. */
        final Map<Long, List<Symbol>> frames = new HashMap<>();
        final Map<Long, VehicleVisualizer.SceneProps> props = new HashMap<>();
        /** The first tick with both wrecks on the map, and the first after it with nothing of the scene left. */
        long firstWrecks = -1;
        long over = -1;

        Run(long seed) {
            session = GameSession.start(level, config, seed);
            sim = session.sim();
            viz = new VehicleVisualizer(sim, geo);
            start = sim.now();
            Scene forecast = sim.scene();
            assertNotNull(forecast);
            long end = forecast.clearTick() + config.sim().secondsPerClockHour();   // a clock hour on
            Scene fixed = null;
            while (sim.now() < end) {
                session.tick();
                viz.update();
                long now = sim.now();
                frames.put(now, List.copyOf(viz.symbols()));
                props.put(now, viz.sceneProps());
                if (fixed == null && sim.scene().live()) {
                    fixed = sim.scene();
                    end = fixed.clearTick() + config.sim().secondsPerClockHour();
                }
                if (firstWrecks < 0 && count(now, Kind.WRECK_A, Kind.WRECK_B) == 2) {
                    firstWrecks = now;
                }
                if (firstWrecks >= 0 && over < 0
                        && count(now, Kind.WRECK_A, Kind.WRECK_B, Kind.POLICE, Kind.TOW) == 0) {
                    over = now;
                }
            }
            scene = fixed;
            assertNotNull(scene, "the timetable was fixed");
        }

        int count(long tick, Kind... kinds) {
            int n = 0;
            for (Symbol s : frames.get(tick)) {
                for (Kind k : kinds) {
                    if (s.kind() == k) {
                        n++;
                    }
                }
            }
            return n;
        }

        /** Feet east of the middle of the intersection, measured along the state route. */
        double eastFt(Symbol s) {
            return (s.x() - geo.warpX(geo.nodeX(site), s.y())) / FT;
        }

        boolean inBox(Symbol s) {
            return Math.abs(eastFt(s)) < 36 && Math.abs(s.y()) < 40 * FT;
        }
    }

    private static boolean ordinary(Symbol s) {
        return s.kind() == Kind.CAR_A || s.kind() == Kind.CAR_B || s.kind() == Kind.TRUCK;
    }

    @Test
    void twoCarsAlreadyOnTheRoadCollide() {
        Run r = new Run(level.seed());
        assertTrue(r.firstWrecks >= r.scene.crashTick() && r.firstWrecks <= r.scene.crashTick() + 12,
                "the picture's crash is within seconds of the model's: " + (r.firstWrecks - r.scene.crashTick()));
        List<Symbol> wrecks = new ArrayList<>();
        for (Symbol s : r.frames.get(r.firstWrecks)) {
            if (s.kind().wreck()) {
                wrecks.add(s);
            }
        }
        // Both were ordinary cars a few seconds earlier: one waiting to turn left in the middle
        // of the intersection, the other coming the other way at speed.
        Symbol turner = null;
        Symbol striker = null;
        for (Symbol s : r.frames.get(r.firstWrecks - 4)) {
            for (Symbol w : wrecks) {
                if (s.id() == w.id()) {
                    assertTrue(ordinary(s) && s.kind() != Kind.TRUCK, "wreck " + w.id() + " was a car");
                    if (s.queued()) {
                        turner = s;
                    } else {
                        striker = s;
                    }
                }
            }
        }
        assertNotNull(turner, "the left-turner was on the map, waiting");
        assertNotNull(striker, "the car that hit it was on the map, moving");
        assertTrue(r.inBox(turner), "the left-turner waits in the middle of the intersection");
        assertTrue(Math.abs(turner.y()) < 12 * FT, "in the inside lane: y = " + turner.y() / FT + " ft");
        assertTrue(r.eastFt(striker) > 40 && striker.y() < 0, "the other car comes from the east, westbound");
        assertEquals(180, Math.abs(striker.headingDeg()), 1.0);
        // They come to rest together in the middle, blocking both inside lanes.
        for (Symbol s : r.frames.get(r.firstWrecks + 6)) {
            if (s.kind().wreck()) {
                assertTrue(Math.abs(r.eastFt(s)) < 16 && Math.abs(s.y()) < 14 * FT,
                        "wreck at " + r.eastFt(s) + ", " + s.y() / FT + " ft");
            }
        }
    }

    @Test
    void theSceneIsShownWhateverTheTraffic() {
        // Other seeds, other traffic: a staged crash, a car sent to do the hitting, or as a last
        // resort wrecks put in place. Whichever it is, the wrecks are there in the same green.
        for (long seed = 1; seed <= 6; seed++) {
            Run r = new Run(seed);
            assertTrue(r.firstWrecks >= r.scene.crashTick() - 1, "seed " + seed + ": not before the model's crash");
            assertTrue(r.firstWrecks <= r.scene.crashTick() + config.sim().secondsPerClockHour() / 6,
                    "seed " + seed + ": wrecks " + (r.firstWrecks - r.scene.crashTick()) + " s after the crash");
            assertNoOverlaps(r, "seed " + seed);
        }
    }

    @Test
    void nobodyDrivesThroughAnybody() {
        assertNoOverlaps(new Run(level.seed()), "default seed");
    }

    /** The wrecks touch each other, and the tow truck as it loads them; nothing else may touch. */
    private void assertNoOverlaps(Run r, String what) {
        for (Map.Entry<Long, List<Symbol>> f : r.frames.entrySet()) {
            List<Symbol> all = f.getValue();
            for (int i = 0; i < all.size(); i++) {
                Symbol p = all.get(i);
                if (Math.abs(r.eastFt(p)) > 400) {
                    continue;
                }
                for (int j = 0; j < all.size(); j++) {
                    Symbol q = all.get(j);
                    if (i == j || Math.abs(p.x() - q.x()) > 30 || Math.abs(p.y() - q.y()) > 30) {
                        continue;
                    }
                    boolean wrecks = p.kind().wreck() && q.kind().wreck();
                    boolean loading = (p.kind().wreck() || q.kind().wreck()) && (p.kind() == Kind.TOW || q.kind() == Kind.TOW);
                    assertFalse(!wrecks && !loading && Footprints.overlap(p, q, 0.9),
                            what + ", " + (f.getKey() - r.scene.crashTick()) + " s after the crash: " + p + " and " + q);
                }
            }
        }
    }

    @Test
    void policeArriveAtTenMinutesAndDirectTraffic() {
        Run r = new Run(level.seed());
        Scene sc = r.scene;
        assertEquals(0, r.count(r.firstWrecks + 6, Kind.TOW));
        // The police cars are in sight minutes before they get there: far up the side street, moving.
        for (Symbol s : r.frames.get(r.firstWrecks + 6)) {
            if (s.kind() == Kind.POLICE) {
                assertTrue(Math.abs(s.y()) > 200 * FT && !s.queued(), "police car at y = " + s.y() / FT + " ft");
            }
        }
        assertTrue(r.props.get(sc.policeTick() - 4).officers().isEmpty(), "nobody directs traffic before they arrive");
        long there = sc.policeTick() + 6;
        assertEquals(2, r.count(there, Kind.POLICE), "a police car from each side street");
        VehicleVisualizer.SceneProps props = r.props.get(there);
        assertEquals(site, props.node());
        assertEquals(2, props.officers().size(), "an officer for each direction of the state route");
        assertFalse(props.flares().isEmpty(), "flares round the wrecks");
        // The police cars stop on the side street's legs, clear of the lanes traffic uses to pass.
        for (Symbol s : r.frames.get(there)) {
            if (s.kind() == Kind.POLICE) {
                assertTrue(Math.abs(s.y()) > 40 * FT, "police car at y = " + s.y() / FT + " ft");
                assertTrue(s.queued(), "parked");
            }
        }
        // One officer on each side of the wrecks, out of the passing lanes.
        double a = props.officers().get(0).y();
        double b = props.officers().get(1).y();
        assertTrue(a * b < 0 && Math.abs(a) < 30 * FT && Math.abs(b) < 30 * FT);
    }

    @Test
    void trafficPassesInTheOutsideLanesOneAtATime() {
        Run r = new Run(level.seed());
        Scene sc = r.scene;
        int passed = 0;
        Map<Long, Boolean> seen = new HashMap<>();
        for (long t = r.firstWrecks + 6; t < sc.holdTick(); t++) {
            int eastbound = 0;
            int westbound = 0;
            for (Symbol s : r.frames.get(t)) {
                if (!ordinary(s) || Math.abs(r.eastFt(s)) > 12) {
                    continue;
                }
                double h = Math.abs(s.headingDeg()) % 360;
                boolean along = h < 30 || h > 150 && h < 210 || h > 330;
                if (!along) {
                    continue;                        // the side street, crossing between the wrecks' ends and the kerb
                }
                // Abreast of the wrecks on the state route: only in the outside lane.
                assertTrue(Math.abs(s.y()) > 14 * FT, (t - sc.crashTick()) + " s after the crash a "
                        + s.kind() + " passes at y = " + s.y() / FT + " ft");
                if (s.y() > 0) {
                    eastbound++;
                } else {
                    westbound++;
                }
                if (seen.put(s.id(), true) == null) {
                    passed++;
                }
            }
            assertTrue(eastbound <= 1 && westbound <= 1, "one at a time each way");
        }
        assertTrue(passed >= 8, "traffic does get past: " + passed + " vehicles");
    }

    @Test
    void everyoneIsHeldWhileTheTowTruckLoadsThenItTakesTheWrecksAway() {
        Run r = new Run(level.seed());
        Scene sc = r.scene;
        assertEquals(1, r.count(sc.towTick() + 1, Kind.TOW), "the tow truck is there at 30 minutes");
        for (long t = sc.towTick(); t <= sc.loadedTick(); t++) {
            for (Symbol s : r.frames.get(t)) {
                assertFalse(ordinary(s) && r.inBox(s), "a " + s.kind() + " is in the intersection "
                        + (t - sc.towTick()) + " s into the tow");
            }
        }
        // Loaded: the wrecks ride away with the truck, and the middle of the intersection is free.
        long gone = sc.clearTick() + 2;
        for (Symbol s : r.frames.get(gone)) {
            if (s.kind().wreck()) {
                assertTrue(Math.abs(r.eastFt(s)) > 20 || Math.abs(s.y()) > 16 * FT,
                        "a wreck is still in the middle at " + r.eastFt(s) + ", " + s.y() / FT + " ft");
            }
        }
        assertTrue(r.props.get(gone) == null || r.props.get(gone).flares().isEmpty(), "the flares are picked up");
        assertTrue(r.over > sc.clearTick(), "police and tow truck drive off the map: " + r.over);
        long end = r.over + 5;
        assertEquals(0, r.count(end, Kind.POLICE, Kind.TOW, Kind.WRECK_A, Kind.WRECK_B), "and stay gone");
        assertNull(r.props.get(end));
    }

    @Test
    void trafficBacksUpAndThenGetsGoingAgain() {
        Run r = new Run(level.seed());
        Scene sc = r.scene;
        int before = stoppedOnRoute(r, sc.crashTick() - 2);
        int held = stoppedOnRoute(r, sc.loadedTick());
        assertTrue(held >= before + 20, "the state route backs up: " + before + " stopped before, " + held + " at the end");
        double model = r.sim.approach(site, Direction.EB).queue() + r.sim.approach(site, Direction.WB).queue();
        assertTrue(model < held, "and the queue is going down an hour later: " + model + " in the model");
        // Left turns come back once the scene is cleared.
        assertTrue(r.sim.movementShare(site, Direction.EB, com.micharski.jerseytraffic.sim.Movement.LEFT) > 0);
    }

    private int stoppedOnRoute(Run r, long tick) {
        int n = 0;
        for (Symbol s : r.frames.get(tick)) {
            if (ordinary(s) && s.queued() && Math.abs(s.y()) < 24 * FT && Math.abs(r.eastFt(s)) < 1500) {
                n++;
            }
        }
        return n;
    }
}

package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.RightHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SimConfig;
import com.micharski.jerseytraffic.sim.Turn;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cars on a route the player can rebuild (Contract 3's Route 58): turn bays in the painted
 * median, signal heads per movement, slip lanes, and lanes that change under traffic.
 */
class DesignVizTest {

    private static final int FERRY = 1;
    private static final int MILL = 2;
    private static final int DEPOT = 3;

    private final Level level = Level.load("level3");
    private final SimConfig cfg = SimConfig.load();

    /** Ferry Rd with left-turn bays, doghouse heads and a leading left-turn stage. */
    private static IntersectionDesign ferryLefts(IntersectionDesign d) {
        IntersectionDesign bays = d
                .with(Direction.EB, d.eb().withLeftBay(60).withLeftHead(LeftHead.DOGHOUSE))
                .with(Direction.WB, d.wb().withLeftBay(60).withLeftHead(LeftHead.DOGHOUSE));
        int lefts = Turn.LEFT.bit(Direction.EB) | Turn.LEFT.bit(Direction.WB);
        return bays.withStages(List.of(new Stage(lefts, 1), new Stage(0x3F, 3), new Stage(0xFC0, 1)));
    }

    /** Everything at once: the answer to the contract, plus a right-turn bay with an arrow. */
    private void rebuildEverything(FlowSimulation sim) {
        for (int i = 0; i < sim.size(); i++) {
            sim.setPlan(i, new SignalPlan(60, 0.62, i % 2 == 0 ? 0 : 30));
        }
        IntersectionDesign mill = sim.design(MILL);
        sim.setDesign(MILL, mill.with(Direction.EB, mill.eb().withLanes(2)).with(Direction.WB, mill.wb().withLanes(2)));
        sim.setDesign(FERRY, ferryLefts(sim.design(FERRY)));
        IntersectionDesign depot = sim.design(DEPOT);
        sim.setDesign(DEPOT, depot.with(Direction.NB, depot.nb().withSlip(true))
                .with(Direction.EB, depot.eb().withSlip(true)));
        // Harbor Blvd: westbound runs on its own first, its left turn protected; the cross street
        // is split, and the eastbound right-turn bay's arrow also runs with the northbound stage.
        IntersectionDesign harbor = sim.design(4);
        harbor = harbor.with(Direction.EB, harbor.eb().withRightBay(50).withRightHead(RightHead.ARROW))
                .with(Direction.WB, harbor.wb().withLeftBay(40).withLeftHead(LeftHead.PROTECTED));
        int wb = Turn.LEFT.bit(Direction.WB) | Turn.THROUGH.bit(Direction.WB) | Turn.RIGHT.bit(Direction.WB);
        int through = Turn.THROUGH.bit(Direction.EB) | Turn.THROUGH.bit(Direction.WB);
        int nb = Turn.LEFT.bit(Direction.NB) | Turn.THROUGH.bit(Direction.NB);
        int sb = Turn.LEFT.bit(Direction.SB) | Turn.THROUGH.bit(Direction.SB);
        // Four stages need a longer cycle than the rest of the road runs.
        sim.setPlan(4, new SignalPlan(90, 0.6, 0));
        sim.setDesign(4, harbor.withStages(List.of(new Stage(wb, 1), new Stage(through, 3),
                new Stage(nb | Turn.RIGHT.bit(Direction.EB), 1), new Stage(sb, 1))));
    }

    private VehicleVisualizer drive(double startHour, long seed, int ticks, Consumer<FlowSimulation> setup,
                                    java.util.function.BiConsumer<Integer, VehicleVisualizer> each) {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), startHour, seed);
        setup.accept(sim);
        sim.run(600);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 0; t < ticks; t++) {
            sim.tick();
            viz.update();
            each.accept(t, viz);
        }
        return viz;
    }

    private static void assertNoCollision(int t, VehicleVisualizer viz) {
        List<VehicleVisualizer.Symbol> all = viz.symbols();
        for (int a = 0; a < all.size(); a++) {
            for (int b = a + 1; b < all.size(); b++) {
                VehicleVisualizer.Symbol p = all.get(a);
                VehicleVisualizer.Symbol q = all.get(b);
                if (Math.abs(p.x() - q.x()) < 20 && Math.abs(p.y() - q.y()) < 20) {
                    assertFalse(Footprints.overlap(p, q, 0.9), "tick " + t + ": vehicles collide: " + p + " / " + q
                            + "\n  " + viz.describe(p.id()) + "\n  " + viz.describe(q.id()));
                }
            }
        }
    }

    @Test
    void thePaintedMedianIsALaneWideAndABayIsCutIntoIt() {
        MapGeometry geo = new MapGeometry(level.corridor());
        assertTrue(geo.flush());
        assertEquals(MapGeometry.LANE, geo.median(), 1e-9);
        assertEquals(0.0, geo.mainLaneOffset(-1), 1e-9, "a left-turn bay sits on the centre line");
        assertEquals(MapGeometry.LANE, geo.mainLaneOffset(0), 1e-9);
    }

    @Test
    void carsNeverCollideOnTheRoadAsBuilt() {
        drive(7.0, 6, 2400, sim -> { }, DesignVizTest::assertNoCollision);
    }

    @Test
    void carsNeverCollideOnTheRebuiltRoad() {
        drive(7.0, 8, 3000, this::rebuildEverything, DesignVizTest::assertNoCollision);
    }

    @Test
    void carsNeverCollideInTheEveningRushEither() {
        drive(16.5, 3, 2400, this::rebuildEverything, DesignVizTest::assertNoCollision);
    }

    @Test
    void leftTurnersUseTheBayAndRightTurnersTheSlipLane() {
        MapGeometry geo = new MapGeometry(level.corridor());
        double ferryX = geo.nodeX(FERRY);
        double depotX = geo.nodeX(DEPOT);
        int[] inBay = new int[1];
        int[] onSlip = new int[1];
        VehicleVisualizer viz = drive(7.0, 5, 2400, this::rebuildEverything, (t, v) -> {
            for (VehicleVisualizer.Symbol s : v.symbols()) {
                // In the median, short of the stop line, on the Ferry Rd approaches.
                double fromFerry = Math.abs(s.x() - ferryX);
                if (Math.abs(s.y()) < 1.0 && fromFerry > geo.boxHalfX(FERRY) + 4 && fromFerry < geo.boxHalfX(FERRY) + 80) {
                    inBay[0]++;
                }
                // Round the south-east corner of Depot Rd, outside the kerb lines of both roads.
                double dx = s.x() - depotX;
                if (dx > geo.crossHalf(DEPOT) + 6 && dx < 70 && s.y() > geo.mainHalfWidth(2) + 4 && s.y() < 70) {
                    double h = ((s.headingDeg() % 360) + 360) % 360;
                    if (h > 280 && h < 350) {
                        onSlip[0]++;
                    }
                }
            }
        });
        assertTrue(inBay[0] > 200, "cars wait in the left-turn bays: " + inBay[0]);
        assertTrue(onSlip[0] > 100, "cars drive round the slip lane: " + onSlip[0]);
        assertTrue(viz.signalDepartures > 1500, "and traffic keeps crossing the signals: " + viz.signalDepartures);
    }

    @Test
    void symbolsOnlyDisappearAtTheEdgeOfTheMapThroughARebuild() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.5, 21);
        MapGeometry geo = new MapGeometry(level.corridor());
        VehicleVisualizer viz = new VehicleVisualizer(sim, geo);
        int n = geo.size();
        double west = geo.nodeX(0) - geo.boxHalfX(0) - geo.entryStub();
        double east = geo.nodeX(n - 1) + geo.boxHalfX(n - 1) + geo.entryStub();
        double edgeY = geo.mainHalfWidth(2) + geo.crossLeg();
        double oneTick = level.corridor().freeSpeedMps() * MapGeometry.WORLD_PER_METER + 1;
        Map<Long, VehicleVisualizer.Symbol> previous = new HashMap<>();
        int disappeared = 0;
        for (int t = 0; t < 3600; t++) {
            if (t == 900) {
                rebuildEverything(sim);
            }
            if (t == 2400) {
                // And back again: bays and slip lanes taken out from under the cars.
                for (int i = 0; i < n; i++) {
                    sim.setDesign(i, level.corridor().intersections().get(i).design());
                }
            }
            sim.tick();
            viz.update();
            Map<Long, VehicleVisualizer.Symbol> current = new HashMap<>();
            for (VehicleVisualizer.Symbol s : viz.symbols()) {
                assertTrue(current.put(s.id(), s) == null, "two symbols share id " + s.id());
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
    }

    /** The answer to the contract: signals in step, two lanes at Mill Lane, left-turn lanes at Ferry Rd, a slip lane at Depot Rd. */
    private void solve(FlowSimulation sim) {
        for (int i = 0; i < sim.size(); i++) {
            sim.setPlan(i, new SignalPlan(60, 0.62, i % 2 == 0 ? 0 : 30));
        }
        IntersectionDesign mill = sim.design(MILL);
        sim.setDesign(MILL, mill.with(Direction.EB, mill.eb().withLanes(2)).with(Direction.WB, mill.wb().withLanes(2)));
        sim.setDesign(FERRY, ferryLefts(sim.design(FERRY)));
        IntersectionDesign depot = sim.design(DEPOT);
        sim.setDesign(DEPOT, depot.with(Direction.NB, depot.nb().withSlip(true)));
    }

    /**
     * The number of cars drawn stays close to the number in the model, through both rush hours.
     * A jammed road gets more slack: its queues are long and the picture clears them a little later.
     */
    private void assertPictureTracksTheModel(String what, FlowSimulation sim, double slack) {
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 1; t <= 3000; t++) {
            sim.tick();
            viz.update();
            if (t % 600 == 0) {
                double hidden = viz.overflows().stream().mapToDouble(VehicleVisualizer.Overflow::hiddenVehicles).sum();
                double drawn = viz.symbols().size() * VehicleVisualizer.VEHICLES_PER_SYMBOL + hidden;
                double model = sim.totalInNetwork();
                assertTrue(drawn > model * 0.85 && drawn < model * slack + 60,
                        what + ", tick " + t + ": " + drawn + " vehicles drawn, " + model + " in the model\n" + viz.census());
            }
        }
    }

    @Test
    void symbolCountTracksTheModelOnTheRoadAsBuilt() {
        assertPictureTracksTheModel("as built", new FlowSimulation(cfg, level.corridor(), 6.5, 4), 1.5);
    }

    @Test
    void symbolCountTracksTheModelWithTheSignalsInStep() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.5, 4);
        for (int i = 0; i < sim.size(); i++) {
            sim.setPlan(i, new SignalPlan(60, 0.62, i % 2 == 0 ? 0 : 30));
        }
        assertPictureTracksTheModel("signals in step", sim, 1.5);
    }

    @Test
    void symbolCountTracksTheModelOnTheRebuiltRoad() {
        FlowSimulation sim = new FlowSimulation(cfg, level.corridor(), 6.5, 4);
        solve(sim);
        assertPictureTracksTheModel("rebuilt", sim, 1.25);
    }

    @Test
    void queuesStillDischargeSmoothly() {
        VehicleVisualizer viz = drive(7.5, 12, 2400, this::rebuildEverything, (t, v) -> { });
        assertTrue(viz.signalDepartures > 2000, "rush-hour traffic should cross the signals: " + viz.signalDepartures);
        assertTrue(viz.stopsOnGreen < viz.signalDepartures * 0.08,
                viz.stopsOnGreen + " stop-and-go stops on green for " + viz.signalDepartures + " departures");
    }

    @Test
    void watchingDoesNotChangeTheSimulation() {
        FlowSimulation watched = new FlowSimulation(cfg, level.corridor(), 6.0, 11);
        FlowSimulation alone = new FlowSimulation(cfg, level.corridor(), 6.0, 11);
        rebuildEverything(watched);
        rebuildEverything(alone);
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

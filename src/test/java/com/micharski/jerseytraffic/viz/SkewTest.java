package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SimConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The warp that draws a skewed crossing (Contract 2's Hollow Brook Rd). */
class SkewTest {

    private final Level level = Level.load("level2");
    private final MapGeometry geo = new MapGeometry(level.corridor());
    private final int site = level.crashSite();

    @Test
    void squareCrossingsAreDrawnAsWorkedOut() {
        MapGeometry square = new MapGeometry(Level.load("level1").corridor());
        assertFalse(square.hasSkew());
        double[] p = square.warp(1234.5, -87.25);
        assertEquals(1234.5, p[0], 0.0);
        assertEquals(-87.25, p[1], 0.0);
    }

    @Test
    void theCrossStreetLeansByItsSkew() {
        assertEquals(40.0, geo.skewDeg(site), 0.0);
        double x = geo.nodeX(site);
        double[] north = geo.warp(x, -60);
        double[] south = geo.warp(x, 60);
        double fromVertical = Math.toDegrees(Math.atan2(Math.abs(north[0] - south[0]), Math.abs(north[1] - south[1])));
        assertEquals(40.0, fromVertical, 1e-9, "the streets meet at 50 degrees");
    }

    @Test
    void theLeaningStreetKeepsItsTrueWidth() {
        double x = geo.nodeX(site);
        double lean = Math.toRadians(40);
        // Distance between the warped centre line and the warped line one lane over, measured
        // square to the leaning street.
        double[] a = geo.warp(x, 30);
        double[] b = geo.warp(x + MapGeometry.LANE, 30);
        double square = Math.abs(b[0] - a[0]) * Math.cos(lean);
        assertEquals(MapGeometry.LANE, square, 1e-9, "a 12 ft lane stays 12 ft wide");
    }

    @Test
    void farFromTheCrossingTheDrawingOnlyShifts() {
        double far = geo.nodeX(site) + MapGeometry.WARP_REACH + 50;
        double[] up = geo.warp(far, -200);
        double[] down = geo.warp(far, 200);
        assertEquals(up[0], down[0], 1e-9, "no lean beyond the warp's reach");
        double[] next = geo.warp(far + 100, 0);
        assertEquals(100.0, next[0] - geo.warp(far, 0)[0], 1e-9, "no stretch beyond it either");
        assertTrue(geo.drawX(site + 1) > geo.nodeX(site + 1), "the drawing beyond is moved east as a whole");
    }

    @Test
    void theDrawingNeverFoldsBackAlongTheRoute() {
        double x0 = geo.nodeX(site) - MapGeometry.WARP_REACH - 10;
        double x1 = geo.nodeX(site) + MapGeometry.WARP_REACH + 10;
        for (double y = -220; y <= 220; y += 10) {
            double last = geo.warpX(x0, y);
            for (double x = x0 + 1; x <= x1; x += 1) {
                double now = geo.warpX(x, y);
                assertTrue(now > last, "folds at x=" + x + ", y=" + y);
                last = now;
            }
        }
    }

    @Test
    void carsOnTheCrossStreetHeadAlongIt() {
        FlowSimulation sim = new FlowSimulation(SimConfig.load(), level.corridor(), 7.0, 5);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 0; t < 900; t++) {
            sim.tick();
            viz.update();
        }
        double cx = viz.geometry().drawX(site);
        int checked = 0;
        for (VehicleVisualizer.Symbol s : viz.symbols()) {
            // Well up the north leg, which leans east as it goes north.
            if (s.y() < -60 && s.y() > -400 && Math.abs(s.x() - (cx - s.y() * Math.tan(Math.toRadians(40)))) < 30) {
                double h = ((s.headingDeg() % 360) + 360) % 360;
                double along = Math.min(Math.abs(h - 130), Math.abs(h - 310));
                assertTrue(along < 3, "a car on the leaning leg heads along it: " + s);
                checked++;
            }
        }
        assertTrue(checked > 0, "some cars are on the north leg");
    }

    @Test
    void carsNeverCollideAtTheSkewedCrossing() {
        FlowSimulation sim = new FlowSimulation(SimConfig.load(), level.corridor(), 7.0, 9);
        VehicleVisualizer viz = new VehicleVisualizer(sim, new MapGeometry(level.corridor()));
        for (int t = 0; t < 2400; t++) {
            sim.tick();
            viz.update();
            List<VehicleVisualizer.Symbol> all = viz.symbols();
            for (int a = 0; a < all.size(); a++) {
                for (int b = a + 1; b < all.size(); b++) {
                    VehicleVisualizer.Symbol p = all.get(a);
                    VehicleVisualizer.Symbol q = all.get(b);
                    if (Math.abs(p.x() - q.x()) < 20 && Math.abs(p.y() - q.y()) < 20) {
                        assertFalse(Footprints.overlap(p, q, 0.9), "tick " + t + ": vehicles collide: " + p + " / " + q);
                    }
                }
            }
        }
    }
}

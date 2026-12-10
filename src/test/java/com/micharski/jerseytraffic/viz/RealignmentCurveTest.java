package com.micharski.jerseytraffic.viz;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.micharski.jerseytraffic.game.Level;
import org.junit.jupiter.api.Test;

/**
 * Squaring Contract 2's skewed crossing does not straighten the whole cross street: its far ends
 * stay where they were and each leg curves in to meet the route at a right angle.
 */
class RealignmentCurveTest {

    private final Level level = Level.load("level2");
    private final int site = level.crashSite();
    private final MapGeometry skewed = new MapGeometry(level.corridor());
    private final MapGeometry squared = new MapGeometry(level.corridor());

    RealignmentCurveTest() {
        squared.setSkew(site, 0);
    }

    /** Degrees off the vertical of the cross street's centre line where it is {@code y} from the route. */
    private static double leanAt(MapGeometry geo, int i, double y) {
        double x = geo.nodeX(i);
        double[] a = geo.warp(x, y - 0.5);
        double[] b = geo.warp(x, y + 0.5);
        return Math.toDegrees(Math.atan2(Math.abs(b[0] - a[0]), Math.abs(b[1] - a[1])));
    }

    @Test
    void theStreetIsBuiltSkewedAndRealignmentCurvesIt() {
        assertEquals(40.0, skewed.skewDeg(site), 0.0);
        assertFalse(skewed.realigned(site));
        assertEquals(0.0, squared.skewDeg(site), 0.0);
        assertTrue(squared.realigned(site), "squaring a street that was built skewed curves it");
    }

    @Test
    void theFarEndsOfTheStreetStayWhereTheyWere() {
        double x = skewed.nodeX(site);
        double end = skewed.boxHalfY(2) + skewed.crossLeg();
        assertTrue(end >= MapGeometry.CURVE_END, "the legs are long enough for the whole curve");
        for (double y : new double[] {-end, end, -MapGeometry.CURVE_END, MapGeometry.CURVE_END}) {
            double[] was = skewed.warp(x, y);
            double[] now = squared.warp(x, y);
            assertEquals(was[0], now[0], 1e-6, "the street is back on its old line " + y + " from the route");
            assertEquals(was[1], now[1], 1e-6);
            assertEquals(40.0, leanAt(squared, site, y), 0.05, "and runs at its old angle there");
        }
    }

    @Test
    void theStreetMeetsTheRouteSquare() {
        double x = squared.nodeX(site);
        for (double y : new double[] {-MapGeometry.CURVE_START, -10, 0, 10, MapGeometry.CURVE_START}) {
            // The half-unit either side that leanAt measures over just touches the start of the curve.
            assertEquals(0.0, leanAt(squared, site, y), 1e-3, "square through the intersection, " + y + " out");
            assertEquals(x, squared.warp(x, y)[0] - (squared.drawX(site) - x), 1e-6, "and on the crossing's own line");
        }
    }

    @Test
    void theCurveBendsOneWayAndNeverLeansMoreThanTheOldStreet() {
        double last = 0;
        for (double y = MapGeometry.CURVE_START; y <= MapGeometry.CURVE_END; y += 5) {
            double lean = leanAt(squared, site, y);
            assertTrue(lean <= 40.0 * 1.9, "no hairpin: " + lean + " degrees at " + y);
            last = Math.max(last, lean);
        }
        assertTrue(last >= 40.0, "the leg has to swing past its old angle to get back to its old line");
        // Both legs curve, mirror images of each other through the crossing.
        double x = squared.nodeX(site);
        double centre = squared.warp(x, 0)[0];
        for (double y = 20; y <= MapGeometry.CURVE_END; y += 20) {
            assertEquals(squared.warp(x, y)[0] - centre, centre - squared.warp(x, -y)[0], 1e-6);
        }
    }

    @Test
    void theCurvedStreetKeepsItsWidth() {
        double x = squared.nodeX(site);
        for (double y : new double[] {0, 60, 120, 200, 300}) {
            double lean = Math.toRadians(leanAt(squared, site, y));
            double[] a = squared.warp(x, y);
            double[] b = squared.warp(x + MapGeometry.LANE, y);
            assertEquals(MapGeometry.LANE, Math.abs(b[0] - a[0]) * Math.cos(lean), 0.02,
                    "a 12 ft lane stays 12 ft wide " + y + " from the route");
        }
    }
}

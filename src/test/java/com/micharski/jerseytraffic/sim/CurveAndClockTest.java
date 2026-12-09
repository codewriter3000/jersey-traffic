package com.micharski.jerseytraffic.sim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CurveAndClockTest {

    @Test
    void curveInterpolatesBetweenPoints() {
        Curve c = Curve.parse(List.of("6:0", "8:1", "10:0"));
        assertEquals(0.0, c.at(6), 1e-12);
        assertEquals(0.5, c.at(7), 1e-12);
        assertEquals(1.0, c.at(8), 1e-12);
        assertEquals(0.25, c.at(9.5), 1e-12);
    }

    @Test
    void curveWrapsAcrossMidnight() {
        Curve c = Curve.parse(List.of("2:1", "22:3"));
        // From 22:00 (3) to 02:00 next day (1) is four hours.
        assertEquals(2.0, c.at(0), 1e-12);
        assertEquals(2.5, c.at(23), 1e-12);
        assertEquals(1.5, c.at(1), 1e-12);
        assertEquals(c.at(1), c.at(25), 1e-12);
    }

    @Test
    void curveRejectsUnorderedOrMalformedPoints() {
        assertThrows(IllegalArgumentException.class, () -> Curve.parse(List.of("8:1", "6:0")));
        assertThrows(IllegalArgumentException.class, () -> Curve.parse(List.of("8")));
        assertThrows(IllegalArgumentException.class, () -> Curve.parse(List.of("25:1")));
    }

    @Test
    void clockMapsTicksOntoTheCompressedDay() {
        SimClock clock = new SimClock(180, 5.0);
        assertEquals("MON", clock.dayName(0));
        assertEquals("05:00", clock.timeLabel(0));
        assertEquals("05:30", clock.timeLabel(90));
        assertEquals("06:00", clock.timeLabel(180));
        assertEquals(0, clock.dayIndex(180 * 18));
        assertEquals("23:59", clock.timeLabel(180 * 19 - 3));
        assertEquals(1, clock.dayIndex(180 * 19));
        assertEquals("TUE", clock.dayName(180 * 19));
        assertEquals("00:00", clock.timeLabel(180 * 19));
        assertEquals("FRI", clock.dayName(clock.ticksForClockHours(112)));
        assertEquals("21:00", clock.timeLabel(clock.ticksForClockHours(112)));
        assertEquals(17.5, clock.hourOfDay(180 * 12 + 90), 1e-9);
    }

    @Test
    void rngIsReproducibleAndStreamsAreIndependent() {
        Rng a = new Rng(99);
        Rng b = new Rng(99);
        for (int i = 0; i < 100; i++) {
            assertEquals(a.nextDouble(), b.nextDouble(), 0.0);
        }
        assertNotEquals(Rng.stream(1, "demand").nextLong(), Rng.stream(1, "risk").nextLong());
        assertEquals(Rng.stream(1, "risk").nextLong(), Rng.stream(1, "risk").nextLong());

        Rng r = new Rng(5);
        double sum = 0;
        double sumSq = 0;
        int n = 20000;
        for (int i = 0; i < n; i++) {
            double u = r.nextDouble();
            assertEquals(true, u >= 0 && u < 1);
            double g = r.nextGaussian();
            sum += g;
            sumSq += g * g;
        }
        assertEquals(0.0, sum / n, 0.03);
        assertEquals(1.0, sumSq / n, 0.05);
    }
}

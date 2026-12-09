package com.micharski.jerseytraffic.game;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastForwardTest {

    private static final double ONE_X = PlaySpeed.TICKS_PER_SECOND_AT_1X;
    /** 24 clock hours at 180 ticks a clock hour. */
    private static final long DAY = 24 * 180;

    @Test
    void landsOnTheDayInFiveSecondsAtOneX() {
        FastForward ff = new FastForward(DAY, ONE_X, ONE_X, FastForward.SECONDS);
        assertEquals(5.0, ff.seconds(), 1e-12);
        assertEquals(0, ff.position(0), 1e-9);
        assertEquals(DAY, ff.position(5.0), 1e-6);
        assertEquals(ONE_X, ff.rate(0), 1e-9);
        assertEquals(ONE_X, ff.rate(5.0), 1e-9);
        // Peak half way: 6 + (4320 / 5 - 6) * 30 / 16.
        assertEquals(6 + 858 * 30.0 / 16, ff.rate(2.5), 1e-6);
        assertEquals(ff.rate(2.5), ff.peakRate(), 1e-6);
        assertEquals(DAY / 2.0, ff.position(2.5), 1e-6);
    }

    @Test
    void speedsUpAndSlowsDownSmoothlyWithNoJoltAtEitherEnd() {
        FastForward ff = new FastForward(DAY, 0, ONE_X, FastForward.SECONDS);
        double h = 1e-4;
        // Zero acceleration as it leaves and as it lands.
        assertEquals(0, (ff.rate(h) - ff.rate(0)) / h, 1.0);
        assertEquals(0, (ff.rate(5.0) - ff.rate(5.0 - h)) / h, 1.0);
        double last = -1;
        double lastRate = -1;
        boolean falling = false;
        for (int k = 0; k <= 1000; k++) {
            double t = 5.0 * k / 1000;
            double p = ff.position(t);
            double r = ff.rate(t);
            assertTrue(p >= last, "never goes backwards");
            if (r < lastRate - 1e-9) {
                falling = true;
            } else {
                assertTrue(!falling || r <= lastRate + 1e-9, "one rise, then one fall");
            }
            // Position is the integral of rate.
            if (k > 0 && k < 1000) {
                double d = (ff.position(t + h) - ff.position(t - h)) / (2 * h);
                assertEquals(r, d, 1e-3 * Math.max(1, r));
            }
            last = p;
            lastRate = r;
        }
    }

    @Test
    void advanceHandsOutEveryTickExactlyOnceHoweverUnevenTheFrames() {
        FastForward ff = new FastForward(DAY, 2 * ONE_X, ONE_X, FastForward.SECONDS);
        long total = 0;
        double[] frames = {0.016, 0.25, 0.001, 0.033, 0.1, 0.016};
        int k = 0;
        while (!ff.finished()) {
            total += ff.advance(frames[k++ % frames.length]);
            assertTrue(ff.fraction() >= 0 && ff.fraction() < 1);
        }
        assertEquals(DAY, total);
        assertTrue(ff.elapsed() >= 5.0 && ff.elapsed() < 5.3, "lands at 5 s (" + ff.elapsed() + ")");
        assertEquals(0, ff.advance(1.0));
    }

    @Test
    void aShortRunToTheEndOfTheContractStillTakesFiveSeconds() {
        long nineHours = 9 * 180;
        FastForward ff = new FastForward(nineHours, ONE_X, ONE_X, FastForward.SECONDS);
        assertEquals(5.0, ff.seconds(), 1e-12);
        assertEquals(nineHours, ff.position(5.0), 1e-6);
        assertTrue(ff.peakRate() < new FastForward(DAY, ONE_X, ONE_X, 5).peakRate());
    }

    @Test
    void lessThanPlainPlayWouldCoverIsNotSlowedDown() {
        // 12 ticks left at 1x is 2 s of ordinary play: no bump, and no dip below 1x.
        FastForward ff = new FastForward(12, ONE_X, ONE_X, FastForward.SECONDS);
        assertEquals(2.0, ff.seconds(), 1e-12);
        for (int k = 0; k <= 100; k++) {
            assertEquals(ONE_X, ff.rate(2.0 * k / 100), 1e-9);
        }
        assertEquals(12, ff.position(2.0), 1e-9);
    }
}

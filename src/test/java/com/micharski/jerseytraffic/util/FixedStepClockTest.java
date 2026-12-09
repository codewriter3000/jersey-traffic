package com.micharski.jerseytraffic.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FixedStepClockTest {

    @Test
    void stepsDependOnElapsedTimeNotOnHowItIsSliced() {
        FixedStepClock smooth = new FixedStepClock(10, 1000);
        FixedStepClock choppy = new FixedStepClock(10, 1000);
        int a = 0;
        for (int i = 0; i < 600; i++) {
            a += smooth.advance(1.0 / 60.0, 1.0);          // 60 fps for 10 s
        }
        int b = 0;
        for (int i = 0; i < 40; i++) {
            b += choppy.advance(0.25, 1.0);                // 4 fps for 10 s
        }
        assertEquals(100, a);
        assertEquals(100, b);
        assertEquals(100, smooth.totalSteps());
    }

    @Test
    void rateScalesStepsAndZeroRatePauses() {
        FixedStepClock clock = new FixedStepClock(12, 1000);
        assertEquals(12, clock.advance(1.0, 1.0));
        assertEquals(24, clock.advance(1.0, 2.0));
        assertEquals(48, clock.advance(1.0, 4.0));
        assertEquals(0, clock.advance(5.0, 0.0));
        assertEquals(84, clock.totalSteps());
    }

    @Test
    void fractionsCarryOverBetweenCalls() {
        FixedStepClock clock = new FixedStepClock(10, 1000);
        assertEquals(0, clock.advance(0.06, 1.0));
        assertEquals(1, clock.advance(0.06, 1.0));
        assertEquals(0, clock.advance(0.06, 1.0));
        assertEquals(1, clock.advance(0.06, 1.0));
    }

    @Test
    void aLongStallIsCappedInsteadOfCausingACatchUpSpiral() {
        FixedStepClock clock = new FixedStepClock(10, 5);
        assertEquals(5, clock.advance(60.0, 1.0));
        assertEquals(1, clock.advance(0.1, 1.0));
    }

    @Test
    void rejectsNonsenseRates() {
        assertThrows(IllegalArgumentException.class, () -> new FixedStepClock(0, 10));
        assertThrows(IllegalArgumentException.class, () -> new FixedStepClock(10, 0));
    }
}

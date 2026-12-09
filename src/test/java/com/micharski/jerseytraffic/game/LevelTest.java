package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;
import com.micharski.jerseytraffic.sim.SimConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LevelTest {

    private final Level level = Level.load("level1");

    @Test
    void levelOneIsAMainRoadWithThreeToFiveConsecutiveSignals() {
        int n = level.intersectionCount();
        assertTrue(n >= 3 && n <= 5, "Level 1 must have 3-5 intersections, has " + n);
        assertEquals(n - 1, level.corridor().segmentLengthsM().length);
        SimConfig cfg = SimConfig.load();
        for (IntersectionSpec i : level.corridor().intersections()) {
            assertTrue(i.defaultPlan().isValid(cfg), i.name());
            assertTrue(i.mainLanes() >= 2, "the state route is multi-lane");
        }
    }

    @Test
    void everyIntersectionBelongsToADistrictWithDemographics() {
        assertEquals(2, level.districts().size());
        for (int i = 0; i < level.intersectionCount(); i++) {
            District d = level.districtOf(i);
            assertNotNull(d);
            assertTrue(d.demographics().medianIncome() > 0);
            assertFalse(level.intersectionTitle(i).isBlank());
        }
        assertEquals("marlow", level.districtOf(1).id(), "the worst intersection sits in the less affluent borough");
        assertEquals("gifflin", level.districtOf(3).id());
    }

    @Test
    void offersRetimingAndRoundaboutsAndRunsMondayToFriday() {
        assertTrue(level.offeredMeasures().contains(MeasureType.SIGNAL_RETIMING));
        assertTrue(level.offeredMeasures().contains(MeasureType.ROUNDABOUT));
        assertEquals(5.0, level.startHour(), 0.0);
        assertEquals(112.0, level.durationClockHours(), 0.0);
        assertTrue(level.briefing().size() >= 3);
        assertTrue(level.budget() > RiskRules.load().rule(MeasureType.ROUNDABOUT).cost());
    }

    @Test
    void aSessionFitsInTwentyToThirtyMinutesAtTwoX() {
        // 1x was halved on request (DECISIONS.md item 13): the brief's 20-30 minutes now holds at 2x.
        SimConfig cfg = SimConfig.load();
        double ticks = level.durationClockHours() * cfg.secondsPerClockHour();
        double minutesAtTwoX = ticks / (PlaySpeed.TICKS_PER_SECOND_AT_1X * PlaySpeed.X2.multiplier()) / 60.0;
        assertTrue(minutesAtTwoX >= 20 && minutesAtTwoX <= 30, "2x session length was " + minutesAtTwoX + " min");
    }
}

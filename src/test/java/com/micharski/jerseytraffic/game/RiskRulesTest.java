package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.RiskRules.Assessment;
import com.micharski.jerseytraffic.game.RiskRules.Availability;
import com.micharski.jerseytraffic.game.RiskRules.Outcome;
import com.micharski.jerseytraffic.sim.Rng;
import com.micharski.jerseytraffic.util.Props;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiskRulesTest {

    private final RiskRules rules = RiskRules.load();
    private final Level level = Level.load("level1");
    private final District marlow = level.districts().get(0);
    private final District gifflin = level.districts().get(1);

    private static District district(double income, double homeownership, double carOwnership) {
        return new District("x", "X", "", 1000, new Demographics(income, homeownership, carOwnership));
    }

    @Test
    void levelOneHasALessAffluentAndAnAffluentDistrict() {
        assertEquals("marlow", marlow.id());
        assertEquals("gifflin", gifflin.id());
        assertTrue(marlow.demographics().medianIncome() < gifflin.demographics().medianIncome());
        assertTrue(marlow.demographics().homeownership() < gifflin.demographics().homeownership());
        assertTrue(marlow.demographics().carOwnership() < gifflin.demographics().carOwnership());
    }

    @Test
    void roundaboutIsAvailableInTheAffluentDistrictAndRiskyInTheOther() {
        Assessment rich = rules.assess(MeasureType.ROUNDABOUT, gifflin);
        Assessment poor = rules.assess(MeasureType.ROUNDABOUT, marlow);
        assertEquals(Availability.AVAILABLE, rich.availability());
        assertEquals(0.0, rich.overrunChance(), 0.0);
        assertEquals(0.0, rich.pushbackChance(), 0.0);
        assertTrue(rich.fitPoints() > 0, "a good fit should earn demographic points");

        assertEquals(Availability.RISKY, poor.availability());
        assertTrue(poor.overrunChance() > 0.3, "cost overrun should be a real risk");
        assertTrue(poor.pushbackChance() > 0.3, "pushback should be a real risk");
        assertTrue(poor.fitPoints() < 0, "a poor fit should cost demographic points");
    }

    @Test
    void bikeLanesFollowTheSamePatternEvenThoughLevelOneDoesNotOfferThem() {
        assertEquals(Availability.AVAILABLE, rules.assess(MeasureType.BIKE_LANE, gifflin).availability());
        assertEquals(Availability.RISKY, rules.assess(MeasureType.BIKE_LANE, marlow).availability());
        assertFalse(level.offeredMeasures().contains(MeasureType.BIKE_LANE));
    }

    @Test
    void wideningIsFoughtWhereMostPeopleOwnTheirHomes() {
        assertEquals(Availability.RISKY, rules.assess(MeasureType.ROAD_WIDENING, gifflin).availability());
        assertEquals(Availability.AVAILABLE, rules.assess(MeasureType.ROAD_WIDENING, marlow).availability());
    }

    @Test
    void camerasAreRiskyWhereIncomesAreLow() {
        assertEquals(Availability.RISKY, rules.assess(MeasureType.PHOTO_ENFORCEMENT, marlow).availability());
        assertEquals(Availability.AVAILABLE, rules.assess(MeasureType.PHOTO_ENFORCEMENT, gifflin).availability());
    }

    @Test
    void retimingIsNeverRiskyAnywhere() {
        for (double income : new double[] {0, 20_000, 60_000, 400_000}) {
            for (double share : new double[] {0, 0.5, 1}) {
                Assessment a = rules.assess(MeasureType.SIGNAL_RETIMING, district(income, share, share));
                assertEquals(Availability.AVAILABLE, a.availability());
                assertEquals(0.0, a.fitPoints(), 0.0);
            }
        }
    }

    @Test
    void affinityIsTheDocumentedWeightedSum() {
        RiskRules.Rule r = rules.rule(MeasureType.ROUNDABOUT);
        Demographics d = marlow.demographics();
        double expected = r.bias() + r.weightIncome() * rules.incomeNorm(d)
                + r.weightHomeownership() * d.homeownership() + r.weightCarOwnership() * d.carOwnership();
        assertEquals(expected, rules.affinity(MeasureType.ROUNDABOUT, d), 1e-12);
        assertEquals(0.15, rules.incomeNorm(d), 1e-9);
        assertEquals(0.0, rules.incomeNorm(new Demographics(10_000, 0.5, 0.5)), 0.0);
        assertEquals(1.0, rules.incomeNorm(new Demographics(900_000, 0.5, 0.5)), 0.0);
    }

    @Test
    void riskFallsSteadilyAsADistrictGetsMoreAffluent() {
        double previousOverrun = 2;
        double previousPushback = 2;
        boolean seenAvailable = false;
        for (double income = 30_000; income <= 150_000; income += 10_000) {
            Assessment a = rules.assess(MeasureType.ROUNDABOUT, district(income, 0.5, 0.8));
            assertTrue(a.overrunChance() <= previousOverrun);
            assertTrue(a.pushbackChance() <= previousPushback);
            previousOverrun = a.overrunChance();
            previousPushback = a.pushbackChance();
            if (a.availability() == Availability.AVAILABLE) {
                seenAvailable = true;
            } else {
                assertFalse(seenAvailable, "once available, more income must not make it risky again");
            }
        }
        assertTrue(seenAvailable);
    }

    @Test
    void severityScalesTheOddsAndIsCappedAtTheConfiguredChance() {
        RiskRules.Rule r = rules.rule(MeasureType.ROUNDABOUT);
        Assessment worst = rules.assess(MeasureType.ROUNDABOUT, district(0, 0, 0));
        assertEquals(1.0, worst.severity(), 0.0);
        assertEquals(r.overrunChance(), worst.overrunChance(), 1e-12);
        assertEquals(r.pushbackChance(), worst.pushbackChance(), 1e-12);

        Assessment a = rules.assess(MeasureType.ROUNDABOUT, marlow);
        assertEquals(r.overrunChance() * a.severity(), a.overrunChance(), 1e-12);
        assertTrue(a.severity() > 0 && a.severity() <= 1);
    }

    @Test
    void thresholdIsAConfigValue() {
        Props shipped = Props.load(RiskRules.RESOURCE);
        RiskRules lenient = RiskRules.from(shipped.with("ROUNDABOUT.threshold", "0.10"));
        assertEquals(Availability.AVAILABLE, lenient.assess(MeasureType.ROUNDABOUT, marlow).availability());
        RiskRules strict = RiskRules.from(shipped.with("ROUNDABOUT.threshold", "0.99"));
        assertEquals(Availability.RISKY, strict.assess(MeasureType.ROUNDABOUT, gifflin).availability());
    }

    @Test
    void availableMeasuresNeverOverrunOrDrawPushback() {
        Assessment a = rules.assess(MeasureType.ROUNDABOUT, gifflin);
        for (long seed = 0; seed < 500; seed++) {
            Outcome o = rules.resolve(a, 800_000, new Rng(seed));
            assertFalse(o.costOverrun());
            assertFalse(o.pushback());
            assertEquals(0.0, o.extraCost(), 0.0);
        }
    }

    @Test
    void riskyOutcomesAreSeededAndMatchTheStatedOdds() {
        Assessment a = rules.assess(MeasureType.ROUNDABOUT, marlow);
        Outcome first = rules.resolve(a, 800_000, new Rng(1234));
        Outcome again = rules.resolve(a, 800_000, new Rng(1234));
        assertEquals(first, again);

        int overruns = 0;
        int pushbacks = 0;
        int trials = 4000;
        for (long seed = 0; seed < trials; seed++) {
            Outcome o = rules.resolve(a, 800_000, new Rng(seed * 7919 + 13));
            if (o.costOverrun()) {
                overruns++;
                assertEquals(800_000 * a.overrunFactor(), o.extraCost(), 1e-6);
            } else {
                assertEquals(0.0, o.extraCost(), 0.0);
            }
            if (o.pushback()) {
                pushbacks++;
                assertEquals(a.pushbackPenalty(), o.pushbackPoints(), 0.0);
            }
        }
        assertEquals(a.overrunChance(), overruns / (double) trials, 0.03);
        assertEquals(a.pushbackChance(), pushbacks / (double) trials, 0.03);
    }
}

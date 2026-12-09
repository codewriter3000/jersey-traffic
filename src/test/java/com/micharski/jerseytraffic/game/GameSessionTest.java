package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.GameCommand.RemoveCameras;
import com.micharski.jerseytraffic.game.GameCommand.Result;
import com.micharski.jerseytraffic.game.GameCommand.Retime;
import com.micharski.jerseytraffic.game.GameSession.OptionStatus;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SignalPlan;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameSessionTest {

    private static final int CR613 = 1;       // Borough of Marlow
    private static final int COMMONS = 3;     // Gifflin Township

    private final Level level = Level.load("level1");
    private final GameConfig config = GameConfig.load();

    private GameSession session(long seed) {
        return GameSession.start(level, config, seed);
    }

    private long clockHours(double hours) {
        return Math.round(hours * config.sim().secondsPerClockHour());
    }

    @Test
    void startsMondayMorningWithABaselineDayAlreadyOnRecord() {
        GameSession s = session(1);
        assertEquals(0, s.sessionTick());
        assertEquals("MON 05:00", s.clockLabel());
        assertEquals(level.startFavorability(), s.favorability(), 0.0);
        assertFalse(s.baselineHistory().isEmpty(), "yesterday's traffic should be on record");
        assertTrue(s.windowCongestion() > 30, "the corridor should start out congested");
        assertEquals(level.budget(), s.ledger().remaining(), 0.0);
        assertTrue(s.revisions().isEmpty());
        assertNull(s.report());
    }

    @Test
    void retimingChangesTheSignalChargesTheLedgerAndIsLogged() {
        GameSession s = session(1);
        SignalPlan plan = new SignalPlan(60, 0.60, 15);
        Result r = s.apply(new Retime(0, plan));
        assertTrue(r.accepted(), r.message());
        assertEquals(plan, s.sim().plan(0));
        double fee = config.risk().rule(MeasureType.SIGNAL_RETIMING).cost();
        assertEquals(level.budget() - fee, s.ledger().remaining(), 1e-9);
        assertEquals(1, s.revisions().size());
        assertEquals(Revision.Kind.WORK_ORDER, s.revisions().get(0).kind());
        assertEquals("A", s.revisions().get(0).letter());
        assertTrue(s.revisions().get(0).text().contains("CYCLE 60s"));
        assertEquals(1, s.commandLog().size());
    }

    @Test
    void invalidOrRedundantRetimingIsRejectedAndCostsNothing() {
        GameSession s = session(1);
        assertFalse(s.apply(new Retime(0, new SignalPlan(10, 0.5, 0))).accepted(), "cycle below the minimum");
        assertFalse(s.apply(new Retime(0, new SignalPlan(60, 0.95, 0))).accepted(), "split above the maximum");
        assertFalse(s.apply(new Retime(0, s.sim().plan(0))).accepted(), "no change");
        assertFalse(s.apply(new Retime(9, new SignalPlan(60, 0.5, 0))).accepted(), "no such intersection");
        assertEquals(level.budget(), s.ledger().remaining(), 0.0);
        assertTrue(s.revisions().isEmpty());
        assertTrue(s.commandLog().isEmpty());
    }

    @Test
    void measureOptionsReflectDistrictDemographics() {
        GameSession s = session(1);
        assertEquals(OptionStatus.RISKY, s.option(MeasureType.ROUNDABOUT, CR613).status());
        assertEquals(OptionStatus.AVAILABLE, s.option(MeasureType.ROUNDABOUT, COMMONS).status());
        assertEquals(OptionStatus.AVAILABLE, s.option(MeasureType.ROAD_WIDENING, CR613).status());
        assertEquals(OptionStatus.RISKY, s.option(MeasureType.ROAD_WIDENING, COMMONS).status());
        assertEquals(OptionStatus.AVAILABLE, s.option(MeasureType.SIGNAL_RETIMING, CR613).status());
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.BIKE_LANE, COMMONS).status(),
                "bike lanes are not part of the Level 1 contract");
        assertFalse(s.apply(new Build(MeasureType.BIKE_LANE, COMMONS)).accepted());
    }

    @Test
    void roundaboutGoesThroughAWorkZoneThenReplacesTheSignal() {
        GameSession s = session(1);
        double price = s.option(MeasureType.ROUNDABOUT, COMMONS).cost();
        assertTrue(s.apply(new Build(MeasureType.ROUNDABOUT, COMMONS)).accepted());
        assertEquals(level.budget() - price, s.ledger().remaining(), 1e-9);
        assertEquals(MeasureType.ROUNDABOUT, s.underConstruction(COMMONS));
        assertEquals(config.risk().constructionCapacityFactor(), s.sim().capacityFactor(COMMONS), 0.0);
        assertEquals(FlowSimulation.Control.SIGNAL, s.sim().control(COMMONS));
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.SIGNAL_RETIMING, COMMONS).status());
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.ROAD_WIDENING, COMMONS).status());

        double buildHours = config.risk().rule(MeasureType.ROUNDABOUT).buildClockHours();
        assertEquals(buildHours, s.constructionHoursLeft(COMMONS), 1e-9);
        s.run(clockHours(buildHours) - 1);
        assertFalse(s.isRoundabout(COMMONS));
        s.run(1);
        assertTrue(s.isRoundabout(COMMONS));
        assertNull(s.underConstruction(COMMONS));
        assertEquals(FlowSimulation.Control.ROUNDABOUT, s.sim().control(COMMONS));
        assertEquals(1.0, s.sim().capacityFactor(COMMONS), 0.0);
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.ROUNDABOUT, COMMONS).status());
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.SIGNAL_RETIMING, COMMONS).status());
        assertFalse(s.apply(new Retime(COMMONS, new SignalPlan(60, 0.6, 0))).accepted());
        assertTrue(s.revisions().stream().anyMatch(r -> r.kind() == Revision.Kind.COMPLETION));
    }

    @Test
    void aSupportedRoundaboutEarnsGoodwillAndNeverOverruns() {
        double bonus = config.risk().rule(MeasureType.ROUNDABOUT).fitBonus();
        double price = config.risk().rule(MeasureType.ROUNDABOUT).cost();
        for (long seed = 0; seed < 12; seed++) {
            GameSession s = session(seed);
            s.apply(new Build(MeasureType.ROUNDABOUT, COMMONS));
            s.run(clockHours(30));
            assertEquals(bonus, s.demographicPoints(), 1e-9);
            assertEquals(price, s.ledger().expenses(), 1e-9);
            assertTrue(s.revisions().stream().noneMatch(r -> r.kind() == Revision.Kind.COST_OVERRUN
                    || r.kind() == Revision.Kind.PUSHBACK));
        }
    }

    @Test
    void aRiskyRoundaboutCanOverrunAndDrawPushbackDependingOnTheSeed() {
        RiskRules.Rule rule = config.risk().rule(MeasureType.ROUNDABOUT);
        int overruns = 0;
        int pushbacks = 0;
        int clean = 0;
        int seeds = 40;
        for (long seed = 0; seed < seeds; seed++) {
            GameSession s = session(seed);
            assertTrue(s.apply(new Build(MeasureType.ROUNDABOUT, CR613)).accepted());
            assertEquals(-rule.riskyFitPenalty(), s.demographicPoints(), 1e-9, "a poor fit costs goodwill at once");
            s.run(clockHours(rule.buildClockHours() + 1));
            boolean overrun = s.revisions().stream().anyMatch(r -> r.kind() == Revision.Kind.COST_OVERRUN);
            boolean pushback = s.revisions().stream().anyMatch(r -> r.kind() == Revision.Kind.PUSHBACK);
            double expectedCost = rule.cost() * (overrun ? 1 + rule.overrunFactor() : 1);
            assertEquals(expectedCost, s.ledger().expenses(), 1e-6);
            double expectedPoints = -rule.riskyFitPenalty() - (pushback ? rule.pushbackPenalty() : 0);
            assertEquals(expectedPoints, s.demographicPoints(), 1e-9);
            overruns += overrun ? 1 : 0;
            pushbacks += pushback ? 1 : 0;
            clean += !overrun && !pushback ? 1 : 0;
            assertTrue(s.isRoundabout(CR613));
        }
        assertTrue(overruns > seeds / 4 && overruns < seeds, "overruns in " + overruns + " of " + seeds);
        assertTrue(pushbacks > seeds / 4 && pushbacks < seeds, "pushback in " + pushbacks + " of " + seeds);
        assertTrue(clean > 0, "sometimes the gamble pays off");
    }

    @Test
    void theSameSeedAlwaysRollsTheSameOutcome() {
        for (long seed = 0; seed < 6; seed++) {
            GameSession a = session(seed);
            GameSession b = session(seed);
            a.apply(new Build(MeasureType.ROUNDABOUT, CR613));
            b.run(500);
            b.apply(new Retime(0, new SignalPlan(60, 0.6, 0)));
            b.apply(new Build(MeasureType.ROUNDABOUT, CR613));
            a.run(clockHours(20));
            b.run(clockHours(20));
            double fee = config.risk().rule(MeasureType.SIGNAL_RETIMING).cost();
            assertEquals(a.ledger().expenses(), b.ledger().expenses() - fee, 1e-9,
                    "risk rolls must not depend on what else the player did first");
            assertEquals(a.demographicPoints(), b.demographicPoints(), 1e-9);
        }
    }

    @Test
    void wideningAddsALaneAfterConstruction() {
        GameSession s = session(1);
        assertTrue(s.apply(new Build(MeasureType.ROAD_WIDENING, CR613)).accepted());
        assertEquals(2, s.sim().approach(CR613, Direction.EB).lanes());
        s.run(clockHours(config.risk().rule(MeasureType.ROAD_WIDENING).buildClockHours()));
        assertTrue(s.isWidened(CR613));
        assertEquals(3, s.sim().approach(CR613, Direction.EB).lanes());
        assertEquals(3, s.sim().approach(CR613, Direction.WB).lanes());
        assertEquals(1, s.sim().approach(CR613, Direction.NB).lanes());
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.ROAD_WIDENING, CR613).status());
    }

    @Test
    void measuresThatCannotBeAffordedAreUnavailable() {
        GameSession s = session(1);
        assertTrue(s.apply(new Build(MeasureType.ROAD_WIDENING, CR613)).accepted());
        // Budget 2.0M less 1.2M leaves 0.8M: exactly one roundabout, then nothing big.
        assertTrue(s.apply(new Build(MeasureType.ROUNDABOUT, COMMONS)).accepted());
        GameSession.MeasureOption o = s.option(MeasureType.ROUNDABOUT, 2);
        assertEquals(OptionStatus.UNAVAILABLE, o.status());
        assertTrue(o.reason().toLowerCase().contains("money"));
        Result r = s.apply(new Build(MeasureType.ROUNDABOUT, 2));
        assertFalse(r.accepted());
        assertEquals(0.0, s.ledger().remaining(), 1e-6);
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.SIGNAL_RETIMING, 0).status());
    }

    @Test
    void camerasRaiseRevenueAndAngerDriversUntilRemoved() {
        GameSession s = session(1);
        double neutral = s.scores().tickets();
        assertTrue(s.apply(new Build(MeasureType.PHOTO_ENFORCEMENT, COMMONS)).accepted());
        assertTrue(s.hasCameras(COMMONS));
        s.run(clockHours(24));
        double tickets = s.ticketsIssued();
        assertTrue(tickets > 20, "a day of cameras should issue tickets, issued " + tickets);
        assertEquals(tickets * config.favorability().ticketFineDollars(), s.ledger().revenue(), 1e-6);
        assertTrue(s.scores().tickets() < neutral - 5, "tickets should cost goodwill");

        assertTrue(s.apply(new RemoveCameras(COMMONS)).accepted());
        s.run(clockHours(1));
        double afterRemoval = s.ticketsIssued();
        s.run(clockHours(30));
        assertEquals(afterRemoval, s.ticketsIssued(), 1e-9, "no cameras, no new tickets");
        assertEquals(neutral, s.scores().tickets(), 1e-6, "anger fades once the window has passed");
        assertFalse(s.apply(new RemoveCameras(COMMONS)).accepted());
    }

    @Test
    void ticketRevenueCanBeSwitchedOffInConfig() {
        GameConfig noTickets = new GameConfig(config.sim(), config.congestion(), config.risk(),
                Favorability.Config.from(com.micharski.jerseytraffic.util.Props.load(Favorability.RESOURCE)
                        .with("tickets.enabled", "false")), config.safety());
        GameSession s = GameSession.start(level, noTickets, 1);
        s.apply(new Build(MeasureType.PHOTO_ENFORCEMENT, COMMONS));
        s.run(clockHours(24));
        assertEquals(0.0, s.ticketsIssued(), 0.0);
        assertEquals(0.0, s.ledger().revenue(), 0.0);
    }

    @Test
    void spendingLowersTheSpendScore() {
        GameSession s = session(1);
        assertEquals(100.0, s.scores().spend(), 1e-9);
        s.apply(new Build(MeasureType.ROUNDABOUT, COMMONS));
        double expected = 100.0 * (1 - config.risk().rule(MeasureType.ROUNDABOUT).cost() / level.budget());
        assertEquals(expected, s.scores().spend(), 1e-9);
    }

    @Test
    void theLevelEndsFridayEveningWithAReportCard() {
        GameSession s = session(1);
        s.run(s.durationTicks() - 1);
        assertFalse(s.finished());
        assertNull(s.report());
        s.tick();
        assertTrue(s.finished());
        assertEquals("FRI 21:00", s.clockLabel());
        ReportCard report = s.report();
        assertNotNull(report);
        assertEquals(WinCheck.displayed(s.favorability()), report.favorability());
        assertEquals((int) level.passFavorability(), report.passMark());
        assertEquals(WinCheck.evaluate(s.favorability(), level.passFavorability()), report.verdict());

        long tick = s.sessionTick();
        s.run(1000);
        assertEquals(tick, s.sessionTick(), "time stops when the level ends");
        assertFalse(s.apply(new Retime(0, new SignalPlan(60, 0.6, 0))).accepted());
        assertEquals(OptionStatus.UNAVAILABLE, s.option(MeasureType.ROUNDABOUT, COMMONS).status());
    }

    @Test
    void replayingTheCommandLogReproducesTheSessionExactly() {
        GameSession original = session(77);
        original.run(700);
        original.apply(new Retime(0, new SignalPlan(60, 0.62, 0)));
        original.apply(new Retime(1, new SignalPlan(60, 0.55, 30)));
        original.run(2500);
        original.apply(new Build(MeasureType.ROUNDABOUT, CR613));
        original.apply(new Build(MeasureType.PHOTO_ENFORCEMENT, 2));
        original.run(4000);
        original.apply(new Retime(2, new SignalPlan(60, 0.66, 4)));
        original.runToEnd();

        GameSession replay = session(77);
        for (GameCommand.Logged logged : original.commandLog()) {
            replay.run(logged.tick() - replay.sessionTick());
            assertTrue(replay.apply(logged.command()).accepted());
        }
        replay.runToEnd();

        assertEquals(original.favorability(), replay.favorability(), 0.0);
        assertEquals(original.ledger().remaining(), replay.ledger().remaining(), 0.0);
        assertEquals(original.report(), replay.report());
        assertEquals(original.revisions(), replay.revisions());
    }
}

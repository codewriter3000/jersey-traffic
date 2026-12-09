package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.WinCheck.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plays Level 1 headless from Monday 05:00 to Friday 21:00 with scripted input and checks the
 * stamp. This is the proof that the level can be won, and that it is not won by standing still.
 */
class SolverTest {

    private static final int SEEDS = 8;

    private final Level level = Level.load("level1");
    private final GameConfig config = GameConfig.load();

    private ReportCard play(long seed, List<GameCommand> ordersOnMondayMorning) {
        GameSession s = GameSession.start(level, config, seed);
        for (GameCommand c : ordersOnMondayMorning) {
            GameCommand.Result r = s.apply(c);
            assertTrue(r.accepted(), c + " was rejected: " + r.message());
        }
        s.runToEnd();
        return s.report();
    }

    @Test
    void defaultTimingsLose() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, List.of());
            assertEquals(Verdict.FAIL, r.verdict(), "seed " + (level.seed() + k) + " scored " + r.favorability());
            assertTrue(r.favorability() <= r.passMark() - 4,
                    "doing nothing should fail clearly, scored " + r.favorability());
        }
    }

    @Test
    void knownGoodRetimingWins() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, Solutions.knownGoodRetiming(level));
            assertEquals(Verdict.PASS, r.verdict(), "seed " + (level.seed() + k) + " scored " + r.favorability());
            assertTrue(r.favorability() >= r.passMark() + 5,
                    "the textbook fix should pass with room to spare, scored " + r.favorability());
        }
    }

    @Test
    void knownGoodRetimingImprovesEveryHeadlineFigure() {
        ReportCard r = play(level.seed(), Solutions.knownGoodRetiming(level));
        assertTrue(r.congestionAfter() < r.congestionBefore() * 0.5, "congestion index should at least halve");
        assertTrue(r.delayAfter() < r.delayBefore() * 0.5, "average delay should at least halve");
        assertTrue(r.hitRateAfter() > r.hitRateBefore() + 0.30, "the green wave should work");
        assertTrue(r.expenses() < level.budget() * 0.05, "retiming is cheap");
        for (var period : com.micharski.jerseytraffic.sim.DayPeriod.values()) {
            assertTrue(r.delayByPeriodAfter().get(period) < r.delayByPeriodBefore().get(period),
                    period + " should improve");
        }
    }

    @Test
    void retimingStillWinsWhenThePlayerTakesUntilTuesdayNoon() {
        GameSession s = GameSession.start(level, config, level.seed());
        s.run(Math.round(31 * config.sim().secondsPerClockHour()));
        assertEquals("TUE 12:00", s.clockLabel());
        Solutions.knownGoodRetiming(level).forEach(s::apply);
        s.runToEnd();
        assertEquals(Verdict.PASS, s.report().verdict(), "scored " + s.report().favorability());
    }

    @Test
    void headlessRunsAreDeterministic() {
        ReportCard a = play(level.seed(), Solutions.knownGoodRetiming(level));
        ReportCard b = play(level.seed(), Solutions.knownGoodRetiming(level));
        assertEquals(a, b);
        GameSession x = GameSession.start(level, config, 5);
        GameSession y = GameSession.start(level, config, 5);
        x.runToEnd();
        y.runToEnd();
        assertEquals(x.favorability(), y.favorability(), 0.0, "bit-for-bit identical");
    }

    @Test
    void buyingCapacityAtTheWorstIntersectionWithoutRetimingDoesNotWin() {
        for (int k = 0; k < SEEDS; k++) {
            long seed = level.seed() + k;
            assertEquals(Verdict.FAIL, play(seed, List.of(new Build(MeasureType.ROAD_WIDENING, 1))).verdict(),
                    "widening alone, seed " + seed);
            assertEquals(Verdict.FAIL, play(seed, List.of(new Build(MeasureType.ROUNDABOUT, 1))).verdict(),
                    "roundabout alone, seed " + seed);
        }
    }

    @Test
    void wideningTheWorstIntersectionInducesDemandAndLoadsItsNeighbours() {
        GameSession base = GameSession.start(level, config, level.seed());
        base.runToEnd();
        GameSession widened = GameSession.start(level, config, level.seed());
        widened.apply(new Build(MeasureType.ROAD_WIDENING, 1));
        widened.runToEnd();
        var east = com.micharski.jerseytraffic.sim.Direction.EB;
        assertEquals(1.0, base.sim().inducedMultiplier(east), 1e-9);
        assertTrue(widened.sim().inducedMultiplier(east) > 1.05, "added capacity should draw more traffic");
        double neighbourBefore = com.micharski.jerseytraffic.sim.StatsCollector
                .nodeAvgDelay(base.trailingDayHistory(), 0);
        double neighbourAfter = com.micharski.jerseytraffic.sim.StatsCollector
                .nodeAvgDelay(widened.trailingDayHistory(), 0);
        assertTrue(neighbourAfter > neighbourBefore, "the next signal should get worse");
    }
}

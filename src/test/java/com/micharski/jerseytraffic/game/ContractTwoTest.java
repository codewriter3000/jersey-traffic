package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.WinCheck.Verdict;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.Scene;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract 2: Hollow Brook Rd crosses Route 74 40 degrees off square and has a crash record.
 * Proves the contract can be renewed two ways, is not renewed by doing nothing or by the cheap
 * fixes alone, and that crashes and renewal behave as the briefing says.
 */
class ContractTwoTest {

    private static final int SEEDS = 6;

    private final Level level = Level.load("level2");
    private final GameConfig config = GameConfig.load();
    private final int site = level.crashSite();

    private GameSession play(long seed, List<GameCommand> orders) {
        GameSession s = GameSession.start(level, config, seed);
        for (GameCommand c : orders) {
            // An order the work zone blocks is placed as soon as the site is free.
            while (!s.finished() && !s.apply(c).accepted()) {
                s.run(config.sim().secondsPerClockHour());
            }
        }
        s.runToEnd();
        return s;
    }

    @Test
    void contractsAreOfferedInOrder() {
        assertEquals(List.of("level1", "level2", "level3"), Level.catalog());
        assertEquals("level2", Level.load("level1").next());
        assertEquals(2, level.number());
        assertEquals("level3", level.next());
        assertFalse(level.editing(), "the road editor opens with Contract 3");
    }

    @Test
    void hollowBrookIsASkewedHighCrashCrossing() {
        GameSession s = GameSession.start(level, config, level.seed());
        assertEquals(40.0, s.sim().skewDeg(site), 0.0);
        double hb = s.predictedCrashes(site);
        // 41 crashes in three years.
        assertTrue(hb > 12 && hb < 16, "Hollow Brook predicts " + hb + " a year");
        for (int i = 0; i < level.intersectionCount(); i++) {
            if (i != site) {
                assertTrue(s.predictedCrashes(i) < hb / 2, "the square crossings are much safer");
            }
        }
        assertFalse(s.renewal().renewed());
        assertEquals(2, s.renewal().terms().size());
    }

    @Test
    void doingNothingIsNotRenewed() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, List.of()).report();
            assertEquals(Verdict.FAIL, r.verdict());
            assertTrue(r.renewal().terms().stream().noneMatch(Renewal.Term::met),
                    "both terms fail: favorability " + r.favorability());
            assertTrue(r.favorability() <= r.passMark() - 4, "doing nothing should fail clearly: " + r.favorability());
        }
    }

    @Test
    void aRoundaboutGetsTheContractRenewed() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, List.of(new Build(MeasureType.ROUNDABOUT, site))).report();
            assertEquals(Verdict.PASS, r.verdict(), "seed " + k + " scored " + r.favorability());
            assertTrue(r.crashesAfter() < r.crashesBefore() * 0.35, "a roundabout cuts crashes by two-thirds");
        }
    }

    @Test
    void realigningPlusTheSafetyUpgradeGetsTheContractRenewed() {
        for (int k = 0; k < SEEDS; k++) {
            ReportCard r = play(level.seed() + k, List.of(new Build(MeasureType.REALIGNMENT, site),
                    new Build(MeasureType.SAFETY_UPGRADE, site))).report();
            assertEquals(Verdict.PASS, r.verdict(), "seed " + k + " scored " + r.favorability());
        }
    }

    @Test
    void cheapFixesAloneLeaveTooManyCrashes() {
        for (List<GameCommand> orders : List.of(
                List.<GameCommand>of(new Build(MeasureType.SAFETY_UPGRADE, site)),
                List.<GameCommand>of(new Build(MeasureType.SAFETY_UPGRADE, site),
                        new Build(MeasureType.PHOTO_ENFORCEMENT, site)),
                List.<GameCommand>of(new Build(MeasureType.REALIGNMENT, site)))) {
            ReportCard r = play(level.seed(), orders).report();
            assertEquals(Verdict.FAIL, r.verdict(), orders + " should not be renewed");
            assertFalse(r.renewal().terms().get(1).met(), "the crash term is the one missed: " + r.crashesAfter());
        }
    }

    @Test
    void realignmentSquaresTheCrossingWhenItOpens() {
        GameSession s = GameSession.start(level, config, level.seed());
        assertTrue(s.apply(new Build(MeasureType.REALIGNMENT, site)).accepted());
        assertEquals(40.0, s.sim().skewDeg(site), 0.0, "still skewed while it is built");
        s.run(Math.round(25 * config.sim().secondsPerClockHour()));
        assertEquals(0.0, s.sim().skewDeg(site), 0.0);
        assertTrue(s.isRealigned(site));
        assertFalse(s.option(MeasureType.REALIGNMENT, site).canOrder());
        assertFalse(s.option(MeasureType.REALIGNMENT, 0).canOrder(), "Canal St is already square");
    }

    @Test
    void aLeftTurnCrashInTheFirstHourShowsWhatACrashDoes() {
        assertEquals(site, level.incidentSite());
        GameSession s = GameSession.start(level, config, level.seed());
        long start = s.sim().now();
        long hour = config.sim().secondsPerClockHour();
        Scene scene = s.sim().scene();
        assertNotNull(scene, "scheduled from the start");
        while (!s.sim().scene().live()) {
            s.tick();
        }
        scene = s.sim().scene();
        s.run(scene.crashTick() - s.sim().now() + 2);
        assertTrue(scene.crashTick() - start < hour, "within the first clock hour");
        assertEquals(1, s.crashes().size());
        Safety.Crash c = s.crashes().get(0);
        assertEquals(Safety.CrashType.LEFT_TURN, c.type());
        assertEquals(site, c.intersection());
        assertFalse(c.injury(), "property damage only");
        assertEquals(scene.crashTick() - start, c.tick(), 1.0);
        assertEquals(scene.clearTick() - scene.crashTick(), c.clearTick() - c.tick());
        assertEquals(Revision.Kind.CRASH, s.revisions().get(s.revisions().size() - 1).kind());
        // The scene, not the ordinary blocked-lane factor, decides what gets past.
        assertEquals(1.0, s.sim().capacityFactor(site), 1e-9);

        // Police 10 clock minutes after the crash, the tow truck 30 minutes after it.
        assertEquals(hour / 6, scene.policeTick() - scene.crashTick());
        assertEquals(hour / 2, scene.towTick() - scene.crashTick());
        s.run(scene.policeTick() - s.sim().now() + 1);
        assertEquals(Scene.Stage.POLICE, s.sim().sceneStage(site));
        assertNotNull(s.activeCrash(site));
        assertTrue(lastNote(s).startsWith("POLICE ON SCENE AT HOLLOW BROOK RD"), lastNote(s));
        s.run(scene.towTick() - s.sim().now() + 1);
        assertEquals(Scene.Stage.HOLD, s.sim().sceneStage(site));
        assertTrue(lastNote(s).startsWith("TOW TRUCK AT HOLLOW BROOK RD"), lastNote(s));
        double queued = s.sim().approach(site, Direction.EB).queue() + s.sim().approach(site, Direction.WB).queue();
        assertTrue(queued > 20, "the state route backs up behind the scene: " + queued + " vehicles");
        s.run(scene.clearTick() - s.sim().now() + 1);
        assertEquals(Scene.Stage.CLEARED, s.sim().sceneStage(site));
        assertNull(s.activeCrash(site));
        assertTrue(lastNote(s).startsWith("CRASH CLEARED AT HOLLOW BROOK RD"), lastNote(s));
    }

    private static String lastNote(GameSession s) {
        Revision last = s.revisions().get(s.revisions().size() - 1);
        assertEquals(Revision.Kind.NOTE, last.kind());
        return last.text();
    }

    @Test
    void anOrdinaryCrashBlocksALaneUntilTheSceneIsCleared() {
        GameSession s = GameSession.start(level, config, level.seed());
        // The first crash is the demonstration; the ones after it come from the crash model.
        while (s.crashes().size() < 2 && !s.finished()) {
            s.tick();
        }
        Safety.Crash c = s.crashes().get(1);
        assertTrue(c.type() != Safety.CrashType.LEFT_TURN);
        assertNotNull(s.activeCrash(c.intersection()));
        assertEquals(config.safety().blockedCapacityFactor(), s.sim().capacityFactor(c.intersection()), 1e-9);
        assertEquals(Revision.Kind.CRASH, s.revisions().get(s.revisions().size() - 1).kind());
        s.run(c.clearTick() - s.sessionTick() + 1);
        assertNull(s.activeCrash(c.intersection()));
        assertEquals(1.0, s.sim().capacityFactor(c.intersection()), 1e-9, "the lane reopens");
    }

    @Test
    void crashesHappenAsOftenAsThePredictionSays() {
        double expected = 0;
        int seen = 0;
        int seeds = 12;
        for (int k = 0; k < seeds; k++) {
            GameSession s = play(level.seed() + 100 + k, List.of());
            seen += s.crashes().size();
            expected += s.predictedCrashesTotal() * config.safety().eventCompression()
                    * level.durationClockHours() / (365 * 24);
        }
        // Crash scenes block new crashes at the same spot for an hour or so, so a little under.
        assertTrue(seen > expected * 0.7 && seen < expected * 1.2, seen + " crashes, " + expected + " expected");
    }

    @Test
    void contractOneHasNoCrashModel() {
        Level one = Level.load("level1");
        GameSession s = GameSession.start(one, config, one.seed());
        s.runToEnd();
        assertTrue(s.crashes().isEmpty());
        assertEquals(1, s.report().renewal().terms().size(), "Contract 1 is judged on favorability alone");
    }

    @Test
    void theCloseIsRecordedAndMatchesTheStamp() {
        GameSession s = play(level.seed(), List.of(new Build(MeasureType.ROUNDABOUT, site)));
        Revision last = s.revisions().get(s.revisions().size() - 1);
        assertEquals(Revision.Kind.RENEWAL, last.kind());
        assertEquals("CONTRACT CLOSED: RENEWED", last.text());
        assertTrue(s.report().passed());
        assertTrue(s.report().renewal().renewed());
    }

    @Test
    void theContractStripCountsDownToTheClose() {
        GameSession s = GameSession.start(level, config, level.seed());
        assertEquals("FRI 21:00", s.closingLabel());
        assertEquals(111.0, s.hoursLeft(), 1e-9);
        assertEquals(4, s.midnights().size(), "Monday to Friday crosses four midnights");
        assertEquals("TUE", s.dayNameAt(s.midnights().get(0)));
        s.run(Math.round(100 * config.sim().secondsPerClockHour()));
        assertEquals(11.0, s.hoursLeft(), 1e-9);
    }
}

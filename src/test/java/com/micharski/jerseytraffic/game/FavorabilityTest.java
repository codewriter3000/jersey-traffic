package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.Favorability.Config;
import com.micharski.jerseytraffic.game.Favorability.Scores;
import com.micharski.jerseytraffic.util.Props;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FavorabilityTest {

    private final Config cfg = Config.load();

    @Test
    void shippedWeightsSumToOne() {
        assertEquals(1.0, cfg.weightCongestion() + cfg.weightSpend() + cfg.weightDemographics()
                + cfg.weightTickets(), 1e-12);
    }

    @Test
    void targetIsTheWeightedMeanOfTheFourScores() {
        Scores s = new Scores(80, 50, 40, 20);
        double expected = cfg.weightCongestion() * 80 + cfg.weightSpend() * 50
                + cfg.weightDemographics() * 40 + cfg.weightTickets() * 20;
        assertEquals(expected, Favorability.target(cfg, s), 1e-9);
        assertEquals(100.0, Favorability.target(cfg, new Scores(100, 100, 100, 100)), 1e-9);
        assertEquals(0.0, Favorability.target(cfg, new Scores(0, 0, 0, 0)), 1e-9);
    }

    @Test
    void congestionCarriesTheMostWeight() {
        assertTrue(cfg.weightCongestion() > cfg.weightSpend());
        assertTrue(cfg.weightCongestion() > cfg.weightDemographics());
        assertTrue(cfg.weightCongestion() > cfg.weightTickets());
        Scores base = new Scores(50, 50, 50, 50);
        double up = Favorability.target(cfg, new Scores(60, 50, 50, 50)) - Favorability.target(cfg, base);
        assertEquals(10 * cfg.weightCongestion(), up, 1e-9);
    }

    @Test
    void ticketTermIsOptional() {
        Config off = Config.from(Props.load(Favorability.RESOURCE).with("tickets.enabled", "false"));
        Scores s = new Scores(80, 50, 40, 0);
        double weights = off.weightCongestion() + off.weightSpend() + off.weightDemographics();
        double expected = (off.weightCongestion() * 80 + off.weightSpend() * 50 + off.weightDemographics() * 40)
                / weights;
        assertEquals(expected, Favorability.target(off, s), 1e-9);
        assertEquals(Favorability.target(off, s), Favorability.target(off, new Scores(80, 50, 40, 100)), 1e-12);
    }

    @Test
    void componentScoresBehave() {
        assertEquals(70.0, Favorability.congestionScore(30), 1e-12);
        assertEquals(0.0, Favorability.congestionScore(130), 1e-12);

        assertEquals(100.0, Favorability.spendScore(0, 2_000_000), 1e-12);
        assertEquals(60.0, Favorability.spendScore(800_000, 2_000_000), 1e-9);
        assertEquals(0.0, Favorability.spendScore(2_600_000, 2_000_000), 1e-12);

        assertEquals(cfg.demographicsNeutral(), Favorability.demographicScore(cfg, 0), 1e-12);
        assertEquals(cfg.demographicsNeutral() + 12, Favorability.demographicScore(cfg, 12), 1e-12);
        assertEquals(0.0, Favorability.demographicScore(cfg, -500), 1e-12);

        assertEquals(cfg.ticketsNeutral(), Favorability.ticketScore(cfg, 0), 1e-12);
        assertEquals(cfg.ticketsNeutral() - cfg.ticketPenaltyPer100() * 2, Favorability.ticketScore(cfg, 200), 1e-9);
        assertEquals(0.0, Favorability.ticketScore(cfg, 1e9), 1e-12);
    }

    @Test
    void opinionDriftsTowardTheTargetWithoutOvershooting() {
        double v = 40;
        double previousGap = 30;
        for (int i = 0; i < 5000; i++) {
            v = Favorability.drift(v, 70, 1000);
            double gap = 70 - v;
            assertTrue(gap >= 0 && gap <= previousGap);
            previousGap = gap;
        }
        assertEquals(70, v, 0.5);
        // After one time constant about 63 % of the gap has closed.
        double w = 40;
        for (int i = 0; i < 1000; i++) {
            w = Favorability.drift(w, 70, 1000);
        }
        assertEquals(40 + 30 * (1 - Math.exp(-1)), w, 0.1);
    }
}

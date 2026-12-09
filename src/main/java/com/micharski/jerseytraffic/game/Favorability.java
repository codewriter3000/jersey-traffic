package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.util.Props;

/**
 * Public favorability: a weighted composite of four 0..100 scores that opinion drifts toward.
 * Weights and constants come from {@code config/favorability.properties}.
 */
public final class Favorability {

    public static final String RESOURCE = "config/favorability.properties";

    /** Tunables. */
    public record Config(
            double weightCongestion,
            double weightSpend,
            double weightDemographics,
            double weightTickets,
            boolean ticketsEnabled,
            double inertiaClockHours,
            double congestionWindowClockHours,
            double demographicsNeutral,
            double ticketsNeutral,
            double ticketViolationRate,
            double ticketFineDollars,
            double ticketPenaltyPer100,
            double ticketRegressivity,
            double ticketWindowClockHours) {

        public static Config load() {
            return from(Props.load(RESOURCE));
        }

        public static Config from(Props p) {
            return new Config(
                    p.number("weight.congestion"),
                    p.number("weight.spend"),
                    p.number("weight.demographics"),
                    p.number("weight.tickets"),
                    p.bool("tickets.enabled"),
                    p.number("inertiaClockHours"),
                    p.number("congestion.windowClockHours"),
                    p.number("demographics.neutral"),
                    p.number("tickets.neutral"),
                    p.number("tickets.violationRate"),
                    p.number("tickets.fineDollars"),
                    p.number("tickets.penaltyPer100"),
                    p.number("tickets.regressivity"),
                    p.number("tickets.windowClockHours"));
        }
    }

    /** The four component scores, each 0..100, higher is better. */
    public record Scores(double congestion, double spend, double demographics, double tickets) {
    }

    private Favorability() {
    }

    /** Weighted mean of the component scores; the ticket term drops out when disabled. */
    public static double target(Config c, Scores s) {
        double sum = c.weightCongestion() * s.congestion()
                + c.weightSpend() * s.spend()
                + c.weightDemographics() * s.demographics();
        double weights = c.weightCongestion() + c.weightSpend() + c.weightDemographics();
        if (c.ticketsEnabled()) {
            sum += c.weightTickets() * s.tickets();
            weights += c.weightTickets();
        }
        return clamp(sum / weights);
    }

    public static double congestionScore(double congestionIndex) {
        return clamp(100.0 - congestionIndex);
    }

    public static double spendScore(double netSpend, double budget) {
        return clamp(100.0 * (1.0 - netSpend / budget));
    }

    public static double demographicScore(Config c, double points) {
        return clamp(c.demographicsNeutral() + points);
    }

    public static double ticketScore(Config c, double weightedTicketsInWindow) {
        return clamp(c.ticketsNeutral() - c.ticketPenaltyPer100() * weightedTicketsInWindow / 100.0);
    }

    /** One tick of opinion lag: move a fixed fraction of the way toward the target. */
    public static double drift(double current, double target, double inertiaTicks) {
        return current + (target - current) / Math.max(1.0, inertiaTicks);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(100, v));
    }
}

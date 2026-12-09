package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.util.Props;

/**
 * Public favorability: a weighted composite of 0..100 scores that opinion drifts toward.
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
            double weightSafety,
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
                    p.number("weight.safety", 0),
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

        /** The same tunables with a level's own weights. */
        public Config withWeights(Weights w) {
            return new Config(w.congestion(), w.spend(), w.demographics(), w.tickets(), w.safety(), ticketsEnabled,
                    inertiaClockHours, congestionWindowClockHours, demographicsNeutral, ticketsNeutral,
                    ticketViolationRate, ticketFineDollars, ticketPenaltyPer100, ticketRegressivity,
                    ticketWindowClockHours);
        }
    }

    /** Weights of the component scores, as a level may set them. */
    public record Weights(double congestion, double spend, double demographics, double tickets, double safety) {
    }

    /** The component scores, each 0..100, higher is better. Safety counts only where a level weights it. */
    public record Scores(double congestion, double spend, double demographics, double tickets, double safety) {

        public Scores(double congestion, double spend, double demographics, double tickets) {
            this(congestion, spend, demographics, tickets, 100);
        }
    }

    private Favorability() {
    }

    /** Weighted mean of the component scores; the ticket term drops out when disabled. */
    public static double target(Config c, Scores s) {
        double sum = c.weightCongestion() * s.congestion()
                + c.weightSpend() * s.spend()
                + c.weightDemographics() * s.demographics()
                + c.weightSafety() * s.safety();
        double weights = c.weightCongestion() + c.weightSpend() + c.weightDemographics() + c.weightSafety();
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

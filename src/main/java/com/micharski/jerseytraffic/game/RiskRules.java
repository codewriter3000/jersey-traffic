package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Rng;
import com.micharski.jerseytraffic.util.Props;

import java.util.EnumMap;
import java.util.Map;

/**
 * Decides, from a district's demographics, whether a measure is simply available there or
 * available but risky, and resolves what a risky measure ends up costing.
 * All numbers come from {@code config/measures.properties}; the formula is documented there.
 */
public final class RiskRules {

    public static final String RESOURCE = "config/measures.properties";

    /** How a district will take a measure. */
    public enum Availability { AVAILABLE, RISKY }

    /** Tunables for one measure type. */
    public record Rule(
            MeasureType type,
            double cost,
            double buildClockHours,
            double bias,
            double weightIncome,
            double weightHomeownership,
            double weightCarOwnership,
            double threshold,
            double fitBonus,
            double riskyFitPenalty,
            double overrunChance,
            double overrunFactor,
            double pushbackChance,
            double pushbackPenalty) {
    }

    /**
     * How one measure sits with one district, before anything is built.
     *
     * @param affinity        weighted demographic score; compared with the rule's threshold
     * @param severity        0 when available, rising to 1 as affinity falls below the threshold
     * @param overrunChance   probability the job runs over budget
     * @param pushbackChance  probability of organized opposition
     * @param fitPoints       demographic points gained (available) or lost (risky) just for building it
     */
    public record Assessment(
            MeasureType type,
            String districtId,
            double affinity,
            Availability availability,
            double severity,
            double overrunChance,
            double overrunFactor,
            double pushbackChance,
            double pushbackPenalty,
            double fitPoints) {

        public boolean risky() {
            return availability == Availability.RISKY;
        }
    }

    /**
     * What actually happened once a measure was ordered.
     *
     * @param extraCost       dollars added by a cost overrun (0 if none)
     * @param pushbackPoints  demographic points lost to opposition (0 if none)
     */
    public record Outcome(boolean costOverrun, double extraCost, boolean pushback, double pushbackPoints) {

        public static final Outcome CLEAN = new Outcome(false, 0, false, 0);
    }

    private final Map<MeasureType, Rule> rules = new EnumMap<>(MeasureType.class);
    private final double incomeFloor;
    private final double incomeCeiling;
    private final double severityMargin;
    private final double constructionCapacityFactor;
    private final DesignPricing designPricing;

    private RiskRules(Props p) {
        this.designPricing = DesignPricing.from(p);
        this.incomeFloor = p.number("income.floor");
        this.incomeCeiling = p.number("income.ceiling");
        this.severityMargin = p.number("severityMargin");
        this.constructionCapacityFactor = p.number("construction.capacityFactor");
        for (MeasureType t : MeasureType.values()) {
            String k = t.name() + ".";
            rules.put(t, new Rule(t,
                    p.number(k + "cost"),
                    p.number(k + "buildClockHours"),
                    p.number(k + "bias"),
                    p.number(k + "weight.income"),
                    p.number(k + "weight.homeownership"),
                    p.number(k + "weight.carOwnership"),
                    p.number(k + "threshold"),
                    p.number(k + "fit.bonus"),
                    p.number(k + "risky.fitPenalty"),
                    p.number(k + "risky.overrunChance"),
                    p.number(k + "risky.overrunFactor"),
                    p.number(k + "risky.pushbackChance"),
                    p.number(k + "risky.pushbackPenalty")));
        }
    }

    public static RiskRules load() {
        return new RiskRules(Props.load(RESOURCE));
    }

    public static RiskRules from(Props p) {
        return new RiskRules(p);
    }

    public Rule rule(MeasureType type) {
        return rules.get(type);
    }

    /** Item prices for rebuilding an intersection to the player's design. */
    public DesignPricing designPricing() {
        return designPricing;
    }

    public double constructionCapacityFactor() {
        return constructionCapacityFactor;
    }

    public double incomeNorm(Demographics d) {
        return d.incomeNorm(incomeFloor, incomeCeiling);
    }

    public double affinity(MeasureType type, Demographics d) {
        Rule r = rules.get(type);
        return r.bias()
                + r.weightIncome() * incomeNorm(d)
                + r.weightHomeownership() * d.homeownership()
                + r.weightCarOwnership() * d.carOwnership();
    }

    public Assessment assess(MeasureType type, District district) {
        Rule r = rules.get(type);
        double affinity = affinity(type, district.demographics());
        if (affinity >= r.threshold()) {
            return new Assessment(type, district.id(), affinity, Availability.AVAILABLE,
                    0, 0, r.overrunFactor(), 0, r.pushbackPenalty(), r.fitBonus());
        }
        double severity = Math.max(0, Math.min(1, (r.threshold() - affinity) / severityMargin));
        return new Assessment(type, district.id(), affinity, Availability.RISKY, severity,
                r.overrunChance() * severity, r.overrunFactor(),
                r.pushbackChance() * severity, r.pushbackPenalty(), -r.riskyFitPenalty());
    }

    /**
     * Rolls the dice for a measure that has been ordered. Always draws the same two numbers
     * from {@code rng}, so the result depends only on the assessment and the seed.
     */
    public Outcome resolve(Assessment a, double contractPrice, Rng rng) {
        double overrunRoll = rng.nextDouble();
        double pushbackRoll = rng.nextDouble();
        if (!a.risky()) {
            return Outcome.CLEAN;
        }
        boolean overrun = overrunRoll < a.overrunChance();
        boolean pushback = pushbackRoll < a.pushbackChance();
        return new Outcome(overrun, overrun ? contractPrice * a.overrunFactor() : 0,
                pushback, pushback ? a.pushbackPenalty() : 0);
    }
}

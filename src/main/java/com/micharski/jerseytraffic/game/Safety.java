package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Rng;
import com.micharski.jerseytraffic.util.Props;

import java.util.EnumMap;
import java.util.Map;

/**
 * The crash model: predicted crashes a year at each intersection (Highway Safety Manual method:
 * a safety performance function times crash modification factors), the crash events a session
 * plays out, and the safety score that feeds favorability. Numbers live in
 * {@code config/safety.properties}, where the formula is documented.
 */
public final class Safety {

    public static final String RESOURCE = "config/safety.properties";

    /** Tunables. */
    public record Config(
            double spfA,
            double spfB,
            double spfC,
            double skewCoefficient,
            double cmfRoundabout,
            Map<MeasureType, Double> cmfMeasure,
            double eventCompression,
            double clearMinClockHours,
            double clearMaxClockHours,
            double blockedCapacityFactor,
            double angleShare,
            double angleSharePerDegree,
            double rearEndShareOfRest,
            double injuryAngle,
            double injuryRearEnd,
            double injurySideswipe,
            double pointsNeutral,
            double pointsImprovement,
            double pointsPerCrash,
            double pointsPerInjury,
            double windowClockHours) {

        public static Config load() {
            return from(Props.load(RESOURCE));
        }

        public static Config from(Props p) {
            Map<MeasureType, Double> cmf = new EnumMap<>(MeasureType.class);
            for (MeasureType t : MeasureType.values()) {
                if (p.has("cmf." + t.name())) {
                    cmf.put(t, p.number("cmf." + t.name()));
                }
            }
            return new Config(
                    p.number("spf.a"), p.number("spf.b"), p.number("spf.c"),
                    p.number("skew.coefficient"),
                    p.number("cmf.roundabout"),
                    Map.copyOf(cmf),
                    p.number("events.compression"),
                    p.number("events.clearMinClockHours"),
                    p.number("events.clearMaxClockHours"),
                    p.number("events.blockedCapacityFactor"),
                    p.number("events.angleShare"),
                    p.number("events.angleSharePerDegree"),
                    p.number("events.rearEndShareOfRest"),
                    p.number("events.injuryAngle"),
                    p.number("events.injuryRearEnd"),
                    p.number("events.injurySideswipe"),
                    p.number("points.neutral"),
                    p.number("points.improvement"),
                    p.number("points.perCrash"),
                    p.number("points.perInjury"),
                    p.number("windowClockHours"));
        }

        /** Crash modification factor of a measure while it is in place (1 if it has none). */
        public double cmf(MeasureType type) {
            return cmfMeasure.getOrDefault(type, 1.0);
        }
    }

    /** Crash types as police reports file them. */
    public enum CrashType {
        ANGLE("RIGHT-ANGLE"),
        REAR_END("REAR-END"),
        SIDESWIPE("SIDESWIPE"),
        /** A left turn across oncoming traffic: the scripted crash scene (see {@code sim.Scene}). */
        LEFT_TURN("LEFT TURN");

        private final String label;

        CrashType(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * One crash during play.
     *
     * @param clearTick session tick when the scene is cleared and the lane reopens
     */
    public record Crash(int intersection, long tick, CrashType type, boolean injury, long clearTick) {

        public boolean activeAt(long sessionTick) {
            return sessionTick < clearTick;
        }
    }

    private Safety() {
    }

    /** Annual average daily traffic of a stream: its demand curve summed over a day. */
    public static double aadt(CorridorSpec spec, double[] volumesByPeriod) {
        double sum = 0;
        int steps = 96;
        for (int k = 0; k < steps; k++) {
            sum += spec.demandVph(volumesByPeriod, (k + 0.5) * 24.0 / steps) * 24.0 / steps;
        }
        return sum;
    }

    /** AADT on the state route through an intersection, both directions. */
    public static double aadtMajor(CorridorSpec spec) {
        return aadt(spec, spec.eastboundVph()) + aadt(spec, spec.westboundVph());
    }

    /** AADT on the cross street at an intersection, both directions. */
    public static double aadtMinor(CorridorSpec spec, int intersection) {
        CorridorSpec.IntersectionSpec s = spec.intersections().get(intersection);
        return aadt(spec, s.northboundVph()) + aadt(spec, s.southboundVph());
    }

    /** Predicted crashes a year at a square, signalized intersection with no countermeasures. */
    public static double baseCrashesPerYear(Config c, double aadtMajor, double aadtMinor) {
        return Math.exp(c.spfA() + c.spfB() * Math.log(Math.max(1, aadtMajor))
                + c.spfC() * Math.log(Math.max(1, aadtMinor)));
    }

    /** Crash modification factor for a crossing this many degrees from square. */
    public static double skewFactor(Config c, double skewDeg) {
        return Math.exp(c.skewCoefficient() * Math.max(0, skewDeg));
    }

    /** Predicted crashes a year at an intersection as it stands. */
    public static double predicted(Config c, double base, double skewDeg, boolean roundabout, boolean cameras,
                                   boolean upgraded) {
        double n = base * skewFactor(c, skewDeg);
        if (roundabout) {
            n *= c.cmfRoundabout();
        }
        if (cameras && !roundabout) {
            n *= c.cmf(MeasureType.PHOTO_ENFORCEMENT);
        }
        if (upgraded && !roundabout) {
            n *= c.cmf(MeasureType.SAFETY_UPGRADE);
        }
        return n;
    }

    /** Probability of a crash event in one tick, given predicted crashes a year. */
    public static double chancePerTick(Config c, double crashesPerYear, int secondsPerClockHour) {
        return crashesPerYear * c.eventCompression() / (365.0 * 24.0 * secondsPerClockHour);
    }

    /** Rolls the type, injury and clearance time of a crash that has happened. */
    public static Crash roll(Config c, int intersection, long tick, double skewDeg, boolean roundabout, Rng rng,
                             int secondsPerClockHour) {
        double angle = roundabout ? 0.10 : Math.min(0.85, c.angleShare() + c.angleSharePerDegree() * skewDeg);
        double r = rng.nextDouble();
        CrashType type;
        if (r < angle) {
            type = CrashType.ANGLE;
        } else if (r < angle + (1 - angle) * c.rearEndShareOfRest()) {
            type = CrashType.REAR_END;
        } else {
            type = CrashType.SIDESWIPE;
        }
        double injuryChance = switch (type) {
            case ANGLE -> c.injuryAngle();
            case REAR_END -> c.injuryRearEnd();
            case SIDESWIPE -> c.injurySideswipe();
            case LEFT_TURN -> c.injuryAngle();
        };
        boolean injury = rng.nextDouble() < injuryChance;
        double hours = c.clearMinClockHours() + rng.nextDouble() * (c.clearMaxClockHours() - c.clearMinClockHours());
        if (injury) {
            hours += 0.5;
        }
        return new Crash(intersection, tick, type, injury, tick + Math.round(hours * secondsPerClockHour));
    }

    /**
     * Safety score, 0..100: how far predicted crashes on the corridor have come down since the
     * start, less the crashes people have just seen.
     */
    public static double score(Config c, double predictedNow, double predictedAtStart, int recentCrashes,
                               int recentInjuryCrashes) {
        double improvement = predictedAtStart <= 0 ? 0 : 1 - predictedNow / predictedAtStart;
        double s = c.pointsNeutral() + c.pointsImprovement() * improvement - c.pointsPerCrash() * recentCrashes
                - c.pointsPerInjury() * recentInjuryCrashes;
        return Math.max(0, Math.min(100, s));
    }
}

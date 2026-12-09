package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.util.Props;

/** Flow-model constants, read from {@code config/sim.properties}. */
public record SimConfig(
        double saturationFlowVphPerLane,
        double jamSpacingMeters,
        int yellowSeconds,
        int allRedSeconds,
        int minCycleSeconds,
        int maxCycleSeconds,
        double minSplit,
        double maxSplit,
        double roundaboutCapacityVphPerLane,
        double roundaboutConflictDecay,
        double roundaboutRateSmoothingSeconds,
        double roundaboutNominalConflictVph,
        int secondsPerClockHour,
        int statsBucketSeconds,
        double waveQueueToleranceSeconds,
        double noiseSigma,
        int noiseBlockSeconds,
        double noisePersistence,
        double inducedElasticity,
        double inducedLagClockHours,
        double inducedMinMultiplier,
        double inducedMaxMultiplier) {

    public static final String RESOURCE = "config/sim.properties";

    public static SimConfig load() {
        return from(Props.load(RESOURCE));
    }

    public static SimConfig from(Props p) {
        return new SimConfig(
                p.number("saturationFlowVphPerLane"),
                p.number("jamSpacingMeters"),
                p.integer("signal.yellowSeconds"),
                p.integer("signal.allRedSeconds"),
                p.integer("signal.minCycleSeconds"),
                p.integer("signal.maxCycleSeconds"),
                p.number("signal.minSplit"),
                p.number("signal.maxSplit"),
                p.number("roundabout.entryCapacityVphPerLane"),
                p.number("roundabout.conflictDecay"),
                p.number("roundabout.rateSmoothingSeconds"),
                p.number("roundabout.nominalConflictVph"),
                p.integer("clock.secondsPerClockHour"),
                p.integer("stats.bucketSeconds"),
                p.number("wave.queueToleranceSeconds"),
                p.number("demand.noiseSigma"),
                p.integer("demand.noiseBlockSeconds"),
                p.number("demand.noisePersistence"),
                p.number("induced.elasticity"),
                p.number("induced.lagClockHours"),
                p.number("induced.minMultiplier"),
                p.number("induced.maxMultiplier"));
    }

    /** Lost time after each phase, seconds. */
    public int clearanceSeconds() {
        return yellowSeconds + allRedSeconds;
    }

    public double saturationFlowVpsPerLane() {
        return saturationFlowVphPerLane / 3600.0;
    }

    public int ticksPerDay() {
        return secondsPerClockHour * 24;
    }
}

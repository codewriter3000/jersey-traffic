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
        double inducedMaxMultiplier,
        double permittedLeftEquivalent,
        int sceneGreenLeadSeconds,
        double scenePoliceAfterMinutes,
        double sceneTowAfterMinutes,
        double sceneLoadMinutes,
        int sceneHoldLeadSeconds,
        int sceneReopenSeconds,
        double scenePassFactor,
        double sceneCrossFactor,
        int scenePoliceCycleSeconds,
        double scenePoliceMainSplit,
        int sceneNoticeSeconds,
        double slipCapacityVph,
        double turnLaneFactor,
        double slipAccessMeters,
        double sneakLeftFactor,
        double gapQueueVehicles,
        double sneakersPerCycle,
        double sharedRightEquivalent) {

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
                p.number("induced.maxMultiplier"),
                p.number("signal.permittedLeftEquivalent"),
                p.integer("scene.greenLeadSeconds"),
                p.number("scene.policeAfterMinutes"),
                p.number("scene.towAfterMinutes"),
                p.number("scene.loadMinutes"),
                p.integer("scene.holdLeadSeconds"),
                p.integer("scene.reopenSeconds"),
                p.number("scene.passFactor"),
                p.number("scene.crossFactor"),
                p.integer("scene.policeCycleSeconds"),
                p.number("scene.policeMainSplit"),
                p.integer("scene.noticeSeconds"),
                p.number("design.slipCapacityVph", 1100),
                p.number("design.turnLaneFactor", 0.85),
                p.number("design.slipAccessMeters", 30),
                p.number("design.sneakLeftFactor", 0.12),
                p.number("design.gapQueueVehicles", 1),
                p.number("design.sneakersPerCycle", 2),
                p.number("design.sharedRightEquivalent", 1.6));
    }

    /** Lost time after each phase, seconds. */
    public int clearanceSeconds() {
        return yellowSeconds + allRedSeconds;
    }

    public double saturationFlowVpsPerLane() {
        return saturationFlowVphPerLane / 3600.0;
    }

    /** Traffic seconds (ticks) in a number of clock minutes. */
    public long ticksForClockMinutes(double minutes) {
        return Math.round(minutes * secondsPerClockHour / 60.0);
    }

    public int ticksPerDay() {
        return secondsPerClockHour * 24;
    }
}

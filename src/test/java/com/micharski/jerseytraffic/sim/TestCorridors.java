package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;
import com.micharski.jerseytraffic.util.Props;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Small synthetic corridors with constant demand, so flow-model tests can reason in closed form. */
public final class TestCorridors {

    private TestCorridors() {
    }

    /** Shipped constants with demand noise and induced demand switched off. */
    public static SimConfig quiet() {
        return config("demand.noiseSigma", "0", "induced.elasticity", "0");
    }

    /** Shipped constants with the given key/value overrides. */
    public static SimConfig config(String... keyValues) {
        Props p = Props.load(SimConfig.RESOURCE);
        for (int i = 0; i < keyValues.length; i += 2) {
            p = p.with(keyValues[i], keyValues[i + 1]);
        }
        return SimConfig.from(p);
    }

    public static Map<DayPeriod, Curve> flatCurves() {
        Map<DayPeriod, Curve> curves = new EnumMap<>(DayPeriod.class);
        for (DayPeriod p : DayPeriod.values()) {
            double v = p == DayPeriod.AM_RUSH ? 1.0 : 0.0;
            curves.put(p, new Curve(new double[] {0, 24}, new double[] {v, v}));
        }
        return curves;
    }

    private static double[] constant(double vph) {
        return new double[] {vph, 0, 0, 0};
    }

    /**
     * A corridor of {@code n} identical signals with constant demand and no jughandles.
     * All arterial traffic goes straight through; cross traffic goes straight across.
     */
    public static CorridorSpec straight(int n, double segmentM, SignalPlan plan, double ebVph, double wbVph,
                                        double crossVph) {
        return build(n, segmentM, plan, ebVph, wbVph, crossVph, 0, 0, 0, 0);
    }

    public static CorridorSpec build(int n, double segmentM, SignalPlan plan, double ebVph, double wbVph,
                                     double crossVph, double right, double jug, double crossEast, double crossWest) {
        List<IntersectionSpec> nodes = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            nodes.add(new IntersectionSpec("X" + (i + 1), 2, 1, plan, right, jug, crossEast, crossWest,
                    constant(crossVph), constant(crossVph)));
        }
        double[] segments = new double[n - 1];
        java.util.Arrays.fill(segments, segmentM);
        return new CorridorSpec("TEST", 20, 400, 300, segments, nodes, flatCurves(), constant(ebVph), constant(wbVph));
    }

    /**
     * A corridor of {@code n} identical signals on a route the player can rebuild: a painted
     * median, no jughandles, and the plain two-stage design at every intersection.
     */
    public static CorridorSpec designed(int n, double segmentM, SignalPlan plan, double ebVph, double wbVph,
                                        double crossVph, double right, double left, double crossEast,
                                        double crossWest) {
        List<IntersectionSpec> nodes = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            nodes.add(new IntersectionSpec("X" + (i + 1), 2, 1, plan, right, left, crossEast, crossWest,
                    constant(crossVph), constant(crossVph), 0, IntersectionDesign.standard(2, 1)));
        }
        double[] segments = new double[n - 1];
        java.util.Arrays.fill(segments, segmentM);
        return new CorridorSpec("TEST", 20, 400, 300, segments, nodes, flatCurves(), constant(ebVph),
                constant(wbVph), false, false, true);
    }

    public static FlowSimulation sim(SimConfig cfg, CorridorSpec spec) {
        return new FlowSimulation(cfg, spec, 8.0, 42L);
    }
}

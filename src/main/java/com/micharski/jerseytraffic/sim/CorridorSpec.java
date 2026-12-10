package com.micharski.jerseytraffic.sim;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable description of a signalized corridor: an east-west state route crossed by a row
 * of local streets. Intersections are listed west to east.
 *
 * @param routeName        e.g. "RTE 61"
 * @param freeSpeedMps     free-flow speed on every segment
 * @param entryLengthM     length of the arterial approach before the first and last signal
 * @param crossLengthM     length of each cross-street approach
 * @param segmentLengthsM  distance between consecutive intersections (size n - 1)
 * @param intersections    west to east
 * @param curves           one demand curve per day period
 * @param eastboundVph     arterial demand entering at the west end, one value per {@link DayPeriod}
 * @param westboundVph     arterial demand entering at the east end, one value per {@link DayPeriod}
 * @param divided          true if the state route has a median barrier between its two directions;
 *                         false for an undivided road with a double yellow centre line
 * @param jughandles       true if left turns off the state route at a signal are made by jughandle;
 *                         false if they are made at the intersection, from the inside lane, across
 *                         oncoming traffic
 * @param flushMedian      true for a route the player can rebuild: its two directions are separated
 *                         by a 12 ft painted median that left-turn bays are cut into, and every
 *                         intersection has an {@link IntersectionDesign}
 */
public record CorridorSpec(
        String routeName,
        double freeSpeedMps,
        double entryLengthM,
        double crossLengthM,
        double[] segmentLengthsM,
        List<IntersectionSpec> intersections,
        Map<DayPeriod, Curve> curves,
        double[] eastboundVph,
        double[] westboundVph,
        boolean divided,
        boolean jughandles,
        boolean flushMedian) {

    /** A state route as built: its layout is fixed. */
    public CorridorSpec(String routeName, double freeSpeedMps, double entryLengthM, double crossLengthM,
                        double[] segmentLengthsM, List<IntersectionSpec> intersections,
                        Map<DayPeriod, Curve> curves, double[] eastboundVph, double[] westboundVph,
                        boolean divided, boolean jughandles) {
        this(routeName, freeSpeedMps, entryLengthM, crossLengthM, segmentLengthsM, intersections, curves,
                eastboundVph, westboundVph, divided, jughandles, false);
    }

    /** A divided state route with jughandles, the New Jersey standard. */
    public CorridorSpec(String routeName, double freeSpeedMps, double entryLengthM, double crossLengthM,
                        double[] segmentLengthsM, List<IntersectionSpec> intersections,
                        Map<DayPeriod, Curve> curves, double[] eastboundVph, double[] westboundVph) {
        this(routeName, freeSpeedMps, entryLengthM, crossLengthM, segmentLengthsM, intersections, curves,
                eastboundVph, westboundVph, true, true);
    }

    public CorridorSpec {
        if (intersections.size() < 2) {
            throw new IllegalArgumentException("a corridor needs at least two intersections");
        }
        if (segmentLengthsM.length != intersections.size() - 1) {
            throw new IllegalArgumentException("need one segment length between each pair of intersections");
        }
        if (curves.size() != DayPeriod.values().length) {
            throw new IllegalArgumentException("need a demand curve for every day period");
        }
        requirePeriods(eastboundVph, "eastbound");
        requirePeriods(westboundVph, "westbound");
        intersections = List.copyOf(intersections);
        curves = new EnumMap<>(curves);
        if (flushMedian && (divided || jughandles)) {
            throw new IllegalArgumentException("a route with a painted median has no barrier and no jughandles");
        }
        for (IntersectionSpec is : intersections) {
            if (flushMedian != (is.design() != null)) {
                throw new IllegalArgumentException("intersections have a design on a rebuildable route, and only there");
            }
        }
    }

    static void requirePeriods(double[] v, String what) {
        if (v.length != DayPeriod.values().length) {
            throw new IllegalArgumentException(what + " demand needs one value per day period");
        }
    }

    public int size() {
        return intersections.size();
    }

    /** True if the player can rebuild this route's intersections ({@link #flushMedian}). */
    public boolean designed() {
        return flushMedian;
    }

    /** Length of each approach to an intersection, metres, in {@link Direction} order. */
    public double[] approachLengthsM(int i) {
        double eb = i == 0 ? entryLengthM : segmentLengthsM[i - 1];
        double wb = i == size() - 1 ? entryLengthM : segmentLengthsM[i];
        return new double[] {eb, wb, crossLengthM, crossLengthM};
    }

    /** Free-flow travel time of the segment between intersection {@code i} and {@code i + 1}. */
    public int segmentTravelSeconds(int i) {
        return travelSeconds(segmentLengthsM[i]);
    }

    public int travelSeconds(double lengthM) {
        return Math.max(1, (int) Math.round(lengthM / freeSpeedMps));
    }

    /** Demand in vehicles per hour for a stream at a clock hour: sum of period curves times volumes. */
    public double demandVph(double[] volumesByPeriod, double hour) {
        double sum = 0;
        for (DayPeriod p : DayPeriod.values()) {
            sum += curves.get(p).at(hour) * volumesByPeriod[p.ordinal()];
        }
        return Math.max(0, sum);
    }

    /** The period whose curve is strongest at this hour; used for labels and per-period statistics. */
    public DayPeriod periodAt(double hour) {
        DayPeriod best = DayPeriod.OVERNIGHT;
        double bestValue = -1;
        for (DayPeriod p : DayPeriod.values()) {
            double v = curves.get(p).at(hour);
            if (v > bestValue) {
                bestValue = v;
                best = p;
            }
        }
        return best;
    }

    /**
     * One intersection of the state route with a local street.
     *
     * @param name            short cross-street name, e.g. "CR 613"
     * @param mainLanes       through lanes per direction on the state route approaches
     * @param crossLanes      lanes on each cross-street approach
     * @param defaultPlan     signal timing at the start of the level
     * @param rightShare      share of arterial arrivals turning right onto the cross street
     * @param jughandleShare  share of arterial arrivals turning left. With jughandles they leave the
     *                        mainline before the stop line and cross with the side-street phase;
     *                        without, they turn at the intersection
     * @param crossToEastShare share of cross-street discharge turning onto the eastbound route
     * @param crossToWestShare share of cross-street discharge turning onto the westbound route
     * @param northboundVph   cross-street demand heading north, one value per {@link DayPeriod}
     * @param southboundVph   cross-street demand heading south, one value per {@link DayPeriod}
     * @param skewDeg         how far the cross street is from square to the route, degrees (0 = a
     *                        right-angle crossing; 40 = the streets meet at 50 degrees)
     * @param design          the layout and phasing at the start, on a route the player can rebuild;
     *                        null elsewhere
     */
    public record IntersectionSpec(
            String name,
            int mainLanes,
            int crossLanes,
            SignalPlan defaultPlan,
            double rightShare,
            double jughandleShare,
            double crossToEastShare,
            double crossToWestShare,
            double[] northboundVph,
            double[] southboundVph,
            double skewDeg,
            IntersectionDesign design) {

        /** An intersection whose layout is fixed. */
        public IntersectionSpec(String name, int mainLanes, int crossLanes, SignalPlan defaultPlan,
                                double rightShare, double jughandleShare, double crossToEastShare,
                                double crossToWestShare, double[] northboundVph, double[] southboundVph,
                                double skewDeg) {
            this(name, mainLanes, crossLanes, defaultPlan, rightShare, jughandleShare, crossToEastShare,
                    crossToWestShare, northboundVph, southboundVph, skewDeg, null);
        }

        /** A square crossing. */
        public IntersectionSpec(String name, int mainLanes, int crossLanes, SignalPlan defaultPlan,
                                double rightShare, double jughandleShare, double crossToEastShare,
                                double crossToWestShare, double[] northboundVph, double[] southboundVph) {
            this(name, mainLanes, crossLanes, defaultPlan, rightShare, jughandleShare, crossToEastShare,
                    crossToWestShare, northboundVph, southboundVph, 0);
        }

        public IntersectionSpec {
            if (skewDeg < 0 || skewDeg > 50) {
                throw new IllegalArgumentException("skew must be 0 to 50 degrees");
            }
            if (mainLanes < 1 || crossLanes < 1) {
                throw new IllegalArgumentException("lanes must be at least 1");
            }
            if (rightShare < 0 || jughandleShare < 0 || rightShare + jughandleShare >= 1) {
                throw new IllegalArgumentException("arterial turn shares must leave some through traffic");
            }
            if (crossToEastShare < 0 || crossToWestShare < 0 || crossToEastShare + crossToWestShare > 1) {
                throw new IllegalArgumentException("cross-street turn shares must sum to at most 1");
            }
            requirePeriods(northboundVph, "northbound");
            requirePeriods(southboundVph, "southbound");
        }
    }
}

package com.micharski.jerseytraffic.sim;

/**
 * One directed approach to an intersection: a free-flow travel section feeding a queue at
 * the stop line. Volumes are fractional vehicles; there are no individual cars.
 *
 * <p>Vehicles entering now reach the stop line (or the back of the queue) after the free-flow
 * travel time. The queue discharges at the rate its intersection allows. Internal segments
 * have finite storage, so a long queue blocks the intersection upstream (spillback).
 */
public final class Link {

    /** Where a link's traffic comes from. */
    public enum Kind {
        /** Arterial approach fed from the edge of the map. */
        ARTERIAL_ENTRY,
        /** Arterial segment between two intersections. */
        ARTERIAL_INTERNAL,
        /** Cross-street approach fed from the edge of the map. */
        CROSS_ENTRY
    }

    private final int id;
    private final Kind kind;
    private final Direction direction;
    private final int intersection;
    private final double lengthM;
    private final int travelTicks;
    private final double[] transit;
    private int lanes;

    double inTransit;
    double queue;
    double cumIn;
    double cumSideIn;
    double cumOut;
    /** The part of {@link #cumOut} that left by the jughandle ramp before the stop line. */
    double cumPeel;
    /** Smoothed discharge rate, vehicles per second (used for roundabout conflicts). */
    double smoothedOutRate;
    /** Vehicles this approach may discharge in the current tick. */
    double capacityThisTick;
    /**
     * At an intersection the player can rebuild: the queue of each lane group, indexed by
     * {@link Turn} (left-turn bay, through lanes, right-turn bay or slip lane), and what each may
     * discharge this tick. {@link #queue} is always their sum. Null on a fixed layout.
     */
    double[] groupQueue;
    double[] groupCapacity;

    Link(int id, Kind kind, Direction direction, int intersection, double lengthM, int travelTicks, int lanes) {
        this.id = id;
        this.kind = kind;
        this.direction = direction;
        this.intersection = intersection;
        this.lengthM = lengthM;
        this.travelTicks = travelTicks;
        this.transit = new double[travelTicks];
        this.lanes = lanes;
    }

    /** Removes and returns the vehicles reaching the stop line this tick. */
    double popArrivals(long tick) {
        int slot = (int) (tick % travelTicks);
        double a = transit[slot];
        transit[slot] = 0;
        inTransit = Math.max(0, inTransit - a);
        return a;
    }

    /** Vehicles entering the upstream end during this tick; they arrive {@code travelTicks} later. */
    void enter(long tick, double vehicles) {
        if (vehicles <= 0) {
            return;
        }
        transit[(int) (tick % travelTicks)] += vehicles;
        inTransit += vehicles;
        cumIn += vehicles;
    }

    /** Vehicles joining the queue directly from the side (jughandle ramp). */
    void enterAtQueue(double vehicles) {
        if (vehicles <= 0) {
            return;
        }
        queue += vehicles;
        cumIn += vehicles;
        cumSideIn += vehicles;
    }

    void setLanes(int lanes) {
        this.lanes = lanes;
    }

    public int id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public Direction direction() {
        return direction;
    }

    /** Index of the intersection this approach feeds. */
    public int intersection() {
        return intersection;
    }

    public double lengthM() {
        return lengthM;
    }

    public int travelTicks() {
        return travelTicks;
    }

    public int lanes() {
        return lanes;
    }

    /** Vehicles waiting at the stop line. */
    public double queue() {
        return queue;
    }

    /** Vehicles still travelling toward the stop line. */
    public double inTransit() {
        return inTransit;
    }

    /** Vehicles waiting in one lane group; 0 where the layout has no separate groups. */
    public double groupQueue(Turn turn) {
        return groupQueue == null ? 0 : groupQueue[turn.ordinal()];
    }

    public double occupancy() {
        return inTransit + queue;
    }

    /** All vehicles that ever entered this approach (upstream end plus jughandle). */
    public double cumulativeIn() {
        return cumIn;
    }

    /** The part of {@link #cumulativeIn()} that joined directly at the queue. */
    public double cumulativeSideIn() {
        return cumSideIn;
    }

    /** All vehicles that ever left this approach: across the stop line plus jughandle peel-offs. */
    public double cumulativeOut() {
        return cumOut;
    }

    /** The part of {@link #cumulativeOut()} that left by the jughandle ramp before reaching the stop line. */
    public double cumulativePeeled() {
        return cumPeel;
    }

    /** Vehicles that crossed the stop line into the intersection. */
    public double cumulativeServed() {
        return cumOut - cumPeel;
    }

    /** Vehicles that fit on the segment at jam density. */
    public double storageVehicles(double jamSpacingM) {
        return lengthM * lanes / jamSpacingM;
    }

    /** Physical length of the standing queue, metres (may exceed the drawn segment on entry links). */
    public double queueLengthM(double jamSpacingM) {
        return queue * jamSpacingM / lanes;
    }

    /** True if upstream discharge is limited by this segment's storage. */
    public boolean hasFiniteStorage() {
        return kind == Kind.ARTERIAL_INTERNAL;
    }
}

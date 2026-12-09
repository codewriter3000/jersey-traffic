package com.micharski.jerseytraffic.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Accumulates per-tick flow results into {@link Bucket}s. */
public final class StatsCollector {

    private final int nodes;
    private final int bucketTicks;
    private final List<Bucket> history = new ArrayList<>();

    private long bucketStart;
    private int ticksInBucket;
    private DayPeriod bucketPeriod = DayPeriod.OVERNIGHT;
    private double delay;
    private double served;
    private double queueRatioSum;
    private double waveArrivals;
    private double waveHits;
    private double entered;
    private double[] nodeDelay;
    private double[] nodeServed;
    private double[] nodeStopped;

    StatsCollector(int nodes, int bucketTicks) {
        this.nodes = nodes;
        this.bucketTicks = bucketTicks;
        resetBucket(0);
    }

    private void resetBucket(long start) {
        bucketStart = start;
        ticksInBucket = 0;
        delay = 0;
        served = 0;
        queueRatioSum = 0;
        waveArrivals = 0;
        waveHits = 0;
        entered = 0;
        nodeDelay = new double[nodes];
        nodeServed = new double[nodes];
        nodeStopped = new double[nodes];
    }

    void recordEntered(double vehicles) {
        entered += vehicles;
    }

    void recordArrival(int node, double arrived, double passedWithoutStopping, boolean platooned) {
        nodeStopped[node] += arrived - passedWithoutStopping;
        if (platooned) {
            waveArrivals += arrived;
            waveHits += passedWithoutStopping;
        }
    }

    void recordServed(int node, double vehicles) {
        served += vehicles;
        nodeServed[node] += vehicles;
    }

    void recordQueued(int node, double queuedVehicles) {
        delay += queuedVehicles;
        nodeDelay[node] += queuedVehicles;
    }

    /** Called once per tick after all flows are settled. */
    void endTick(long tick, double meanQueueRatio, DayPeriod period) {
        if (ticksInBucket == 0) {
            bucketPeriod = period;
        }
        queueRatioSum += meanQueueRatio;
        ticksInBucket++;
        if (ticksInBucket >= bucketTicks) {
            history.add(new Bucket(bucketStart, ticksInBucket, bucketPeriod, delay, served, queueRatioSum,
                    waveArrivals, waveHits, entered, nodeDelay, nodeServed, nodeStopped));
            resetBucket(tick + 1);
        }
    }

    public int bucketTicks() {
        return bucketTicks;
    }

    /** Completed buckets, oldest first. */
    public List<Bucket> history() {
        return Collections.unmodifiableList(history);
    }

    /** The most recent {@code count} completed buckets (fewer if not enough exist yet). */
    public List<Bucket> recent(int count) {
        int from = Math.max(0, history.size() - count);
        return Collections.unmodifiableList(history.subList(from, history.size()));
    }

    public Bucket latest() {
        return history.isEmpty() ? null : history.get(history.size() - 1);
    }

    /** Average delay per vehicle at one intersection over the given buckets, seconds. */
    public static double nodeAvgDelay(List<Bucket> buckets, int node) {
        double d = 0;
        double s = 0;
        for (Bucket b : buckets) {
            d += b.nodeDelay()[node];
            s += b.nodeServed()[node];
        }
        return d / Math.max(1.0, s);
    }

    /** Highway Capacity Manual level of service for a signalized intersection's control delay. */
    public static char levelOfService(double avgDelaySeconds) {
        if (avgDelaySeconds <= 10) {
            return 'A';
        }
        if (avgDelaySeconds <= 20) {
            return 'B';
        }
        if (avgDelaySeconds <= 35) {
            return 'C';
        }
        if (avgDelaySeconds <= 55) {
            return 'D';
        }
        if (avgDelaySeconds <= 80) {
            return 'E';
        }
        return 'F';
    }
}

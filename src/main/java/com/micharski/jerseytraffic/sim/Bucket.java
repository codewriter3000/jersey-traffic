package com.micharski.jerseytraffic.sim;

import java.util.List;

/**
 * Corridor statistics for one fixed span of traffic time (see {@code stats.bucketSeconds}).
 *
 * @param startTick      first tick covered
 * @param ticks          number of ticks covered
 * @param period         day period at the start of the bucket
 * @param delayVehSec    vehicle-seconds spent queued at stop lines
 * @param served         vehicles discharged across stop lines
 * @param queueRatioSum  per-tick mean of queue length over approach length, summed over ticks
 * @param waveArrivals   arterial vehicles arriving at a signal from an upstream signal
 * @param waveHits       the part of {@code waveArrivals} that passed without stopping
 * @param entered        vehicles that entered the map
 * @param nodeDelay      {@code delayVehSec} split by intersection
 * @param nodeServed     {@code served} split by intersection
 * @param nodeStopped    vehicles that had to stop, by intersection
 */
public record Bucket(
        long startTick,
        int ticks,
        DayPeriod period,
        double delayVehSec,
        double served,
        double queueRatioSum,
        double waveArrivals,
        double waveHits,
        double entered,
        double[] nodeDelay,
        double[] nodeServed,
        double[] nodeStopped) {

    /** Average control delay per vehicle per intersection, seconds. */
    public double avgDelay() {
        return delayVehSec / Math.max(1.0, served);
    }

    /** Mean queue length as a share of approach length, 0..1. */
    public double queueRatio() {
        return ticks == 0 ? 0 : queueRatioSum / ticks;
    }

    /** Share of platooned arterial arrivals that met a green with room to pass, 0..1. */
    public double hitRate() {
        return waveArrivals < 1e-9 ? 1.0 : waveHits / waveArrivals;
    }

    /**
     * Totals over several buckets. Delay and hit rate are naturally volume-weighted; the queue
     * ratio is weighted by vehicles served so empty overnight hours do not dilute rush hours.
     */
    public record Aggregate(double delayVehSec, double served, double queueRatio,
                            double waveArrivals, double waveHits, int buckets) {

        public static final Aggregate EMPTY = new Aggregate(0, 0, 0, 0, 0, 0);

        public static Aggregate of(List<Bucket> buckets) {
            double delay = 0;
            double served = 0;
            double ratioWeighted = 0;
            double arrivals = 0;
            double hits = 0;
            for (Bucket b : buckets) {
                delay += b.delayVehSec();
                served += b.served();
                ratioWeighted += b.queueRatio() * b.served();
                arrivals += b.waveArrivals();
                hits += b.waveHits();
            }
            double ratio = served < 1e-9 ? 0 : ratioWeighted / served;
            return new Aggregate(delay, served, ratio, arrivals, hits, buckets.size());
        }

        public double avgDelay() {
            return delayVehSec / Math.max(1.0, served);
        }

        public double hitRate() {
            return waveArrivals < 1e-9 ? 1.0 : waveHits / waveArrivals;
        }
    }
}

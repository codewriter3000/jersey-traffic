package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.util.Props;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Congestion index, 0 (free flow) to 100 (gridlock). The formula and its weights are read
 * from {@code config/congestion.properties}; this class only supplies the measured inputs.
 */
public final class CongestionMetric {

    public static final String RESOURCE = "config/congestion.properties";
    public static final String DELAY = "delay";
    public static final String QUEUE = "queue";
    public static final String WAVE = "wave";

    private final Expression formula;
    private final Map<String, Double> constants = new HashMap<>();
    private final int liveWindowBuckets;

    private CongestionMetric(Props p) {
        this.formula = Expression.compile(p.string("formula"));
        for (Map.Entry<String, String> e : p.asMap().entrySet()) {
            if (e.getKey().equals("formula")) {
                continue;
            }
            constants.put(e.getKey(), p.number(e.getKey()));
        }
        for (String v : formula.variables()) {
            boolean input = v.equals(DELAY) || v.equals(QUEUE) || v.equals(WAVE);
            if (!input && !constants.containsKey(v)) {
                throw new IllegalStateException(p.source() + ": formula uses '" + v + "' but no such key is defined");
            }
        }
        this.liveWindowBuckets = p.integer("live_window_buckets");
    }

    public static CongestionMetric load() {
        return new CongestionMetric(Props.load(RESOURCE));
    }

    public static CongestionMetric from(Props p) {
        return new CongestionMetric(p);
    }

    /**
     * @param avgDelaySeconds average delay per vehicle per intersection
     * @param queueRatio      mean queue length over approach length, 0..1
     * @param hitRate         green-wave hit rate, 0..1
     */
    public double index(double avgDelaySeconds, double queueRatio, double hitRate) {
        Map<String, Double> values = new HashMap<>(constants);
        values.put(DELAY, avgDelaySeconds);
        values.put(QUEUE, queueRatio);
        values.put(WAVE, hitRate);
        double v = formula.evaluate(values);
        return Math.max(0, Math.min(100, v));
    }

    public double index(Bucket b) {
        return index(b.avgDelay(), b.queueRatio(), b.hitRate());
    }

    public double index(Bucket.Aggregate a) {
        return a.buckets() == 0 ? 0 : index(a.avgDelay(), a.queueRatio(), a.hitRate());
    }

    public double index(List<Bucket> buckets) {
        return index(Bucket.Aggregate.of(buckets));
    }

    /** Index over the most recent buckets, for the on-screen gauge. */
    public double live(StatsCollector stats) {
        return index(stats.recent(liveWindowBuckets));
    }

    public int liveWindowBuckets() {
        return liveWindowBuckets;
    }

    public String formulaSource() {
        return formula.source();
    }

    public double constant(String name) {
        Double v = constants.get(name);
        if (v == null) {
            throw new IllegalArgumentException("no congestion constant '" + name + "'");
        }
        return v;
    }
}

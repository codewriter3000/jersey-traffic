package com.micharski.jerseytraffic.sim;

/**
 * Small seeded generator (SplitMix64). Written out rather than using {@code java.util.Random}
 * so headless runs produce identical numbers on every JVM and on a native image.
 */
public final class Rng {

    private long state;

    public Rng(long seed) {
        this.state = seed;
    }

    /** Independent stream derived from this seed and a label, so one consumer cannot perturb another. */
    public static Rng stream(long seed, String label) {
        long h = seed ^ 0x9E3779B97F4A7C15L;
        for (int i = 0; i < label.length(); i++) {
            h = (h ^ label.charAt(i)) * 0x100000001B3L;
        }
        Rng r = new Rng(h);
        r.nextLong();
        return r;
    }

    public long nextLong() {
        long z = (state += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** Uniform in [0, 1). */
    public double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    /** Approximately standard normal (sum of twelve uniforms); avoids platform math calls. */
    public double nextGaussian() {
        double sum = 0;
        for (int i = 0; i < 12; i++) {
            sum += nextDouble();
        }
        return sum - 6.0;
    }

    public boolean chance(double probability) {
        return nextDouble() < probability;
    }
}

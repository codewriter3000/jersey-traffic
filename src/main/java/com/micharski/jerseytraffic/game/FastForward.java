package com.micharski.jerseytraffic.game;

/**
 * Fast forward: covers a fixed number of simulation ticks in a fixed real time, speeding up
 * smoothly from the speed the player was at and slowing down smoothly to 1x as it lands.
 *
 * <h2>The speed curve</h2>
 * With {@code u = t / T} the fraction of the real time {@code T} gone, the rate in ticks per
 * real second is
 * <pre>
 *   r(u) = r0 (1 - s(u)) + r1 s(u) + A b(u)
 *   s(u) = 3u^2 - 2u^3              smoothstep: hands the base rate over from r0 to r1
 *   b(u) = 30 u^2 (1 - u)^2         a bump: 0 at both ends, area 1 over [0, 1], peak 30/16 at u = 1/2
 * </pre>
 * {@code s} and {@code b} both have zero slope at {@code u = 0} and {@code u = 1}, so the rate
 * starts exactly at {@code r0}, ends exactly at {@code r1}, and the acceleration is zero at both
 * ends: no jolt going in or coming out. Integrating, the ticks covered after time {@code t} are
 * <pre>
 *   P(u) = T [ r0 (u - S(u)) + r1 S(u) + A B(u) ]
 *   S(u) = u^3 - u^4 / 2             (integral of s; S(1) = 1/2)
 *   B(u) = 10u^3 - 15u^4 + 6u^5      (integral of b, the smootherstep; B(1) = 1)
 * </pre>
 * so {@code P(1) = T (r0 + r1) / 2 + T A}. Landing on exactly {@code N} ticks fixes the bump's
 * size: {@code A = N / T - (r0 + r1) / 2}. For 24 clock hours (4,320 ticks) in 5 s from 1x
 * (6 ticks a second) to 1x, {@code A = 858} and the peak, half way through, is
 * {@code 6 + 858 * 30/16 = 1,615} ticks a second: about 270x.
 *
 * <p>{@code A} must not be negative, or the rate would dip below the base and could even run
 * backwards. That only happens when there is less to cover than plain play would cover in
 * {@code T} (a few seconds of contract left), and then the time is shortened to
 * {@code N / ((r0 + r1) / 2)} so that {@code A = 0}.
 *
 * <p>The screen asks for the position each frame ({@link #advance}) rather than integrating the
 * rate, so it lands on the tick and on time however uneven the frames are.
 */
public final class FastForward {

    /** Real seconds a fast forward takes. */
    public static final double SECONDS = 5.0;
    /** Clock hours one press covers, unless the contract closes sooner. */
    public static final double CLOCK_HOURS = 24.0;

    private final long ticks;
    private final double seconds;
    private final double startRate;
    private final double endRate;
    private final double bump;
    private double elapsed;
    private long done;

    /**
     * @param ticks     simulation ticks to cover
     * @param startRate ticks per real second when it starts (0 if paused)
     * @param endRate   ticks per real second when it lands
     * @param seconds   real seconds to take (shortened if even plain play would be quicker)
     */
    public FastForward(long ticks, double startRate, double endRate, double seconds) {
        if (ticks < 0 || startRate < 0 || endRate < 0 || seconds <= 0) {
            throw new IllegalArgumentException("ticks, rates and time must not be negative");
        }
        this.ticks = ticks;
        this.startRate = startRate;
        this.endRate = endRate;
        double base = (startRate + endRate) / 2;
        this.seconds = base > 0 ? Math.min(seconds, ticks / base) : seconds;
        this.bump = this.seconds > 0 ? Math.max(0, ticks / this.seconds - base) : 0;
    }

    /** Ticks this fast forward covers in all. */
    public long ticks() {
        return ticks;
    }

    /** Real seconds it takes. */
    public double seconds() {
        return seconds;
    }

    /** Ticks covered after {@code t} real seconds (fractional). */
    public double position(double t) {
        if (seconds <= 0 || t >= seconds) {
            return ticks;
        }
        if (t <= 0) {
            return 0;
        }
        double u = t / seconds;
        double u3 = u * u * u;
        double bigS = u3 - u3 * u / 2;
        double bigB = u3 * (10 - 15 * u + 6 * u * u);
        return Math.min(ticks, seconds * (startRate * (u - bigS) + endRate * bigS + bump * bigB));
    }

    /** Ticks per real second at {@code t} real seconds. */
    public double rate(double t) {
        if (seconds <= 0 || t >= seconds) {
            return endRate;
        }
        if (t <= 0) {
            return startRate;
        }
        double u = t / seconds;
        double s = u * u * (3 - 2 * u);
        double b = 30 * u * u * (1 - u) * (1 - u);
        return startRate * (1 - s) + endRate * s + bump * b;
    }

    /** The fastest it runs, in ticks per real second. */
    public double peakRate() {
        double peak = Math.max(startRate, endRate);
        for (int k = 1; k < 200; k++) {
            peak = Math.max(peak, rate(seconds * k / 200));
        }
        return peak;
    }

    /** Lets real time pass; returns the whole ticks now due. */
    public long advance(double dtSeconds) {
        elapsed += Math.max(0, dtSeconds);
        long due = (long) Math.floor(position(elapsed) + 1e-9);
        long step = Math.max(0, due - done);
        done += step;
        return step;
    }

    /** How far into the next tick it is, 0 to just under 1, for drawing cars between ticks. */
    public double fraction() {
        return Math.max(0, Math.min(0.999, position(elapsed) - done));
    }

    public double elapsed() {
        return elapsed;
    }

    /** True once every tick has been handed out. */
    public boolean finished() {
        return done >= ticks;
    }
}

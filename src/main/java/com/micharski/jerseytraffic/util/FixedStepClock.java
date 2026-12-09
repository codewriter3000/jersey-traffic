package com.micharski.jerseytraffic.util;

/**
 * Converts irregular wall-clock deltas into a whole number of fixed-size steps.
 *
 * <p>Two instances drive the game: one for simulation ticks and one for flipbook animation
 * frames. Neither is tied to the render pulse, so a slow or fast display changes how often
 * the canvas is repainted but never how far the simulation or the animation has advanced.
 */
public final class FixedStepClock {

    private final double stepSeconds;
    private final int maxStepsPerAdvance;
    private double accumulator;
    private long totalSteps;

    /**
     * @param stepsPerSecond     fixed rate at 1x speed
     * @param maxStepsPerAdvance cap per call, so a long stall cannot trigger a catch-up spiral
     */
    public FixedStepClock(double stepsPerSecond, int maxStepsPerAdvance) {
        if (stepsPerSecond <= 0 || maxStepsPerAdvance < 1) {
            throw new IllegalArgumentException("rate and cap must be positive");
        }
        this.stepSeconds = 1.0 / stepsPerSecond;
        this.maxStepsPerAdvance = maxStepsPerAdvance;
    }

    /**
     * Adds elapsed real time, scaled by {@code rate} (0 = paused), and returns how many whole
     * steps are now due. Time beyond the cap is dropped rather than carried over.
     */
    public int advance(double elapsedSeconds, double rate) {
        if (elapsedSeconds <= 0 || rate <= 0) {
            return 0;
        }
        accumulator += elapsedSeconds * rate;
        int steps = (int) Math.floor(accumulator / stepSeconds + 1e-9);
        if (steps > maxStepsPerAdvance) {
            steps = maxStepsPerAdvance;
            accumulator = 0;
        } else {
            accumulator -= steps * stepSeconds;
            if (accumulator < 0) {
                accumulator = 0;
            }
        }
        totalSteps += steps;
        return steps;
    }

    public long totalSteps() {
        return totalSteps;
    }

    public double stepSeconds() {
        return stepSeconds;
    }

    /**
     * How far real time has run into the next step, from 0 (a step just fired) up to but not
     * including 1. Drawing uses it to place moving things between the last two steps.
     */
    public double fraction() {
        return Math.max(0, Math.min(0.999, accumulator / stepSeconds));
    }

    public void reset() {
        accumulator = 0;
        totalSteps = 0;
    }
}

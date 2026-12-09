package com.micharski.jerseytraffic.sim;

import java.util.List;

/**
 * Piecewise-linear function of clock hour (0..24) that wraps at midnight.
 * Written in level files as {@code hour:value, hour:value, ...} in ascending hour order.
 */
public final class Curve {

    private final double[] hours;
    private final double[] values;

    public Curve(double[] hours, double[] values) {
        if (hours.length == 0 || hours.length != values.length) {
            throw new IllegalArgumentException("curve needs matching, non-empty points");
        }
        for (int i = 0; i < hours.length; i++) {
            if (hours[i] < 0 || hours[i] > 24 || (i > 0 && hours[i] <= hours[i - 1])) {
                throw new IllegalArgumentException("curve hours must ascend within 0..24");
            }
        }
        this.hours = hours.clone();
        this.values = values.clone();
    }

    public static Curve parse(List<String> points) {
        double[] h = new double[points.size()];
        double[] v = new double[points.size()];
        for (int i = 0; i < h.length; i++) {
            String[] parts = points.get(i).split(":");
            if (parts.length != 2) {
                throw new IllegalArgumentException("curve point must be hour:value, got " + points.get(i));
            }
            h[i] = Double.parseDouble(parts[0].trim());
            v[i] = Double.parseDouble(parts[1].trim());
        }
        return new Curve(h, v);
    }

    public double at(double hour) {
        double h = hour % 24.0;
        if (h < 0) {
            h += 24.0;
        }
        int n = hours.length;
        if (n == 1) {
            return values[0];
        }
        for (int i = 0; i < n - 1; i++) {
            if (h >= hours[i] && h <= hours[i + 1]) {
                return lerp(hours[i], values[i], hours[i + 1], values[i + 1], h);
            }
        }
        // Wrap segment between the last point and the first point of the next day.
        double h0 = hours[n - 1];
        double h1 = hours[0] + 24.0;
        double x = h < hours[0] ? h + 24.0 : h;
        return lerp(h0, values[n - 1], h1, values[0], x);
    }

    private static double lerp(double x0, double y0, double x1, double y1, double x) {
        if (x1 <= x0) {
            return y0;
        }
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0);
    }
}

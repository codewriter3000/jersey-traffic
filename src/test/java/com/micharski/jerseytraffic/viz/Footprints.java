package com.micharski.jerseytraffic.viz;

/** Vehicle footprints for overlap checks in tests. */
final class Footprints {

    private Footprints() {
    }

    static double length(VehicleVisualizer.Symbol s) {
        return s.kind().length();
    }

    static double width(VehicleVisualizer.Symbol s) {
        return s.kind().width();
    }

    /** True if two vehicles' footprints, shrunk by {@code shrink}, overlap (separating-axis test). */
    static boolean overlap(VehicleVisualizer.Symbol p, VehicleVisualizer.Symbol q, double shrink) {
        double[][] axes = new double[4][];
        VehicleVisualizer.Symbol[] both = {p, q};
        for (int k = 0; k < 2; k++) {
            double a = Math.toRadians(both[k].headingDeg());
            axes[2 * k] = new double[] {Math.cos(a), Math.sin(a)};
            axes[2 * k + 1] = new double[] {-Math.sin(a), Math.cos(a)};
        }
        double dx = q.x() - p.x();
        double dy = q.y() - p.y();
        for (double[] axis : axes) {
            double reach = 0;
            for (int k = 0; k < 2; k++) {
                double a = Math.toRadians(both[k].headingDeg());
                double hl = length(both[k]) * shrink / 2;
                double hw = width(both[k]) * shrink / 2;
                reach += hl * Math.abs(Math.cos(a) * axis[0] + Math.sin(a) * axis[1])
                        + hw * Math.abs(-Math.sin(a) * axis[0] + Math.cos(a) * axis[1]);
            }
            if (Math.abs(dx * axis[0] + dy * axis[1]) > reach) {
                return false;
            }
        }
        return true;
    }

}

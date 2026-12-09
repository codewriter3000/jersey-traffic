package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Direction;

import java.util.ArrayList;
import java.util.List;

/**
 * Where things sit on the drawing, in world units (y grows downward, north is up).
 *
 * <p>Every road is drawn to one length scale, {@link #WORLD_PER_METER}, so a queue of a given
 * number of vehicles is the same length on screen wherever it stands. Widths are exaggerated
 * (a lane is drawn 16 m wide) so lanes and vehicles stay legible. Plain Java; shared by
 * the vehicle visualizer, the renderer and hit-testing.
 *
 * <p>Lanes are drawn twice as wide as a car symbol, as on a real road (a 3.6 m lane, a 1.8 m car).
 */
public final class MapGeometry {

    /** Drawn width of one lane. */
    public static final double LANE = 24;
    /** Drawn width of the Jersey-barrier median. */
    public static final double MEDIAN = 6;
    /** Drawn shoulder outside the outermost lane. */
    public static final double SHOULDER = 4;
    /** World units drawn per metre along every road. */
    public static final double WORLD_PER_METER = 1.5;
    /** Margin around everything, for labels and dimension lines. */
    public static final double MARGIN = 110;
    /** Drawn length of a car symbol. A truck is {@link #TRUCK_LENGTH_RATIO} times longer. */
    public static final double VEHICLE_LENGTH = 24;
    public static final double TRUCK_LENGTH_RATIO = 1.25;
    /** Where a jughandle ramp leaves the state route, measured back from the stop line. */
    public static final double RAMP_DIVERGE = 175;
    /** Where a jughandle ramp meets the cross street, measured out from the state route's edge. */
    public static final double RAMP_JOIN = 130;

    /** A position and travel heading (degrees, 0 = east, 90 = south). */
    public record Pose(double x, double y, double headingDeg) {
    }

    /** Axis-aligned rectangle. */
    public record Bounds(double minX, double minY, double maxX, double maxY) {

        public double width() {
            return maxX - minX;
        }

        public double height() {
            return maxY - minY;
        }

        public boolean contains(double x, double y) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY;
        }
    }

    /**
     * A forward jughandle: leaves the state route on the right before the intersection, loops
     * round, and meets the cross street, where its traffic turns left to join the cross-street
     * approach. Positions along it are distances in world units from where it leaves the route.
     */
    public static final class Ramp {
        private final double[] xs;
        private final double[] ys;
        private final double[] cumulative;
        private final int roadwayPoints;

        Ramp(List<double[]> points, int roadwayPoints) {
            int k = points.size();
            xs = new double[k];
            ys = new double[k];
            cumulative = new double[k];
            for (int i = 0; i < k; i++) {
                xs[i] = points.get(i)[0];
                ys[i] = points.get(i)[1];
                if (i > 0) {
                    cumulative[i] = cumulative[i - 1] + Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]);
                }
            }
            this.roadwayPoints = roadwayPoints;
        }

        /** Path length from the diverge point to the cross-street lane it joins. */
        public double length() {
            return cumulative[cumulative.length - 1];
        }

        /** Pose at a distance along the ramp, clamped to its ends. */
        public Pose poseAt(double distance) {
            double d = Math.max(0, Math.min(length(), distance));
            int i = 1;
            while (i < cumulative.length - 1 && cumulative[i] < d) {
                i++;
            }
            double seg = cumulative[i] - cumulative[i - 1];
            double f = seg <= 1e-9 ? 0 : (d - cumulative[i - 1]) / seg;
            double x = xs[i - 1] + f * (xs[i] - xs[i - 1]);
            double y = ys[i - 1] + f * (ys[i] - ys[i - 1]);
            double heading = Math.toDegrees(Math.atan2(ys[i] - ys[i - 1], xs[i] - xs[i - 1]));
            return new Pose(x, y, heading);
        }

        /** Distance from the diverge point to the edge of the cross street, where ramp traffic waits to merge. */
        public double roadwayLength() {
            return cumulative[Math.max(0, roadwayPoints - 1)];
        }

        /** Points of the ramp roadway itself (diverge point to the edge of the cross street). */
        public List<double[]> roadway() {
            List<double[]> out = new ArrayList<>();
            for (int i = 0; i < roadwayPoints; i++) {
                out.add(new double[] {xs[i], ys[i]});
            }
            return out;
        }
    }

    private final CorridorSpec spec;
    private final int n;
    private final double[] nodeX;

    public MapGeometry(CorridorSpec spec) {
        this.spec = spec;
        this.n = spec.size();
        this.nodeX = new double[n];
        double x = 0;
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                x += spec.segmentLengthsM()[i - 1] * WORLD_PER_METER;
            }
            nodeX[i] = x;
        }
    }

    public int size() {
        return n;
    }

    public CorridorSpec spec() {
        return spec;
    }

    public double nodeX(int i) {
        return nodeX[i];
    }

    /** Drawn length of the state route beyond the first and last intersections. */
    public double entryStub() {
        return spec.entryLengthM() * WORLD_PER_METER;
    }

    /** Drawn length of each cross-street leg. */
    public double crossLeg() {
        return spec.crossLengthM() * WORLD_PER_METER;
    }

    /** Half-width of the cross street at an intersection (its box half-size along the route). */
    public double boxHalfX(int i) {
        return spec.intersections().get(i).crossLanes() * LANE + SHOULDER;
    }

    /** Half-width of the state route for a given number of lanes per direction. */
    public static double mainHalfWidth(int lanes) {
        return MEDIAN / 2 + lanes * LANE + SHOULDER;
    }

    /** Centre-line offset of a lane from the middle of the road; lane 0 is the innermost. */
    public static double mainLaneOffset(int lane) {
        return MEDIAN / 2 + LANE * (lane + 0.5);
    }

    public static double crossLaneOffset(int lane) {
        return LANE * (lane + 0.5);
    }

    /** X of the stop line of an arterial approach. */
    public double stopLineX(int node, Direction d) {
        return d == Direction.EB ? nodeX[node] - boxHalfX(node) : nodeX[node] + boxHalfX(node);
    }

    /** X where an arterial approach begins (upstream end). */
    public double approachStartX(int node, Direction d) {
        if (d == Direction.EB) {
            return node == 0 ? stopLineX(node, d) - entryStub() : nodeX[node - 1] + boxHalfX(node - 1);
        }
        return node == n - 1 ? stopLineX(node, d) + entryStub() : nodeX[node + 1] - boxHalfX(node + 1);
    }

    /** Drawn length of an approach, world units. */
    public double drawnLength(int node, Direction d) {
        return d.isArterial() ? Math.abs(stopLineX(node, d) - approachStartX(node, d)) : crossLeg();
    }

    /**
     * Pose of something on an approach.
     *
     * @param mainLanes lanes on the state route at this intersection (sets where cross-street stop lines sit)
     * @param fraction  0 at the stop line, 1 at the upstream end of the approach
     */
    public Pose onApproach(int node, Direction d, int lane, int mainLanes, double fraction) {
        return atDistance(node, d, lane, mainLanes, fraction * drawnLength(node, d));
    }

    /**
     * Pose on an approach at a distance (world units) back from the stop line. Distances past the
     * upstream end continue in a straight line, off the drawing.
     */
    public Pose atDistance(int node, Direction d, int lane, int mainLanes, double distance) {
        double half = mainHalfWidth(mainLanes);
        switch (d) {
            case EB:
                return new Pose(stopLineX(node, d) - distance, mainLaneOffset(lane), 0);
            case WB:
                return new Pose(stopLineX(node, d) + distance, -mainLaneOffset(lane), 180);
            case NB:
                return new Pose(nodeX[node] + crossLaneOffset(lane), half + distance, -90);
            default:
                return new Pose(nodeX[node] - crossLaneOffset(lane), -half - distance, 90);
        }
    }

    /** Where traffic leaves the map. */
    public enum ExitSide { EAST, WEST, NORTH, SOUTH }

    /** Drawn length of an exit leg. */
    public double exitLength(ExitSide side) {
        return side == ExitSide.EAST || side == ExitSide.WEST ? entryStub() : crossLeg();
    }

    /**
     * Pose of something leaving the map.
     *
     * @param node     intersection the exit leg belongs to (ignored for EAST/WEST)
     * @param fraction 0 at the intersection, 1 at the edge of the map
     */
    public Pose onExit(ExitSide side, int node, int lane, int mainLanes, double fraction) {
        double half = mainHalfWidth(mainLanes);
        double along = fraction * exitLength(side);
        switch (side) {
            case EAST:
                return new Pose(nodeX[n - 1] + boxHalfX(n - 1) + along, mainLaneOffset(lane), 0);
            case WEST:
                return new Pose(nodeX[0] - boxHalfX(0) - along, -mainLaneOffset(lane), 180);
            case NORTH:
                return new Pose(nodeX[node] + crossLaneOffset(lane), -half - along, -90);
            default:
                return new Pose(nodeX[node] - crossLaneOffset(lane), half + along, 90);
        }
    }

    /** The cross-street approach a jughandle from this arterial direction feeds. */
    public static Direction rampTarget(Direction arterial) {
        return arterial == Direction.EB ? Direction.NB : Direction.SB;
    }

    /**
     * The jughandle for one arterial direction at one intersection: eastbound traffic uses the
     * south-west ramp and joins the northbound approach; westbound uses the north-east ramp and
     * joins southbound.
     */
    public Ramp ramp(int node, Direction arterial, int mainLanes) {
        double s = arterial == Direction.EB ? 1 : -1;
        double x = nodeX[node];
        double cw = boxHalfX(node);
        double half = mainHalfWidth(mainLanes);
        double outerLane = mainLaneOffset(mainLanes - 1);
        double x0 = x - s * (cw + RAMP_DIVERGE);
        double y0 = s * outerLane;
        double y1 = s * (half + RAMP_JOIN);
        // Leave the route, swing out and round, and arrive square to the cross street.
        double c1x = x0 + s * 95;
        double c1y = s * (half + LANE * 0.6);
        double c2x = x - s * (cw + 170);
        double c2y = y1;
        double x3 = x - s * (cw + LANE * 0.3);
        List<double[]> pts = new ArrayList<>();
        int steps = 28;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1 - t;
            double bx = u * u * u * x0 + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * x3;
            double by = u * u * u * y0 + 3 * u * u * t * c1y + 3 * u * t * t * c2y + t * t * t * y1;
            pts.add(new double[] {bx, by});
        }
        int roadway = pts.size();
        // Left turn across the cross street into the approach lane.
        pts.add(new double[] {x + s * crossLaneOffset(0), y1});
        return new Ramp(pts, roadway);
    }

    /** Outer radius of the roundabout drawn at an intersection. */
    public static double roundaboutRadius(int mainLanes) {
        return mainHalfWidth(mainLanes) + LANE * 0.6;
    }

    /** Radius of the circulating lane's centre line. */
    public static double circulatingRadius(int mainLanes) {
        return roundaboutRadius(mainLanes) - LANE * 0.55;
    }

    /**
     * Distance to travel from {@code start} along {@code headingDeg} (or against it, when
     * {@code sign} is -1) to reach a circle of {@code radius} round the point (cx, cy) from the
     * inside; 0 if the start is already outside.
     */
    public static double distanceToLeaveCircle(Pose start, double sign, double cx, double cy, double radius) {
        double hx = sign * Math.cos(Math.toRadians(start.headingDeg()));
        double hy = sign * Math.sin(Math.toRadians(start.headingDeg()));
        double qx = start.x() - cx;
        double qy = start.y() - cy;
        double qq = qx * qx + qy * qy;
        if (qq >= radius * radius) {
            return 0;
        }
        double qh = qx * hx + qy * hy;
        return -qh + Math.sqrt(Math.max(0, qh * qh - qq + radius * radius));
    }

    /** Everything that is drawn, plus a margin. */
    public Bounds bounds() {
        double half = mainHalfWidth(3);
        return new Bounds(nodeX[0] - boxHalfX(0) - entryStub() - MARGIN, -half - crossLeg() - MARGIN,
                nodeX[n - 1] + boxHalfX(n - 1) + entryStub() + MARGIN, half + crossLeg() + MARGIN);
    }

    /**
     * Intersection under a point, or -1. An intersection can be hit anywhere within
     * {@code minRadius} world units of its centre, so the target never shrinks below a fingertip.
     */
    public int hitTest(double x, double y, double minRadius) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double radius = Math.max(minRadius, Math.max(boxHalfX(i), mainHalfWidth(2)) + 10);
            double d = Math.hypot(x - nodeX[i], y);
            if (d <= radius && d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }
}

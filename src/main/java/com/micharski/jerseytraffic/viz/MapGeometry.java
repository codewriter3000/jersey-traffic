package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;

import java.util.ArrayList;
import java.util.List;

/**
 * Where things sit on the drawing, in world units (y grows downward, north is up).
 *
 * <p>Everything is drawn to one scale, {@link #WORLD_PER_METER}: lengths, lane widths and vehicles
 * alike. Cross sections follow the AASHTO Green Book and NJDOT practice for a suburban state
 * route: 12 ft lanes, an 8 ft outside shoulder, a Jersey barrier median with 2 ft shy distance
 * (or, on an undivided route, a double yellow centre line),
 * curbed cross streets with 25 ft corner returns, and stop bars set back behind a 10 ft
 * crosswalk. Vehicles are the AASHTO design vehicles P (passenger car) and SU-30 (single-unit
 * truck). Plain Java; shared by the vehicle visualizer, the renderer and hit-testing.
 *
 * <p><b>Skewed crossings.</b> Positions are worked out on a square layout, where every cross
 * street meets the route at a right angle, and {@link #warp} turns them into drawing positions.
 * Round a skewed intersection the warp shears the drawing so the cross street leans by the skew
 * angle, and stretches it along the route by 1 / cos(skew) so the leaning street keeps its true
 * width: its lanes stay 12 ft wide, measured square to the lane. Lines along the route stay
 * straight, and the stretch fades out within {@link #WARP_REACH} of the centre; everything beyond
 * moves along the route as a whole. Cars therefore drive, queue and give way on the square
 * layout, and only their drawn positions and headings are warped.
 */
public final class MapGeometry {

    /** World units drawn per metre, in every direction. */
    public static final double WORLD_PER_METER = 1.5;
    private static final double M = WORLD_PER_METER;
    private static final double FT = 0.3048 * M;

    /** Travel lane, 12 ft. */
    public static final double LANE = 12 * FT;
    /** Outside shoulder of the state route, 8 ft, out to the curb. */
    public static final double SHOULDER = 8 * FT;
    /** Median of a divided state route: a 2 ft Jersey barrier with 2 ft shy distance either side. */
    public static final double MEDIAN = 6 * FT;
    /**
     * Centre of an undivided state route: a double yellow line, two 6 in lines 6 in apart. The
     * inside lanes are measured from its outer edges.
     */
    public static final double CENTRE_LINE = 1.5 * FT;
    /** Width of the Jersey barrier itself. */
    public static final double BARRIER = 2 * FT;
    /** Curb and gutter outside the outer lane of a cross street or ramp, 2 ft. */
    public static final double GUTTER = 2 * FT;
    /** Stop bar back from the edge of the crossing road: a 10 ft crosswalk and 4 ft clear. */
    public static final double STOP_SETBACK = 14 * FT;
    /** Width of a marked crosswalk. */
    public static final double CROSSWALK = 10 * FT;
    /** Curb return radius at the corners of an intersection and of a jughandle junction, 25 ft. */
    public static final double CORNER_RADIUS = 25 * FT;
    /** Jughandle ramp: one 16 ft turning-roadway lane between curbs. */
    public static final double RAMP_LANE = 16 * FT;
    public static final double RAMP_WIDTH = RAMP_LANE + 2 * GUTTER;
    /** Pavement markings (MUTCD): 6 in lines, 24 in stop bars, 10 ft stripes with 30 ft gaps. */
    public static final double LINE = 0.5 * FT;
    public static final double STOP_BAR = 2 * FT;
    public static final double DASH = 10 * FT;
    public static final double DASH_GAP = 30 * FT;
    /** AASHTO P design vehicle (passenger car): 19 ft by 7 ft. */
    public static final double CAR_LENGTH = 19 * FT;
    public static final double CAR_WIDTH = 7 * FT;
    /** AASHTO SU-30 design vehicle (single-unit truck): 30 ft by 8 ft. */
    public static final double TRUCK_LENGTH = 30 * FT;
    public static final double TRUCK_WIDTH = 8 * FT;
    /** A flatbed tow truck: 26 ft by 8 ft, a 7 ft cab and a 19 ft bed. */
    public static final double TOW_LENGTH = 26 * FT;
    public static final double TOW_WIDTH = 8 * FT;
    /**
     * Each cross street widens by a lane either side as it nears the state route: a left-turn
     * lane on the approach side and a painted median opposite it, so through lanes line up
     * across the intersection. Storage (140 ft) and taper (80 ft) are measured from the stop line.
     */
    public static final double POCKET = 140 * FT;
    public static final double POCKET_TAPER = 80 * FT;
    /**
     * A jughandle's stop bar sits 4 ft back from the cross street's curb line; cars stop with their
     * front bumper at its near edge.
     */
    public static final double RAMP_STOP_SETBACK = 4 * FT + STOP_BAR;
    /** Margin around everything, for labels and dimension lines. */
    public static final double MARGIN = 110;
    /** Where a jughandle ramp leaves the state route, measured back from the stop line (117 m). */
    public static final double RAMP_DIVERGE = 175;
    /** Where a jughandle ramp meets the cross street, measured back from the cross street's stop line (87 m). */
    public static final double RAMP_JOIN = 130;
    /**
     * Roundabouts (FHWA / NCHRP Report 672): a single-lane roundabout has a 42 m inscribed circle
     * and an 18 ft circulating roadway; a two-lane one, for a state route of two or more lanes,
     * a 55 m inscribed circle and two 16 ft circulating lanes.
     */
    private static final double ROUNDABOUT_RADIUS_1 = 21 * M;
    private static final double ROUNDABOUT_RADIUS_2 = 27.5 * M;
    private static final double CIRCULATING_LANE_1 = 18 * FT;
    private static final double CIRCULATING_LANE_2 = 16 * FT;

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
        private final double joinPos;

        Ramp(List<double[]> points, int roadwayPoints) {
            this(points, roadwayPoints, Double.NaN);
        }

        Ramp(List<double[]> points, int roadwayPoints, double joinPos) {
            this.joinPos = joinPos;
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

        /**
         * Where a jughandle car lands on the cross-street approach after its left turn, as a
         * distance back from that approach's stop line.
         */
        public double joinPos() {
            return joinPos;
        }

        /** Distance from the diverge point to the stop bar at the cross street, where ramp traffic stops. */
        public double roadwayLength() {
            return cumulative[Math.max(0, roadwayPoints - 1)];
        }

        /** Distance from the diverge point to the near edge of the stop bar at the cross street. */
        public double stopBar() {
            return roadwayLength() - RAMP_STOP_SETBACK;
        }

        /** Points of the ramp roadway itself (diverge point to the stop bar at the cross street). */
        public List<double[]> roadway() {
            List<double[]> out = new ArrayList<>();
            for (int i = 0; i < roadwayPoints; i++) {
                out.add(new double[] {xs[i], ys[i]});
            }
            return out;
        }
    }

    /** Half-width (along the route) of the part round a skewed crossing that leans fully. */
    public static final double WARP_CORE = 75;
    /** Distance from a skewed crossing beyond which the drawing is only shifted along the route. */
    public static final double WARP_REACH = 360;

    private final CorridorSpec spec;
    private final int n;
    /** Width between the inside lanes of the state route: the median, or the double yellow line. */
    private final double median;
    private final double[] nodeX;
    /** Current skew of each crossing, degrees (0 = square). */
    private final double[] skewDeg;
    /** tan(skew): how far the cross street leans per unit across the route. */
    private final double[] lean;
    /** 1 / cos(skew) - 1: extra stretch along the route at the crossing. */
    private final double[] stretch;
    private boolean anySkew;

    public MapGeometry(CorridorSpec spec) {
        this.spec = spec;
        this.n = spec.size();
        this.median = spec.divided() ? MEDIAN : CENTRE_LINE;
        this.nodeX = new double[n];
        this.skewDeg = new double[n];
        this.lean = new double[n];
        this.stretch = new double[n];
        for (int i = 0; i < n; i++) {
            setSkew(i, spec.intersections().get(i).skewDeg());
        }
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

    /** True if the state route has a median barrier. */
    public boolean divided() {
        return spec.divided();
    }

    /** Width between the inside lanes of the state route: the median, or the double yellow line. */
    public double median() {
        return median;
    }

    /** X of an intersection's centre on the square layout. */
    public double nodeX(int i) {
        return nodeX[i];
    }

    /** X of an intersection's centre on the drawing. */
    public double drawX(int i) {
        return warpX(nodeX[i], 0);
    }

    // ------------------------------------------------------------------ skew

    /** Sets a crossing's skew, degrees. */
    public void setSkew(int i, double degrees) {
        double d = Math.max(0, Math.min(50, degrees));
        skewDeg[i] = d;
        lean[i] = Math.tan(Math.toRadians(d));
        stretch[i] = 1 / Math.cos(Math.toRadians(d)) - 1;
        anySkew = false;
        for (double v : skewDeg) {
            anySkew |= v > 0;
        }
    }

    /** Takes each crossing's skew from the simulation. Returns true if any changed. */
    public boolean syncSkew(FlowSimulation sim) {
        boolean changed = false;
        for (int i = 0; i < n; i++) {
            if (sim.skewDeg(i) != skewDeg[i]) {
                setSkew(i, sim.skewDeg(i));
                changed = true;
            }
        }
        return changed;
    }

    public double skewDeg(int i) {
        return skewDeg[i];
    }

    public boolean hasSkew() {
        return anySkew;
    }

    /** True if the drawing between two x positions (square layout) bends rather than just shifts. */
    public boolean warpBends(double x0, double x1) {
        if (!anySkew) {
            return false;
        }
        double lo = Math.min(x0, x1);
        double hi = Math.max(x0, x1);
        for (int i = 0; i < n; i++) {
            if (skewDeg[i] > 0 && hi >= nodeX[i] - WARP_REACH && lo <= nodeX[i] + WARP_REACH) {
                return true;
            }
        }
        return false;
    }

    /** How fully the drawing leans at a distance along the route from a skewed crossing: 1 near it, 0 far off. */
    private static double weight(double u) {
        double a = Math.abs(u);
        if (a <= WARP_CORE) {
            return 1;
        }
        if (a >= WARP_REACH) {
            return 0;
        }
        double t = (a - WARP_CORE) / (WARP_REACH - WARP_CORE);
        return 1 - t * t * (3 - 2 * t);
    }

    /** d(weight)/du. */
    private static double weightSlope(double u) {
        double a = Math.abs(u);
        if (a <= WARP_CORE || a >= WARP_REACH) {
            return 0;
        }
        double span = WARP_REACH - WARP_CORE;
        double t = (a - WARP_CORE) / span;
        return -Math.signum(u) * 6 * t * (1 - t) / span;
    }

    /** Integral of weight from 0 to u. */
    private static double weightIntegral(double u) {
        double a = Math.abs(u);
        double v;
        if (a <= WARP_CORE) {
            v = a;
        } else {
            double span = WARP_REACH - WARP_CORE;
            double t = Math.min(1, (a - WARP_CORE) / span);
            v = WARP_CORE + span * (t - t * t * t + t * t * t * t / 2);
        }
        return Math.signum(u) * v;
    }

    /** Drawing x of a point on the square layout. */
    public double warpX(double x, double y) {
        if (!anySkew) {
            return x;
        }
        double out = x;
        for (int i = 0; i < n; i++) {
            if (skewDeg[i] > 0) {
                double u = x - nodeX[i];
                out += stretch[i] * weightIntegral(u) - y * lean[i] * weight(u);
            }
        }
        return out;
    }

    /** Drawing position of a point on the square layout. */
    public double[] warp(double x, double y) {
        return new double[] {warpX(x, y), y};
    }

    /** Drawing direction of a direction (dx, dy) at a point on the square layout, not normalized. */
    public double[] warpDirection(double x, double y, double dx, double dy) {
        if (!anySkew) {
            return new double[] {dx, dy};
        }
        double dXdx = 1;
        double dXdy = 0;
        for (int i = 0; i < n; i++) {
            if (skewDeg[i] > 0) {
                double u = x - nodeX[i];
                dXdx += stretch[i] * weight(u) - y * lean[i] * weightSlope(u);
                dXdy -= lean[i] * weight(u);
            }
        }
        return new double[] {dXdx * dx + dXdy * dy, dy};
    }

    /** Drawing pose of a pose on the square layout. */
    public Pose warp(Pose p) {
        if (!anySkew) {
            return p;
        }
        double h = Math.toRadians(p.headingDeg());
        double[] d = warpDirection(p.x(), p.y(), Math.cos(h), Math.sin(h));
        return new Pose(warpX(p.x(), p.y()), p.y(), Math.toDegrees(Math.atan2(d[1], d[0])));
    }

    /** Drawn length of the state route beyond the first and last intersections. */
    public double entryStub() {
        return spec.entryLengthM() * WORLD_PER_METER;
    }

    /** Drawn length of each cross-street leg. */
    public double crossLeg() {
        return spec.crossLengthM() * WORLD_PER_METER;
    }

    /** Half-width of the cross street's pavement, curb to curb, at an intersection (widened). */
    public double crossHalf(int i) {
        return (spec.intersections().get(i).crossLanes() + 1) * LANE + GUTTER;
    }

    /** Half-width of the cross street's pavement beyond its widening. */
    public double crossHalfUpstream(int i) {
        return spec.intersections().get(i).crossLanes() * LANE + GUTTER;
    }

    /**
     * Offset of a cross street's curb from its centre line, either side, at a distance back from
     * the stop line (negative inside the intersection).
     */
    public double crossCurbOffset(int i, double distance) {
        return LANE * (spec.intersections().get(i).crossLanes() + 1 - pocketClosed(distance)) + GUTTER;
    }

    /**
     * How far the cross street's widening has closed at a distance back from the stop line:
     * 0 alongside the left-turn lane, 1 beyond the taper.
     */
    public static double pocketClosed(double distance) {
        double t = (distance - POCKET) / POCKET_TAPER;
        if (t <= 0) {
            return 0;
        }
        if (t >= 1) {
            return 1;
        }
        return t * t * (3 - 2 * t);
    }

    /**
     * Centre-line offset of a cross-street approach lane from the street's centre line. Lane 0
     * is the left-turn lane, which only exists alongside its storage; lanes from 1 are the
     * through lanes, which shift a lane over to make room for it.
     */
    public static double crossApproachOffset(int lane, double distance) {
        if (lane == 0) {
            return LANE * 0.5;
        }
        return LANE * (lane + 0.5 - pocketClosed(distance));
    }

    /** Centre-line offset of a cross-street exit lane, beside the painted median at the intersection. */
    public static double crossExitOffset(int lane, double along) {
        return LANE * (lane + 1.5 - pocketClosed(along));
    }

    /** Distance along the route from an intersection's centre to its stop lines. */
    public double boxHalfX(int i) {
        return crossHalf(i) + STOP_SETBACK;
    }

    /** Half-width of the state route's pavement, curb to curb, for a given number of lanes per direction. */
    public double mainHalfWidth(int lanes) {
        return median / 2 + lanes * LANE + SHOULDER;
    }

    /** Distance across the route from its centre line to the cross streets' stop lines. */
    public double boxHalfY(int mainLanes) {
        return mainHalfWidth(mainLanes) + STOP_SETBACK;
    }

    /** Centre-line offset of a lane from the middle of the road; lane 0 is the innermost. */
    public double mainLaneOffset(int lane) {
        return median / 2 + LANE * (lane + 0.5);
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
        double half = boxHalfY(mainLanes);
        switch (d) {
            case EB:
                return new Pose(stopLineX(node, d) - distance, mainLaneOffset(lane), 0);
            case WB:
                return new Pose(stopLineX(node, d) + distance, -mainLaneOffset(lane), 180);
            case NB:
                return new Pose(nodeX[node] + crossApproachOffset(lane, distance), half + distance, -90);
            default:
                return new Pose(nodeX[node] - crossApproachOffset(lane, distance), -half - distance, 90);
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
        double half = boxHalfY(mainLanes);
        double along = fraction * exitLength(side);
        switch (side) {
            case EAST:
                return new Pose(nodeX[n - 1] + boxHalfX(n - 1) + along, mainLaneOffset(lane), 0);
            case WEST:
                return new Pose(nodeX[0] - boxHalfX(0) - along, -mainLaneOffset(lane), 180);
            case NORTH:
                return new Pose(nodeX[node] + crossExitOffset(lane, along), -half - along, -90);
            default:
                return new Pose(nodeX[node] - crossExitOffset(lane, along), half + along, 90);
        }
    }

    /** The cross-street approach a jughandle from this arterial direction feeds. */
    public static Direction rampTarget(Direction arterial) {
        return arterial == Direction.EB ? Direction.NB : Direction.SB;
    }

    /**
     * The jughandle for one arterial direction at one intersection: eastbound traffic uses the
     * south-west ramp and joins the northbound approach; westbound uses the north-east ramp and
     * joins southbound. The ramp leaves the outer lane, swings away from the route and meets the
     * cross street square, at a T junction with a STOP sign. The path runs on through the left
     * turn into the inside lane of the cross street.
     */
    public Ramp ramp(int node, Direction arterial, int mainLanes) {
        double s = arterial == Direction.EB ? 1 : -1;
        double x = nodeX[node];
        double x0 = x - s * (boxHalfX(node) + RAMP_DIVERGE);
        double y0 = s * mainLaneOffset(mainLanes - 1);
        double y1 = s * (boxHalfY(mainLanes) + RAMP_JOIN);
        double xBar = x - s * crossHalfUpstream(node);
        // The last stretch is straight and square to the cross street: the stop bar and the curb
        // returns of the T junction sit on it.
        double xStraight = xBar - s * (CORNER_RADIUS + RAMP_STOP_SETBACK + 4);
        double run = Math.abs(xStraight - x0);
        double c1x = x0 + s * run * 0.55;
        double c2x = xStraight - s * run * 0.45;
        List<double[]> pts = new ArrayList<>();
        int steps = 40;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1 - t;
            double bx = u * u * u * x0 + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * xStraight;
            double by = u * u * u * y0 + 3 * u * u * t * y0 + 3 * u * t * t * y1 + t * t * t * y1;
            pts.add(new double[] {bx, by});
        }
        int straightSteps = 6;
        for (int i = 1; i <= straightSteps; i++) {
            double t = i / (double) straightSteps;
            pts.add(new double[] {xStraight + t * (xBar - xStraight), y1});
        }
        int roadway = pts.size();
        // Left turn across the near lanes into the inside through lane of the cross street.
        double laneX = x + s * crossApproachOffset(1, RAMP_JOIN);
        double reach = Math.abs(laneX - xBar);
        double endY = y1 - s * reach;
        int turnSteps = 10;
        for (int i = 1; i <= turnSteps; i++) {
            double t = i / (double) turnSteps;
            double u = 1 - t;
            pts.add(new double[] {u * u * xBar + 2 * u * t * laneX + t * t * laneX,
                    u * u * y1 + 2 * u * t * y1 + t * t * endY});
        }
        return new Ramp(pts, roadway, RAMP_JOIN - reach);
    }

    /** Circulating lanes of the roundabout drawn for a state route with this many lanes. */
    public static int roundaboutLanes(int mainLanes) {
        return mainLanes >= 2 ? 2 : 1;
    }

    /** Width of one circulating lane. */
    public static double circulatingLane(int mainLanes) {
        return roundaboutLanes(mainLanes) == 2 ? CIRCULATING_LANE_2 : CIRCULATING_LANE_1;
    }

    /** Outer radius (to the curb) of the roundabout drawn at an intersection. */
    public double roundaboutRadius(int mainLanes) {
        double r = roundaboutLanes(mainLanes) == 2 ? ROUNDABOUT_RADIUS_2 : ROUNDABOUT_RADIUS_1;
        // Wide enough for the approach, the circulating lanes and a central island.
        return Math.max(r, mainHalfWidth(mainLanes) + circulatingLane(mainLanes) * roundaboutLanes(mainLanes) + 8 * M);
    }

    /**
     * Radius of a circulating lane's centre line: ring 1 is the outside lane, ring 0 the inside
     * lane of a two-lane roundabout.
     */
    public double circulatingRadius(int mainLanes, int ring) {
        double lane = circulatingLane(mainLanes);
        int rings = roundaboutLanes(mainLanes);
        int fromOutside = rings == 1 ? 0 : 1 - Math.max(0, Math.min(1, ring));
        return roundaboutRadius(mainLanes) - lane * (fromOutside + 0.5);
    }

    /** Radius of the central island, truck apron included. */
    public double islandRadius(int mainLanes) {
        return roundaboutRadius(mainLanes) - circulatingLane(mainLanes) * roundaboutLanes(mainLanes);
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
        double half = boxHalfY(3);
        double top = -half - crossLeg();
        double minX = warpX(nodeX[0] - boxHalfX(0) - entryStub(), 0);
        double maxX = warpX(nodeX[n - 1] + boxHalfX(n - 1) + entryStub(), 0);
        for (int i = 0; i < n; i++) {
            for (double y : new double[] {top, -top}) {
                minX = Math.min(minX, warpX(nodeX[i], y) - crossHalf(i));
                maxX = Math.max(maxX, warpX(nodeX[i], y) + crossHalf(i));
            }
        }
        return new Bounds(minX - MARGIN, top - MARGIN, maxX + MARGIN, -top + MARGIN);
    }

    /**
     * Intersection under a point on the drawing, or -1. An intersection can be hit anywhere within
     * {@code minRadius} world units of its centre, so the target never shrinks below a fingertip.
     */
    public int hitTest(double x, double y, double minRadius) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double radius = Math.max(minRadius, Math.max(boxHalfX(i), mainHalfWidth(2)) + 10);
            double d = Math.hypot(x - drawX(i), y);
            if (d <= radius && d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }
}

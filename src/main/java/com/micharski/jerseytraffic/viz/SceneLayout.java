package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.viz.MapGeometry.Pose;
import com.micharski.jerseytraffic.viz.MapGeometry.Ramp;

import java.util.ArrayList;
import java.util.List;

/**
 * Where everything at a crash scene sits, on the square layout (see {@link MapGeometry}): the
 * two wrecks in the middle of the intersection, the way round them, the officers, the flares,
 * and the routes the police cars and the tow truck take.
 *
 * <p>The crash is always the same one: an eastbound car turning left is hit by a westbound car.
 * The wrecks come to rest across the centre line, between the cross street's two through lanes,
 * so they block the inside lane of the state route in both directions and every left turn, and
 * nothing else. Traffic on the state route passes in the outside lane, pushed a little way onto
 * the shoulder. The state route needs two lanes each way for this.
 */
public final class SceneLayout {

    private static final double FT = 0.3048 * MapGeometry.WORLD_PER_METER;
    /** How far the lane past the wrecks is pushed out towards the shoulder. */
    public static final double BUMP = 4 * FT;
    /** The lane past the wrecks runs straight for this far either side of the centre. */
    private static final double PASS_HALF = 23 * FT;
    /** Speed of a police car or tow truck coming down the cross street, 15 m/s. */
    public static final double RESPONSE_SPEED = 15 * MapGeometry.WORLD_PER_METER;

    private final MapGeometry geo;
    private final int node;
    private final int mainLanes;
    private final double cx;

    public SceneLayout(MapGeometry geo, int node, int mainLanes) {
        this.geo = geo;
        this.node = node;
        this.mainLanes = mainLanes;
        this.cx = geo.nodeX(node);
    }

    public int node() {
        return node;
    }

    private Pose at(double xFt, double yFt, double headingDeg) {
        return new Pose(cx + xFt * FT, yFt * FT, headingDeg);
    }

    /** Where a wreck comes to rest: 0 is the car that turned left, 1 the car that hit it. */
    public Pose wreck(int k) {
        return k == 0 ? at(-6.5, -3.0, -75) : at(3.0, 4.5, 215);
    }

    /** Centre line of the lane past the wrecks on one side of the route (+1 south, -1 north). */
    public double passY(double side) {
        return side * (geo.mainLaneOffset(mainLanes - 1) + BUMP);
    }

    /**
     * The way past the wrecks for traffic going straight on along the state route: from where a
     * car waits at its stop bar, out to the lane past the wrecks, along it, and back to the
     * outside lane beyond the intersection.
     */
    public Ramp passPath(Pose from, Direction dir, Pose to) {
        double s = dir == Direction.EB ? 1 : -1;
        double y = passY(s);
        List<double[]> pts = new ArrayList<>();
        double x0 = cx - s * PASS_HALF;
        double x1 = cx + s * PASS_HALF;
        // A car already nearer than the start of the straight swings out over what road it has.
        if (s * (x0 - from.x()) < 4 * FT) {
            x0 = from.x() + s * 12 * FT;
            x1 = s > 0 ? Math.max(x1, x0 + FT) : Math.min(x1, x0 - FT);
        }
        along(pts, from.x(), from.y(), x0, y, true);
        pts.add(new double[] {x1, y});
        along(pts, x1, y, to.x(), to.y(), false);
        return new Ramp(pts, pts.size());
    }

    /**
     * For a car caught in the cross street's left-turn lane: over to the through lane's line
     * as it enters the intersection, then straight across.
     */
    public Ramp pocketPath(Pose from, Pose to) {
        double s = Math.signum(from.y());
        List<double[]> pts = new ArrayList<>();
        double yJoin = s * 20 * FT;
        across(pts, from.x(), from.y(), to.x(), yJoin);
        pts.add(new double[] {to.x(), to.y()});
        return new Ramp(pts, pts.size());
    }

    /** An S-curve between two points that leaves and arrives heading along the route. */
    private static void along(List<double[]> pts, double x0, double y0, double x1, double y1, boolean first) {
        int steps = 12;
        for (int i = first ? 0 : 1; i <= steps; i++) {
            double t = i / (double) steps;
            double e = t * t * (3 - 2 * t);
            pts.add(new double[] {x0 + (x1 - x0) * t, y0 + (y1 - y0) * e});
        }
    }

    /** An S-curve between two points that leaves and arrives heading along the cross street. */
    private static void across(List<double[]> pts, double x0, double y0, double x1, double y1) {
        int steps = 12;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double e = t * t * (3 - 2 * t);
            pts.add(new double[] {x0 + (x1 - x0) * e, y0 + (y1 - y0) * t});
        }
    }

    /**
     * Where the two officers stand, between the wrecks and the traffic passing them: 0 on the
     * north side, facing westbound and southbound traffic; 1 on the south side.
     */
    public Pose officer(int k) {
        return k == 0 ? at(5, -16.7, 0) : at(-5, 15.5, 180);
    }

    /** Flares laid out from each inside lane towards the lane past the wrecks. */
    public List<double[]> flares() {
        List<double[]> out = new ArrayList<>();
        double[][] ft = {{-16.5, 3}, {-18.5, 8}, {-20.5, 13}, {16.5, -3}, {18.5, -8}, {20.5, -13}};
        for (double[] p : ft) {
            out.add(new double[] {cx + p[0] * FT, p[1] * FT});
        }
        return out;
    }

    /**
     * A police car's run down the middle of a cross-street leg (0 the north leg, 1 the south),
     * from the edge of the map to the mouth of the left-turn lane, which it then drives down
     * like any car. Traffic on the leg pulls over for it.
     */
    public Ramp policeRun(int k) {
        return legRun(k == 0 ? -1 : 1, 1, MapGeometry.POCKET);
    }

    /**
     * The tow truck's way in: down the middle of the north leg, through the painted median,
     * round the wrecks, and into the outside westbound lane just beyond the intersection, where
     * it stops with its back to them.
     */
    public Ramp towRun() {
        Ramp leg = legRun(-1, -1, 0);
        List<double[]> pts = new ArrayList<>(leg.roadway());
        double[] p0 = pts.get(pts.size() - 1);
        double yPass = passY(-1);
        double[] p3 = {cx - 14 * FT, yPass};
        double[] c1 = {p0[0], p0[1] + 15 * FT};
        double[] c2 = {cx - 2 * FT, yPass};
        for (int i = 1; i <= 12; i++) {
            double t = i / 12.0;
            double u = 1 - t;
            pts.add(new double[] {
                u * u * u * p0[0] + 3 * u * u * t * c1[0] + 3 * u * t * t * c2[0] + t * t * t * p3[0],
                u * u * u * p0[1] + 3 * u * u * t * c1[1] + 3 * u * t * t * c2[1] + t * t * t * p3[1]});
        }
        pts.add(new double[] {cx - PASS_HALF, yPass});
        Pose park = towParked();
        along(pts, cx - PASS_HALF, yPass, park.x(), park.y(), false);
        return new Ramp(pts, pts.size());
    }

    /** Distance along {@link #towRun()} at which the truck enters the intersection. */
    public double towRunLegLength() {
        return legRun(-1, -1, 0).length();
    }

    /**
     * Down the middle of a leg towards the intersection, from the edge of the map to
     * {@code toDistance} from the stop line. {@code ySide} is -1 for the north leg; {@code lane}
     * is +1 to end in the left-turn lane, -1 to end in the painted median opposite it.
     */
    private Ramp legRun(double ySide, double lane, double toDistance) {
        double half = geo.boxHalfY(mainLanes);
        List<double[]> pts = new ArrayList<>();
        double leg = geo.crossLeg();
        for (double d = leg; ; d -= 6) {
            double dd = Math.max(d, toDistance);
            // The approach side of the north leg is its west side; of the south leg, its east.
            double x = cx + ySide * lane * 0.5 * MapGeometry.LANE * (1 - MapGeometry.pocketClosed(dd));
            pts.add(new double[] {x, ySide * (half + dd)});
            if (dd <= toDistance) {
                break;
            }
        }
        return new Ramp(pts, pts.size());
    }

    /** Where the tow truck stops to load: in the outside westbound lane, facing west. */
    public Pose towParked() {
        return new Pose(cx - 52 * FT, -geo.mainLaneOffset(mainLanes - 1), 180);
    }

    /** Where a wreck ends up on the tow truck: 0 on its bed, 1 hitched behind it. */
    public Pose wreckLoaded(int k) {
        Pose park = towParked();
        // The truck faces west, so a part further back on it is further east.
        return new Pose(park.x() + trainOffset(0) - trainOffset(k == 0 ? 1 : 2), park.y(), 180);
    }

    /** Length of the tow truck with one car on its bed and one hitched behind, 47 ft. */
    public static final double TRAIN_LENGTH = MapGeometry.TOW_LENGTH + 2 * FT + MapGeometry.CAR_LENGTH;

    /**
     * Where each part of the loaded tow truck sits, as a distance ahead of the middle of the
     * whole: 0 the truck, 1 the car on its bed, 2 the car hitched behind.
     */
    public static double trainOffset(int part) {
        double front = TRAIN_LENGTH / 2;
        return switch (part) {
            case 0 -> front - MapGeometry.TOW_LENGTH / 2;
            case 1 -> front - MapGeometry.TOW_LENGTH + MapGeometry.CAR_LENGTH / 2;
            default -> -front + MapGeometry.CAR_LENGTH / 2;
        };
    }

    /** Where the middle of the loaded tow truck is when the truck is parked: this far east of it. */
    public static double trainBehindTow() {
        return trainOffset(0);
    }
}

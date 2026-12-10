package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.viz.MapGeometry;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.TextAlignment;

/**
 * Draws the roadway to scale: pavement, shoulders, curbs, the Jersey barrier, pavement markings
 * (MUTCD widths, stripe lengths and colours), crosswalks, stop bars, left-turn lanes, jughandle
 * T junctions with their STOP signs, and roundabouts with splitter islands and yield lines.
 *
 * <p>Everything is worked out once, in world units, into a list of drawing operations; the list
 * is rebuilt only when the layout changes (a widened approach, a new roundabout). Each frame then
 * draws the list under the camera's transform, skipping what is off screen, and skips the fine
 * markings when zoomed too far out for them to read.
 */
final class RoadRenderer {

    private static final double FT = MapGeometry.LANE / 12;
    private static final double LANE = MapGeometry.LANE;
    private static final double LINE = MapGeometry.LINE;
    private static final double R_CORNER = MapGeometry.CORNER_RADIUS;
    private static final double RAMP_HALF = MapGeometry.RAMP_WIDTH / 2;
    /** Lane lines are solid for the last 100 ft before a stop bar (no lane changes there). */
    private static final double SOLID_APPROACH = 100 * FT;
    /** Dotted line extensions: 3 ft dots, 9 ft gaps. */
    private static final double DOT = 3 * FT;
    private static final double DOT_GAP = 9 * FT;
    /** Curb lines run this far into a curb return, so the two always meet. */
    private static final double LAP = 0.8;
    /** Curb line width. */
    private static final double CURB = 0.6 * FT;
    /** Truck apron round a roundabout's central island. */
    private static final double APRON = 3 * MapGeometry.WORLD_PER_METER;
    /** Below this zoom (pixels per world unit) lane lines, crosswalks and arrows are left out. */
    private static final double DETAIL_ZOOM = 0.5;

    private final Theme theme;
    private String layoutKey;
    private List<Op> ops = List.of();

    RoadRenderer(Theme theme) {
        this.theme = theme;
    }

    // ------------------------------------------------------------------ operations

    /** One drawing operation in world units, with a bounding box for culling. */
    private abstract static class Op {
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        final String role;
        final boolean detail;

        Op(String role, boolean detail) {
            this.role = role;
            this.detail = detail;
        }

        void include(double x, double y, double pad) {
            minX = Math.min(minX, x - pad);
            maxX = Math.max(maxX, x + pad);
            minY = Math.min(minY, y - pad);
            maxY = Math.max(maxY, y + pad);
        }

        abstract void draw(GraphicsContext gc, RoadRenderer r, double zoom);

        /** The same operation moved onto the drawing of a skewed layout (see {@link MapGeometry#warp}). */
        abstract Op warped(MapGeometry g);
    }

    /** Longest straight piece of an edge kept where the drawing bends round a skewed crossing. */
    private static final double WARP_STEP = 3;

    /** Points of a polyline or polygon moved onto the drawing, with long edges cut where it bends. */
    private static List<double[]> warpPoints(MapGeometry g, double[] xs, double[] ys, boolean closed) {
        List<double[]> out = new ArrayList<>();
        int k = xs.length;
        int edges = closed ? k : k - 1;
        for (int i = 0; i < k; i++) {
            out.add(g.warp(xs[i], ys[i]));
            if (i >= edges) {
                continue;
            }
            int j = (i + 1) % k;
            if (!g.warpBends(xs[i], xs[j])) {
                continue;
            }
            double length = Math.hypot(xs[j] - xs[i], ys[j] - ys[i]);
            int pieces = (int) Math.ceil(length / WARP_STEP);
            for (int p = 1; p < pieces; p++) {
                double t = p / (double) pieces;
                out.add(g.warp(xs[i] + t * (xs[j] - xs[i]), ys[i] + t * (ys[j] - ys[i])));
            }
        }
        return out;
    }

    private static double[] column(List<double[]> pts, int c) {
        double[] out = new double[pts.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = pts.get(i)[c];
        }
        return out;
    }

    /** A filled polygon. */
    private static final class Fill extends Op {
        final double[] xs;
        final double[] ys;

        Fill(double[] xs, double[] ys, String role, boolean detail) {
            super(role, detail);
            this.xs = xs;
            this.ys = ys;
            for (int i = 0; i < xs.length; i++) {
                include(xs[i], ys[i], 0);
            }
        }

        @Override
        void draw(GraphicsContext gc, RoadRenderer r, double zoom) {
            gc.setFill(r.theme.color(role));
            gc.fillPolygon(xs, ys, xs.length);
        }

        @Override
        Op warped(MapGeometry g) {
            List<double[]> pts = warpPoints(g, xs, ys, true);
            return new Fill(column(pts, 0), column(pts, 1), role, detail);
        }
    }

    /** A stroked polyline, optionally dashed; never thinner than {@code minPx} on screen. */
    private static final class Stroke extends Op {
        final double[] xs;
        final double[] ys;
        final double width;
        final double minPx;
        final double dash;
        final double gap;
        final boolean closed;
        final boolean butt;

        Stroke(List<double[]> pts, String role, double width, double minPx, double dash, double gap,
               boolean closed, boolean butt, boolean detail) {
            super(role, detail);
            xs = new double[pts.size()];
            ys = new double[pts.size()];
            for (int i = 0; i < pts.size(); i++) {
                xs[i] = pts.get(i)[0];
                ys[i] = pts.get(i)[1];
                include(xs[i], ys[i], width);
            }
            this.width = width;
            this.minPx = minPx;
            this.dash = dash;
            this.gap = gap;
            this.closed = closed;
            this.butt = butt;
        }

        @Override
        void draw(GraphicsContext gc, RoadRenderer r, double zoom) {
            gc.setStroke(r.theme.color(role));
            gc.setLineWidth(Math.max(width, minPx / zoom));
            gc.setLineCap(butt ? StrokeLineCap.BUTT : StrokeLineCap.ROUND);
            gc.setLineJoin(StrokeLineJoin.ROUND);
            if (dash > 0) {
                gc.setLineDashes(dash, gap);
            }
            if (closed) {
                gc.strokePolygon(xs, ys, xs.length);
            } else {
                gc.strokePolyline(xs, ys, xs.length);
            }
            if (dash > 0) {
                gc.setLineDashes((double[]) null);
            }
        }

        @Override
        Op warped(MapGeometry g) {
            return new Stroke(warpPoints(g, xs, ys, closed), role, width, minPx, dash, gap, closed, butt, detail);
        }
    }

    /** A filled disc, or a ring when {@code width} is positive. */
    private static final class Circle extends Op {
        final double cx;
        final double cy;
        final double radius;
        final double width;
        final double dash;
        final double gap;

        Circle(double cx, double cy, double radius, String role, double width, double dash, double gap,
               boolean detail) {
            super(role, detail);
            this.cx = cx;
            this.cy = cy;
            this.radius = radius;
            this.width = width;
            this.dash = dash;
            this.gap = gap;
            include(cx, cy, radius + width);
        }

        @Override
        void draw(GraphicsContext gc, RoadRenderer r, double zoom) {
            if (width <= 0) {
                gc.setFill(r.theme.color(role));
                gc.fillOval(cx - radius, cy - radius, 2 * radius, 2 * radius);
                return;
            }
            gc.setStroke(r.theme.color(role));
            gc.setLineWidth(Math.max(width, 1.0 / zoom));
            gc.setLineCap(StrokeLineCap.BUTT);
            if (dash > 0) {
                gc.setLineDashes(dash, gap);
            }
            gc.strokeOval(cx - radius, cy - radius, 2 * radius, 2 * radius);
            if (dash > 0) {
                gc.setLineDashes((double[]) null);
            }
        }

        @Override
        Op warped(MapGeometry g) {
            // Circles are drawn only at roundabouts, which are always square: just move them.
            double[] c = g.warp(cx, cy);
            return new Circle(c[0], c[1], radius, role, width, dash, gap, detail);
        }
    }

    /**
     * A STOP sign (R1-1) beside the road; drawn at a readable size rather than its true 30 in.
     * It stands off its anchor on the curb by its own size, in the direction (ux, uy).
     */
    private static final class StopSign extends Op {
        final double ax;
        final double ay;
        final double ux;
        final double uy;

        StopSign(double ax, double ay, double ux, double uy) {
            super("red", true);
            this.ax = ax;
            this.ay = ay;
            this.ux = ux;
            this.uy = uy;
            include(ax, ay, 12);
        }

        @Override
        void draw(GraphicsContext gc, RoadRenderer r, double zoom) {
            // World units here; at least 7 px across the flats so it always reads as a sign.
            double radius = Math.max(1.6, 7.0 / zoom);
            double x = ax + ux * radius * 1.15;
            double y = ay + uy * radius * 1.15;
            double[] xs = new double[8];
            double[] ys = new double[8];
            for (int k = 0; k < 8; k++) {
                double a = Math.PI / 8 + k * Math.PI / 4;
                xs[k] = x + Math.cos(a) * radius;
                ys[k] = y + Math.sin(a) * radius;
            }
            gc.setFill(r.theme.color("red"));
            gc.fillPolygon(xs, ys, 8);
            gc.setStroke(r.theme.color("marking_white"));
            gc.setLineWidth(radius * 0.12);
            gc.strokePolygon(xs, ys, 8);
            gc.setStroke(r.theme.color("ink"));
            gc.setLineWidth(1.0 / zoom);
            for (int k = 0; k < 8; k++) {
                xs[k] = x + (xs[k] - x) * 1.1;
                ys[k] = y + (ys[k] - y) * 1.1;
            }
            gc.strokePolygon(xs, ys, 8);
            if (radius * zoom >= 9) {
                gc.setFill(r.theme.color("marking_white"));
                gc.setFont(r.theme.bold(radius * 0.62));
                gc.setTextAlign(TextAlignment.CENTER);
                gc.setTextBaseline(VPos.CENTER);
                gc.fillText("STOP", x, y);
            }
        }

        @Override
        Op warped(MapGeometry g) {
            double[] a = g.warp(ax, ay);
            double[] u = g.warpDirection(ax, ay, ux, uy);
            double len = Math.hypot(u[0], u[1]);
            return new StopSign(a[0], a[1], u[0] / len, u[1] / len);
        }
    }

    // ------------------------------------------------------------------ drawing

    /** Draws the roadway under everything else on the map. */
    void draw(GraphicsContext gc, FlowSimulation sim, MapGeometry geo, Camera cam) {
        String key = layoutKey(sim, geo);
        if (!key.equals(layoutKey)) {
            geo.syncSkew(sim);
            ops = new Builder(sim, geo).build();
            if (geo.hasSkew()) {
                List<Op> warped = new ArrayList<>(ops.size());
                for (Op op : ops) {
                    warped.add(op.warped(geo));
                }
                ops = warped;
            }
            layoutKey = key;
        }
        double zoom = cam.zoom();
        boolean detail = zoom >= DETAIL_ZOOM;
        double vx0 = cam.visibleMinX();
        double vx1 = cam.visibleMaxX();
        double vy0 = cam.visibleMinY();
        double vy1 = cam.visibleMaxY();
        gc.save();
        gc.translate(cam.sx(0), cam.sy(0));
        gc.scale(zoom, zoom);
        for (Op op : ops) {
            if (op.detail && !detail) {
                continue;
            }
            if (op.maxX < vx0 || op.minX > vx1 || op.maxY < vy0 || op.minY > vy1) {
                continue;
            }
            op.draw(gc, this, zoom);
        }
        gc.restore();
    }

    private static String layoutKey(FlowSimulation sim, MapGeometry geo) {
        StringBuilder b = new StringBuilder();
        b.append(System.identityHashCode(geo)).append(':').append(geo.median()).append(':');
        for (int i = 0; i < geo.size(); i++) {
            b.append(sim.control(i).ordinal()).append(sim.hasJughandles(i) ? 'j' : '-').append('/').append(sim.skewDeg(i));
            for (Direction d : Direction.values()) {
                b.append(',').append(sim.approach(i, d).lanes());
            }
            IntersectionDesign design = sim.design(i);
            if (design != null) {
                for (Direction d : Direction.values()) {
                    ApproachDesign a = design.approach(d);
                    b.append('|').append(a.leftBayM()).append('.').append(a.rightBayM()).append(a.slip() ? 's' : '-');
                }
            }
            b.append(';');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ layout

    /** Works out every operation for one layout of the corridor. */
    private static final class Builder {
        private final FlowSimulation sim;
        private final MapGeometry geo;
        /** Width between the inside lanes: the barrier median, or the double yellow line. */
        private final double median;
        private final int n;
        private final double left;
        private final double right;
        /** Segment k runs from segX0[k] to segX1[k]: k = 0 is the west stub, k = n the east stub. */
        private final double[] segX0;
        private final double[] segX1;
        private final int[] southLanes;
        private final int[] northLanes;
        private final List<RampInfo> ramps = new ArrayList<>();

        private final List<Op> road = new ArrayList<>();
        private final List<Op> shoulders = new ArrayList<>();
        private final List<Op> legs = new ArrayList<>();
        private final List<Op> circles = new ArrayList<>();
        private final List<Op> islands = new ArrayList<>();
        private final List<Op> curbs = new ArrayList<>();
        private final List<Op> marks = new ArrayList<>();
        /** Turn bays and slip lanes of a rebuilt layout, laid over the plain road. */
        private final List<Op> extras = new ArrayList<>();
        private final List<Op> signs = new ArrayList<>();

        /** One jughandle: its path, the side of the route it is on, and where it meets the cross street. */
        private record RampInfo(int node, double s, MapGeometry.Ramp path, List<double[]> pts, double xBar,
                                double y1) {
        }

        Builder(FlowSimulation sim, MapGeometry geo) {
            this.sim = sim;
            this.geo = geo;
            this.median = geo.median();
            this.n = geo.size();
            this.left = geo.nodeX(0) - geo.boxHalfX(0) - geo.entryStub();
            this.right = geo.nodeX(n - 1) + geo.boxHalfX(n - 1) + geo.entryStub();
            segX0 = new double[n + 1];
            segX1 = new double[n + 1];
            southLanes = new int[n + 1];
            northLanes = new int[n + 1];
            for (int k = 0; k <= n; k++) {
                int s = k - 1;
                segX0[k] = s < 0 ? left : geo.nodeX(s);
                segX1[k] = s == n - 1 ? right : geo.nodeX(s + 1);
                southLanes[k] = sim.approach(Math.min(n - 1, s + 1), Direction.EB).lanes();
                northLanes[k] = sim.approach(Math.max(0, s), Direction.WB).lanes();
            }
            for (int i = 0; i < n; i++) {
                if (!sim.hasJughandles(i)) {
                    continue;
                }
                for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
                    MapGeometry.Ramp path = geo.ramp(i, d, ml(i));
                    List<double[]> pts = densify(path.roadway(), 1.0);
                    double[] end = pts.get(pts.size() - 1);
                    ramps.add(new RampInfo(i, d == Direction.EB ? 1 : -1, path, pts, end[0], end[1]));
                }
            }
        }

        List<Op> build() {
            arterial();
            for (int i = 0; i < n; i++) {
                crossStreet(i);
                if (signal(i)) {
                    intersectionCorners(i);
                } else {
                    roundabout(i);
                }
            }
            for (RampInfo r : ramps) {
                ramp(r);
            }
            if (geo.flush()) {
                rebuiltLayout();
            }
            List<Op> all = new ArrayList<>();
            all.addAll(road);
            all.addAll(shoulders);
            all.addAll(legs);
            all.addAll(circles);
            all.addAll(islands);
            all.addAll(curbs);
            all.addAll(marks);
            all.addAll(extras);
            all.addAll(signs);
            return all;
        }

        // -------------------------------------------------------------- queries

        private boolean signal(int i) {
            return sim.control(i) == FlowSimulation.Control.SIGNAL;
        }

        /** Lanes each way the intersection is laid out for: the widest of the legs that meet at it. */
        private int ml(int i) {
            return MapGeometry.boxLanes(sim, i);
        }

        private ApproachDesign design(int i, Direction d) {
            IntersectionDesign design = sim.design(i);
            return design == null ? null : design.approach(d);
        }

        /** The approach whose kerb runs into this corner has a right-turn bay there. */
        private boolean bayAtCorner(int i, double sx, double sy) {
            ApproachDesign a = sx < 0 && sy > 0 ? design(i, Direction.EB) : sx > 0 && sy < 0 ? design(i, Direction.WB) : null;
            return a != null && a.rightBay() && !a.slip();
        }

        private int crossLanes(int i) {
            return Math.max(1, geo.spec().intersections().get(i).crossLanes());
        }

        private double radius(int i) {
            return geo.roundaboutRadius(ml(i));
        }

        private int segmentAt(double x) {
            for (int k = 0; k <= n; k++) {
                if (x <= segX1[k]) {
                    return k;
                }
            }
            return n;
        }

        private int lanesAt(int k, double side) {
            return side > 0 ? southLanes[k] : northLanes[k];
        }

        /** Curb of the state route on one side (+1 south, -1 north) at an x. */
        private double curbAt(double x, double side) {
            return geo.mainHalfWidth(lanesAt(segmentAt(x), side));
        }

        /** Inside the state route's pavement, short of its curb. */
        private boolean onArterial(double x, double y) {
            return x >= left && x <= right && Math.abs(y) < curbAt(x, Math.signum(y) == 0 ? 1 : Math.signum(y)) - 0.05;
        }

        /** Curb of the state route at the corner of intersection i on one side and quadrant. */
        private double cornerCurb(int i, double sx, double sy) {
            int k = sx < 0 ? i : i + 1;
            return geo.mainHalfWidth(lanesAt(k, sy) + (bayAtCorner(i, sx, sy) ? 1 : 0));
        }

        private boolean nearRamp(double x, double y, double within) {
            for (RampInfo r : ramps) {
                if (distanceToPolyline(r.pts, x, y) < within) {
                    return true;
                }
            }
            return false;
        }

        /** Point on a cross-street leg: {@code offset} from the centre line towards the approach side. */
        private double[] legPoint(int i, double sy, double offset, double d) {
            return new double[] {geo.nodeX(i) + sy * offset, sy * (geo.boxHalfY(ml(i)) + d)};
        }

        // -------------------------------------------------------------- state route

        private void arterial() {
            for (int k = 0; k <= n; k++) {
                double x0 = segX0[k];
                double x1 = segX1[k];
                double hs = geo.mainHalfWidth(southLanes[k]);
                double hn = geo.mainHalfWidth(northLanes[k]);
                road.add(rect(x0, -hn, x1, hs, "road", false));
                for (double side : new double[] {1, -1}) {
                    int lanes = lanesAt(k, side);
                    double edge = median / 2 + lanes * LANE;
                    double curb = geo.mainHalfWidth(lanes);
                    shoulders.add(rect(x0, side * edge, x1, side * curb, "shoulder", false));
                    arterialCurb(x0, x1, side, curb);
                    arterialMarkings(k, side, lanes);
                }
                // Jersey barrier, ending at the stop bars (or the circle) with a blunt nose. An
                // undivided route has only its double yellow line, drawn with the markings.
                int s = k - 1;
                double b0 = s < 0 ? left : geo.nodeX(s) + medianEnd(s);
                double b1 = s == n - 1 ? right : geo.nodeX(s + 1) - medianEnd(s + 1);
                if (b1 > b0 && geo.divided()) {
                    double h = MapGeometry.BARRIER / 2;
                    islands.add(rect(b0, -h, b1, h, "concrete", false));
                    curbs.add(new Stroke(List.of(new double[] {b0, -h}, new double[] {b1, -h}, new double[] {b1, h},
                            new double[] {b0, h}), "road_edge", CURB * 0.6, 0.8, 0, 0, true, false, false));
                }
            }
        }

        private double medianEnd(int i) {
            return signal(i) ? geo.boxHalfX(i) : radius(i) + 1;
        }

        private void arterialCurb(double x0, double x1, double side, double curb) {
            List<double[]> pts = new ArrayList<>();
            for (double x = x0; x <= x1 + 1e-6; x += 1.0) {
                pts.add(new double[] {Math.min(x, x1), side * curb});
            }
            keepRuns(pts, p -> {
                for (int i = 0; i < n; i++) {
                    double dx = Math.abs(p[0] - geo.nodeX(i));
                    if (signal(i) ? dx < geo.crossHalf(i) + R_CORNER - LAP : Math.hypot(dx, p[1]) < radius(i) - 0.05) {
                        return false;
                    }
                }
                return !nearRamp(p[0], p[1], RAMP_HALF - 0.05);
            }, run -> curbs.add(curb(run)));
        }

        /** Where lane lines start and stop on a segment side: after the crosswalk, at the stop bar. */
        private double[] lineSpan(int k, double side, double y) {
            int s = k - 1;
            double west;
            double east;
            if (s < 0) {
                west = left;
            } else {
                west = geo.nodeX(s) + (side > 0 ? clearOut(s, y) : clearIn(s, y));
            }
            if (s == n - 1) {
                east = right;
            } else {
                east = geo.nodeX(s + 1) - (side > 0 ? clearIn(s + 1, y) : clearOut(s + 1, y));
            }
            return new double[] {west, east};
        }

        /** Distance from an intersection's centre to its stop bar, or the yield line at a roundabout. */
        private double clearIn(int i, double y) {
            return signal(i) ? geo.boxHalfX(i) : yieldDistance(i, y);
        }

        /** Distance from an intersection's centre to where departing lane lines begin. */
        private double clearOut(int i, double y) {
            return signal(i) ? geo.crossHalf(i) + MapGeometry.CROSSWALK : yieldDistance(i, y);
        }

        private double yieldDistance(int i, double offset) {
            double r = radius(i) + 2;
            return Math.sqrt(Math.max(0, r * r - offset * offset));
        }

        private void arterialMarkings(int k, double side, int lanes) {
            int s = k - 1;
            // Yellow left edge line along the barrier; on an undivided route, half of the double yellow.
            double yl = side * (median / 2 - LINE / 2);
            double[] span = lineSpan(k, side, yl);
            marks.add(line(span[0], yl, span[1], yl, "marking_yellow", 0, 0));
            // Lane lines: broken 10 ft / 30 ft, solid for the last 100 ft before a stop bar.
            boolean stopAhead = side > 0 ? s < n - 1 : s >= 0;
            for (int lane = 1; lane < lanes; lane++) {
                double y = side * (median / 2 + lane * LANE);
                double[] sp = lineSpan(k, side, y);
                if (!stopAhead) {
                    marks.add(line(sp[0], y, sp[1], y, "marking_white", MapGeometry.DASH, MapGeometry.DASH_GAP));
                } else if (side > 0) {
                    double cut = Math.max(sp[0], sp[1] - SOLID_APPROACH);
                    marks.add(line(sp[0], y, cut, y, "marking_white", MapGeometry.DASH, MapGeometry.DASH_GAP));
                    marks.add(line(cut, y, sp[1], y, "marking_white", 0, 0));
                } else {
                    double cut = Math.min(sp[1], sp[0] + SOLID_APPROACH);
                    marks.add(line(sp[0], y, cut, y, "marking_white", 0, 0));
                    // Drawn east to west, so the stripes start at the solid line.
                    marks.add(line(sp[1], y, cut, y, "marking_white", MapGeometry.DASH, MapGeometry.DASH_GAP));
                }
            }
            // White right edge line, dotted across the mouth of a jughandle.
            double ye = side * (median / 2 + lanes * LANE + LINE / 2);
            double[] se = lineSpan(k, side, ye);
            List<double[]> pts = new ArrayList<>();
            for (double x = se[0]; x <= se[1] + 1e-6; x += 1.0) {
                pts.add(new double[] {Math.min(x, se[1]), ye});
            }
            splitRuns(pts, p -> !nearRamp(p[0], p[1], MapGeometry.RAMP_LANE / 2), (run, solid) ->
                    marks.add(new Stroke(run, "marking_white", LINE, 1.0, solid ? 0 : DOT, solid ? 0 : DOT_GAP,
                            false, true, true)));
            // Stop bar, or yield line, at the downstream end.
            if (stopAhead) {
                int node = side > 0 ? s + 1 : s;
                double y0 = side * median / 2;
                double y1 = side * (median / 2 + lanes * LANE);
                if (signal(node)) {
                    double xs = geo.stopLineX(node, side > 0 ? Direction.EB : Direction.WB);
                    marks.add(rect(xs, y0, xs + side * MapGeometry.STOP_BAR, y1, "marking_white", true));
                } else {
                    for (int lane = 0; lane < lanes; lane++) {
                        double yc = side * geo.mainLaneOffset(lane);
                        double x = geo.nodeX(node) - side * yieldDistance(node, yc);
                        yieldLine(x, yc, side, 0);
                    }
                }
            }
        }

        // -------------------------------------------------------------- cross streets

        private void crossStreet(int i) {
            int cl = crossLanes(i);
            double bhy = geo.boxHalfY(ml(i));
            double leg = geo.crossLeg();
            boolean sig = signal(i);
            for (double sy : new double[] {1, -1}) {
                // Pavement, from the middle of the route out to the end of the leg.
                List<double[]> outline = new ArrayList<>();
                for (double d = -bhy; d <= leg + 1e-6; d += 2) {
                    outline.add(legPoint(i, sy, geo.crossCurbOffset(i, d), Math.min(d, leg)));
                }
                for (double d = leg; d >= -bhy - 1e-6; d -= 2) {
                    outline.add(legPoint(i, sy, -geo.crossCurbOffset(i, d), Math.max(d, -bhy)));
                }
                legs.add(polygon(outline, "road", false));

                // Curbs, from the end of the corner return (or the circle) outwards.
                for (double sx : new double[] {1, -1}) {
                    double dStart = sig ? cornerCurb(i, sx, sy) + R_CORNER - LAP - bhy : -bhy;
                    List<double[]> pts = new ArrayList<>();
                    for (double d = dStart; d <= leg + 1e-6; d += 1) {
                        pts.add(legPoint(i, sy, sx * sy * geo.crossCurbOffset(i, d), Math.min(d, leg)));
                    }
                    double fsx = sx;
                    keepRuns(pts, p -> {
                        if (!sig && Math.hypot(p[0] - geo.nodeX(i), p[1]) < radius(i) - 0.05) {
                            return false;
                        }
                        for (RampInfo r : ramps) {
                            if (r.node == i && sy == r.s && fsx == -r.s
                                    && Math.abs(p[1] - r.y1) < RAMP_HALF + R_CORNER - LAP) {
                                return false;
                            }
                        }
                        return true;
                    }, run -> curbs.add(curb(run)));
                }
                crossMarkings(i, sy, cl, bhy, leg, sig);
            }
        }

        private void crossMarkings(int i, double sy, int cl, double bhy, double leg, boolean sig) {
            double taperEnd = MapGeometry.POCKET + MapGeometry.POCKET_TAPER;
            double exitStart = -4 * FT;                 // beyond the crosswalk
            double nodeX = geo.nodeX(i);
            double circle = sig ? 0 : radius(i) + 2 - bhy;
            java.util.function.DoublePredicate outside = d -> sig || d > circle;
            // Double yellow centre line. At a signal it splits round the painted median, its approach
            // half running down to the stop bar beside the left-turn lane; at a roundabout it opens
            // round the splitter island.
            List<double[]> a = new ArrayList<>();
            List<double[]> b = new ArrayList<>();
            for (double d = exitStart; d <= leg; d += 1) {
                double open = LANE * (1 - MapGeometry.pocketClosed(d));
                if (sig && d >= 0) {
                    a.add(legPoint(i, sy, 0.5 * FT, d));
                } else if (!sig && outside.test(d)) {
                    a.add(legPoint(i, sy, open + 0.5 * FT, d));
                }
                if (outside.test(d)) {
                    b.add(legPoint(i, sy, -(open + 0.5 * FT), d));
                }
            }
            marks.add(new Stroke(a, "marking_yellow", LINE, 1.0, 0, 0, false, true, false));
            marks.add(new Stroke(b, "marking_yellow", LINE, 1.0, 0, 0, false, true, false));

            if (sig) {
                // Painted median opposite the left-turn lane: yellow diagonal hatching.
                for (double d = exitStart + 6 * FT; d < taperEnd; d += 15 * FT) {
                    double w = LANE * (1 - MapGeometry.pocketClosed(d));
                    if (w < 1.5) {
                        break;
                    }
                    List<double[]> h = List.of(legPoint(i, sy, -(w - 0.5), d),
                            legPoint(i, sy, -0.6, d + (w - 1.1)));
                    marks.add(new Stroke(h, "marking_yellow", LINE, 1.0, 0, 0, false, true, true));
                }
                // Left-turn lane line: solid along the storage, dotted along the taper.
                List<double[]> solid = new ArrayList<>();
                List<double[]> dotted = new ArrayList<>();
                for (double d = 0; d <= taperEnd * 0.92; d += 1) {
                    double[] p = legPoint(i, sy, LANE * (1 - MapGeometry.pocketClosed(d)), d);
                    if (d <= MapGeometry.POCKET) {
                        solid.add(p);
                    }
                    if (d >= MapGeometry.POCKET) {
                        dotted.add(p);
                    }
                }
                marks.add(new Stroke(solid, "marking_white", LINE, 1.0, 0, 0, false, true, true));
                marks.add(new Stroke(dotted, "marking_white", LINE, 1.0, DOT, DOT_GAP, false, true, true));
                // Left-turn arrows in the pocket.
                for (double d : new double[] {12 * FT, 70 * FT}) {
                    arrow(legPoint(i, sy, LANE / 2, d), 0, -sy, true);
                }
                // Stop bar across the left-turn and through lanes.
                double[] p0 = legPoint(i, sy, 0, -MapGeometry.STOP_BAR);
                double[] p1 = legPoint(i, sy, LANE * (cl + 1), 0);
                marks.add(rect(p0[0], p0[1], p1[0], p1[1], "marking_white", true));
                // Crosswalk over the cross street, between the route's curb and the stop bar.
                double h0 = geo.mainHalfWidth(ml(i));
                double half = geo.crossHalf(i);
                for (double x = -half + 1.5 * FT; x + 2 * FT <= half - 0.5 * FT; x += 4 * FT) {
                    marks.add(rect(nodeX + x, sy * h0, nodeX + x + 2 * FT, sy * (h0 + MapGeometry.CROSSWALK),
                            "marking_white", true));
                }
            } else {
                // Splitter island between the entry and the exit.
                List<double[]> island = new ArrayList<>();
                List<double[]> back = new ArrayList<>();
                for (double d = circle - 2 + 1.5; d < taperEnd; d += 1) {
                    double w = LANE * (1 - MapGeometry.pocketClosed(d)) - 0.6;
                    if (w < 0.4) {
                        break;
                    }
                    island.add(legPoint(i, sy, w, d));
                    back.add(0, legPoint(i, sy, -w, d));
                }
                island.addAll(back);
                if (island.size() >= 3) {
                    islands.add(polygon(island, "concrete", false));
                    curbs.add(new Stroke(island, "road_edge", CURB, 1.0, 0, 0, true, false, false));
                }
                // Yield line across the entry lanes, at the edge of the circle.
                for (int lane = 1; lane <= cl; lane++) {
                    double off = MapGeometry.crossApproachOffset(lane, 0);
                    double y = yieldDistance(i, off);
                    yieldLine(nodeX + sy * off, sy * y, 0, -sy);
                }
            }
            // Lane lines between through lanes (approach side) and between exit lanes.
            for (int k = 1; k < cl; k++) {
                int lane = k;
                List<double[]> solid = new ArrayList<>();
                List<double[]> broken = new ArrayList<>();
                for (double d = 0; d <= leg; d += 1) {
                    if (!outside.test(d)) {
                        continue;
                    }
                    double[] p = legPoint(i, sy, LANE * (lane + 1 - MapGeometry.pocketClosed(d)), d);
                    if (d <= SOLID_APPROACH) {
                        solid.add(p);
                    }
                    if (d >= SOLID_APPROACH) {
                        broken.add(p);
                    }
                }
                marks.add(new Stroke(solid, "marking_white", LINE, 1.0, 0, 0, false, true, true));
                marks.add(new Stroke(broken, "marking_white", LINE, 1.0, MapGeometry.DASH, MapGeometry.DASH_GAP,
                        false, true, true));
                List<double[]> exit = new ArrayList<>();
                for (double d = exitStart; d <= leg; d += 1) {
                    if (outside.test(d)) {
                        exit.add(legPoint(i, sy, -LANE * (lane + 1 - MapGeometry.pocketClosed(d)), d));
                    }
                }
                marks.add(new Stroke(exit, "marking_white", LINE, 1.0, MapGeometry.DASH, MapGeometry.DASH_GAP,
                        false, true, true));
            }
        }

        // -------------------------------------------------------------- intersection corners

        private void intersectionCorners(int i) {
            double nodeX = geo.nodeX(i);
            double half = geo.crossHalf(i);
            for (double sx : new double[] {1, -1}) {
                for (double sy : new double[] {1, -1}) {
                    double h = cornerCurb(i, sx, sy);
                    fillet(nodeX + sx * half, sy * h, sx, 0, 0, sy);
                }
                // Crosswalk over the state route, beside the cross street.
                double hs = cornerCurb(i, sx, 1);
                double hn = cornerCurb(i, sx, -1);
                double x0 = nodeX + sx * half;
                double x1 = nodeX + sx * (half + MapGeometry.CROSSWALK);
                for (double y = -hn + 1.5 * FT; y + 2 * FT <= hs - 0.5 * FT; y += 4 * FT) {
                    marks.add(rect(x0, y, x1, y + 2 * FT, "marking_white", true));
                }
            }
        }

        /**
         * Curb return at a corner: pavement filled between the two curb lines and a 25 ft arc
         * tangent to both. (ax, ay) and (bx, by) point along each curb away from the corner.
         */
        private void fillet(double cx, double cy, double ax, double ay, double bx, double by) {
            double r = R_CORNER;
            double ox = cx + (ax + bx) * r;
            double oy = cy + (ay + by) * r;
            List<double[]> arc = new ArrayList<>();
            for (int k = 0; k <= 12; k++) {
                double t = k / 12.0 * Math.PI / 2;
                arc.add(new double[] {ox - r * (bx * Math.cos(t) + ax * Math.sin(t)),
                        oy - r * (by * Math.cos(t) + ay * Math.sin(t))});
            }
            // The fill reaches a little into both roadways, so no seam shows where they meet.
            List<double[]> fill = new ArrayList<>(arc);
            double lap = 0.6;
            fill.add(new double[] {cx + bx * r - ax * lap, cy + by * r - ay * lap});
            fill.add(new double[] {cx - (ax + bx) * lap, cy - (ay + by) * lap});
            fill.add(new double[] {cx + ax * r - bx * lap, cy + ay * r - by * lap});
            legs.add(polygon(fill, "road", false));
            curbs.add(curb(arc));
        }

        // -------------------------------------------------------------- rebuilt layouts

        /**
         * A route the player can rebuild: the painted median with its hatching, the left-turn bays
         * cut into it, right-turn bays beside the kerb lane, and slip lanes round the corners.
         */
        private void rebuiltLayout() {
            List<double[]> bare = new ArrayList<>();        // stretches of median with no hatching
            for (int i = 0; i < n; i++) {
                double reach = geo.boxHalfX(i) + 1;
                bare.add(new double[] {geo.nodeX(i) - reach, geo.nodeX(i) + reach});
                if (!signal(i) || sim.design(i) == null) {
                    continue;
                }
                for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
                    ApproachDesign a = design(i, d);
                    double s = d == Direction.EB ? 1 : -1;
                    double stop = geo.stopLineX(i, d);
                    if (a.leftBay()) {
                        double back = stop - s * a.leftBayM() * MapGeometry.WORLD_PER_METER;
                        double nose = back - s * MapGeometry.BAY_TAPER;
                        bare.add(new double[] {Math.min(stop, nose), Math.max(stop, nose)});
                        leftBay(s, stop, back, nose);
                    }
                    if (a.rightBay() && !a.slip()) {
                        rightBay(i, s, stop, a);
                    }
                }
                for (Direction d : Direction.values()) {
                    if (design(i, d).slip()) {
                        slipLane(i, d);
                    }
                }
            }
            // Diagonal hatching, leaning towards oncoming traffic, every 8 m.
            double h = median / 2 - LINE * 1.5;
            double step = 8 * MapGeometry.WORLD_PER_METER;
            for (double x = left + step; x < right - step; x += step) {
                boolean skip = false;
                for (double[] b : bare) {
                    skip |= x + h > b[0] && x - h < b[1];
                }
                if (!skip) {
                    extras.add(new Stroke(List.of(new double[] {x - h, h}, new double[] {x + h, -h}), "marking_yellow",
                            LINE, 0, 0, 0, false, true, true));
                }
            }
        }

        /** A left-turn bay in the median: s is +1 eastbound (south side), -1 westbound. */
        private void leftBay(double s, double stop, double back, double nose) {
            double edge = s * (median / 2 - LINE / 2);       // the yellow line beside the through lanes
            // That line becomes the white lane line between the bay and the lane beside it.
            extras.add(new Stroke(List.of(new double[] {nose, edge}, new double[] {stop, edge}), "road", LINE * 1.8, 0,
                    0, 0, false, true, false));
            extras.add(new Stroke(List.of(new double[] {back, s * median / 2}, new double[] {stop, s * median / 2}),
                    "marking_white", LINE, 1.0, 0, 0, false, true, true));
            // The hatched median closes on a diagonal where the bay opens.
            extras.add(new Stroke(List.of(new double[] {nose, edge}, new double[] {back, -edge}), "marking_yellow",
                    LINE, 1.0, 0, 0, false, true, false));
            extras.add(rect(stop, -s * (median / 2 - LINE), stop + s * MapGeometry.STOP_BAR, s * median / 2,
                    "marking_white", true));
            double length = Math.abs(stop - back);
            for (double at : new double[] {8 * FT + 6, length - 10}) {
                if (at > 8 && at <= length - 4) {
                    arrowInto(extras, new double[] {stop - s * at, 0}, s, 0, true);
                }
            }
        }

        /** A right-turn bay beside the kerb lane, opening over a taper. */
        private void rightBay(int i, double s, double stop, ApproachDesign a) {
            int lanes = a.lanes();
            double edge = median / 2 + lanes * LANE;         // right edge of the kerb lane
            double back = stop - s * a.rightBayM() * MapGeometry.WORLD_PER_METER;
            double nose = back - s * MapGeometry.BAY_TAPER;
            double end = geo.nodeX(i) - s * (geo.crossHalf(i) + R_CORNER - LAP);   // where the corner return starts
            double inner = geo.mainHalfWidth(lanes);
            double outer = geo.mainHalfWidth(lanes + 1);
            List<double[]> pavement = new ArrayList<>();
            pavement.add(new double[] {nose, s * (edge - LINE)});
            pavement.add(new double[] {end, s * (edge - LINE)});
            pavement.add(new double[] {end, s * outer});
            pavement.add(new double[] {back, s * outer});
            pavement.add(new double[] {nose, s * inner});
            extras.add(polygon(pavement, "road", false));
            extras.add(curb(List.of(new double[] {nose, s * inner}, new double[] {back, s * outer},
                    new double[] {end, s * outer})));
            // Lane line beside the kerb lane: dotted across the taper, solid along the bay.
            extras.add(new Stroke(List.of(new double[] {nose, s * edge}, new double[] {back, s * edge}), "marking_white",
                    LINE, 1.0, DOT, DOT_GAP, false, true, true));
            extras.add(new Stroke(List.of(new double[] {back, s * edge}, new double[] {stop, s * edge}), "marking_white",
                    LINE, 1.0, 0, 0, false, true, true));
            double ye = s * (edge + LANE + LINE / 2);
            extras.add(new Stroke(List.of(new double[] {back, ye}, new double[] {stop, ye}), "marking_white", LINE, 1.0,
                    0, 0, false, true, true));
            extras.add(rect(stop, s * edge, stop + s * MapGeometry.STOP_BAR, s * (edge + LANE), "marking_white", true));
            double length = Math.abs(stop - back);
            if (length > 14) {
                arrowInto(extras, new double[] {stop - s * (8 * FT + 6), s * (edge + LANE / 2)}, s, 0, false);
            }
        }

        /** A slip lane: its roadway round the corner, the island it leaves, and the give-way line at its end. */
        private void slipLane(int i, Direction d) {
            List<double[]> pts = densify(geo.slip(sim, i, d).roadway(), 1.0);
            double half = MapGeometry.SLIP_WIDTH / 2;
            extras.add(new Stroke(pts, "road", MapGeometry.SLIP_WIDTH, 0, 0, 0, false, true, false));
            double sx = d == Direction.EB || d == Direction.SB ? -1 : 1;
            double sy = d == Direction.EB || d == Direction.NB ? 1 : -1;
            double cornerX = geo.nodeX(i) + sx * geo.crossHalf(i);
            double cornerY = sy * cornerCurb(i, sx, sy);
            // The island: what is left of the corner between the slip lane and the two roads.
            List<double[]> island = new ArrayList<>();
            for (double[] p : offset(pts, -half)) {
                if (sy * p[1] > Math.abs(cornerY) + 0.6 && sx * (p[0] - cornerX) > 0.6) {
                    island.add(p);
                }
            }
            if (island.size() >= 3) {
                double[] first = island.get(0);
                double[] last = island.get(island.size() - 1);
                boolean fromRoute = d.isArterial();
                // Close it along the two curbs it sits between.
                island.add(fromRoute ? new double[] {cornerX + sx * 0.6, last[1]} : new double[] {last[0], cornerY + sy * 0.6});
                island.add(new double[] {cornerX + sx * 0.6, cornerY + sy * 0.6});
                island.add(fromRoute ? new double[] {first[0], cornerY + sy * 0.6} : new double[] {cornerX + sx * 0.6, first[1]});
                extras.add(polygon(island, "concrete", false));
                extras.add(new Stroke(island, "road_edge", CURB, 1.0, 0, 0, true, false, false));
            }
            // Outer curb, where the slip lane is clear of both roads.
            keepRuns(offset(pts, half), p -> sy * p[1] > Math.abs(cornerY) - 0.3 && sx * (p[0] - cornerX) > -0.3
                    || !onRoute(p) && !onCrossStreet(i, p), run -> extras.add(curb(run)));
            // Give-way line where it joins the road it turns into.
            double[] end = pts.get(pts.size() - 1);
            double[] before = pts.get(Math.max(0, pts.size() - 16));
            double dx = end[0] - before[0];
            double dy = end[1] - before[1];
            double len = Math.hypot(dx, dy);
            if (len > 1e-6) {
                List<double[]> inner = offset(pts, -half);
                double[] at = inner.get(Math.max(0, inner.size() - 16));
                double[] out = offset(pts, half).get(Math.max(0, pts.size() - 16));
                extras.add(new Stroke(List.of(at, out), "marking_white", LINE * 1.5, 1.0, DOT, DOT, false, true, true));
            }
        }

        private boolean onRoute(double[] p) {
            return Math.abs(p[1]) < curbAt(p[0], p[1] >= 0 ? 1 : -1) + 0.3;
        }

        private boolean onCrossStreet(int i, double[] p) {
            return Math.abs(p[0] - geo.nodeX(i)) < geo.crossHalfUpstream(i) + 0.3;
        }

        // -------------------------------------------------------------- roundabouts

        private void roundabout(int i) {
            int ml = ml(i);
            double x = geo.nodeX(i);
            double r = radius(i);
            double island = geo.islandRadius(ml);
            circles.add(new Circle(x, 0, r, "road", 0, 0, 0, false));
            islands.add(new Circle(x, 0, island, "concrete", 0, 0, 0, false));
            islands.add(new Circle(x, 0, island - APRON, "grass", 0, 0, 0, false));
            curbs.add(new Circle(x, 0, island, "road_edge", CURB, 0, 0, false));
            curbs.add(new Circle(x, 0, island - APRON, "road_edge", CURB * 0.6, 0, 0, true));
            // Outer curb, broken where the legs come in.
            List<double[]> ring = new ArrayList<>();
            for (int k = 0; k <= 720; k++) {
                double a = k / 720.0 * 2 * Math.PI;
                ring.add(new double[] {x + r * Math.cos(a), r * Math.sin(a)});
            }
            double bhy = geo.boxHalfY(ml);
            keepRuns(ring, p -> {
                if (onArterial(p[0], p[1])) {
                    return false;
                }
                double d = Math.abs(p[1]) - bhy;
                return Math.abs(p[0] - x) > geo.crossCurbOffset(i, d) - 0.05;
            }, run -> curbs.add(curb(run)));
            // Lane line between the two circulating lanes.
            if (MapGeometry.roundaboutLanes(ml) == 2) {
                double rl = r - MapGeometry.circulatingLane(ml);
                marks.add(new Circle(x, 0, rl, "marking_white", LINE, MapGeometry.DASH, MapGeometry.DASH, true));
            }
        }

        /**
         * MUTCD yield line ("shark's teeth"): a row of triangles across a lane, pointing back at
         * approaching traffic. (x, y) is the lane centre at the line; (dx, dy) the travel direction.
         */
        private void yieldLine(double x, double y, double dx, double dy) {
            double lx = dy;
            double ly = -dx;                              // left of travel
            double base = 2 * FT;
            double height = 3 * FT;
            for (double v = -LANE / 2 + 0.5 * FT; v + base <= LANE / 2 - 0.4 * FT; v += 3 * FT) {
                // Base on the far side of the line, apex at the line itself.
                double[] xs = {x + lx * v + dx * height, x + lx * (v + base) + dx * height, x + lx * (v + base / 2)};
                double[] ys = {y + ly * v + dy * height, y + ly * (v + base) + dy * height, y + ly * (v + base / 2)};
                marks.add(new Fill(xs, ys, "marking_white", true));
            }
        }

        // -------------------------------------------------------------- jughandles

        private void ramp(RampInfo r) {
            List<double[]> pts = r.pts;
            // Pavement: a wide stroke along the centre line, then curb returns at the T junction.
            double s = r.s;
            List<double[]> paved = new ArrayList<>(pts);
            paved.add(new double[] {r.xBar + s * 1.0, r.y1});          // lap into the cross street
            legs.add(new Stroke(paved, "road", MapGeometry.RAMP_WIDTH, 0, 0, 0, false, true, false));
            for (double side : new double[] {1, -1}) {
                fillet(r.xBar, r.y1 + side * RAMP_HALF, -s, 0, 0, side);
            }
            // Curbs and white edge lines either side; nothing inside the state route's pavement.
            double bar = r.path.stopBar();
            for (double side : new double[] {1, -1}) {
                List<double[]> curb = offset(pts, side * RAMP_HALF);
                keepRuns(curb, p -> !onArterial(p[0], p[1]) && s * (p[0] - r.xBar) < -R_CORNER + LAP,
                        run -> curbs.add(curb(run)));
                List<double[]> edge = offset(pts, side * (MapGeometry.RAMP_LANE / 2));
                List<double[]> along = alongDistances(pts);
                List<double[]> keep = new ArrayList<>();
                for (int k = 0; k < edge.size(); k++) {
                    double[] p = edge.get(k);
                    if (along.get(k)[0] <= bar && Math.abs(p[1]) > curbAt(p[0], Math.signum(p[1])) + LINE) {
                        keep.add(p);
                    } else if (!keep.isEmpty()) {
                        marks.add(new Stroke(keep, "marking_white", LINE, 1.0, 0, 0, false, true, true));
                        keep = new ArrayList<>();
                    }
                }
                if (keep.size() >= 2) {
                    marks.add(new Stroke(keep, "marking_white", LINE, 1.0, 0, 0, false, true, true));
                }
            }
            // Stop bar and STOP sign at the T junction.
            MapGeometry.Pose at = r.path.poseAt(bar + MapGeometry.STOP_BAR / 2);
            double hx = Math.cos(Math.toRadians(at.headingDeg()));
            double hy = Math.sin(Math.toRadians(at.headingDeg()));
            double nx = -hy;
            double ny = hx;                               // right of travel
            double hw = MapGeometry.RAMP_LANE / 2;
            double hb = MapGeometry.STOP_BAR / 2;
            double[] xs = {at.x() - hx * hb - nx * hw, at.x() + hx * hb - nx * hw,
                at.x() + hx * hb + nx * hw, at.x() - hx * hb + nx * hw};
            double[] ys = {at.y() - hy * hb - ny * hw, at.y() + hy * hb - ny * hw,
                at.y() + hy * hb + ny * hw, at.y() - hy * hb + ny * hw};
            marks.add(new Fill(xs, ys, "marking_white", true));
            // The sign stands behind the curb return on the right, just off the middle of its arc.
            double out = 0.293 * R_CORNER + 0.8;
            signs.add(new StopSign(r.xBar - s * out, r.y1 + s * (RAMP_HALF + out), -s / Math.sqrt(2),
                    s / Math.sqrt(2)));
        }

        // -------------------------------------------------------------- shapes

        private void arrow(double[] at, double dx, double dy, boolean leftTurn) {
            arrowInto(marks, at, dx, dy, leftTurn);
        }

        /** A turn arrow: to the left, or (mirrored) to the right. */
        private void arrowInto(List<Op> into, double[] at, double dx, double dy, boolean leftTurn) {
            // Lane-use arrow, about 8 ft long, in (forward, left) feet from its tail.
            double[][] shape = {{0, -0.5}, {5, -0.5}, {5, 2.5}, {6.2, 2.5}, {4.5, 4.6}, {2.8, 2.5}, {4, 2.5},
                {4, 0.5}, {0, 0.5}};
            double lx = dy;
            double ly = -dx;
            double scale = 1.4 * FT;
            double[] xs = new double[shape.length];
            double[] ys = new double[shape.length];
            for (int k = 0; k < shape.length; k++) {
                double u = (shape[k][0] - 3) * scale;
                double v = (shape[k][1] - 1.5) * scale * (leftTurn ? 1 : -1);
                xs[k] = at[0] + dx * u + lx * v;
                ys[k] = at[1] + dy * u + ly * v;
            }
            into.add(new Fill(xs, ys, "marking_white", true));
        }

        private static Fill rect(double x0, double y0, double x1, double y1, String role, boolean detail) {
            double ax = Math.min(x0, x1);
            double bx = Math.max(x0, x1);
            double ay = Math.min(y0, y1);
            double by = Math.max(y0, y1);
            return new Fill(new double[] {ax, bx, bx, ax}, new double[] {ay, ay, by, by}, role, detail);
        }

        private static Fill polygon(List<double[]> pts, String role, boolean detail) {
            double[] xs = new double[pts.size()];
            double[] ys = new double[pts.size()];
            for (int k = 0; k < pts.size(); k++) {
                xs[k] = pts.get(k)[0];
                ys[k] = pts.get(k)[1];
            }
            return new Fill(xs, ys, role, detail);
        }

        private static Stroke line(double x0, double y0, double x1, double y1, String role, double dash,
                                   double gap) {
            boolean centre = "marking_yellow".equals(role);
            return new Stroke(List.of(new double[] {x0, y0}, new double[] {x1, y1}), role, LINE, 1.0, dash, gap,
                    false, true, !centre);
        }

        private static Stroke curb(List<double[]> run) {
            return new Stroke(run, "road_edge", CURB, 1.0, 0, 0, false, false, false);
        }

        // -------------------------------------------------------------- polyline helpers

        private interface PointTest {
            boolean keep(double[] p);
        }

        /** Calls {@code out} for each run of two or more consecutive points that pass the test. */
        private static void keepRuns(List<double[]> pts, PointTest test, java.util.function.Consumer<List<double[]>> out) {
            List<double[]> run = new ArrayList<>();
            for (double[] p : pts) {
                if (test.keep(p)) {
                    run.add(p);
                } else {
                    if (run.size() >= 2) {
                        out.accept(run);
                    }
                    run = new ArrayList<>();
                }
            }
            if (run.size() >= 2) {
                out.accept(run);
            }
        }

        /** Splits a polyline into runs that pass the test and runs that do not, sharing end points. */
        private static void splitRuns(List<double[]> pts, PointTest test,
                                      java.util.function.BiConsumer<List<double[]>, Boolean> out) {
            if (pts.size() < 2) {
                return;
            }
            List<double[]> run = new ArrayList<>();
            boolean state = test.keep(pts.get(0));
            for (double[] p : pts) {
                boolean now = test.keep(p);
                if (now != state) {
                    run.add(p);
                    out.accept(run, state);
                    run = new ArrayList<>();
                    state = now;
                }
                run.add(p);
            }
            if (run.size() >= 2) {
                out.accept(run, state);
            }
        }

        private static List<double[]> densify(List<double[]> pts, double step) {
            List<double[]> out = new ArrayList<>();
            for (int k = 0; k + 1 < pts.size(); k++) {
                double[] a = pts.get(k);
                double[] b = pts.get(k + 1);
                int parts = Math.max(1, (int) Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / step));
                for (int j = 0; j < parts; j++) {
                    double t = j / (double) parts;
                    out.add(new double[] {a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])});
                }
            }
            out.add(pts.get(pts.size() - 1));
            return out;
        }

        /** Distance along the polyline at each of its points, as one-element arrays. */
        private static List<double[]> alongDistances(List<double[]> pts) {
            List<double[]> out = new ArrayList<>();
            double total = 0;
            for (int k = 0; k < pts.size(); k++) {
                if (k > 0) {
                    total += Math.hypot(pts.get(k)[0] - pts.get(k - 1)[0], pts.get(k)[1] - pts.get(k - 1)[1]);
                }
                out.add(new double[] {total});
            }
            return out;
        }

        /** The polyline moved sideways: positive to the right of travel (y grows downward). */
        private static List<double[]> offset(List<double[]> pts, double by) {
            List<double[]> out = new ArrayList<>();
            for (int k = 0; k < pts.size(); k++) {
                double[] a = pts.get(Math.max(0, k - 1));
                double[] b = pts.get(Math.min(pts.size() - 1, k + 1));
                double dx = b[0] - a[0];
                double dy = b[1] - a[1];
                double len = Math.hypot(dx, dy);
                if (len < 1e-9) {
                    continue;
                }
                out.add(new double[] {pts.get(k)[0] - dy / len * by, pts.get(k)[1] + dx / len * by});
            }
            return out;
        }

        private static double distanceToPolyline(List<double[]> pts, double x, double y) {
            double best = Double.MAX_VALUE;
            for (int k = 0; k + 1 < pts.size(); k++) {
                double[] a = pts.get(k);
                double[] b = pts.get(k + 1);
                double dx = b[0] - a[0];
                double dy = b[1] - a[1];
                double ll = dx * dx + dy * dy;
                double t = ll < 1e-12 ? 0 : Math.max(0, Math.min(1, ((x - a[0]) * dx + (y - a[1]) * dy) / ll));
                best = Math.min(best, Math.hypot(x - a[0] - t * dx, y - a[1] - t * dy));
            }
            return best;
        }
    }
}

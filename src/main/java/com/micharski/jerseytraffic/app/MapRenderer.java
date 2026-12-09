package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.assets.AssetManifest.Sprite;
import com.micharski.jerseytraffic.assets.SpriteNames;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Link;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.sim.StatsCollector;
import com.micharski.jerseytraffic.theme.ThemeMode;
import com.micharski.jerseytraffic.viz.MapGeometry;
import com.micharski.jerseytraffic.viz.VehicleVisualizer;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.scene.text.TextAlignment;

/**
 * Paints the map canvas: graph paper, roads, vehicle symbols, signals and drafting furniture.
 * Reads the session and the visualizer; changes nothing. Everything is drawn directly on one
 * canvas, so there is no scene-graph node per road or vehicle.
 */
final class MapRenderer {

    private static final double LANE = MapGeometry.LANE;
    private static final double MEDIAN = MapGeometry.MEDIAN;
    private static final double SHOULDER = MapGeometry.SHOULDER;

    /** Everything one repaint needs. */
    static final class Frame {
        GameSession session;
        VehicleVisualizer vehicles;
        MapGeometry geometry;
        Camera camera;
        int selected = -1;
        /** Flipbook frame counter; advances at the fixed animation rate. */
        long flipFrame;
        /** Animation time in seconds, derived from the flipbook counter. */
        double animSeconds;
    }

    private final Theme theme;
    private final Sprites sprites;

    MapRenderer(Theme theme, Sprites sprites) {
        this.theme = theme;
        this.sprites = sprites;
    }

    void draw(GraphicsContext gc, double w, double h, Frame f) {
        long boil = f.flipFrame / 3;
        gc.setGlobalAlpha(1.0);
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        drawGrain(gc, w, h);
        drawGrid(gc, w, h, f.camera);
        if (f.session != null) {
            drawDistricts(gc, f, boil, false);
            drawRoads(gc, f, boil);
            drawDimensions(gc, f, boil);
            drawDistricts(gc, f, boil, true);
            drawQueues(gc, f, boil);
            drawVehicles(gc, f);
            drawFurniture(gc, f, boil);
            drawSelection(gc, f, boil);
            drawNight(gc, w, h, f.session.hourOfDay());
        }
        drawSheet(gc, w, h, f, boil);
        if (f.session != null) {
            drawKeyMap(gc, w, h, f, boil);
        }
    }

    // ------------------------------------------------------------------ paper

    private void drawGrain(GraphicsContext gc, double w, double h) {
        Image grain = sprites.sheet(SpriteNames.PAPER_GRAIN, theme.mode());
        gc.setGlobalAlpha(0.8);
        for (double y = 0; y < h; y += grain.getHeight()) {
            for (double x = 0; x < w; x += grain.getWidth()) {
                gc.drawImage(grain, x, y);
            }
        }
        gc.setGlobalAlpha(1.0);
    }

    private void drawGrid(GraphicsContext gc, double w, double h, Camera cam) {
        gc.setLineWidth(1);
        double minor = 20;
        double major = 100;
        if (minor * cam.zoom() >= 7) {
            gc.setStroke(theme.color("grid"));
            gridLines(gc, w, h, cam, minor);
        }
        gc.setStroke(theme.color("grid_major"));
        gridLines(gc, w, h, cam, major);
    }

    private static void gridLines(GraphicsContext gc, double w, double h, Camera cam, double step) {
        double x0 = Math.floor(cam.wx(0) / step) * step;
        for (double x = x0; cam.sx(x) <= w; x += step) {
            double sx = Math.round(cam.sx(x)) + 0.5;
            gc.strokeLine(sx, 0, sx, h);
        }
        double y0 = Math.floor(cam.wy(0) / step) * step;
        for (double y = y0; cam.sy(y) <= h; y += step) {
            double sy = Math.round(cam.sy(y)) + 0.5;
            gc.strokeLine(0, sy, w, sy);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static int mainLanes(FlowSimulation sim, int node) {
        return sim.approach(node, Direction.EB).lanes();
    }

    private static double halfY(FlowSimulation sim, int node) {
        return MapGeometry.mainHalfWidth(mainLanes(sim, node));
    }

    private void fillWorld(GraphicsContext gc, Camera cam, double x0, double y0, double x1, double y1) {
        double sx = cam.sx(Math.min(x0, x1));
        double sy = cam.sy(Math.min(y0, y1));
        gc.fillRect(sx, sy, Math.abs(x1 - x0) * cam.zoom(), Math.abs(y1 - y0) * cam.zoom());
    }

    private static void lineWorld(GraphicsContext gc, Camera cam, double x0, double y0, double x1, double y1,
                                  long key, long boil) {
        Pencil.line(gc, cam.sx(x0), cam.sy(y0), cam.sx(x1), cam.sy(y1), key, boil, 0.7);
    }

    private double labelSize(Camera cam, double base) {
        return Math.max(9, Math.min(base + 3, base * Math.sqrt(Math.max(0.3, cam.zoom())) + 1));
    }

    // ------------------------------------------------------------------ districts

    /** Boundary lines (under the roads) or district names (over them, with the dimensions). */
    private void drawDistricts(GraphicsContext gc, Frame f, long boil, boolean names) {
        Level level = f.session.level();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        double leg = geo.crossLeg();
        double top = -(MapGeometry.mainHalfWidth(3) + leg + 26);
        double bottom = MapGeometry.mainHalfWidth(3) + leg + 26;
        // District names sit under the dimension line, clear of the street names on the north legs.
        double nameSize = labelSize(cam, 11);
        double nameY = dimensionY(f) + nameGap(cam);
        gc.setFont(theme.bold(nameSize));
        gc.setTextBaseline(VPos.CENTER);
        int runStart = 0;
        for (int i = 0; i < geo.size(); i++) {
            boolean last = i == geo.size() - 1;
            boolean boundary = !last && !level.districtOf(i).id().equals(level.districtOf(i + 1).id());
            if (boundary || last) {
                double left = runStart == 0 ? geo.nodeX(0) - geo.entryStub() : (geo.nodeX(runStart - 1) + geo.nodeX(runStart)) / 2;
                double right = last ? geo.nodeX(i) + geo.entryStub() : (geo.nodeX(i) + geo.nodeX(i + 1)) / 2;
                if (names) {
                    String name = level.districtOf(i).name();
                    plate(gc, name, nameSize, cam.sx((left + right) / 2), nameY);
                    gc.setFill(theme.color("ink_soft"));
                    gc.setTextAlign(TextAlignment.CENTER);
                    gc.fillText(name, cam.sx((left + right) / 2), nameY);
                } else if (boundary) {
                    gc.setStroke(theme.color("ink_faint"));
                    gc.setLineWidth(1.4);
                    Pencil.dashed(gc, cam.sx(right), cam.sy(top - 12), cam.sx(right), cam.sy(bottom + 12), 14, 5,
                            900 + i, boil, 0.6);
                }
                runStart = i + 1;
            }
        }
    }

    // ------------------------------------------------------------------ roads

    private void drawRoads(GraphicsContext gc, Frame f, long boil) {
        FlowSimulation sim = f.session.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        int n = geo.size();
        CorridorSpec spec = geo.spec();
        double leg = geo.crossLeg();
        double stub = geo.entryStub();

        // Cross-street legs.
        for (int i = 0; i < n; i++) {
            int crossLanes = spec.intersections().get(i).crossLanes();
            double half = halfY(sim, i);
            double cw = crossLanes * LANE + SHOULDER;
            double x = geo.nodeX(i);
            gc.setFill(theme.color("road"));
            fillWorld(gc, cam, x - cw, half, x + cw, half + leg);
            fillWorld(gc, cam, x - cw, -half - leg, x + cw, -half);
            gc.setStroke(theme.color("road_edge"));
            gc.setLineWidth(1.5);
            for (int side = -1; side <= 1; side += 2) {
                lineWorld(gc, cam, x + side * cw, half, x + side * cw, half + leg, 2000 + i * 10 + side, boil);
                lineWorld(gc, cam, x + side * cw, -half, x + side * cw, -half - leg, 2005 + i * 10 + side, boil);
            }
            gc.setStroke(theme.color("amber"));
            gc.setLineWidth(1.3);
            lineWorld(gc, cam, x - 1.2, half + 2, x - 1.2, half + leg, 2100 + i, boil);
            lineWorld(gc, cam, x + 1.2, half + 2, x + 1.2, half + leg, 2110 + i, boil);
            lineWorld(gc, cam, x - 1.2, -half - 2, x - 1.2, -half - leg, 2120 + i, boil);
            lineWorld(gc, cam, x + 1.2, -half - 2, x + 1.2, -half - leg, 2130 + i, boil);

            if (sim.control(i) == FlowSimulation.Control.SIGNAL) {
                drawJughandles(gc, cam, geo, i, mainLanes(sim, i), boil);
            }

            // Street name at the end of the north leg. When the key map or zoom buttons would cover
            // it, it slides down the leg and sits on a paper patch, like a label on a cut-off sheet.
            double nameSize = labelSize(cam, 10);
            String name = spec.intersections().get(i).name();
            double nameY = cam.sy(-half - leg) - 4;
            double floor = cam.insetTop() + nameSize + 4;
            gc.setFont(theme.bold(nameSize));
            if (nameY < floor && floor < cam.sy(-half) - 10) {
                nameY = floor;
                plate(gc, name, nameSize, cam.sx(x), nameY - nameSize / 2 - 1);
            }
            gc.setFill(theme.color("ink"));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setTextBaseline(VPos.BOTTOM);
            gc.fillText(name, cam.sx(x), nameY);
        }

        // State route, segment by segment (stubs included). South half carries eastbound traffic.
        for (int s = -1; s < n; s++) {
            double x0 = s < 0 ? geo.nodeX(0) - geo.boxHalfX(0) - stub : geo.nodeX(s) + geo.boxHalfX(s);
            double x1 = s == n - 1 ? geo.nodeX(n - 1) + geo.boxHalfX(n - 1) + stub
                    : geo.nodeX(s + 1) - geo.boxHalfX(s + 1);
            int southLanes = sim.approach(Math.min(n - 1, s + 1), Direction.EB).lanes();
            int northLanes = sim.approach(Math.max(0, s), Direction.WB).lanes();
            drawHalf(gc, cam, x0, x1, southLanes, 1, 3000 + s * 20L, boil);
            drawHalf(gc, cam, x0, x1, northLanes, -1, 3010 + s * 20L, boil);
            gc.setFill(theme.color("ink_faint", 0.55));
            fillWorld(gc, cam, x0, -MEDIAN / 2, x1, MEDIAN / 2);
        }

        // Intersections.
        for (int i = 0; i < n; i++) {
            double x = geo.nodeX(i);
            double bx = geo.boxHalfX(i);
            double half = halfY(sim, i);
            if (sim.control(i) == FlowSimulation.Control.ROUNDABOUT) {
                double r = MapGeometry.roundaboutRadius(mainLanes(sim, i));
                gc.setFill(theme.color("road"));
                gc.fillOval(cam.sx(x - r), cam.sy(-r), 2 * r * cam.zoom(), 2 * r * cam.zoom());
                gc.setStroke(theme.color("road_edge"));
                gc.setLineWidth(1.6);
                Pencil.circle(gc, cam.sx(x), cam.sy(0), r * cam.zoom(), 4000 + i, boil, 0.8);
                sprites.draw(gc, SpriteNames.ROUNDABOUT_ISLAND, 0, theme.mode(), cam.sx(x), cam.sy(0),
                        r * 1.05 * cam.zoom(), 0);
            } else {
                gc.setFill(theme.color("road"));
                fillWorld(gc, cam, x - bx, -half, x + bx, half);
                int lanes = mainLanes(sim, i);
                int crossLanes = spec.intersections().get(i).crossLanes();
                gc.setStroke(theme.color("ink"));
                gc.setLineWidth(Math.max(2, 3.2 * cam.zoom()));
                lineWorld(gc, cam, x - bx, MEDIAN / 2, x - bx, MEDIAN / 2 + lanes * LANE, 4100 + i, boil);
                lineWorld(gc, cam, x + bx, -MEDIAN / 2, x + bx, -MEDIAN / 2 - lanes * LANE, 4110 + i, boil);
                lineWorld(gc, cam, x, half, x + crossLanes * LANE, half, 4120 + i, boil);
                lineWorld(gc, cam, x, -half, x - crossLanes * LANE, -half, 4130 + i, boil);
            }
        }

        // Route marker on the west stub.
        String number = spec.routeName().replaceAll("[^0-9]", "");
        if (!number.isEmpty()) {
            double cx = cam.sx(geo.nodeX(0) - geo.boxHalfX(0) - stub + 60);
            double cy = cam.sy(-MapGeometry.mainHalfWidth(2) - 30);
            double r = Math.max(10, 15 * Math.sqrt(cam.zoom()));
            gc.setFill(theme.color("paper"));
            gc.fillOval(cx - r, cy - r, 2 * r, 2 * r);
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(1.6);
            Pencil.circle(gc, cx, cy, r, 4200, boil, 0.5);
            gc.setFill(theme.color("ink"));
            gc.setFont(theme.bold(r * 0.95));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setTextBaseline(VPos.CENTER);
            gc.fillText(number, cx, cy);
        }
    }

    private void drawHalf(GraphicsContext gc, Camera cam, double x0, double x1, int lanes, int sign, long key,
                          long boil) {
        double inner = sign * MEDIAN / 2;
        double outer = sign * (MEDIAN / 2 + lanes * LANE + SHOULDER);
        gc.setFill(theme.color("road"));
        fillWorld(gc, cam, x0, inner, x1, outer);
        gc.setStroke(theme.color("road_edge"));
        gc.setLineWidth(1.6);
        lineWorld(gc, cam, x0, outer, x1, outer, key, boil);
        gc.setLineWidth(2.0);
        gc.setStroke(theme.color("ink"));
        lineWorld(gc, cam, x0, inner, x1, inner, key + 1, boil);
        gc.setStroke(theme.color("ink_soft"));
        gc.setLineWidth(1.0);
        for (int k = 1; k < lanes; k++) {
            double y = sign * (MEDIAN / 2 + k * LANE);
            Pencil.dashed(gc, cam.sx(x0), cam.sy(y), cam.sx(x1), cam.sy(y), Math.max(5, 12 * cam.zoom()),
                    Math.max(5, 12 * cam.zoom()), key + 2 + k, boil, 0.4);
        }
    }

    /**
     * Forward jughandle ramps, the New Jersey left turn: drawn from the same paths the vehicle
     * symbols follow. An ink stroke with a narrower road-coloured stroke on top gives an
     * outlined roadway.
     */
    private void drawJughandles(GraphicsContext gc, Camera cam, MapGeometry geo, int node, int mainLanes, long boil) {
        for (Direction arterial : new Direction[] {Direction.EB, Direction.WB}) {
            java.util.List<double[]> pts = geo.ramp(node, arterial, mainLanes).roadway();
            for (int pass = 0; pass < 2; pass++) {
                gc.setStroke(theme.color(pass == 0 ? "road_edge" : "road"));
                gc.setLineWidth((pass == 0 ? LANE + 3 : LANE) * cam.zoom());
                gc.setLineCap(javafx.scene.shape.StrokeLineCap.BUTT);
                gc.beginPath();
                for (int k = 0; k < pts.size(); k++) {
                    double sx = cam.sx(pts.get(k)[0]);
                    double sy = cam.sy(pts.get(k)[1]);
                    if (k == 0) {
                        gc.moveTo(sx, sy);
                    } else {
                        gc.lineTo(sx, sy);
                    }
                }
                gc.stroke();
            }
            gc.setLineCap(javafx.scene.shape.StrokeLineCap.SQUARE);
        }
    }

    // ------------------------------------------------------------------ dimensions

    private void drawDimensions(GraphicsContext gc, Frame f, long boil) {
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        CorridorSpec spec = geo.spec();
        boolean lifted = bottomLift(f) > 0;
        double y = dimensionY(f);
        double size = labelSize(cam, 10);
        gc.setStroke(theme.color("blue"));
        gc.setFill(theme.color("blue"));
        gc.setLineWidth(1.1);
        gc.setFont(theme.font(labelSize(cam, 10)));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setTextBaseline(VPos.BOTTOM);
        for (int i = 0; i < geo.size() - 1; i++) {
            double x0 = cam.sx(geo.nodeX(i));
            double x1 = cam.sx(geo.nodeX(i + 1));
            Pencil.line(gc, x0, y, x1, y, 5000 + i, boil, 0.5);
            for (double x : new double[] {x0, x1}) {
                Pencil.line(gc, x, y - 7, x, y + 7, 5100 + i + (long) x, boil, 0.3);
                Pencil.line(gc, x - 4, y + 4, x + 4, y - 4, 5200 + i + (long) x, boil, 0.3);
            }
            long feet = Math.round(spec.segmentLengthsM()[i] * 3.28084 / 10.0) * 10;
            String text = String.format("%,d FT / %d s", feet, spec.segmentTravelSeconds(i));
            if (text.length() * labelSize(cam, 10) * 0.62 > x1 - x0 - 8) {
                text = spec.segmentTravelSeconds(i) + " s";
            }
            if (lifted) {
                plate(gc, text, size, (x0 + x1) / 2, y - 3 - size / 2);
                gc.setFill(theme.color("blue"));
            }
            gc.fillText(text, (x0 + x1) / 2, y - 3);
        }
    }

    /**
     * How far the dimension line and district names rise to stay above the title block or legend
     * when the cross streets run off the bottom of the view. They never rise into the state route.
     */
    private double bottomLift(Frame f) {
        Camera cam = f.camera;
        double half = MapGeometry.mainHalfWidth(3);
        double leg = f.geometry.crossLeg();
        double lowest = cam.sy(half + leg + 30) + nameGap(cam) + labelSize(cam, 11) / 2 + 3;
        double limit = cam.sy(cam.visibleMaxY());
        double room = cam.sy(half + leg + 30) - (cam.sy(half) + 40);
        return Math.max(0, Math.min(lowest - limit, room));
    }

    /** Canvas y of the dimension line under the cross streets. */
    private double dimensionY(Frame f) {
        return f.camera.sy(MapGeometry.mainHalfWidth(3) + f.geometry.crossLeg() + 30) - bottomLift(f);
    }

    /** Canvas distance from the dimension line down to the district names: never less than a line. */
    private double nameGap(Camera cam) {
        return Math.max(32 * cam.zoom(), labelSize(cam, 11) + 4);
    }

    /** A paper patch behind a label so it reads where it crosses roads or grid. */
    private void plate(GraphicsContext gc, String text, double size, double cx, double cy) {
        double width = text.length() * size * 0.62 + 8;
        double height = size + 4;
        gc.setFill(theme.color("paper", 0.88));
        gc.fillRect(cx - width / 2, cy - height / 2, width, height);
    }

    // ------------------------------------------------------------------ traffic

    private void drawQueues(GraphicsContext gc, Frame f, long boil) {
        FlowSimulation sim = f.session.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        double jam = sim.config().jamSpacingMeters();
        gc.setStroke(theme.color("red"));
        gc.setLineWidth(Math.max(2, 2.6 * cam.zoom()));
        for (Link l : sim.links()) {
            double meters = Math.min(l.queueLengthM(jam), l.lengthM());
            if (meters < 12) {
                continue;
            }
            int node = l.intersection();
            int lanes = l.lanes();
            int ml = mainLanes(sim, node);
            MapGeometry.Pose a = geo.onApproach(node, l.direction(), lanes - 1, ml, 0);
            MapGeometry.Pose b = geo.onApproach(node, l.direction(), lanes - 1, ml, meters / l.lengthM());
            // Offset to the outer edge of the outermost lane.
            double rad = Math.toRadians(a.headingDeg() + 90);
            double ox = Math.cos(rad) * (LANE / 2 + 1.5);
            double oy = Math.sin(rad) * (LANE / 2 + 1.5);
            lineWorld(gc, cam, a.x() + ox, a.y() + oy, b.x() + ox, b.y() + oy, 6000 + l.id(), boil);
        }
        gc.setFill(theme.color("red"));
        gc.setFont(theme.bold(labelSize(cam, 10)));
        gc.setTextBaseline(VPos.CENTER);
        for (VehicleVisualizer.Overflow o : f.vehicles.overflows()) {
            boolean horizontal = Math.abs(Math.cos(Math.toRadians(o.headingDeg()))) > 0.5;
            String text = "+" + Math.round(o.hiddenVehicles()) + " VEH";
            if (horizontal) {
                boolean eastbound = Math.cos(Math.toRadians(o.headingDeg())) > 0;
                gc.setTextAlign(eastbound ? TextAlignment.LEFT : TextAlignment.RIGHT);
                double side = eastbound ? 1 : -1;
                gc.fillText(text, cam.sx(o.x()) + side * 4, cam.sy(o.y() + side * (2 * LANE + SHOULDER + 12)));
            } else {
                boolean northbound = Math.sin(Math.toRadians(o.headingDeg())) < 0;
                gc.setTextAlign(northbound ? TextAlignment.LEFT : TextAlignment.RIGHT);
                gc.fillText(text, cam.sx(o.x() + (northbound ? LANE + 6 : -LANE - 6)),
                        cam.sy(o.y()) + (northbound ? -8 : 8));
            }
        }
    }

    private void drawVehicles(GraphicsContext gc, Frame f) {
        Camera cam = f.camera;
        ThemeMode mode = theme.mode();
        double carWidth = Math.max(4, MapGeometry.VEHICLE_LENGTH * cam.zoom());
        for (VehicleVisualizer.Symbol s : f.vehicles.symbols()) {
            String name = switch (s.kind()) {
                case CAR_A -> SpriteNames.CAR_A;
                case CAR_B -> SpriteNames.CAR_B;
                case TRUCK -> SpriteNames.TRUCK;
            };
            Sprite spec = sprites.spec(name);
            // Each symbol starts its flipbook at a different frame so they do not wobble in unison.
            int frame = spec.frameAt(f.animSeconds + (s.id() % 7) * 0.31);
            // Size on the map is fixed per vehicle type, so art can be redrawn at any resolution.
            double width = carWidth * (s.kind() == VehicleVisualizer.Kind.TRUCK ? MapGeometry.TRUCK_LENGTH_RATIO : 1.0);
            sprites.draw(gc, name, frame, mode, cam.sx(s.x()), cam.sy(s.y()), width, s.headingDeg());
        }
    }

    // ------------------------------------------------------------------ signals and status

    private void drawFurniture(GraphicsContext gc, Frame f, long boil) {
        GameSession session = f.session;
        FlowSimulation sim = session.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        ThemeMode mode = theme.mode();
        double head = Math.max(14, 20 * cam.zoom());
        for (int i = 0; i < geo.size(); i++) {
            double x = geo.nodeX(i);
            double bx = geo.boxHalfX(i);
            double half = halfY(sim, i);
            boolean roundabout = sim.control(i) == FlowSimulation.Control.ROUNDABOUT;
            if (!roundabout) {
                SignalTiming.Phase phase = sim.phase(i);
                sprites.draw(gc, SpriteNames.SIGNAL_HEAD, frameFor(SignalTiming.mainAspect(phase)), mode,
                        cam.sx(x + bx) + head * 0.7, cam.sy(half) + head * 0.7, head, 0);
                sprites.draw(gc, SpriteNames.SIGNAL_HEAD, frameFor(SignalTiming.crossAspect(phase)), mode,
                        cam.sx(x - bx) - head * 0.7, cam.sy(-half) - head * 0.7, head, 0);
            }
            if (session.hasCameras(i)) {
                double cw = Math.max(11, 16 * cam.zoom());
                sprites.draw(gc, SpriteNames.CAMERA_POLE, 0, mode, cam.sx(x + bx) + head * 0.7,
                        cam.sy(half) + head * 1.9, cw, 0);
            }
            if (session.underConstruction(i) != null) {
                Sprite barrel = sprites.spec(SpriteNames.WORK_ZONE_BARREL);
                int frame = barrel.frameAt(f.animSeconds);
                double bw = Math.max(9, 13 * cam.zoom());
                for (int k = 0; k < 8; k++) {
                    double a = Math.PI / 8 + k * Math.PI / 4;
                    sprites.draw(gc, SpriteNames.WORK_ZONE_BARREL, (frame + k) % barrel.frames(), mode,
                            cam.sx(x + Math.cos(a) * (bx + 16)), cam.sy(Math.sin(a) * (half + 14)), bw, 0);
                }
                gc.setFill(theme.color("amber"));
                gc.setFont(theme.bold(labelSize(cam, 10)));
                gc.setTextAlign(TextAlignment.CENTER);
                gc.setTextBaseline(VPos.TOP);
                gc.fillText("WORK ZONE " + Math.round(session.constructionHoursLeft(i)) + "h", cam.sx(x),
                        cam.sy(half + 62));
            }

            // Level-of-service letter in the middle of the intersection.
            char los = StatsCollector.levelOfService(session.liveDelay(i));
            String role = los <= 'C' ? "green" : los <= 'E' ? "amber" : "red";
            double r = Math.max(10, 13 * Math.sqrt(cam.zoom()));
            double cx = cam.sx(x);
            double cy = cam.sy(0);
            gc.setFill(theme.color("paper"));
            gc.fillOval(cx - r, cy - r, 2 * r, 2 * r);
            gc.setStroke(theme.color(role));
            gc.setLineWidth(2.2);
            Pencil.circle(gc, cx, cy, r, 7000 + i, boil, 0.6);
            gc.setFill(theme.color(role));
            gc.setFont(theme.bold(r * 1.15));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setTextBaseline(VPos.CENTER);
            gc.fillText(String.valueOf(los), cx, cy);
        }
    }

    private static int frameFor(SignalTiming.Aspect aspect) {
        return switch (aspect) {
            case GREEN -> SpriteNames.SIGNAL_FRAME_GREEN;
            case YELLOW -> SpriteNames.SIGNAL_FRAME_YELLOW;
            case RED -> SpriteNames.SIGNAL_FRAME_RED;
        };
    }

    private void drawSelection(GraphicsContext gc, Frame f, long boil) {
        if (f.selected < 0) {
            return;
        }
        Camera cam = f.camera;
        double half = halfY(f.session.sim(), f.selected);
        double r = Math.max(26, (half + 30) * cam.zoom());
        double cx = cam.sx(f.geometry.nodeX(f.selected));
        double cy = cam.sy(0);
        gc.setStroke(theme.color("blue"));
        gc.setLineWidth(2.0);
        Pencil.circle(gc, cx, cy, r, 8000, boil, 1.4);
        gc.setLineWidth(1.0);
        Pencil.circle(gc, cx, cy, r + 5, 8001, boil, 1.6);
    }

    // ------------------------------------------------------------------ key map

    /** Canvas pixels the key map and zoom buttons cover at the top of the map. */
    static double topInset(double w, double h) {
        return h >= 160 ? 70 : 0;
    }

    /** Canvas pixels the title block (or, without one, the legend) covers at the bottom. */
    static double bottomInset(double w, double h) {
        return hasTitleBlock(w, h) ? 16 + TITLE_BLOCK_H + 6 : 32;
    }

    private static final double TITLE_BLOCK_W = 262;
    private static final double TITLE_BLOCK_H = 60;

    static boolean hasTitleBlock(double w, double h) {
        return w >= 620 && h >= 330;
    }

    /** Key map position on the canvas as {x, y, width, height}, or null if the canvas is too small. */
    static double[] keyMapRect(double w, double h) {
        double x = 66;
        double width = Math.min(320, w - x - 196);
        if (width < 120 || h < 160) {
            return null;
        }
        return new double[] {x, 16, width, 46};
    }

    /** World x under a canvas x inside the key map. */
    static double keyMapToWorldX(double[] r, MapGeometry.Bounds b, double canvasX) {
        double f = (canvasX - r[0] - 6) / (r[2] - 12);
        return b.minX() + Math.max(0, Math.min(1, f)) * b.width();
    }

    /**
     * The key map: the whole corridor in miniature, as on the first sheet of a plan set, with the
     * part on screen boxed in blue. Tap or drag it to move the view.
     */
    private void drawKeyMap(GraphicsContext gc, double w, double h, Frame f, long boil) {
        double[] r = keyMapRect(w, h);
        if (r == null) {
            return;
        }
        MapGeometry geo = f.geometry;
        MapGeometry.Bounds b = f.camera.bounds();
        double x0 = r[0] + 6;
        double span = r[2] - 12;
        double midY = r[1] + r[3] * 0.58;
        gc.setFill(theme.color("paper", 0.94));
        gc.fillRect(r[0], r[1], r[2], r[3]);
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.2);
        Pencil.rect(gc, r[0], r[1], r[2], r[3], 9300, boil, 0.3);
        gc.setFill(theme.color("ink_soft"));
        gc.setFont(theme.font(8.5));
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setTextBaseline(VPos.TOP);
        gc.fillText("KEY MAP", r[0] + 5, r[1] + 3);

        java.util.function.DoubleUnaryOperator kx = wx -> x0 + (wx - b.minX()) / b.width() * span;
        double legY = r[3] * 0.28;
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(2.2);
        gc.strokeLine(kx.applyAsDouble(geo.nodeX(0) - geo.entryStub()), midY,
                kx.applyAsDouble(geo.nodeX(geo.size() - 1) + geo.entryStub()), midY);
        gc.setLineWidth(1.2);
        for (int i = 0; i < geo.size(); i++) {
            double cx = kx.applyAsDouble(geo.nodeX(i));
            gc.setStroke(theme.color("ink"));
            gc.strokeLine(cx, midY - legY, cx, midY + legY);
            char los = StatsCollector.levelOfService(f.session.liveDelay(i));
            gc.setFill(theme.color(los <= 'C' ? "green" : los <= 'E' ? "amber" : "red"));
            gc.fillOval(cx - 3.5, midY - 3.5, 7, 7);
        }
        // Visible area.
        double vx0 = kx.applyAsDouble(Math.max(b.minX(), f.camera.visibleMinX()));
        double vx1 = kx.applyAsDouble(Math.min(b.maxX(), f.camera.visibleMaxX()));
        gc.setStroke(theme.color("blue"));
        gc.setLineWidth(1.6);
        gc.strokeRect(vx0, r[1] + 13, Math.max(3, vx1 - vx0), r[3] - 17);
    }

    // ------------------------------------------------------------------ night and sheet

    /** 0 in daylight, 1 in the middle of the night, with dusk and dawn ramps. */
    static double darkness(double hour) {
        if (hour >= 7 && hour <= 18) {
            return 0;
        }
        if (hour > 18 && hour < 20.5) {
            return (hour - 18) / 2.5;
        }
        if (hour > 4.5 && hour < 7) {
            return (7 - hour) / 2.5;
        }
        return 1;
    }

    private void drawNight(GraphicsContext gc, double w, double h, double hour) {
        double d = darkness(hour);
        if (d <= 0) {
            return;
        }
        gc.setFill(theme.color("night", 0.34 * d));
        gc.fillRect(0, 0, w, h);
    }

    private void drawSheet(GraphicsContext gc, double w, double h, Frame f, long boil) {
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.8);
        Pencil.rect(gc, 5, 5, w - 10, h - 10, 9000, boil, 0.5);
        gc.setLineWidth(0.9);
        Pencil.rect(gc, 9, 9, w - 18, h - 18, 9010, boil, 0.5);

        if (w >= 420 && h >= 240) {
            sprites.draw(gc, SpriteNames.NORTH_ARROW, 0, theme.mode(), 36, 40, 38, 0);
        }
        if (f.session == null) {
            return;
        }
        Level level = f.session.level();
        gc.setTextBaseline(VPos.CENTER);
        if (hasTitleBlock(w, h)) {
            double bw = TITLE_BLOCK_W;
            double bh = TITLE_BLOCK_H;
            double x = w - bw - 16;
            double y = h - bh - 16;
            gc.setFill(theme.color("paper", 0.92));
            gc.fillRect(x, y, bw, bh);
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(1.3);
            Pencil.rect(gc, x, y, bw, bh, 9100, boil, 0.4);
            gc.setLineWidth(0.8);
            Pencil.line(gc, x, y + 22, x + bw, y + 22, 9101, boil, 0.3);
            Pencil.line(gc, x, y + 41, x + bw, y + 41, 9102, boil, 0.3);
            Pencil.line(gc, x + 150, y + 22, x + 150, y + bh, 9103, boil, 0.3);
            gc.setFill(theme.color("ink"));
            gc.setTextAlign(TextAlignment.LEFT);
            gc.setFont(theme.bold(11));
            gc.fillText(level.title(), x + 7, y + 11);
            gc.setFont(theme.font(9.5));
            gc.fillText("CONTRACT " + level.contract(), x + 7, y + 31.5);
            gc.fillText("SHEET 1 OF 1", x + 157, y + 31.5);
            gc.fillText("DRAWN: CHIEF HWY ENGR", x + 7, y + 50.5);
            // Road lengths are drawn to scale; lane widths and vehicle symbols are exaggerated to read on a phone.
            gc.fillText("LENGTHS TO SCALE", x + 157, y + 50.5);
        }
        // Legend, in the longest form that fits to the left of the title block.
        long perSymbol = Math.round(VehicleVisualizer.VEHICLES_PER_SYMBOL);
        double room = (hasTitleBlock(w, h) ? w - TITLE_BLOCK_W - 16 : w) - 36;
        for (String legend : new String[] {
                "1 SYMBOL = " + perSymbol + " VEHICLES   RED LINE = QUEUE   LETTER = LEVEL OF SERVICE",
                "1 SYMBOL = " + perSymbol + " VEH   RED = QUEUE   LETTER = LOS",
                "1 SYMBOL = " + perSymbol + " VEH"}) {
            if (legend.length() * 9.5 * 0.62 <= room) {
                gc.setFill(theme.color("paper", 0.88));
                gc.fillRect(14, h - 28, legend.length() * 9.5 * 0.62 + 8, 16);
                gc.setFill(theme.color("ink_soft"));
                gc.setFont(theme.font(9.5));
                gc.setTextAlign(TextAlignment.LEFT);
                gc.fillText(legend, 18, h - 20);
                break;
            }
        }
    }

    /** Colour used for a level-of-service letter outside the canvas (side panel). */
    Color losColor(char los) {
        return theme.color(los <= 'C' ? "green" : los <= 'E' ? "amber" : "red");
    }
}

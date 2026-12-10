package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.assets.AssetManifest.Sprite;
import com.micharski.jerseytraffic.assets.SpriteNames;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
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

import java.util.List;

/**
 * Paints the map canvas: graph paper, roads, vehicle symbols, signals and drafting furniture.
 * Reads the session and the visualizer; changes nothing. Everything is drawn directly on one
 * canvas, so there is no scene-graph node per road or vehicle.
 */
final class MapRenderer {

    private static final double LANE = MapGeometry.LANE;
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
        /** How far into the next simulation tick to draw the cars, 0 to 1 (see VehicleVisualizer#symbols(double)). */
        double vehicleAlpha = 1;
        /**
         * A road to draw in place of the session's: what a measure would build, or the draft in
         * the road editor. It carries no traffic, so vehicles, queues and scores are left off.
         * {@link #geometry} must be the geometry made for it. Null when the live road is drawn.
         */
        FlowSimulation proposal;
        /** Lettered across the top of the map while a proposal is drawn. */
        String banner;
        /** Drawn over the road and its furniture, under the sheet border: the road editor's handles. */
        java.util.function.Consumer<GraphicsContext> overlay;
        /** True to ring the selected intersection under the overlay too (the editor's handles stand in for it otherwise). */
        boolean overlayWithSelection;

        FlowSimulation sim() {
            return proposal != null ? proposal : session.sim();
        }
    }

    private final Theme theme;
    private final Sprites sprites;
    private final RoadRenderer roads;
    /**
     * Draws the road a rebuild is putting in, over the road in the field, as far as the work
     * has got. {@link #stagedRoad} is the field's layout with every design under construction
     * already in place; it is made again whenever an order is placed or a rebuild opens.
     */
    private final RoadRenderer stagedRoads;
    private FlowSimulation stagedRoad;
    private MapGeometry stagedGeometry;
    private String stagedKey = "";
    private final SignalRenderer signals;

    MapRenderer(Theme theme, Sprites sprites) {
        this.theme = theme;
        this.sprites = sprites;
        this.roads = new RoadRenderer(theme);
        this.stagedRoads = new RoadRenderer(theme);
        this.signals = new SignalRenderer(theme);
    }

    void draw(GraphicsContext gc, double w, double h, Frame f) {
        long boil = f.flipFrame / 3;
        gc.setGlobalAlpha(1.0);
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        drawGrain(gc, w, h);
        drawGrid(gc, w, h, f.camera);
        if (f.session != null) {
            f.geometry.syncSkew(f.sim());
            drawDistricts(gc, f, boil, false);
            drawRoads(gc, f, boil);
            drawDimensions(gc, f, boil);
            drawDistricts(gc, f, boil, true);
            if (f.proposal == null) {
                drawQueues(gc, f, boil);
                drawVehicles(gc, f);
                drawScene(gc, f);
            }
            drawFurniture(gc, f, boil);
            if (f.overlay == null || f.overlayWithSelection) {
                drawSelection(gc, f, boil);
            }
            if (f.overlay != null) {
                f.overlay.accept(gc);
            }
            if (f.proposal == null) {
                // A proposal is a drawing, not the road at this hour: it is shown in daylight.
                drawNight(gc, w, h, f.session.hourOfDay());
                if (darkness(f.session.hourOfDay()) > 0) {
                    signals.draw(gc, f, true);       // lit lamps glow through the night wash
                }
            }
        }
        if (f.banner != null) {
            drawBanner(gc, w, h, f.banner);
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
        return MapGeometry.boxLanes(sim, node);
    }

    /** A plan stamp across the top of the map, under the key map: "PREVIEW: ROUNDABOUT AT MILL LANE". */
    private void drawBanner(GraphicsContext gc, double w, double h, String text) {
        double size = Math.max(10, Math.min(15, w / 46));
        gc.setFont(theme.bold(size));
        double tw = Math.min(w - 24, text.length() * size * 0.62 + 22);
        double y = topInset(w, h) + 10 + size;
        double x = w / 2;
        gc.setFill(theme.color("paper", 0.92));
        gc.fillRect(x - tw / 2, y - size * 0.95, tw, size * 1.9);
        gc.setStroke(theme.color("blue"));
        gc.setLineWidth(1.6);
        gc.strokeRect(x - tw / 2, y - size * 0.95, tw, size * 1.9);
        gc.strokeRect(x - tw / 2 + 3, y - size * 0.95 + 3, tw - 6, size * 1.9 - 6);
        gc.setFill(theme.color("blue"));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setTextBaseline(VPos.CENTER);
        gc.fillText(text, x, y, tw - 14);
    }

    private static double halfY(MapGeometry geo, FlowSimulation sim, int node) {
        return geo.mainHalfWidth(mainLanes(sim, node));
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
        double top = -(geo.mainHalfWidth(3) + leg + 26);
        double bottom = geo.mainHalfWidth(3) + leg + 26;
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
                double left = geo.warpX(runStart == 0 ? geo.nodeX(0) - geo.entryStub()
                        : (geo.nodeX(runStart - 1) + geo.nodeX(runStart)) / 2, 0);
                double right = geo.warpX(last ? geo.nodeX(i) + geo.entryStub() : (geo.nodeX(i) + geo.nodeX(i + 1)) / 2, 0);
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
        FlowSimulation sim = f.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        int n = geo.size();
        CorridorSpec spec = geo.spec();
        roads.draw(gc, sim, geo, cam);
        if (f.proposal == null) {
            drawConstruction(gc, f);
        }

        // Street name at the end of each north leg. When the key map or zoom buttons would cover
        // it, it slides down the leg and sits on a paper patch, like a label on a cut-off sheet.
        for (int i = 0; i < n; i++) {
            double top = geo.boxHalfY(mainLanes(sim, i)) + geo.crossLeg();
            double x = geo.warpX(geo.nodeX(i), -top);
            double nameSize = labelSize(cam, 10);
            String name = spec.intersections().get(i).name();
            double nameY = cam.sy(-top) - 4;
            double floor = cam.insetTop() + nameSize + 4;
            gc.setFont(theme.bold(nameSize));
            if (nameY < floor && floor < cam.sy(-halfY(geo, sim, i)) - 10) {
                nameY = floor;
                plate(gc, name, nameSize, cam.sx(x), nameY - nameSize / 2 - 1);
            }
            gc.setFill(theme.color("ink"));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setTextBaseline(VPos.BOTTOM);
            gc.fillText(name, cam.sx(x), nameY);
        }

        // Route marker on the west stub.
        String number = spec.routeName().replaceAll("[^0-9]", "");
        if (!number.isEmpty()) {
            double cx = cam.sx(geo.warpX(geo.nodeX(0) - geo.boxHalfX(0) - geo.entryStub() + 60, 0));
            double cy = cam.sy(-geo.mainHalfWidth(2) - 30);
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
            double x0 = cam.sx(geo.drawX(i));
            double x1 = cam.sx(geo.drawX(i + 1));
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
        double half = f.geometry.mainHalfWidth(3);
        double leg = f.geometry.crossLeg();
        double lowest = cam.sy(half + leg + 30) + nameGap(cam) + labelSize(cam, 11) / 2 + 3;
        double limit = cam.sy(cam.visibleMaxY());
        double room = cam.sy(half + leg + 30) - (cam.sy(half) + 40);
        return Math.max(0, Math.min(lowest - limit, room));
    }

    /** Canvas y of the dimension line under the cross streets. */
    private double dimensionY(Frame f) {
        return f.camera.sy(f.geometry.mainHalfWidth(3) + f.geometry.crossLeg() + 30) - bottomLift(f);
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

    // ------------------------------------------------------------------ rebuilds under way

    /**
     * How far along the route a rebuild has got, as world x from and to: the new road goes in
     * from the intersection outwards, reaching the far end of everything it changes as the work
     * zone closes. Null if nothing is being rebuilt there.
     */
    private static double[] builtSpan(Frame f, int i) {
        GameSession session = f.session;
        IntersectionDesign to = session.pendingDesign(i);
        IntersectionDesign from = session.sim().design(i);
        if (to == null || from == null) {
            return null;
        }
        double p = session.constructionProgress(i);
        MapGeometry geo = f.geometry;
        double x = geo.nodeX(i);
        return new double[] {x - p * rebuildReach(geo, i, Direction.EB, from, to),
                x + p * rebuildReach(geo, i, Direction.WB, from, to)};
    }

    /** How far from the middle of an intersection a rebuild changes the road on the side one state-route approach comes in from. */
    private static double rebuildReach(MapGeometry geo, int i, Direction d, IntersectionDesign from,
                                       IntersectionDesign to) {
        ApproachDesign a = from.approach(d);
        ApproachDesign b = to.approach(d);
        double m = MapGeometry.WORLD_PER_METER;
        double box = geo.boxHalfX(i);
        // Always the box, the corners and the slip lanes off the cross street.
        double reach = box + 50 * m;
        if (a.lanes() != b.lanes()) {
            return Math.max(reach, Math.abs(geo.nodeX(i) - geo.approachStartX(i, d)));
        }
        if (a.leftBayM() != b.leftBayM() || a.rightBayM() != b.rightBayM()) {
            int longest = Math.max(Math.max(a.leftBayM(), b.leftBayM()), Math.max(a.rightBayM(), b.rightBayM()));
            reach = Math.max(reach, box + longest * m + MapGeometry.BAY_TAPER + 10 * m);
        }
        if (a.slip() != b.slip()) {
            reach = Math.max(reach, box + MapGeometry.SLIP_DIVERGE + 10 * m);
        }
        return reach;
    }

    /** The part of each rebuild that has been built so far, drawn over the road in the field. */
    private void drawConstruction(GraphicsContext gc, Frame f) {
        GameSession session = f.session;
        FlowSimulation sim = session.sim();
        int n = f.geometry.size();
        StringBuilder key = new StringBuilder();
        boolean any = false;
        for (int i = 0; i < n; i++) {
            IntersectionDesign pending = session.pendingDesign(i);
            any |= pending != null;
            key.append(pending == null ? 0 : System.identityHashCode(pending)).append(':')
                    .append(System.identityHashCode(sim.design(i))).append(':').append(sim.control(i)).append(',');
        }
        if (!any) {
            stagedRoad = null;
            stagedGeometry = null;
            stagedKey = "";
            return;
        }
        if (!key.toString().equals(stagedKey)) {
            stagedKey = key.toString();
            stagedRoad = sim.drawingCopy();
            for (int i = 0; i < n; i++) {
                if (session.pendingDesign(i) != null && stagedRoad.design(i) != null) {
                    stagedRoad.sketchDesign(i, session.pendingDesign(i));
                }
            }
            stagedGeometry = new MapGeometry(f.geometry.spec());
            stagedGeometry.syncSkew(stagedRoad);
        }
        Camera cam = f.camera;
        double h = gc.getCanvas().getHeight();
        gc.save();
        gc.beginPath();
        for (int i = 0; i < n; i++) {
            double[] span = builtSpan(f, i);
            if (span != null) {
                gc.rect(cam.sx(span[0]), 0, (span[1] - span[0]) * cam.zoom(), h);
            }
        }
        gc.clip();
        stagedRoads.draw(gc, stagedRoad, stagedGeometry, cam);
        gc.restore();
    }

    // ------------------------------------------------------------------ traffic

    private void drawQueues(GraphicsContext gc, Frame f, long boil) {
        FlowSimulation sim = f.sim();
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
            // Along the outer edge of the outermost through lane (cross streets draw a left-turn lane 0).
            int lane = l.direction().isArterial() ? lanes - 1 : lanes;
            double end = meters / l.lengthM();
            int steps = l.direction().isArterial() ? 1 : 12;
            for (int k = 0; k < steps; k++) {
                MapGeometry.Pose a = geo.onApproach(node, l.direction(), lane, ml, end * k / steps);
                MapGeometry.Pose b = geo.onApproach(node, l.direction(), lane, ml, end * (k + 1) / steps);
                double rad = Math.toRadians(a.headingDeg() + 90);
                double ox = Math.cos(rad) * (LANE / 2 + 1.5);
                double oy = Math.sin(rad) * (LANE / 2 + 1.5);
                double[] p = geo.warp(a.x() + ox, a.y() + oy);
                double[] q = geo.warp(b.x() + ox, b.y() + oy);
                lineWorld(gc, cam, p[0], p[1], q[0], q[1], 6000 + l.id() * 16L + k, boil);
            }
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
                gc.fillText(text, cam.sx(o.x()) + side * 4, cam.sy(o.y() + side * (LANE + SHOULDER + 4)) + side * 8);
            } else {
                boolean northbound = Math.sin(Math.toRadians(o.headingDeg())) < 0;
                gc.setTextAlign(northbound ? TextAlignment.LEFT : TextAlignment.RIGHT);
                gc.fillText(text, cam.sx(o.x() + (northbound ? LANE + 4 : -LANE - 4)) + (northbound ? 4 : -4),
                        cam.sy(o.y()) + (northbound ? -8 : 8));
            }
        }
    }

    private void drawVehicles(GraphicsContext gc, Frame f) {
        Camera cam = f.camera;
        ThemeMode mode = theme.mode();
        // To scale; a car never shrinks below a few pixels, so traffic still reads zoomed right out.
        double grow = Math.max(1, 3.0 / (MapGeometry.CAR_LENGTH * cam.zoom()));
        VehicleVisualizer.SceneProps scene = f.vehicles.sceneProps();
        boolean lights = scene != null && scene.lightsOn();
        List<VehicleVisualizer.Symbol> all = f.vehicles.symbols(f.vehicleAlpha);
        // Wrecks last, so the one on the tow truck's bed is drawn on top of the truck.
        for (int pass = 0; pass < 2; pass++) {
            for (VehicleVisualizer.Symbol s : all) {
                if (s.kind().wreck() != (pass == 1)) {
                    continue;
                }
                String name = switch (s.kind()) {
                    case CAR_A -> SpriteNames.CAR_A;
                    case CAR_B -> SpriteNames.CAR_B;
                    case TRUCK -> SpriteNames.TRUCK;
                    case WRECK_A -> SpriteNames.WRECK_A;
                    case WRECK_B -> SpriteNames.WRECK_B;
                    case POLICE -> SpriteNames.POLICE;
                    case TOW -> SpriteNames.TOW;
                };
                Sprite spec = sprites.spec(name);
                int frame;
                if (s.kind() == VehicleVisualizer.Kind.POLICE) {
                    // The light bar flashes while the scene is live, about three beats a second.
                    frame = lights ? SpriteNames.POLICE_FRAME_BEAT + (int) (f.animSeconds * 5) % 2
                            : SpriteNames.POLICE_FRAME_OFF;
                } else {
                    // Each symbol starts its flipbook at a different frame so they do not wobble in unison.
                    frame = spec.frameAt(f.animSeconds + (s.id() % 7) * 0.31);
                }
                double length = s.kind().length() * cam.zoom() * grow;
                double width = s.kind().width() * cam.zoom() * grow;
                sprites.draw(gc, name, frame, mode, cam.sx(s.x()), cam.sy(s.y()), length, width, s.headingDeg());
            }
        }
    }

    /** A crash scene's officers and flares. Symbols, kept to a readable size whatever the zoom. */
    private void drawScene(GraphicsContext gc, Frame f) {
        VehicleVisualizer.SceneProps scene = f.vehicles.sceneProps();
        if (scene == null) {
            return;
        }
        Camera cam = f.camera;
        ThemeMode mode = theme.mode();
        double flare = Math.max(5, 0.45 * MapGeometry.LANE * cam.zoom());
        Sprite flareSpec = sprites.spec(SpriteNames.FLARE);
        int k = 0;
        for (double[] p : scene.flares()) {
            sprites.draw(gc, SpriteNames.FLARE, flareSpec.frameAt(f.animSeconds + k++ * 0.17), mode,
                    cam.sx(p[0]), cam.sy(p[1]), flare, 0);
        }
        double size = Math.max(13, 0.9 * MapGeometry.LANE * cam.zoom());
        for (VehicleVisualizer.Officer o : scene.officers()) {
            int frame = o.waving() ? SpriteNames.OFFICER_FRAME_GO + (int) (f.animSeconds * 2.5) % 2
                    : SpriteNames.OFFICER_FRAME_STOP;
            sprites.draw(gc, SpriteNames.OFFICER, frame, mode, cam.sx(o.x()), cam.sy(o.y()), size, o.facingDeg());
        }
    }

    // ------------------------------------------------------------------ signals and status

    private void drawFurniture(GraphicsContext gc, Frame f, long boil) {
        GameSession session = f.session;
        FlowSimulation sim = f.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        ThemeMode mode = theme.mode();
        signals.draw(gc, f, false);
        if (f.proposal != null) {
            return;
        }
        // Furniture symbols are kept to a readable size whatever the zoom.
        double head = Math.max(12, Math.min(26, 6 * cam.zoom()));
        for (int i = 0; i < geo.size(); i++) {
            double x = geo.nodeX(i);
            double bx = geo.boxHalfX(i);
            double half = halfY(geo, sim, i);
            boolean roundabout = sim.control(i) == FlowSimulation.Control.ROUNDABOUT;
            if (session.hasCameras(i)) {
                double cw = Math.max(11, 16 * cam.zoom());
                sprites.draw(gc, SpriteNames.CAMERA_POLE, 0, mode, cam.sx(geo.warpX(x + bx, half)) + head * 0.7,
                        cam.sy(half) + head * 1.9, cw, 0);
            }
            if (session.underConstruction(i) != null) {
                Sprite barrel = sprites.spec(SpriteNames.WORK_ZONE_BARREL);
                int frame = barrel.frameAt(f.animSeconds);
                double bw = Math.max(9, 13 * cam.zoom());
                for (int k = 0; k < 8; k++) {
                    double a = Math.PI / 8 + k * Math.PI / 4;
                    double by = Math.sin(a) * (half + 14);
                    sprites.draw(gc, SpriteNames.WORK_ZONE_BARREL, (frame + k) % barrel.frames(), mode,
                            cam.sx(geo.warpX(x + Math.cos(a) * (bx + 16), by)), cam.sy(by), bw, 0);
                }
                // A rebuild goes in from the intersection outwards: barrels mark how far the paving has got.
                double[] built = builtSpan(f, i);
                if (built != null) {
                    for (double front : built) {
                        if (Math.abs(front - x) < bx + 24) {
                            continue;               // still inside the ring round the box
                        }
                        for (int side : new int[] {-1, 1}) {
                            sprites.draw(gc, SpriteNames.WORK_ZONE_BARREL, (frame + side + 1) % barrel.frames(), mode,
                                    cam.sx(geo.warpX(front, side * (half + 6))), cam.sy(side * (half + 6)), bw, 0);
                        }
                    }
                }
                gc.setFill(theme.color("amber"));
                gc.setFont(theme.bold(labelSize(cam, 10)));
                gc.setTextAlign(TextAlignment.CENTER);
                gc.setTextBaseline(VPos.TOP);
                String progress = built == null ? "" : "  " + Math.round(session.constructionProgress(i) * 100) + "% BUILT";
                gc.fillText("WORK ZONE " + Math.round(session.constructionHoursLeft(i)) + "h" + progress,
                        cam.sx(geo.warpX(x, half + 62)), cam.sy(half + 62));
            }
            drawCrash(gc, f, i, boil);

            // Level-of-service letter off the south-west corner, clear of the traffic in the box.
            char los = StatsCollector.levelOfService(session.liveDelay(i));
            String role = los <= 'C' ? "green" : los <= 'E' ? "amber" : "red";
            double[] badge = losBadge(cam, geo, sim, i);
            double cx = badge[0];
            double cy = badge[1];
            double r = badge[2];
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

    /**
     * A crash scene blocking a lane: two vehicles at an angle in the intersection, flares, and a
     * label with the time left to clear it. A symbol, kept readable whatever the zoom.
     */
    private void drawCrash(GraphicsContext gc, Frame f, int i, long boil) {
        com.micharski.jerseytraffic.game.Safety.Crash crash = f.session.activeCrash(i);
        if (crash == null) {
            return;
        }
        Camera cam = f.camera;
        MapGeometry geo = f.geometry;
        if (crash.type() == com.micharski.jerseytraffic.game.Safety.CrashType.LEFT_TURN) {
            drawSceneLabel(gc, f, i);                // the wrecks, police and tow truck are drawn as vehicles
            return;
        }
        // On the near (eastbound) side of the box, where a crossing car is struck.
        double wy = geo.mainLaneOffset(0);
        double sx = cam.sx(geo.warpX(geo.nodeX(i), wy));
        double sy = cam.sy(wy);
        double u = Math.max(20, Math.min(34, MapGeometry.CAR_LENGTH * cam.zoom() * 1.3));
        double angle = crash.type() == com.micharski.jerseytraffic.game.Safety.CrashType.ANGLE ? 70
                : crash.type() == com.micharski.jerseytraffic.game.Safety.CrashType.REAR_END ? 8 : 22;
        gc.save();
        gc.translate(sx, sy);
        gc.setLineWidth(1.6);
        for (int k = 0; k < 2; k++) {
            gc.save();
            gc.translate(k == 0 ? -u * 0.42 : u * 0.42, k == 0 ? 0 : -u * 0.12);
            gc.rotate(k == 0 ? 0 : -angle);
            gc.setFill(theme.color("paper"));
            gc.fillRect(-u / 2, -u * 0.19, u, u * 0.38);
            gc.setStroke(theme.color("red"));
            Pencil.rect(gc, -u / 2, -u * 0.19, u, u * 0.38, 7500 + i * 4L + k, boil, 0.4);
            gc.restore();
        }
        // Impact star.
        gc.setStroke(theme.color("red"));
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4 + 0.2;
            double r0 = u * 0.12;
            double r1 = u * (k % 2 == 0 ? 0.42 : 0.28);
            Pencil.line(gc, Math.cos(a) * r0, Math.sin(a) * r0, Math.cos(a) * r1, Math.sin(a) * r1,
                    7600 + i * 8L + k, boil, 0.3);
        }
        gc.restore();
        double hours = Math.max(0, (crash.clearTick() - f.session.sessionTick())
                / (double) f.session.config().sim().secondsPerClockHour());
        String text = "CRASH " + crash.type().label() + (crash.injury() ? ", INJURIES" : "")
                + String.format("  CLEARS IN %.0f MIN", Math.ceil(hours * 60));
        double size = labelSize(cam, 10);
        double ty = sy - u * 0.9;
        plate(gc, text, size, sx, ty);
        gc.setFill(theme.color("red"));
        gc.setFont(theme.bold(size));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setTextBaseline(VPos.CENTER);
        gc.fillText(text, sx, ty);
    }

    /** What is going on at the scripted crash scene, lettered off the north-east corner of the intersection. */
    private void drawSceneLabel(GraphicsContext gc, Frame f, int i) {
        FlowSimulation sim = f.sim();
        com.micharski.jerseytraffic.sim.Scene scene = sim.scene();
        if (scene == null) {
            return;
        }
        double perMinute = f.session.config().sim().secondsPerClockHour() / 60.0;
        long now = sim.now();
        String[] lines = switch (sim.sceneStage(i)) {
            case CRASH -> new String[] {"CRASH: LEFT TURN", String.format("POLICE IN %.0f MIN",
                    Math.max(1, Math.ceil((scene.policeTick() - now) / perMinute)))};
            case POLICE -> new String[] {"POLICE DIRECTING TRAFFIC", String.format("TOW TRUCK IN %.0f MIN",
                    Math.max(1, Math.ceil((scene.towTick() - now) / perMinute)))};
            case HOLD -> now < scene.loadedTick()
                    ? new String[] {"ALL TRAFFIC HELD", "TOW TRUCK LOADING"} : new String[] {"REOPENING"};
            default -> null;
        };
        if (lines == null) {
            return;
        }
        Camera cam = f.camera;
        MapGeometry geo = f.geometry;
        double half = halfY(geo, sim, i);
        double size = labelSize(cam, 10);
        // In the wide corner of the crossing, where no road runs: below the state route if the
        // side road leans east going north, above it otherwise.
        boolean below = sim.skewDeg(i) > 0;
        double room = gc.getCanvas().getWidth();
        double left = cam.sx(geo.warpX(geo.nodeX(i) + geo.boxHalfX(i), below ? half : -half)) + 26;   // clear of the signal head
        double pitch = size + 5;
        double top = below ? cam.sy(half) + size * 1.4 : cam.sy(-half) - size * 0.9 - pitch * (lines.length - 1);
        for (int k = 0; k < lines.length; k++) {
            String text = lines[k];
            double width = text.length() * size * 0.62 + 8;   // as plate() sizes it
            double sx = Math.max(width / 2 + 6, Math.min(room - width / 2 - 6, left + width / 2));   // all of it on the sheet
            double sy = top + k * pitch;
            gc.setFont(theme.bold(size));
            plate(gc, text, size, sx, sy);
            gc.setFill(theme.color("red"));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setTextBaseline(VPos.CENTER);
            gc.fillText(text, sx, sy);
        }
    }

    private void drawSelection(GraphicsContext gc, Frame f, long boil) {
        if (f.selected < 0) {
            return;
        }
        Camera cam = f.camera;
        double half = halfY(f.geometry, f.sim(), f.selected);
        double r = Math.max(26, (half + 30) * cam.zoom());
        double cx = cam.sx(f.geometry.drawX(f.selected));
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
        gc.strokeLine(kx.applyAsDouble(geo.warpX(geo.nodeX(0) - geo.entryStub(), 0)), midY,
                kx.applyAsDouble(geo.warpX(geo.nodeX(geo.size() - 1) + geo.entryStub(), 0)), midY);
        gc.setLineWidth(1.2);
        for (int i = 0; i < geo.size(); i++) {
            double cx = kx.applyAsDouble(geo.drawX(i));
            // A skewed crossing leans on the key map too.
            double lean = Math.tan(Math.toRadians(geo.skewDeg(i))) * legY;
            gc.setStroke(theme.color("ink"));
            gc.strokeLine(cx + lean, midY - legY, cx - lean, midY + legY);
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
    /** Canvas centre and radius of an intersection's level-of-service badge, off its south-west corner. */
    static double[] losBadge(Camera cam, MapGeometry geo, FlowSimulation sim, int i) {
        boolean roundabout = sim.control(i) == FlowSimulation.Control.ROUNDABOUT;
        double r = Math.max(10, 13 * Math.sqrt(Math.min(cam.zoom(), 2.5)));
        double corner = MapGeometry.CORNER_RADIUS;
        double ring = roundabout ? geo.roundaboutRadius(mainLanes(sim, i)) * 0.72 : 0;
        double ly = Math.max(halfY(geo, sim, i) + corner, ring);
        double cx = cam.sx(geo.warpX(geo.nodeX(i) - Math.max(geo.crossHalf(i) + corner, ring), ly)) - r;
        double cy = cam.sy(ly) + r;
        return new double[] {cx, cy, r};
    }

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
            // Roads, lanes and vehicles are all drawn to one scale (AASHTO / MUTCD dimensions).
            gc.fillText("DRAWN TO SCALE", x + 157, y + 50.5);
        }
        // Legend, in the longest form that fits to the left of the title block.
        double room = (hasTitleBlock(w, h) ? w - TITLE_BLOCK_W - 16 : w) - 36;
        for (String legend : new String[] {
                "EVERY VEHICLE SHOWN TO SCALE   RED LINE = QUEUE   LETTER = LEVEL OF SERVICE",
                "VEHICLES TO SCALE   RED = QUEUE   LETTER = LOS",
                "VEHICLES TO SCALE"}) {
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

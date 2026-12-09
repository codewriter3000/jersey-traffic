package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.viz.MapGeometry;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.TextAlignment;

/**
 * Draws the signal installation at each signalized intersection, laid out as a US one is:
 *
 * <ul>
 *   <li>a mast-arm pole on each corner, behind the curb return, and from it an arm over the
 *       lanes of the approach that faces it across the intersection (far-side mounting);</li>
 *   <li>on each arm a signal head centred over every approach lane: three-section circular
 *       heads over through and shared lanes, four-section flashing-yellow-arrow heads (MUTCD
 *       4D.20) over left-turn lanes, and a second through head on the pole where an approach
 *       has only one through lane (MUTCD 4D.11 wants two);</li>
 *   <li>backplates with a retroreflective yellow border once the safety upgrade is in;</li>
 *   <li>pedestrian countdown signals on each pole for the two crosswalks beside it;</li>
 *   <li>a street-name sign on each arm, and the controller cabinet on one corner.</li>
 * </ul>
 *
 * <p>Poles, arms, signs and the cabinet are drawn to scale. Heads and pedestrian signals are
 * drawn larger than life, as symbols, so the lit lens can be read at any zoom. A head is drawn
 * as if tipped back away from the driver: its long side runs along the lane and the red lens is
 * the one furthest down the road. When the map is zoomed out too far to tell the lanes apart,
 * each approach gets one small head beside the intersection.
 */
final class SignalRenderer {

    private static final double FT = MapGeometry.LANE / 12;
    private static final double R = MapGeometry.CORNER_RADIUS;
    /** The pole stands this far behind the curb return, at the middle of the corner. */
    private static final double POLE_SETBACK = 5 * FT;
    private static final double POLE_DIAMETER = 1.4 * FT;
    private static final double ARM_WIDTH = 0.9 * FT;
    /** The arm runs this far past the innermost head. */
    private static final double ARM_TIP = 2 * FT;
    /** Lanes narrower than this on screen are too close together for a head over each. */
    private static final double DETAIL_LANE_PX = 5;
    /** Flash rate of a flashing indication: MUTCD 4D.04, 50 to 60 a minute, half on. */
    private static final double FLASH_HZ = 0.9;

    /** Which lenses a head has, from the top. */
    private enum Face {
        /** Red, yellow, green balls. */
        BALL(3),
        /** Red arrow, steady yellow arrow, flashing yellow arrow, green arrow. */
        ARROW(4);

        final int sections;

        Face(int sections) {
            this.sections = sections;
        }
    }

    private final Theme theme;

    SignalRenderer(Theme theme) {
        this.theme = theme;
    }

    /**
     * Draws every signal installation. With {@code lampsOnly} it draws only the lit lenses and
     * pedestrian symbols, for a second pass over the night wash so the lamps still glow.
     */
    void draw(GraphicsContext gc, MapRenderer.Frame f, boolean lampsOnly) {
        GameSession session = f.session;
        FlowSimulation sim = session.sim();
        MapGeometry geo = f.geometry;
        Camera cam = f.camera;
        double lanePx = MapGeometry.LANE * cam.zoom();
        boolean flashOn = (f.animSeconds * FLASH_HZ) % 1.0 < 0.5;
        for (int i = 0; i < geo.size(); i++) {
            if (sim.control(i) == FlowSimulation.Control.ROUNDABOUT) {
                continue;
            }
            double sx = cam.sx(geo.drawX(i));
            double sy = cam.sy(0);
            double reach = 90 * FT * cam.zoom() + 40;
            if (sx < -reach || sx > gc.getCanvas().getWidth() + reach || sy < -reach
                    || sy > gc.getCanvas().getHeight() + reach) {
                continue;
            }
            Site site = new Site(f, i, flashOn);
            if (lanePx >= DETAIL_LANE_PX) {
                site.drawDetailed(gc, lampsOnly);
            } else {
                site.drawOverview(gc, lampsOnly);
            }
        }
    }

    /** One intersection's installation, worked out for this frame. */
    private final class Site {
        final MapRenderer.Frame f;
        final int i;
        final FlowSimulation sim;
        final MapGeometry geo;
        final Camera cam;
        final double cx;
        final double half;      // cross street, curb to centre line
        final double h;         // state route, curb to centre line
        final int mainLanes;
        final int crossLanes;
        final SignalTiming.Phase phase;
        /** Officers are in charge: every head flashes red and the pedestrian signals are dark. */
        final boolean police;
        final boolean flashOn;
        final boolean backplates;
        final double zoom;
        final double lanePx;

        Site(MapRenderer.Frame f, int i, boolean flashOn) {
            this.f = f;
            this.i = i;
            this.sim = f.session.sim();
            this.geo = f.geometry;
            this.cam = f.camera;
            this.cx = geo.nodeX(i);
            this.half = geo.crossHalf(i);
            this.mainLanes = sim.approach(i, com.micharski.jerseytraffic.sim.Direction.EB).lanes();
            this.crossLanes = geo.spec().intersections().get(i).crossLanes();
            this.h = geo.mainHalfWidth(mainLanes);
            this.phase = sim.phase(i);
            this.police = sim.sceneStage(i).policeInCharge();
            this.flashOn = flashOn;
            this.backplates = f.session.hasSafetyUpgrade(i);
            this.zoom = cam.zoom();
            this.lanePx = MapGeometry.LANE * zoom;
        }

        /** World position of the pole at a corner (sx east +1 / west -1, sy south +1 / north -1). */
        double[] pole(double sx, double sy) {
            double back = (R - POLE_SETBACK) / Math.sqrt(2);
            return new double[] {cx + sx * (half + R - back), sy * (h + R - back)};
        }

        // ---------------------------------------------------------------- what each head shows

        /** Lit lens of a head (0 is the top), or -1 for none. */
        int lit(Face face, boolean main) {
            if (police) {
                return flashOn ? 0 : -1;
            }
            SignalTiming.Aspect a = main ? SignalTiming.mainAspect(phase) : SignalTiming.crossAspect(phase);
            if (face == Face.BALL) {
                return switch (a) {
                    case RED -> 0;
                    case YELLOW -> 1;
                    case GREEN -> 2;
                };
            }
            // Permitted left turn: flashing yellow arrow while the through traffic has green.
            return switch (a) {
                case RED -> 0;
                case YELLOW -> 1;
                case GREEN -> flashOn ? 2 : -1;
            };
        }

        // ---------------------------------------------------------------- full detail

        void drawDetailed(GraphicsContext gc, boolean lampsOnly) {
            double headL = Math.max(9, Math.min(28, lanePx * 0.85));
            // EB: arm from the south-east pole north over the eastbound lanes; WB mirrors it.
            for (int side : new int[] {1, -1}) {
                double[] p = pole(side, side);
                double tip = side * (geo.mainLaneOffset(0) - ARM_TIP);
                if (!lampsOnly) {
                    arm(gc, p[0], p[1], p[0], tip);
                    // Between the pole and the head over the outside lane.
                    double outer = side * geo.mainLaneOffset(mainLanes - 1);
                    nameSign(gc, p[0], p[1], p[0], outer, headL, geo.spec().intersections().get(i).name());
                }
                for (int lane = 0; lane < mainLanes; lane++) {
                    head(gc, p[0], side * geo.mainLaneOffset(lane), side, 0, Face.BALL, lit(Face.BALL, true),
                            headL, lampsOnly);
                }
            }
            // NB: arm from the north-east pole west over the northbound lanes; SB mirrors it.
            for (int side : new int[] {1, -1}) {
                double[] p = pole(side, -side);
                double tip = cx + side * (MapGeometry.crossApproachOffset(0, 0) - ARM_TIP);
                if (!lampsOnly) {
                    arm(gc, p[0], p[1], tip, p[1]);
                    double outer = cx + side * MapGeometry.crossApproachOffset(crossLanes, 0);
                    nameSign(gc, p[0], p[1], outer, p[1], headL, geo.spec().routeName());
                }
                for (int lane = 0; lane <= crossLanes; lane++) {
                    Face face = lane == 0 ? Face.ARROW : Face.BALL;
                    head(gc, cx + side * MapGeometry.crossApproachOffset(lane, 0), p[1], 0, -side, face,
                            lit(face, false), headL, lampsOnly);
                }
                if (crossLanes < 2) {
                    // A second through head, side-mounted on the back of the pole.
                    head(gc, p[0], p[1] - side * (POLE_DIAMETER / 2) - headL / 2 / zoom, 0, -side, Face.BALL,
                            lit(Face.BALL, false), headL, lampsOnly);
                }
            }
            if (!lampsOnly) {
                cabinet(gc);
                for (double sx : new double[] {1, -1}) {
                    for (double sy : new double[] {1, -1}) {
                        double[] p = pole(sx, sy);
                        poleTop(gc, p[0], p[1]);
                    }
                }
            }
            if (lanePx >= 5) {
                for (double sx : new double[] {1, -1}) {
                    for (double sy : new double[] {1, -1}) {
                        pedestrianSignals(gc, sx, sy, lampsOnly);
                    }
                }
            }
        }

        /** One small head per approach beside the intersection, for when the lanes are too small to tell apart. */
        void drawOverview(GraphicsContext gc, boolean lampsOnly) {
            double[] c = screen(cx, 0);
            double out = Math.max(9, (half + 12 * FT) * zoom);
            double outY = Math.max(9, (h + 12 * FT) * zoom);
            // Each beside the corner its pole would stand on, facing its approach.
            headAt(gc, c[0] + out, c[1] + outY, 1, 0, Face.BALL, lit(Face.BALL, true), 9, lampsOnly);
            headAt(gc, c[0] - out, c[1] - outY, -1, 0, Face.BALL, lit(Face.BALL, true), 9, lampsOnly);
            double[] ne = screenDir(cx + half, -h, 0, -1);
            double[] sw = screenDir(cx - half, h, 0, 1);
            headAt(gc, c[0] + out, c[1] - outY, ne[0], ne[1], Face.BALL, lit(Face.BALL, false), 9, lampsOnly);
            headAt(gc, c[0] - out, c[1] + outY, sw[0], sw[1], Face.BALL, lit(Face.BALL, false), 9, lampsOnly);
        }

        // ---------------------------------------------------------------- hardware

        double[] screen(double x, double y) {
            double[] w = geo.warp(x, y);
            return new double[] {cam.sx(w[0]), cam.sy(w[1])};
        }

        /** Unit vector on screen of a direction (dx, dy) at a world point. */
        double[] screenDir(double x, double y, double dx, double dy) {
            double[] d = geo.warpDirection(x, y, dx, dy);
            double len = Math.hypot(d[0], d[1]);
            return new double[] {d[0] / len, d[1] / len};
        }

        void arm(GraphicsContext gc, double x0, double y0, double x1, double y1) {
            double[] a = screen(x0, y0);
            double[] b = screen(x1, y1);
            double w = Math.max(1.3, ARM_WIDTH * zoom);
            gc.setLineCap(StrokeLineCap.ROUND);
            gc.setStroke(theme.color("ink", 0.75));
            gc.setLineWidth(w + 1.0);
            gc.strokeLine(a[0], a[1], b[0], b[1]);
            gc.setStroke(theme.color("signal_pole"));
            gc.setLineWidth(w);
            gc.strokeLine(a[0], a[1], b[0], b[1]);
            gc.setLineCap(StrokeLineCap.SQUARE);
        }

        void poleTop(GraphicsContext gc, double x, double y) {
            double[] p = screen(x, y);
            double r = Math.max(1.8, POLE_DIAMETER / 2 * zoom);
            gc.setFill(theme.color("signal_pole"));
            gc.fillOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(0.8);
            gc.strokeOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
        }

        /**
         * The green street-name sign hung on an arm, in the gap between the pole (x0, y0) and the
         * head over the outside lane (x1, y1); its lettering is squeezed to fit if need be.
         */
        void nameSign(GraphicsContext gc, double x0, double y0, double x1, double y1, double headL, String name) {
            if (lanePx < 10) {
                return;
            }
            double[] a = screen(x0, y0);
            double[] b = screen(x1, y1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double ux = (b[0] - a[0]) / len;
            double uy = (b[1] - a[1]) / len;
            double room = len - POLE_DIAMETER / 2 * zoom - headL * 0.45 - 4;
            // 2 ft tall in life; drawn taller, like the heads, so the name can be read.
            double plateH = Math.max(2 * FT * zoom, Math.min(12, lanePx * 0.3));
            double plateL = Math.min(room, Math.max(8 * FT * zoom, name.length() * plateH * 0.45));
            if (plateL < plateH * 1.5) {
                return;
            }
            double along = POLE_DIAMETER / 2 * zoom + 2 + plateL / 2;
            double angle = Math.toDegrees(Math.atan2(uy, ux));
            if (angle > 90 || angle <= -90) {
                angle += 180;                        // keep the lettering the right way up
            }
            gc.save();
            gc.translate(a[0] + ux * along, a[1] + uy * along);
            gc.rotate(angle);
            gc.setFill(theme.color("sign_green"));
            gc.fillRect(-plateL / 2, -plateH / 2, plateL, plateH);
            gc.setStroke(theme.color("marking_white"));
            gc.setLineWidth(Math.max(0.6, plateH * 0.07));
            double in = plateH * 0.12;
            gc.strokeRect(-plateL / 2 + in, -plateH / 2 + in, plateL - 2 * in, plateH - 2 * in);
            double font = plateH * 0.62;
            if (font >= 6) {
                gc.setFill(theme.color("marking_white"));
                gc.setFont(theme.bold(font));
                gc.setTextAlign(TextAlignment.CENTER);
                gc.setTextBaseline(VPos.CENTER);
                gc.fillText(name, 0, plateH * 0.03, plateL - 3 * in);
            }
            gc.restore();
        }

        /** The controller cabinet, on its concrete pad behind the south-east pole. */
        void cabinet(GraphicsContext gc) {
            if (4 * FT * zoom < 4) {
                return;
            }
            double[] p = pole(1, 1);
            double back = 6 * FT / Math.sqrt(2);
            double[] c = screen(p[0] + back, p[1] + back);
            double w = 4 * FT * zoom;
            double d = 2.5 * FT * zoom;
            double pad = 1 * FT * zoom;
            gc.save();
            gc.translate(c[0], c[1]);
            gc.rotate(45);
            gc.setFill(theme.color("concrete"));
            gc.fillRect(-w / 2 - pad, -d / 2 - pad, w + 2 * pad, d + 2 * pad);
            gc.setFill(theme.color("signal_pole"));
            gc.fillRect(-w / 2, -d / 2, w, d);
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(0.8);
            gc.strokeRect(-w / 2, -d / 2, w, d);
            gc.strokeLine(0, -d / 2, 0, d / 2);      // the two doors
            gc.restore();
        }

        // ---------------------------------------------------------------- heads

        /** A head hanging at a world point, facing traffic that travels (tx, ty). */
        void head(GraphicsContext gc, double x, double y, double tx, double ty, Face face, int lit,
                  double length, boolean lampsOnly) {
            double[] p = screen(x, y);
            double[] u = screenDir(x, y, tx, ty);
            headAt(gc, p[0], p[1], u[0], u[1], face, lit, length * face.sections / 3.0, lampsOnly);
        }

        void headAt(GraphicsContext gc, double px, double py, double ux, double uy, Face face, int lit,
                    double length, boolean lampsOnly) {
            int n = face.sections;
            double width = length / n * 1.08;
            double pitch = length / n;
            double r = Math.min(pitch * 0.4, width * 0.38);
            gc.save();
            gc.translate(px, py);
            gc.rotate(Math.toDegrees(Math.atan2(uy, ux)));
            if (!lampsOnly) {
                if (backplates) {
                    double bl = length + width * 0.7;
                    double bw = width * 2.0;
                    gc.setFill(theme.color("signal_body"));
                    gc.fillRect(-bl / 2, -bw / 2, bl, bw);
                    gc.setStroke(theme.color("marking_yellow"));
                    gc.setLineWidth(Math.max(0.8, bw * 0.12));
                    double in = Math.max(0.4, bw * 0.06);
                    gc.strokeRect(-bl / 2 + in, -bw / 2 + in, bl - 2 * in, bw - 2 * in);
                }
                gc.setFill(theme.color("signal_body"));
                gc.fillRoundRect(-length / 2, -width / 2, length, width, width * 0.5, width * 0.5);
                gc.setStroke(theme.color("ink_soft"));
                gc.setLineWidth(0.7);
                gc.strokeRoundRect(-length / 2, -width / 2, length, width, width * 0.5, width * 0.5);
            }
            for (int k = 0; k < n; k++) {
                // Lens k from the top; the top one is furthest down the road.
                double lx = ((n - 1) / 2.0 - k) * pitch;
                boolean on = k == lit;
                if (!on) {
                    if (!lampsOnly) {
                        gc.setFill(theme.color("lamp_off"));
                        gc.fillOval(lx - r, -r, 2 * r, 2 * r);
                    }
                    continue;
                }
                String colour = k == 0 ? "lamp_red" : k == n - 1 ? "lamp_green" : "lamp_amber";
                gc.setFill(theme.color(colour, 0.35));
                gc.fillOval(lx - r * 1.9, -r * 1.9, r * 3.8, r * 3.8);
                gc.setFill(theme.color(colour));
                gc.fillOval(lx - r, -r, 2 * r, 2 * r);
                if (face == Face.ARROW && r >= 2.5) {
                    // A left arrow on the lens: the driver's left is up the screen from the head's point of view.
                    gc.setStroke(theme.color("signal_body"));
                    gc.setLineWidth(Math.max(0.7, r * 0.28));
                    gc.strokeLine(lx, r * 0.6, lx, -r * 0.55);
                    gc.strokeLine(lx, -r * 0.6, lx - r * 0.38, -r * 0.18);
                    gc.strokeLine(lx, -r * 0.6, lx + r * 0.38, -r * 0.18);
                }
            }
            gc.restore();
        }

        // ---------------------------------------------------------------- pedestrian signals

        /**
         * The two pedestrian signals on the pole at a corner: one for the crosswalk over the
         * state route beside it, one for the crosswalk over the cross street, each facing the
         * people waiting on the far corner.
         */
        void pedestrianSignals(GraphicsContext gc, double sx, double sy, boolean lampsOnly) {
            double[] p = pole(sx, sy);
            double size = Math.max(5, Math.min(14, lanePx * 0.42));
            SignalPlan plan = sim.plan(i);
            long now = sim.now();
            double overRoute = 2 * h / MapGeometry.WORLD_PER_METER;
            double overCross = 2 * half / MapGeometry.WORLD_PER_METER;
            SignalTiming.PedSignal acrossRoute = SignalTiming.pedSignal(plan, sim.config(), now, false, overRoute);
            SignalTiming.PedSignal acrossCross = SignalTiming.pedSignal(plan, sim.config(), now, true, overCross);
            // Each sits on the side of the pole it faces (across the state route, towards the
            // route; across the cross street, towards the cross street), moved off that line to
            // the outside of the corner, clear of the mast arm that leaves the pole the same way.
            double[] c = screen(p[0], p[1]);
            double off = POLE_DIAMETER / 2 * zoom + size * 0.75;
            double aside = size * 1.05;
            double[] da = screenDir(p[0], p[1], 0, -sy);
            double[] na = screenDir(p[0], p[1], sx, 0);
            pedHead(gc, c[0] + da[0] * off + na[0] * aside, c[1] + da[1] * off + na[1] * aside,
                    acrossRoute, size, lampsOnly);
            double[] db = screenDir(p[0], p[1], -sx, 0);
            double[] nb = screenDir(p[0], p[1], 0, sy);
            pedHead(gc, c[0] + db[0] * off + nb[0] * aside, c[1] + db[1] * off + nb[1] * aside,
                    acrossCross, size, lampsOnly);
        }

        /**
         * A pedestrian signal, drawn upright so it reads: the symbol (walking person in lunar
         * white, or the hand in Portland orange) and, while the hand flashes, the countdown.
         */
        void pedHead(GraphicsContext gc, double x, double y, SignalTiming.PedSignal s, double size,
                     boolean lampsOnly) {
            boolean counting = s.walk() == SignalTiming.Walk.FLASHING_DONT_WALK && !police;
            boolean showCount = counting && size >= 8;
            double w = showCount ? size * 2 : size;
            double left = x - size / 2;
            if (!lampsOnly) {
                gc.setFill(theme.color("signal_body"));
                gc.fillRect(left, y - size / 2, w, size);
                gc.setStroke(theme.color("ink_soft"));
                gc.setLineWidth(0.7);
                gc.strokeRect(left, y - size / 2, w, size);
            }
            if (police) {
                return;                              // dark while officers direct traffic
            }
            boolean hand = s.walk() != SignalTiming.Walk.WALK;
            boolean on = s.walk() != SignalTiming.Walk.FLASHING_DONT_WALK || flashOn;
            if (on) {
                Color c = theme.color(hand ? "ped_hand" : "ped_walk");
                gc.setFill(c);
                gc.setStroke(c);
                if (size < 8) {
                    gc.fillRect(x - size * 0.28, y - size * 0.3, size * 0.56, size * 0.6);
                } else if (hand) {
                    handGlyph(gc, x, y, size);
                } else {
                    walkerGlyph(gc, x, y, size);
                }
            }
            if (showCount) {
                gc.setFill(theme.color("ped_hand"));
                gc.setFont(theme.bold(size * 0.78));
                gc.setTextAlign(TextAlignment.CENTER);
                gc.setTextBaseline(VPos.CENTER);
                gc.fillText(Integer.toString(Math.min(99, s.countdown())), x + size, y + size * 0.04);
            }
        }

        void handGlyph(GraphicsContext gc, double x, double y, double size) {
            double u = size / 10;
            gc.fillRoundRect(x - 2.6 * u, y - 0.6 * u, 5 * u, 4.2 * u, 1.6 * u, 1.6 * u);   // palm
            for (int k = 0; k < 4; k++) {
                gc.fillRoundRect(x - 2.6 * u + k * 1.3 * u, y - 3.8 * u, 1.05 * u, 3.6 * u, 1 * u, 1 * u);
            }
            gc.fillRoundRect(x + 2.0 * u, y - 0.4 * u, 1.3 * u, 2.6 * u, 1 * u, 1 * u);     // thumb
        }

        void walkerGlyph(GraphicsContext gc, double x, double y, double size) {
            double u = size / 10;
            gc.fillOval(x - 0.9 * u, y - 4.2 * u, 1.9 * u, 1.9 * u);                        // head
            gc.setLineCap(StrokeLineCap.ROUND);
            gc.setLineWidth(Math.max(0.8, 1.1 * u));
            gc.strokeLine(x, y - 2 * u, x - 0.3 * u, y + 0.8 * u);                          // body
            gc.strokeLine(x - 0.3 * u, y + 0.8 * u, x - 2 * u, y + 3.8 * u);                // legs
            gc.strokeLine(x - 0.3 * u, y + 0.8 * u, x + 1.6 * u, y + 3.8 * u);
            gc.strokeLine(x - 0.1 * u, y - 1.2 * u, x - 2 * u, y + 0.6 * u);                // arms
            gc.strokeLine(x - 0.1 * u, y - 1.2 * u, x + 1.8 * u, y + 0.2 * u);
            gc.setLineCap(StrokeLineCap.SQUARE);
        }
    }
}

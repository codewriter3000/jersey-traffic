package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.Favorability;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.game.PlaySpeed;
import com.micharski.jerseytraffic.game.RiskRules;
import com.micharski.jerseytraffic.sim.CongestionMetric;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SimConfig;
import com.micharski.jerseytraffic.viz.MapGeometry;
import javafx.application.Platform;
import javafx.geometry.BoundingBox;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.FillRule;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The guided tour of Contract 1: a card that walks through every control and readout on the play
 * screen in turn, with the rest of the screen dimmed around the one it is talking about.
 *
 * <p>The tour pauses the contract while it runs and puts everything back when it ends: speed,
 * map view, selected intersection, inspector tab, and any draft timing changed while trying
 * things. Steps that ask the player to try something move on by themselves once it is done;
 * NEXT is always there for anyone who would rather read.
 */
final class Tour {

    /** Seconds a step waits after its task is done before moving on, so the result can be seen. */
    private static final double AUTO_ADVANCE_SECONDS = 0.9;
    /** Gap between the highlight and the card, and between the card and the window edge. */
    private static final double GAP = 10;
    private static final double MARGIN = 8;
    private static final double MAX_CARD_W = 380;

    /**
     * One stop on the tour.
     *
     * @param target where to point, in scene coordinates; null (or a null result) centres the card
     * @param enter  run when the step opens: switch tabs, move the map, scroll the panel
     * @param tryIt  a small task to try here, or null
     * @param done   true once the task is done; the tour then moves on by itself
     * @param shown  false to skip the step (nothing to show on this screen size or contract)
     */
    record Step(String title, Supplier<String> body, Supplier<Bounds> target, Runnable enter,
                Supplier<String> tryIt, BooleanSupplier done, BooleanSupplier shown) {
    }

    private final PlayScreen play;
    private final Theme theme;
    private final GameSession session;
    private final Level level;
    private final List<Step> steps = new ArrayList<>();

    private final Pane layer;
    private final Canvas scrim = new Canvas(1, 1);
    private final Region[] blockers = new Region[4];
    private final VBox card = new VBox(6);
    private final Label counter = new Label();
    private final Label title = new Label();
    private final Label body = new Label();
    private final Label tryIt = new Label();
    private final Button back = new Button("BACK");
    private final Button next = new Button("NEXT");
    private final Button end = new Button("END TOUR");

    private boolean active;
    private int index = -1;
    private boolean doneAtEntry;
    private double doneFor = -1;
    private int selectedAtEntry;
    /** Side of the highlight the card sat on last: kept while it still fits, so it does not jump. */
    private int side = -1;
    private Bounds lastHole;
    private long boil;

    private PlaySpeed savedSpeed;
    private Camera.View savedView;
    private int savedSelection;
    private PlayScreen.Tab savedTab;
    private SignalPlan[] savedDrafts;

    Tour(PlayScreen play, Theme theme) {
        this.play = play;
        this.theme = theme;
        this.session = play.session();
        this.level = session.level();

        scrim.setMouseTransparent(true);
        for (int i = 0; i < blockers.length; i++) {
            // Clicks outside the highlight land here and go no further.
            blockers[i] = new Region();
            blockers[i].setOnMouseClicked(e -> e.consume());
        }
        counter.getStyleClass().add("jt-caption");
        title.getStyleClass().add("jt-heading");
        title.setWrapText(true);
        body.setWrapText(true);
        tryIt.setWrapText(true);
        tryIt.getStyleClass().add("jt-blue");
        back.setId("tour-back");
        next.setId("tour-next");
        end.setId("tour-end");
        next.getStyleClass().add("jt-primary");
        back.setOnAction(e -> go(-1));
        next.setOnAction(e -> go(+1));
        end.setOnAction(e -> finish());
        Region grow = new Region();
        HBox.setHgrow(grow, Priority.ALWAYS);
        HBox buttons = new HBox(6, back, next, grow, end);
        buttons.setAlignment(Pos.CENTER_LEFT);
        card.getChildren().addAll(counter, title, body, tryIt, buttons);
        card.getStyleClass().add("jt-panel");
        card.setPadding(new Insets(10));
        card.setId("tour-card");
        card.setFillWidth(true);

        layer = new Pane(scrim, blockers[0], blockers[1], blockers[2], blockers[3], card) {
            @Override
            protected void layoutChildren() {
                place();
            }
        };
        layer.setPickOnBounds(false);
        layer.setVisible(false);
        layer.setManaged(true);
        buildSteps();
    }

    /** The tour is written for Contract 1, where the player meets the tools for the first time. */
    static boolean offeredFor(Level level) {
        return "level1".equals(level.id());
    }

    Pane layer() {
        return layer;
    }

    boolean active() {
        return active;
    }

    int index() {
        return index;
    }

    /** Steps this screen shows, in order. */
    int stepCount() {
        int n = 0;
        for (Step s : steps) {
            if (s.shown().getAsBoolean()) {
                n++;
            }
        }
        return n;
    }

    /** The step showing now, or null. */
    Step current() {
        return active ? steps.get(index) : null;
    }

    /** Where the highlight is now in scene coordinates, or null for a centred card. */
    Bounds currentTarget() {
        return active ? targetOf(steps.get(index)) : null;
    }

    void start() {
        if (active) {
            return;
        }
        active = true;
        savedSpeed = play.speed();
        savedView = play.camera().view();
        savedSelection = play.selected();
        savedTab = play.tab();
        savedDrafts = play.draftsCopy();
        play.setSpeed(PlaySpeed.PAUSED);
        layer.setVisible(true);
        index = -1;
        go(+1);
    }

    /** Ends the tour and puts the screen back as the player had it. */
    void finish() {
        if (!active) {
            return;
        }
        active = false;
        layer.setVisible(false);
        play.restoreDrafts(savedDrafts);
        play.select(savedSelection);
        play.showTab(savedTab);
        play.camera().restore(savedView);
        play.setSpeed(savedSpeed);
        play.markDirty();
        index = -1;
    }

    /** Keys while the tour is up. Returns true if the key was the tour's. */
    boolean key(KeyCode code) {
        if (!active) {
            return false;
        }
        if (code == KeyCode.ESCAPE) {
            finish();
        } else if (code == KeyCode.RIGHT || code == KeyCode.ENTER || code == KeyCode.PAGE_DOWN) {
            go(+1);
        } else if (code == KeyCode.LEFT || code == KeyCode.PAGE_UP) {
            go(-1);
        } else if (code == KeyCode.T) {
            return false;
        }
        // Everything else (pause, speed) waits until the tour is over.
        return true;
    }

    private void go(int direction) {
        int i = index + direction;
        while (i >= 0 && i < steps.size() && !steps.get(i).shown().getAsBoolean()) {
            i += direction;
        }
        if (i >= steps.size()) {
            finish();
            return;
        }
        if (i < 0) {
            return;
        }
        index = i;
        Step s = steps.get(i);
        selectedAtEntry = play.selected();
        if (s.enter() != null) {
            s.enter().run();
        }
        doneAtEntry = s.done() != null && s.done().getAsBoolean();
        doneFor = -1;
        side = -1;
        refreshCard();
        // Panel scrolling settles after a layout pass; place again once it has.
        Platform.runLater(() -> {
            if (s.enter() != null && active && steps.get(index) == s) {
                s.enter().run();
            }
            layer.requestLayout();
        });
    }

    private void refreshCard() {
        Step s = steps.get(index);
        int shownBefore = 0;
        for (int k = 0; k < index; k++) {
            if (steps.get(k).shown().getAsBoolean()) {
                shownBefore++;
            }
        }
        counter.setText("GUIDED TOUR  " + (shownBefore + 1) + " / " + stepCount());
        title.setText(s.title());
        body.setText(s.body().get());
        String task = s.tryIt() == null ? null : s.tryIt().get();
        tryIt.setText(task == null ? "" : "TRY IT: " + task);
        tryIt.setVisible(task != null);
        tryIt.setManaged(task != null);
        back.setDisable(shownBefore == 0);
        boolean last = shownBefore + 1 == stepCount();
        next.setText(last ? "FINISH" : "NEXT");
        layer.requestLayout();
    }

    /** Called every frame by the play screen. */
    void update(double dt, long flip) {
        if (!active) {
            return;
        }
        Step s = steps.get(index);
        if (s.done() != null && !doneAtEntry && s.done().getAsBoolean()) {
            doneFor = doneFor < 0 ? 0 : doneFor + dt;
            if (doneFor >= AUTO_ADVANCE_SECONDS) {
                go(+1);
                return;
            }
        }
        boolean flipped = flip / 3 != boil;
        boil = flip / 3;
        Bounds hole = localTarget(s);
        if (flipped || !same(hole, lastHole)) {
            place();
        }
    }

    private static boolean same(Bounds a, Bounds b) {
        if (a == null || b == null) {
            return a == b;
        }
        return Math.abs(a.getMinX() - b.getMinX()) < 0.5 && Math.abs(a.getMinY() - b.getMinY()) < 0.5
                && Math.abs(a.getWidth() - b.getWidth()) < 0.5 && Math.abs(a.getHeight() - b.getHeight()) < 0.5;
    }

    // ------------------------------------------------------------------ drawing and placement

    private Bounds targetOf(Step s) {
        return s.target() == null ? null : s.target().get();
    }

    /** The current step's highlight in this layer's coordinates, padded and cut to the window. */
    private Bounds localTarget(Step s) {
        Bounds scene = targetOf(s);
        if (scene == null) {
            return null;
        }
        Bounds b = layer.sceneToLocal(scene);
        double w = layer.getWidth();
        double h = layer.getHeight();
        double x0 = Math.max(1, b.getMinX() - 4);
        double y0 = Math.max(1, b.getMinY() - 4);
        double x1 = Math.min(w - 1, b.getMaxX() + 4);
        double y1 = Math.min(h - 1, b.getMaxY() + 4);
        if (x1 - x0 < 4 || y1 - y0 < 4) {
            return null;
        }
        return new BoundingBox(x0, y0, x1 - x0, y1 - y0);
    }

    private void place() {
        double w = layer.getWidth();
        double h = layer.getHeight();
        if (!active || w < 2 || h < 2) {
            return;
        }
        Bounds hole = localTarget(steps.get(index));
        lastHole = hole;
        scrim.setWidth(w);
        scrim.setHeight(h);
        drawScrim(w, h, hole);
        placeBlockers(w, h, hole);

        double cw = Math.min(MAX_CARD_W, w - 2 * MARGIN);
        double ch = Math.min(card.prefHeight(cw), h - 2 * MARGIN);
        double[] at = cardPosition(w, h, cw, ch, hole);
        card.resizeRelocate(Math.round(at[0]), Math.round(at[1]), cw, ch);
        card.toFront();
    }

    private void drawScrim(double w, double h, Bounds hole) {
        GraphicsContext gc = scrim.getGraphicsContext2D();
        gc.clearRect(0, 0, w, h);
        boolean dark = theme.mode() == com.micharski.jerseytraffic.theme.ThemeMode.DARK;
        gc.setFill(dark ? Color.rgb(0, 0, 0, 0.55) : Color.rgb(20, 18, 15, 0.42));
        gc.setFillRule(FillRule.EVEN_ODD);
        gc.beginPath();
        gc.rect(0, 0, w, h);
        if (hole != null) {
            gc.rect(hole.getMinX(), hole.getMinY(), hole.getWidth(), hole.getHeight());
        }
        gc.fill();
        gc.setFillRule(FillRule.NON_ZERO);
        if (hole != null) {
            gc.setStroke(theme.color("blue"));
            gc.setLineWidth(2.2);
            Pencil.rect(gc, hole.getMinX(), hole.getMinY(), hole.getWidth(), hole.getHeight(), 9100 + index,
                    boil, 0.6);
        }
    }

    /** Four click-catchers around the highlight: what is highlighted stays usable, nothing else. */
    private void placeBlockers(double w, double h, Bounds hole) {
        if (hole == null) {
            blockers[0].resizeRelocate(0, 0, w, h);
            for (int i = 1; i < 4; i++) {
                blockers[i].resizeRelocate(0, 0, 0, 0);
            }
            return;
        }
        double x0 = hole.getMinX();
        double y0 = hole.getMinY();
        double x1 = hole.getMaxX();
        double y1 = hole.getMaxY();
        blockers[0].resizeRelocate(0, 0, w, y0);
        blockers[1].resizeRelocate(0, y1, w, h - y1);
        blockers[2].resizeRelocate(0, y0, x0, y1 - y0);
        blockers[3].resizeRelocate(x1, y0, w - x1, y1 - y0);
    }

    /** Below, above, right or left of the highlight, whichever fits; docked top or bottom if none does. */
    private double[] cardPosition(double w, double h, double cw, double ch, Bounds t) {
        if (t == null) {
            return new double[] {(w - cw) / 2, (h - ch) / 2};
        }
        double cx = clamp(t.getMinX() + t.getWidth() / 2 - cw / 2, MARGIN, w - MARGIN - cw);
        double cy = clamp(t.getMinY() + t.getHeight() / 2 - ch / 2, MARGIN, h - MARGIN - ch);
        double[][] options = {
                {cx, t.getMaxY() + GAP},
                {cx, t.getMinY() - GAP - ch},
                {t.getMaxX() + GAP, cy},
                {t.getMinX() - GAP - cw, cy},
        };
        if (side >= 0 && fits(options[side], cw, ch, w, h)) {
            return options[side];
        }
        for (int k = 0; k < options.length; k++) {
            if (fits(options[k], cw, ch, w, h)) {
                side = k;
                return options[k];
            }
        }
        // Nothing fits beside it: dock on the side with more of the window free.
        side = -1;
        double x = (w - cw) / 2;
        boolean top = t.getMinY() + t.getHeight() / 2 > h / 2;
        return new double[] {x, top ? MARGIN : h - MARGIN - ch};
    }

    private static boolean fits(double[] p, double cw, double ch, double w, double h) {
        return p[0] >= MARGIN - 0.5 && p[1] >= MARGIN - 0.5 && p[0] + cw <= w - MARGIN + 0.5
                && p[1] + ch <= h - MARGIN + 0.5;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(Math.max(lo, hi), v));
    }

    // ------------------------------------------------------------------ targets

    private Bounds nodeBounds(String id) {
        return play.visibleBounds(play.find(id));
    }

    private Bounds union(Bounds a, Bounds b) {
        if (a == null || b == null) {
            return a == null ? b : a;
        }
        double x0 = Math.min(a.getMinX(), b.getMinX());
        double y0 = Math.min(a.getMinY(), b.getMinY());
        double x1 = Math.max(a.getMaxX(), b.getMaxX());
        double y1 = Math.max(a.getMaxY(), b.getMaxY());
        return new BoundingBox(x0, y0, x1 - x0, y1 - y0);
    }

    /** A rectangle on a canvas (x, y, w, h) in scene coordinates. */
    private static Bounds onCanvas(Node canvasPane, double[] r) {
        if (r == null) {
            return null;
        }
        return canvasPane.localToScene(new BoundingBox(r[0], r[1], r[2], r[3]));
    }

    private Bounds hudCell(int i) {
        CanvasPane hud = play.hudPane();
        return onCanvas(hud, Hud.cellRect(session, hud.canvas().getWidth(), hud.canvas().getHeight(), i));
    }

    private Bounds hudStrip() {
        CanvasPane hud = play.hudPane();
        return onCanvas(hud, Hud.stripRect(hud.canvas().getWidth(), hud.canvas().getHeight()));
    }

    /** A world-space box on the map, cut to the map, in scene coordinates. */
    private Bounds onMap(double wx0, double wy0, double wx1, double wy1) {
        Camera cam = play.camera();
        CanvasPane map = play.mapPane();
        double mw = map.canvas().getWidth();
        double mh = map.canvas().getHeight();
        double x0 = Math.max(0, Math.min(cam.sx(wx0), cam.sx(wx1)));
        double x1 = Math.min(mw, Math.max(cam.sx(wx0), cam.sx(wx1)));
        double y0 = Math.max(0, Math.min(cam.sy(wy0), cam.sy(wy1)));
        double y1 = Math.min(mh, Math.max(cam.sy(wy0), cam.sy(wy1)));
        if (x1 - x0 < 4 || y1 - y0 < 4) {
            return null;
        }
        return onCanvas(map, new double[] {x0, y0, x1 - x0, y1 - y0});
    }

    private int mainLanes(int i) {
        return session.sim().approach(i, Direction.EB).lanes();
    }

    /** The selected intersection's box and the first stretch of each leg. */
    private Bounds intersectionOnMap(double reach) {
        int i = play.selected();
        MapGeometry geo = play.geometry();
        double x = geo.drawX(i);
        double half = geo.boxHalfY(mainLanes(i));
        return onMap(x - geo.crossHalf(i) - reach, -half - reach, x + geo.crossHalf(i) + reach, half + reach);
    }

    private Bounds losBadge() {
        int i = play.selected();
        double[] b = MapRenderer.losBadge(play.camera(), play.geometry(), session.sim(), i);
        Bounds badge = onCanvas(play.mapPane(), new double[] {b[0] - b[2], b[1] - b[2], 2 * b[2], 2 * b[2]});
        return union(badge, intersectionOnMap(30));
    }

    private Bounds jughandles() {
        int i = play.selected();
        MapGeometry geo = play.geometry();
        double x0 = Double.MAX_VALUE;
        double y0 = Double.MAX_VALUE;
        double x1 = -Double.MAX_VALUE;
        double y1 = -Double.MAX_VALUE;
        for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
            for (double[] p : geo.ramp(i, d, mainLanes(i)).roadway()) {
                double[] q = geo.warp(p[0], p[1]);
                x0 = Math.min(x0, q[0]);
                y0 = Math.min(y0, q[1]);
                x1 = Math.max(x1, q[0]);
                y1 = Math.max(y1, q[1]);
            }
        }
        return x0 > x1 ? null : onMap(x0 - 6, y0 - 6, x1 + 6, y1 + 6);
    }

    private Bounds keyMap() {
        CanvasPane map = play.mapPane();
        return onCanvas(map, MapRenderer.keyMapRect(map.canvas().getWidth(), map.canvas().getHeight()));
    }

    private Bounds mapPane() {
        return play.visibleBounds(play.mapPane());
    }

    // ------------------------------------------------------------------ the steps

    private void add(String title, Supplier<String> body, Supplier<Bounds> target, Runnable enter) {
        steps.add(new Step(title, body, target, enter, null, null, () -> true));
    }

    private void add(String title, String body, Supplier<Bounds> target, Runnable enter) {
        add(title, () -> body, target, enter);
    }

    private Runnable tab(PlayScreen.Tab t, String reveal) {
        return () -> {
            if (play.tab() != t) {
                play.showTab(t);
            }
            if (reveal != null) {
                play.reveal(play.find(reveal));
            }
        };
    }

    private static String pct(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    private void buildSteps() {
        SimConfig cfg = session.config().sim();
        CongestionMetric cm = session.config().congestion();
        Favorability.Config fc = session.favorabilityConfig();
        RiskRules risk = session.config().risk();
        int pass = (int) Math.round(level.passFavorability());
        long minutes = Math.round(session.durationTicks() / (PlaySpeed.TICKS_PER_SECOND_AT_1X * 60.0));
        Runnable home = () -> play.showAt(play.selected(), PlayScreen.homeSpan());

        add("WELCOME, ENGINEER",
                "This tour shows each tool and readout on this screen, one at a time. The contract is paused "
                        + "until you finish or end the tour, and everything you change on the way is put back. "
                        + "NEXT and BACK move through it (or the arrow keys); END TOUR or Esc leaves.",
                null, null);

        add("CONTRACT SPEED",
                () -> "Pause, or run at 1x, 2x or 4x. The whole contract, " + session.dayNameAt(0) + " to "
                        + session.closingLabel() + ", takes about " + minutes + " minutes at 1x. >>24H "
                        + "skips a whole day in 5 seconds, speeding up and then easing back to 1x; on the "
                        + "last day it runs to the close of the contract instead (hover over it to check). "
                        + "Keys: Space or P pauses, 1 2 4 set the speed, F fast-forwards. Pause whenever you want to think: "
                        + "work orders can be drafted and issued while paused.",
                () -> nodeBounds("speeds"), null);

        add("CLOCK",
                "Day and time on the corridor, and under it the period of the day. Demand follows the "
                        + "periods: the morning and evening peaks are what the neighbours remember.",
                () -> hudCell(0), null);

        add("CONGESTION",
                () -> String.format("A 0 to 100 score for the last hour of the whole corridor: %.0f%% average delay "
                                + "(50 s a car scores full), %.0f%% queue length, and %.0f%% green waves missed, "
                                + "platoons that reach a red. Green under 35, amber under 60, red above. "
                                + "Lower is better.",
                        cm.constant("w_delay") * 100, cm.constant("w_queue") * 100, cm.constant("w_wave") * 100),
                () -> hudCell(1), null);

        add("FAVORABILITY",
                () -> {
                    double sum = fc.weightCongestion() + fc.weightSpend() + fc.weightDemographics()
                            + (fc.ticketsEnabled() ? fc.weightTickets() : 0) + fc.weightSafety();
                    return "What the public thinks of the work, 0 to 100. The heading shows the mark you need, "
                            + pass + ", when the contract closes; the tick on the bar marks it too, and the hollow "
                            + "arrow is where opinion is heading. It is made of congestion over the last day ("
                            + pct(fc.weightCongestion() / sum) + "), what you spend (" + pct(fc.weightSpend() / sum)
                            + "), how each district takes your measures (" + pct(fc.weightDemographics() / sum)
                            + ")" + (fc.ticketsEnabled() ? " and camera tickets (" + pct(fc.weightTickets() / sum)
                            + ")" : "") + ". It moves toward the arrow slowly, over about "
                            + Math.round(fc.inertiaClockHours()) + " hours, so fixes take a while to show.";
                },
                () -> hudCell(2), null);

        add("FUNDS",
                () -> "What is left of the " + Hud.money(level.budget()) + " budget. Every work order and "
                        + "construction contract is paid from here, and spending itself counts a little "
                        + "against favorability. Going below zero is a renewal failure.",
                () -> hudCell(3), null);

        add("CONTRACT STRIP",
                "When the contract closes, a bar of the week with a tick at each midnight, the time left, and "
                        + "the renewal outlook: ON TRACK, or AT RISK with what is short.",
                this::hudStrip, null);

        add("THE MAP",
                "The corridor, drawn to scale: every car, lane, signal and jughandle. The highlighted "
                        + "intersection is the selected one, and the panel shows its details. Tap an intersection "
                        + "to select it. Drag to pan; scroll or pinch to zoom.",
                this::mapPane, home);

        add("LEVEL OF SERVICE AND QUEUES",
                "The letter by each intersection is its level of service, graded on average delay per car: "
                        + "A up to 10 s, B 20 s, C 35 s, D 55 s, E 80 s, F over 80 s. Red lines along the "
                        + "approaches are standing queues; the longer the line, the further back cars wait.",
                this::losBadge, home);

        steps.add(new Step("JUGHANDLES",
                () -> "New Jersey style: no left turns from the highway. Drivers turning left leave on the "
                        + "right, loop round the jughandle and cross on the side street's green. Their queues "
                        + "wait on the ramp, not in the through lanes.",
                this::jughandles, home, null, null,
                () -> session.sim().hasJughandles(play.selected())));

        add("SIGNALS UP CLOSE",
                "Zoomed in, each approach has its own mast arm: a head over every lane, a flashing yellow "
                        + "arrow over each left-turn pocket, walk signals with countdowns at the crosswalks. "
                        + "What they show is the timing in the field, live.",
                this::mapPane, () -> play.showAt(play.selected(), 150));

        add("ZOOM",
                "Zoom out, zoom in, and FIT to see the whole corridor at once.",
                () -> nodeBounds("zoom"), home);

        steps.add(new Step("KEY MAP",
                () -> "The whole corridor in miniature, with the part on screen boxed in blue. Tap or drag "
                        + "along it to jump.",
                this::keyMap, home, null, null, () -> keyMap() != null));

        steps.add(new Step("THE INSPECTOR",
                () -> "The selected intersection: its number, name, level of service, delay now, and the "
                        + "district it is in. < and > step through the intersections and move the map.",
                () -> nodeBounds("inspector-head"), null,
                () -> "press > to move to the next intersection.",
                () -> play.selected() != selectedAtEntry, () -> true));

        add("TABS",
                "TIMING for the signal plan, MEASURES for construction, LOG for everything ordered so far.",
                () -> nodeBounds("tabs"), tab(PlayScreen.Tab.TIMING, null));

        steps.add(new Step("CYCLE LENGTH",
                () -> "Seconds for the signal to run through every phase once, " + cfg.minCycleSeconds() + " to "
                        + cfg.maxCycleSeconds() + " s. Longer cycles move more cars an hour but make everyone "
                        + "wait longer at a red. Signals on the same cycle stay in step with each other.",
                () -> nodeBounds("cycle"), tab(PlayScreen.Tab.TIMING, "cycle"),
                () -> "press + once.",
                () -> play.draftDiffers(play.selected()), () -> true));

        add("SPLIT",
                "How the green is shared: the highway's share first, then the green seconds each way. "
                        + "Each change of right of way also spends a few seconds on yellow and all-red.",
                () -> nodeBounds("split"), tab(PlayScreen.Tab.TIMING, "split"));

        add("OFFSET",
                "When in the cycle the highway's green starts. Set each signal's offset to the travel time "
                        + "from the one before and a platoon arrives as the light turns green: a green wave.",
                () -> nodeBounds("offset"), tab(PlayScreen.Tab.TIMING, "offset"));

        add("FIELD AND DRAFT",
                "The steppers edit a draft. This line shows what the signal in the field runs now, and "
                        + "DRAFT NOT ISSUED while your draft differs. Nothing changes on the street until a "
                        + "work order is issued.",
                () -> nodeBounds("field"), tab(PlayScreen.Tab.TIMING, "field"));

        add("TIME-SPACE DIAGRAM",
                "One row per signal, spaced by travel time; time runs across. Bars are main-street green. "
                        + "Blue dashed lines follow an eastbound platoon from the first signal, amber ones a "
                        + "westbound platoon from the last. Where a line meets a bar, the wave gets through. "
                        + "It draws your drafts, so you can line things up before paying for anything.",
                () -> nodeBounds("diagram"), tab(PlayScreen.Tab.TIMING, "diagram"));

        steps.add(new Step("WORK ORDERS",
                () -> "ISSUE sends this signal's draft to the field for "
                        + Hud.money(session.option(MeasureType.SIGNAL_RETIMING, play.selected()).cost())
                        + ". ISSUE ALL CHANGED sends every draft that differs. COPY CYCLE puts this cycle "
                        + "length on every draft. REVERT throws the draft away.",
                () -> union(union(nodeBounds("issue"), nodeBounds("issue-all")),
                        union(nodeBounds("copy-cycle"), nodeBounds("revert"))),
                tab(PlayScreen.Tab.TIMING, "revert"),
                () -> play.draftDiffers(play.selected()) ? "press REVERT DRAFT to throw away your + press." : null,
                () -> !play.draftDiffers(play.selected()), () -> true));

        add("MEASURES TAB",
                "Construction for the selected intersection, beyond retiming.",
                () -> nodeBounds("tab-MEASURES"), tab(PlayScreen.Tab.MEASURES, null));

        add("DISTRICT",
                "Who lives here: income, home and car ownership. A measure one district welcomes, the next "
                        + "may fight. Read this card before you order anything.",
                () -> nodeBounds("district-card"), tab(PlayScreen.Tab.MEASURES, "district-card"));

        add("MEASURES",
                () -> {
                    StringBuilder sb = new StringBuilder();
                    for (MeasureType t : level.offeredMeasures()) {
                        if (t == MeasureType.SIGNAL_RETIMING) {
                            continue;
                        }
                        RiskRules.Rule rule = risk.rule(t);
                        sb.append(t.label()).append(" ")
                                .append(Hud.money(session.option(t, play.selected()).cost()));
                        if (rule.buildClockHours() > 0) {
                            sb.append(", ").append(Math.round(rule.buildClockHours())).append(" h work zone");
                        }
                        sb.append(". ");
                    }
                    return sb + "Each shows whether it suits this district, or is risky: a chance of cost "
                            + "overruns and organised pushback. Work zones run at "
                            + pct(risk.constructionCapacityFactor()) + " capacity. Every order asks you to "
                            + "confirm first.";
                },
                () -> {
                    Bounds b = null;
                    for (MeasureType t : MeasureType.values()) {
                        b = union(b, nodeBounds("measure-" + t.name()));
                    }
                    return b;
                },
                () -> {
                    tab(PlayScreen.Tab.MEASURES, null).run();
                    for (MeasureType t : MeasureType.values()) {
                        if (play.find("measure-" + t.name()) != null) {
                            play.reveal(play.find("measure-" + t.name()));
                            break;
                        }
                    }
                });

        add("LOG",
                "Every work order and contract, numbered like drawing revisions, with its cost. Bad news "
                        + "(overruns, pushback) shows in red.",
                () -> nodeBounds("log"), tab(PlayScreen.Tab.LOG, null));

        add("STATUS LINE",
                "Replies to what you just did: orders issued, refused, and why.",
                () -> nodeBounds("status"), null);

        add("THEME",
                "Daylight or night drafting. The T key does the same.",
                () -> nodeBounds("theme"), null);

        add("WHERE TO START",
                () -> "Retiming is cheap and every district accepts it. Find the worst intersection, give the "
                        + "signals one cycle length, share the green to match the traffic, and set offsets so "
                        + "platoons ride a green wave. Watch congestion fall and favorability follow. You need "
                        + pass + " when the contract closes. The ? button on the top bar runs this tour again.",
                null, () -> {
                    play.showTab(PlayScreen.Tab.TIMING);
                    play.select(play.worstIntersection());
                });
    }
}

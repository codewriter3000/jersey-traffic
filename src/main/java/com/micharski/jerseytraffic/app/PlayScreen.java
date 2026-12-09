package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.Demographics;
import com.micharski.jerseytraffic.game.District;
import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.GameSession.MeasureOption;
import com.micharski.jerseytraffic.game.GameSession.OptionStatus;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.game.PlaySpeed;
import com.micharski.jerseytraffic.game.Revision;
import com.micharski.jerseytraffic.game.RiskRules;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.sim.SimConfig;
import com.micharski.jerseytraffic.sim.StatsCollector;
import com.micharski.jerseytraffic.util.FixedStepClock;
import com.micharski.jerseytraffic.viz.MapGeometry;
import com.micharski.jerseytraffic.viz.VehicleVisualizer;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.EnumMap;
import java.util.Map;

/**
 * The play screen: top bar (speed, readouts, theme), the map canvas, and the inspector for the
 * selected intersection. All game changes go through {@link GameSession#apply}; this class only
 * edits draft signal plans and draws.
 */
final class PlayScreen implements Screen {

    private enum Tab { TIMING, MEASURES, LOG }

    private final JerseyTrafficApp app;
    private final Theme theme;
    private final GameSession session;
    private final Level level;
    private final SimConfig cfg;
    private final MapGeometry geometry;
    private final VehicleVisualizer vehicles;
    private final Camera camera = new Camera();
    private final MapRenderer renderer;
    private final MapRenderer.Frame frame = new MapRenderer.Frame();
    /** Simulation clock: fixed 1 s traffic steps, independent of how often the screen repaints. */
    private final FixedStepClock simClock = new FixedStepClock(PlaySpeed.TICKS_PER_SECOND_AT_1X, 48);
    private final SignalPlan[] drafts;

    private final Pane root;
    private final CanvasPane mapPane = new CanvasPane();
    private final CanvasPane hudPane = new CanvasPane();
    private final CanvasPane diagramPane = new CanvasPane();
    private final Map<PlaySpeed, Button> speedButtons = new EnumMap<>(PlaySpeed.class);
    private final Map<Tab, Button> tabButtons = new EnumMap<>(Tab.class);
    private final Map<Tab, Node> tabContent = new EnumMap<>(Tab.class);
    private final Map<MeasureType, Button> measureButtons = new EnumMap<>(MeasureType.class);
    private final ScrollPane scroll = new ScrollPane();
    private final Label headTitle = new Label();
    private final Label headSub = new Label();
    private final Label status = new Label();
    private final Label fieldLabel = new Label();
    private final Label districtLabel = new Label();
    private final Label confirmText = new Label();
    private final VBox confirmBox = new VBox(6);
    private final GridPane logGrid = new GridPane();
    private final Button themeButton = new Button();
    private final Button issue = new Button();
    private final Button revert = new Button("REVERT DRAFT");
    private final Button copyCycle = new Button("COPY CYCLE TO ALL DRAFTS");
    private final Button issueAll = new Button();
    private final Button removeCameras = new Button("REMOVE CAMERAS");
    private Stepper stepCycle;
    private Stepper stepSplit;
    private Stepper stepOffset;

    /** World units across the opening view: about one segment either side of an intersection. */
    private static final double HOME_SPAN = 1500;

    private PlaySpeed speed = PlaySpeed.X1;
    private boolean keyMapDrag;
    private Tab tab = Tab.TIMING;
    private int selected;
    private MeasureType pendingOrder;
    private int loggedRevisions = -1;
    private long flipFrame;
    private boolean dirty = true;
    private boolean reported;

    private double pressX;
    private double pressY;
    private double lastX;
    private double lastY;
    private boolean dragging;

    PlayScreen(JerseyTrafficApp app, GameSession session) {
        this.app = app;
        this.theme = app.theme();
        this.session = session;
        this.level = session.level();
        this.cfg = session.config().sim();
        this.geometry = new MapGeometry(level.corridor());
        this.vehicles = new VehicleVisualizer(session.sim(), geometry);
        this.renderer = new MapRenderer(theme, app.sprites());
        this.drafts = new SignalPlan[level.intersectionCount()];
        for (int i = 0; i < drafts.length; i++) {
            drafts[i] = session.sim().plan(i);
        }
        camera.setBounds(geometry.bounds());
        frame.session = session;
        frame.vehicles = vehicles;
        frame.geometry = geometry;
        frame.camera = camera;
        selected = worstIntersection();
        // Open close enough to see the cars: the worst intersection and its neighbours' approaches.
        camera.setHome(geometry.nodeX(selected), 0, HOME_SPAN,
                2 * (MapGeometry.mainHalfWidth(3) + geometry.crossLeg()) + 70);

        Pane topBar = buildTopBar();
        StackPane map = buildMap();
        BorderPane inspector = buildInspector();
        root = new Pane(topBar, map, inspector) {
            @Override
            protected void layoutChildren() {
                double w = getWidth();
                double h = getHeight();
                double barH = w >= 720 ? 54 : 104;
                topBar.resizeRelocate(0, 0, w, barH);
                double rest = Math.max(0, h - barH);
                if (w >= 640 && w >= rest * 1.2) {
                    double pw = Math.max(300, Math.min(400, Math.floor(w * 0.36)));
                    map.resizeRelocate(0, barH, w - pw, rest);
                    inspector.resizeRelocate(w - pw, barH, pw, rest);
                } else {
                    double ph = Math.floor(rest * 0.54);
                    map.resizeRelocate(0, barH, w, rest - ph);
                    inspector.resizeRelocate(0, barH + rest - ph, w, ph);
                }
            }
        };
        showTab(Tab.TIMING);
        setSpeed(PlaySpeed.X1);
        refreshInspector();
    }

    @Override
    public Parent node() {
        return root;
    }

    // ------------------------------------------------------------------ construction

    private Pane buildTopBar() {
        HBox speeds = new HBox(4);
        for (PlaySpeed s : PlaySpeed.values()) {
            Button b = new Button(s.label());
            b.setId("speed-" + s.name());
            b.setOnAction(e -> setSpeed(s));
            speedButtons.put(s, b);
            speeds.getChildren().add(b);
        }
        themeButton.setId("theme");
        themeButton.setOnAction(e -> app.toggleTheme());
        hudPane.setId("hud");
        Pane bar = new Pane(speeds, hudPane, themeButton) {
            @Override
            protected void layoutChildren() {
                double w = getWidth();
                double pad = 5;
                double sw = speeds.prefWidth(-1);
                double tw = themeButton.prefWidth(-1);
                speeds.resizeRelocate(pad, pad, sw, 44);
                themeButton.resizeRelocate(w - pad - tw, pad, tw, 44);
                if (w >= 720) {
                    hudPane.resizeRelocate(pad + sw + 8, pad, Math.max(1, w - sw - tw - 2 * pad - 16), 44);
                } else {
                    hudPane.resizeRelocate(pad, pad + 50, Math.max(1, w - 2 * pad), 44);
                }
            }
        };
        bar.getStyleClass().add("jt-bar");
        return bar;
    }

    private StackPane buildMap() {
        mapPane.setId("map");
        mapPane.onResize(() -> {
            double cw = mapPane.canvas().getWidth();
            double ch = mapPane.canvas().getHeight();
            camera.setView(cw, ch, MapRenderer.topInset(cw, ch), MapRenderer.bottomInset(cw, ch));
            dirty = true;
        });
        mapPane.setOnMousePressed(e -> {
            pressX = lastX = e.getX();
            pressY = lastY = e.getY();
            dragging = false;
            keyMapDrag = keyMapAt(e.getX(), e.getY());
            if (keyMapDrag) {
                jumpTo(e.getX(), e.getY(), true);
            }
        });
        mapPane.setOnMouseDragged(e -> {
            if (keyMapDrag) {
                jumpTo(e.getX(), e.getY(), false);
                return;
            }
            if (!dragging && Math.hypot(e.getX() - pressX, e.getY() - pressY) > 8) {
                dragging = true;
            }
            if (dragging) {
                camera.panPixels(e.getX() - lastX, e.getY() - lastY);
                dirty = true;
            }
            lastX = e.getX();
            lastY = e.getY();
        });
        mapPane.setOnMouseReleased(e -> {
            if (keyMapDrag) {
                keyMapDrag = false;
                return;
            }
            if (!dragging && e.getButton() != MouseButton.SECONDARY) {
                tapMap(e.getX(), e.getY());
            }
            dragging = false;
        });
        // Mouse wheel zooms. Touch drags also arrive as (direct) scroll events; those are the pan above.
        mapPane.setOnScroll(e -> {
            if (!e.isDirect() && !e.isInertia() && e.getDeltaY() != 0) {
                camera.zoomAt(e.getX(), e.getY(), e.getDeltaY() > 0 ? 1.15 : 1 / 1.15);
                dirty = true;
            }
        });
        // Pinch.
        mapPane.setOnZoom(e -> {
            camera.zoomAt(e.getX(), e.getY(), e.getZoomFactor());
            dirty = true;
        });

        Button zoomIn = new Button("+");
        zoomIn.setId("zoom-in");
        zoomIn.setOnAction(e -> zoomBy(1.3));
        Button zoomOut = new Button("-");
        zoomOut.setId("zoom-out");
        zoomOut.setOnAction(e -> zoomBy(1 / 1.3));
        Button fit = new Button("FIT");
        fit.setId("zoom-fit");
        fit.setOnAction(e -> {
            camera.fit();
            dirty = true;
        });
        HBox zoom = new HBox(4, zoomOut, zoomIn, fit);
        zoom.setPickOnBounds(false);
        zoom.setMaxSize(HBox.USE_PREF_SIZE, HBox.USE_PREF_SIZE);
        StackPane stack = new StackPane(mapPane, zoom);
        StackPane.setAlignment(zoom, Pos.TOP_RIGHT);
        StackPane.setMargin(zoom, new Insets(14));
        stack.setMinSize(0, 0);
        return stack;
    }

    private BorderPane buildInspector() {
        Button prev = new Button("<");
        prev.setId("prev");
        prev.setOnAction(e -> selectAndShow(Math.floorMod(selected - 1, drafts.length)));
        Button next = new Button(">");
        next.setId("next");
        next.setOnAction(e -> selectAndShow((selected + 1) % drafts.length));
        headTitle.getStyleClass().add("jt-heading");
        headSub.getStyleClass().add("jt-caption");
        VBox titles = new VBox(1, headTitle, headSub);
        titles.setAlignment(Pos.CENTER_LEFT);
        titles.setMinWidth(0);
        HBox.setHgrow(titles, Priority.ALWAYS);
        HBox header = new HBox(6, prev, titles, next);
        header.setAlignment(Pos.CENTER_LEFT);

        HBox tabs = new HBox(4);
        for (Tab t : Tab.values()) {
            Button b = new Button(t.name());
            b.setId("tab-" + t.name());
            b.setMaxWidth(Double.MAX_VALUE);
            b.setOnAction(e -> showTab(t));
            HBox.setHgrow(b, Priority.ALWAYS);
            tabButtons.put(t, b);
            tabs.getChildren().add(b);
        }
        VBox top = new VBox(4, header, tabs);
        top.setPadding(new Insets(5));

        tabContent.put(Tab.TIMING, buildTimingTab());
        tabContent.put(Tab.MEASURES, buildMeasuresTab());
        tabContent.put(Tab.LOG, buildLogTab());
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setMinSize(0, 0);

        status.setId("status");
        status.setWrapText(true);
        status.getStyleClass().add("jt-caption");
        status.setPadding(new Insets(3, 6, 3, 6));
        status.setMinHeight(22);

        BorderPane pane = new BorderPane(scroll);
        pane.setTop(top);
        pane.setBottom(status);
        pane.getStyleClass().add("jt-panel");
        pane.setMinSize(0, 0);
        return pane;
    }

    private Node buildTimingTab() {
        stepCycle = new Stepper("cycle", "CYCLE LENGTH", () -> editCycle(-5), () -> editCycle(5));
        stepSplit = new Stepper("split", "SPLIT: MAIN / CROSS GREEN", () -> editSplit(-0.02), () -> editSplit(0.02));
        stepOffset = new Stepper("offset", "OFFSET (MAIN GREEN START)", () -> editOffset(-5), () -> editOffset(5));
        fieldLabel.getStyleClass().add("jt-caption");
        fieldLabel.setWrapText(true);
        diagramPane.setId("diagram");
        diagramPane.setPrefHeight(128);
        diagramPane.setMinHeight(128);
        diagramPane.getStyleClass().add("jt-block");

        issue.setId("issue");
        issue.getStyleClass().add("jt-primary");
        issue.setOnAction(e -> issueSelected());
        revert.setId("revert");
        revert.setOnAction(e -> {
            drafts[selected] = session.sim().plan(selected);
            changed("Draft reset to the timing in the field.");
        });
        copyCycle.setId("copy-cycle");
        copyCycle.setOnAction(e -> copyCycleToAll());
        issueAll.setId("issue-all");
        issueAll.setOnAction(e -> issueAllChanged());
        for (Button b : new Button[] {issue, revert, copyCycle, issueAll}) {
            b.setMaxWidth(Double.MAX_VALUE);
            b.setWrapText(true);
        }
        Label hint = new Label("Signals on one cycle length stay in step. Set each offset to the travel time "
                + "from the signal before it and platoons arrive on green.");
        hint.setWrapText(true);
        hint.getStyleClass().add("jt-caption");
        VBox box = new VBox(6, stepCycle, stepSplit, stepOffset, fieldLabel, diagramPane, issue, issueAll,
                copyCycle, revert, hint);
        box.setPadding(new Insets(6));
        return box;
    }

    private Node buildMeasuresTab() {
        districtLabel.setWrapText(true);
        districtLabel.setId("district");
        VBox district = new VBox(districtLabel);
        district.getStyleClass().addAll("jt-block", "jt-pad");
        VBox box = new VBox(6, district);
        for (MeasureType type : MeasureType.values()) {
            if (type == MeasureType.SIGNAL_RETIMING || !level.offeredMeasures().contains(type)) {
                continue;
            }
            Button b = new Button();
            b.setId("measure-" + type.name());
            b.setMaxWidth(Double.MAX_VALUE);
            b.setWrapText(true);
            b.getStyleClass().add("jt-wide");
            b.setOnAction(e -> askOrder(type));
            measureButtons.put(type, b);
            box.getChildren().add(b);
        }
        removeCameras.setId("remove-cameras");
        removeCameras.setMaxWidth(Double.MAX_VALUE);
        removeCameras.setOnAction(e -> {
            GameCommand.Result r = session.apply(new GameCommand.RemoveCameras(selected));
            changed(r.message());
        });
        confirmText.setWrapText(true);
        confirmText.setId("confirm-text");
        Button confirm = new Button("CONFIRM ORDER");
        confirm.setId("confirm-order");
        confirm.getStyleClass().add("jt-primary");
        confirm.setOnAction(e -> confirmOrder());
        Button cancel = new Button("CANCEL");
        cancel.setId("cancel-order");
        cancel.setOnAction(e -> {
            pendingOrder = null;
            changed("");
        });
        HBox buttons = new HBox(6, confirm, cancel);
        confirmBox.getChildren().addAll(confirmText, buttons);
        confirmBox.getStyleClass().add("jt-warning");
        box.getChildren().addAll(removeCameras, confirmBox);
        box.setPadding(new Insets(6));
        return box;
    }

    private Node buildLogTab() {
        ColumnConstraints rev = new ColumnConstraints(34);
        ColumnConstraints text = new ColumnConstraints();
        text.setHgrow(Priority.ALWAYS);
        ColumnConstraints amount = new ColumnConstraints(62);
        logGrid.getColumnConstraints().addAll(rev, text, amount);
        logGrid.getStyleClass().add("jt-block");
        VBox box = new VBox(logGrid);
        box.setPadding(new Insets(6));
        return box;
    }

    // ------------------------------------------------------------------ frame loop

    @Override
    public void update(double dtSeconds, long flip, boolean flipAdvanced) {
        if (camera.step(dtSeconds)) {
            dirty = true;
        }
        int ticks = simClock.advance(dtSeconds, speed.multiplier());
        advance(ticks);
        if (session.finished()) {
            if (!reported) {
                reported = true;
                app.showReport(session);
            }
            return;
        }
        if (flipAdvanced || dirty) {
            flipFrame = flip;
            if (flipAdvanced) {
                refreshInspector();
            }
            draw();
        }
    }

    /** Runs simulation ticks now. The frame loop calls this; so does the scripted smoke run. */
    void advance(long ticks) {
        for (long i = 0; i < ticks && !session.finished(); i++) {
            session.tick();
            vehicles.update();
        }
    }

    private void draw() {
        dirty = false;
        long boil = flipFrame / 3;
        frame.selected = selected;
        frame.flipFrame = flipFrame;
        frame.animSeconds = flipFrame / (double) JerseyTrafficApp.FLIPBOOK_FPS;
        renderer.draw(mapPane.gc(), mapPane.canvas().getWidth(), mapPane.canvas().getHeight(), frame);
        Hud.draw(hudPane.gc(), hudPane.canvas().getWidth(), hudPane.canvas().getHeight(), theme, session, boil);
        if (tab == Tab.TIMING) {
            SignalPlan[] shown = new SignalPlan[drafts.length];
            for (int i = 0; i < shown.length; i++) {
                shown[i] = session.isRoundabout(i) ? null : drafts[i];
            }
            TimeSpaceDiagram.draw(diagramPane.gc(), diagramPane.canvas().getWidth(),
                    diagramPane.canvas().getHeight(), theme, level.corridor(), cfg, shown, selected, boil);
        }
    }

    // ------------------------------------------------------------------ actions

    GameSession session() {
        return session;
    }

    int selected() {
        return selected;
    }

    /** The plan being edited for a signal; differs from the field timing until a work order is issued. */
    SignalPlan draft(int i) {
        return drafts[i];
    }

    /** World x at the centre of the map view, for scripted checks. */
    double viewCenterX() {
        return camera.wx(mapPane.canvas().getWidth() / 2);
    }

    double nodeX(int i) {
        return geometry.nodeX(i);
    }

    /** Canvas position of an intersection's centre, for scripted taps. */
    double[] screenPositionOf(int i) {
        return new double[] {camera.sx(geometry.nodeX(i)), camera.sy(0)};
    }

    PlaySpeed speed() {
        return speed;
    }

    void setSpeed(PlaySpeed s) {
        speed = s;
        for (Map.Entry<PlaySpeed, Button> e : speedButtons.entrySet()) {
            setClass(e.getValue(), "jt-on", e.getKey() == s);
        }
    }

    void togglePause() {
        setSpeed(speed == PlaySpeed.PAUSED ? PlaySpeed.X1 : PlaySpeed.PAUSED);
    }

    void select(int i) {
        selected = i;
        pendingOrder = null;
        changed("");
    }

    /** Selects an intersection and glides the map to it. */
    void selectAndShow(int i) {
        select(i);
        camera.glideTo(geometry.nodeX(i), 0);
        dirty = true;
    }

    private boolean keyMapAt(double x, double y) {
        double[] r = MapRenderer.keyMapRect(mapPane.canvas().getWidth(), mapPane.canvas().getHeight());
        return r != null && x >= r[0] && x <= r[0] + r[2] && y >= r[1] && y <= r[1] + r[3];
    }

    /** Moves the view to the part of the corridor under a point on the key map. */
    private void jumpTo(double x, double y, boolean glide) {
        double[] r = MapRenderer.keyMapRect(mapPane.canvas().getWidth(), mapPane.canvas().getHeight());
        double wx = MapRenderer.keyMapToWorldX(r, camera.bounds(), x);
        if (glide) {
            camera.glideTo(wx, 0);
        } else {
            camera.centerOn(wx, 0);
        }
        dirty = true;
    }

    private int worstIntersection() {
        int worst = 0;
        for (int i = 1; i < drafts.length; i++) {
            if (session.liveDelay(i) > session.liveDelay(worst)) {
                worst = i;
            }
        }
        return worst;
    }

    private void tapMap(double x, double y) {
        int hit = geometry.hitTest(camera.wx(x), camera.wy(y), 26 / camera.zoom());
        if (hit >= 0) {
            select(hit);
        }
    }

    private void zoomBy(double factor) {
        camera.zoomAt(mapPane.canvas().getWidth() / 2, mapPane.canvas().getHeight() / 2, factor);
        dirty = true;
    }

    private void showTab(Tab t) {
        tab = t;
        for (Map.Entry<Tab, Button> e : tabButtons.entrySet()) {
            setClass(e.getValue(), "jt-on", e.getKey() == t);
        }
        scroll.setContent(tabContent.get(t));
        scroll.setVvalue(0);
        changed(null);
    }

    private void changed(String message) {
        if (message != null) {
            status.setText(message);
        }
        dirty = true;
        refreshInspector();
    }

    private void editCycle(int delta) {
        SignalPlan d = drafts[selected];
        int cycle = Math.max(cfg.minCycleSeconds(), Math.min(cfg.maxCycleSeconds(), d.cycleSeconds() + delta));
        drafts[selected] = d.withCycle(cycle).clamped(cfg);
        changed("");
    }

    private void editSplit(double delta) {
        SignalPlan d = drafts[selected];
        double split = Math.round((d.mainSplit() + delta) * 100.0) / 100.0;
        split = Math.max(cfg.minSplit(), Math.min(cfg.maxSplit(), split));
        drafts[selected] = d.withSplit(split).clamped(cfg);
        changed("");
    }

    private void editOffset(int delta) {
        SignalPlan d = drafts[selected];
        drafts[selected] = d.withOffset(Math.floorMod(d.offsetSeconds() + delta, d.cycleSeconds())).clamped(cfg);
        changed("");
    }

    private boolean draftDiffers(int i) {
        return !session.isRoundabout(i) && !drafts[i].equals(session.sim().plan(i));
    }

    private void issueSelected() {
        GameCommand.Result r = session.apply(new GameCommand.Retime(selected, drafts[selected]));
        changed(r.message());
    }

    private void issueAllChanged() {
        int issued = 0;
        String problem = null;
        for (int i = 0; i < drafts.length; i++) {
            if (draftDiffers(i)) {
                GameCommand.Result r = session.apply(new GameCommand.Retime(i, drafts[i]));
                if (r.accepted()) {
                    issued++;
                } else {
                    problem = level.corridor().intersections().get(i).name() + ": " + r.message();
                }
            }
        }
        changed(issued + " work order" + (issued == 1 ? "" : "s") + " issued." + (problem == null ? "" : " " + problem));
    }

    private void copyCycleToAll() {
        int cycle = drafts[selected].cycleSeconds();
        for (int i = 0; i < drafts.length; i++) {
            drafts[i] = drafts[i].withCycle(cycle).clamped(cfg);
        }
        changed("All drafts set to a " + cycle + " s cycle. Nothing is issued yet.");
    }

    private void askOrder(MeasureType type) {
        pendingOrder = type;
        changed("");
        // Bring the confirmation into view once it has been laid out.
        javafx.application.Platform.runLater(() -> {
            scroll.layout();
            scroll.setVvalue(1.0);
        });
    }

    private void confirmOrder() {
        if (pendingOrder == null) {
            return;
        }
        GameCommand.Result r = session.apply(new GameCommand.Build(pendingOrder, selected));
        pendingOrder = null;
        changed(r.message());
    }

    // ------------------------------------------------------------------ inspector text

    private static void setClass(Node n, String styleClass, boolean on) {
        boolean has = n.getStyleClass().contains(styleClass);
        if (on && !has) {
            n.getStyleClass().add(styleClass);
        } else if (!on && has) {
            n.getStyleClass().remove(styleClass);
        }
    }

    private static void show(Node n, boolean visible) {
        n.setVisible(visible);
        n.setManaged(visible);
    }

    private static String pct(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    private void refreshInspector() {
        themeButton.setText(theme.mode() == com.micharski.jerseytraffic.theme.ThemeMode.LIGHT ? "DARK" : "LIGHT");
        FlowSimulation sim = session.sim();
        District district = level.districtOf(selected);
        boolean roundabout = session.isRoundabout(selected);
        MeasureType work = session.underConstruction(selected);
        double delay = session.liveDelay(selected);
        headTitle.setText((selected + 1) + "/" + drafts.length + "  " + level.corridor().intersections().get(selected).name());
        headSub.setText("LOS " + StatsCollector.levelOfService(delay) + "  " + Math.round(delay) + " s DELAY   "
                + district.name());

        if (tab == Tab.TIMING) {
            SignalPlan d = drafts[selected];
            boolean signal = !roundabout;
            stepCycle.setEnabled(signal);
            stepSplit.setEnabled(signal);
            stepOffset.setEnabled(signal);
            if (signal) {
                stepCycle.setValue(d.cycleSeconds() + " s");
                stepSplit.setValue(pct(d.mainSplit()) + "  " + SignalTiming.mainGreenSeconds(d, cfg) + " s / "
                        + SignalTiming.crossGreenSeconds(d, cfg) + " s");
                stepOffset.setValue(d.offsetSeconds() + " s");
                SignalPlan f = sim.plan(selected);
                fieldLabel.setText("IN THE FIELD: " + f.cycleSeconds() + " s, " + pct(f.mainSplit()) + ", OFFSET "
                        + f.offsetSeconds() + " s" + (draftDiffers(selected) ? "   DRAFT NOT ISSUED" : ""));
                setClass(fieldLabel, "jt-red", draftDiffers(selected));
            } else {
                stepCycle.setValue("-");
                stepSplit.setValue("ROUNDABOUT");
                stepOffset.setValue("-");
                fieldLabel.setText("NO SIGNAL HERE: THIS INTERSECTION IS A ROUNDABOUT.");
                setClass(fieldLabel, "jt-red", false);
            }
            MeasureOption opt = session.option(MeasureType.SIGNAL_RETIMING, selected);
            issue.setText("ISSUE WORK ORDER  " + Hud.money(opt.cost()));
            issue.setDisable(!draftDiffers(selected) || !opt.canOrder());
            revert.setDisable(!draftDiffers(selected));
            copyCycle.setDisable(!signal);
            int changedCount = 0;
            for (int i = 0; i < drafts.length; i++) {
                if (draftDiffers(i)) {
                    changedCount++;
                }
            }
            issueAll.setText("ISSUE ALL CHANGED (" + changedCount + ")  " + Hud.money(changedCount * opt.cost()));
            issueAll.setDisable(changedCount == 0);
        } else if (tab == Tab.MEASURES) {
            Demographics demo = district.demographics();
            districtLabel.setText(district.name() + "\n" + district.note()
                    + String.format("%nMEDIAN INCOME    $%,d%nHOMEOWNERSHIP    %s%nCAR OWNERSHIP    %s",
                    Math.round(demo.medianIncome()), pct(demo.homeownership()), pct(demo.carOwnership()))
                    + (work != null ? String.format("%nWORK ZONE: %s, %d h LEFT", work.label(),
                    Math.round(session.constructionHoursLeft(selected))) : ""));
            for (Map.Entry<MeasureType, Button> e : measureButtons.entrySet()) {
                MeasureOption opt = session.option(e.getKey(), selected);
                Button b = e.getValue();
                String tag = opt.status() == OptionStatus.AVAILABLE ? "AVAILABLE"
                        : opt.status() == OptionStatus.RISKY ? "AVAILABLE BUT RISKY" : "UNAVAILABLE";
                b.setText(e.getKey().label() + "  " + Hud.money(opt.cost()) + "\n" + tag + ": " + opt.reason());
                b.setDisable(!opt.canOrder());
                setClass(b, "jt-risky", opt.status() == OptionStatus.RISKY);
                setClass(b, "jt-ok", opt.status() == OptionStatus.AVAILABLE);
                setClass(b, "jt-on", pendingOrder == e.getKey());
            }
            show(removeCameras, session.hasCameras(selected));
            show(confirmBox, pendingOrder != null);
            if (pendingOrder != null) {
                confirmText.setText(orderSummary(session.option(pendingOrder, selected)));
            }
        } else if (session.revisions().size() != loggedRevisions) {
            rebuildLog();
        }
    }

    private String orderSummary(MeasureOption opt) {
        RiskRules.Rule rule = session.config().risk().rule(opt.type());
        RiskRules.Assessment a = opt.assessment();
        StringBuilder sb = new StringBuilder();
        sb.append(opt.type().label()).append(" AT ")
                .append(level.corridor().intersections().get(opt.intersection()).name()).append("\n");
        sb.append(blurb(opt.type())).append("\n");
        sb.append("CONTRACT PRICE ").append(Hud.money(opt.cost()));
        if (rule.buildClockHours() > 0) {
            sb.append(String.format(". WORK ZONE %d h AT %s CAPACITY", Math.round(rule.buildClockHours()),
                    pct(session.config().risk().constructionCapacityFactor())));
        }
        sb.append(".\n");
        if (a.risky()) {
            sb.append("RISKY IN ").append(level.districtOf(opt.intersection()).name()).append(": ");
            if (a.overrunChance() > 0) {
                sb.append(pct(a.overrunChance())).append(" CHANCE OF A COST OVERRUN (+")
                        .append(pct(a.overrunFactor())).append("). ");
            }
            if (a.pushbackChance() > 0) {
                sb.append(pct(a.pushbackChance())).append(" CHANCE OF ORGANIZED PUSHBACK (-")
                        .append(Math.round(a.pushbackPenalty())).append(" DISTRICT PTS). ");
            }
            sb.append(String.format("DISTRICT FIT %+d PTS.", Math.round(a.fitPoints())));
        } else {
            sb.append("SUPPORTED IN ").append(level.districtOf(opt.intersection()).name())
                    .append(String.format(". DISTRICT FIT %+d PTS.", Math.round(a.fitPoints())));
        }
        return sb.toString();
    }

    private static String blurb(MeasureType type) {
        switch (type) {
            case ROUNDABOUT:
                return "Replaces the signal. Nothing to time; entries yield, so capacity falls as "
                        + "circulating traffic rises.";
            case ROAD_WIDENING:
                return "Third lane each way on the Route 61 approaches. New capacity draws new traffic.";
            case PHOTO_ENFORCEMENT:
                return "Red-light cameras. Fines offset spending; every ticket costs goodwill.";
            case BIKE_LANE:
                return "Striped bike lanes on the cross street.";
            default:
                return "";
        }
    }

    private void rebuildLog() {
        loggedRevisions = session.revisions().size();
        logGrid.getChildren().clear();
        String[] heads = {"REV", "DESCRIPTION", "AMOUNT"};
        for (int c = 0; c < heads.length; c++) {
            Label l = new Label(heads[c]);
            l.getStyleClass().addAll("jt-caption", "jt-cell-head");
            l.setMaxWidth(Double.MAX_VALUE);
            l.setMaxHeight(Double.MAX_VALUE);
            logGrid.add(l, c, 0);
        }
        int row = 1;
        if (session.revisions().isEmpty()) {
            Label none = new Label("NO REVISIONS YET. ISSUE A WORK ORDER FROM THE TIMING TAB.");
            none.setWrapText(true);
            none.getStyleClass().add("jt-cell");
            logGrid.add(none, 0, 1, 3, 1);
            return;
        }
        for (int i = session.revisions().size() - 1; i >= 0; i--) {
            Revision r = session.revisions().get(i);
            String amount = r.amount() == 0 ? "" : Hud.money(r.amount());
            String[] cells = {r.letter(), r.when() + "  " + r.text(), amount};
            for (int c = 0; c < cells.length; c++) {
                Label l = new Label(cells[c]);
                l.setWrapText(true);
                l.setMaxWidth(Double.MAX_VALUE);
                l.setMaxHeight(Double.MAX_VALUE);
                l.getStyleClass().add("jt-cell");
                if (r.kind() == Revision.Kind.COST_OVERRUN || r.kind() == Revision.Kind.PUSHBACK) {
                    l.getStyleClass().add("jt-red");
                }
                logGrid.add(l, c, row);
            }
            row++;
        }
    }
}

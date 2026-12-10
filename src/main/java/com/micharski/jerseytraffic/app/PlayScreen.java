package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.Demographics;
import com.micharski.jerseytraffic.game.District;
import com.micharski.jerseytraffic.game.FastForward;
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
import javafx.scene.control.Tooltip;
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

    /** The inspector's tabs. DESIGN, the road editor, is offered only on routes the player can rebuild. */
    enum Tab { TIMING, DESIGN, MEASURES, LOG }

    private final JerseyTrafficApp app;
    private final Theme theme;
    private final GameSession session;
    private final Level level;
    private final SimConfig cfg;
    private final MapGeometry geometry;
    private final VehicleVisualizer vehicles;
    private boolean sceneShown;
    private final Camera camera = new Camera();
    private final MapRenderer renderer;
    private final MapRenderer.Frame frame = new MapRenderer.Frame();
    /** Simulation clock: fixed 1 s traffic steps, independent of how often the screen repaints. */
    private final FixedStepClock simClock = new FixedStepClock(PlaySpeed.TICKS_PER_SECOND_AT_1X, 48);
    private final SignalPlan[] drafts;

    private final Pane root;
    /** The screen plus the guided-tour overlay on top of it. */
    private final StackPane stack;
    private final Tour tour;
    private final Button helpButton = new Button("?");
    private final Button fastButton = new Button(">>24H");
    private final Tooltip fastTip = new Tooltip();
    /** The fast forward running now, or null. */
    private FastForward fastForward;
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
    /** About 400 m across: one intersection with both its jughandles, cars large enough to read. */
    private static final double HOME_SPAN = 600;
    /** World units across the view when the map closes in on a crash scene: the box and a few car lengths of each leg. */
    private static final double SCENE_SPAN = 250;
    /** World units across the map when a measure's preview opens: the intersection and 150 m of road either side. */
    private static final double PREVIEW_SPAN = 480;
    /** World units across the map when the road editor opens: lanes wide enough to tap, 100 m of each approach. */
    private static final double EDIT_SPAN = 240;

    private PlaySpeed speed = PlaySpeed.X1;
    private boolean keyMapDrag;
    private Tab tab = Tab.TIMING;
    private int selected;
    private MeasureType pendingOrder;
    /** The road drawn in place of the live one, with its own geometry: a measure's preview. Null normally. */
    private FlowSimulation proposal;
    private MapGeometry proposalGeometry;
    private String proposalBanner;
    /** The road editor; null on a contract whose roads cannot be rebuilt. */
    private final DesignEditor editor;
    /** True while a press on the map has hold of one of the editor's grips. */
    private boolean editorDrag;
    /** The speed the game ran at when the road editor opened and stopped the clock; null once it has been put back. */
    private PlaySpeed speedBeforeEditing;
    private int loggedRevisions = -1;
    private long flipFrame;
    private boolean dirty = true;
    private long mapDraws;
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
        this.editor = level.editing() ? new DesignEditor(this, theme, session) : null;
        for (int i = 0; i < drafts.length; i++) {
            drafts[i] = session.sim().plan(i);
        }
        camera.setBounds(geometry.bounds());
        frame.session = session;
        frame.vehicles = vehicles;
        frame.geometry = geometry;
        frame.camera = camera;
        selected = level.crashSite() >= 0 ? level.crashSite() : worstIntersection();
        // Open close enough to see the cars: the crash site if the contract has one, otherwise the worst intersection, its jughandles and queues.
        camera.setHome(geometry.drawX(selected), 0, HOME_SPAN,
                2 * (geometry.boxHalfY(3) + MapGeometry.RAMP_JOIN + 30));

        Pane topBar = buildTopBar();
        StackPane map = buildMap();
        BorderPane inspector = buildInspector();
        root = new Pane(topBar, map, inspector) {
            @Override
            protected void layoutChildren() {
                double w = getWidth();
                double h = getHeight();
                double barH = w >= 720 ? Hud.HEIGHT + 10 : Hud.HEIGHT + 60;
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
        tour = new Tour(this, theme);
        stack = new StackPane(root, tour.layer());
    }

    @Override
    public Parent node() {
        return stack;
    }

    // ------------------------------------------------------------------ guided tour

    Tour tour() {
        return tour;
    }

    /** Starts the guided tour of the tools and readouts, where the contract offers one. */
    void startTour() {
        if (Tour.offeredFor(level)) {
            tour.start();
        }
    }

    /** A control on this screen by its id, or null. */
    Node find(String id) {
        return root.lookup("#" + id);
    }

    Camera camera() {
        return camera;
    }

    MapGeometry geometry() {
        return geometry;
    }

    CanvasPane mapPane() {
        return mapPane;
    }

    CanvasPane hudPane() {
        return hudPane;
    }

    Tab tab() {
        return tab;
    }

    /** Marks the map and panel for a repaint on the next frame. */
    void markDirty() {
        dirty = true;
    }

    /** Puts every draft back as it was: the tour's own edits do not outlive it. */
    void restoreDrafts(SignalPlan[] saved) {
        System.arraycopy(saved, 0, drafts, 0, drafts.length);
        changed(null);
    }

    SignalPlan[] draftsCopy() {
        return drafts.clone();
    }

    /** Glides the map to an intersection at about {@code span} world units across. */
    void showAt(int i, double span) {
        camera.glideToSpan(geometry.drawX(i), 0, span);
        dirty = true;
    }

    static double homeSpan() {
        return HOME_SPAN;
    }

    /**
     * Where a node is on screen, in scene coordinates, cut to the part the inspector's scroll
     * pane shows when the node sits inside it. Null when none of it is showing.
     */
    javafx.geometry.Bounds visibleBounds(Node n) {
        if (n == null || n.getScene() == null || !n.isVisible()) {
            return null;
        }
        javafx.geometry.Bounds b = n.localToScene(n.getBoundsInLocal());
        for (Node p = n.getParent(); p != null; p = p.getParent()) {
            if (p == scroll) {
                Node vp = scroll.lookup(".viewport");
                javafx.geometry.Bounds v = (vp != null ? vp : scroll).localToScene(
                        (vp != null ? vp : scroll).getBoundsInLocal());
                double x0 = Math.max(b.getMinX(), v.getMinX());
                double y0 = Math.max(b.getMinY(), v.getMinY());
                double x1 = Math.min(b.getMaxX(), v.getMaxX());
                double y1 = Math.min(b.getMaxY(), v.getMaxY());
                if (x1 - x0 < 2 || y1 - y0 < 2) {
                    return null;
                }
                return new javafx.geometry.BoundingBox(x0, y0, x1 - x0, y1 - y0);
            }
        }
        return b;
    }

    /** Scrolls the inspector so a node inside it is in view, nearest edge first. */
    void reveal(Node n) {
        scroll.layout();
        Node content = scroll.getContent();
        if (n == null || content == null) {
            return;
        }
        javafx.geometry.Bounds inContent = content.sceneToLocal(n.localToScene(n.getBoundsInLocal()));
        double contentH = content.getBoundsInLocal().getHeight();
        double viewH = scroll.getViewportBounds().getHeight();
        if (inContent == null || contentH <= viewH) {
            scroll.setVvalue(0);
            return;
        }
        double top = (contentH - viewH) * scroll.getVvalue();
        double y;
        if (inContent.getMinY() < top) {
            y = inContent.getMinY() - 6;
        } else if (inContent.getMaxY() > top + viewH) {
            y = Math.min(inContent.getMinY() - 6, inContent.getMaxY() + 6 - viewH);
        } else {
            return;
        }
        scroll.setVvalue(Math.max(0, Math.min(1, y / (contentH - viewH))));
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
        fastButton.setId("fast-forward");
        fastButton.setOnAction(e -> fastForward());
        fastTip.setShowDelay(javafx.util.Duration.millis(250));
        fastTip.setShowDuration(javafx.util.Duration.INDEFINITE);
        fastTip.setWrapText(true);
        fastTip.setMaxWidth(320);
        fastTip.setOnShowing(e -> refreshFastTip());
        fastButton.setTooltip(fastTip);
        speeds.getChildren().add(fastButton);
        speeds.setId("speeds");
        themeButton.setId("theme");
        themeButton.setOnAction(e -> app.toggleTheme());
        hudPane.setId("hud");
        helpButton.setId("help");
        helpButton.setOnAction(e -> startTour());
        boolean help = Tour.offeredFor(level);
        helpButton.setVisible(help);
        Pane bar = new Pane(speeds, hudPane, themeButton, helpButton) {
            @Override
            protected void layoutChildren() {
                double w = getWidth();
                double pad = 5;
                double sw = speeds.prefWidth(-1);
                double hw = help ? Math.max(44, helpButton.prefWidth(-1)) : 0;
                double tw = themeButton.prefWidth(-1);
                speeds.resizeRelocate(pad, pad, sw, 44);
                themeButton.resizeRelocate(w - pad - tw, pad, tw, 44);
                helpButton.resizeRelocate(w - pad - tw - 4 - hw, pad, hw, 44);
                tw += help ? hw + 4 : 0;
                if (w >= 720) {
                    hudPane.resizeRelocate(pad + sw + 8, pad, Math.max(1, w - sw - tw - 2 * pad - 16), Hud.HEIGHT);
                } else {
                    hudPane.resizeRelocate(pad, pad + 50, Math.max(1, w - 2 * pad), Hud.HEIGHT);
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
            editorDrag = !keyMapDrag && editing() && e.getButton() != MouseButton.SECONDARY
                    && editor.press(e.getX(), e.getY());
        });
        mapPane.setOnMouseDragged(e -> {
            if (keyMapDrag) {
                jumpTo(e.getX(), e.getY(), false);
                return;
            }
            if (editorDrag) {
                editor.drag(e.getX(), e.getY());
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
            if (editorDrag) {
                editorDrag = false;
                editor.release(e.getX(), e.getY());
                return;
            }
            if (!dragging && e.getButton() != MouseButton.SECONDARY) {
                tapMap(e.getX(), e.getY());
            }
            dragging = false;
        });
        // In the road editor the stretch of road under the mouse lights up: a click there adds a lane to it.
        mapPane.setOnMouseMoved(e -> {
            if (editor != null && tab == Tab.DESIGN && editor.hover(e.getX(), e.getY())) {
                dirty = true;
            }
        });
        mapPane.setOnMouseExited(e -> {
            if (editor != null && editor.hoverOff()) {
                dirty = true;
            }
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
        zoom.setId("zoom");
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
        header.setId("inspector-head");
        header.setAlignment(Pos.CENTER_LEFT);

        HBox tabs = new HBox(4);
        tabs.setId("tabs");
        for (Tab t : Tab.values()) {
            if (t == Tab.DESIGN && editor == null) {
                continue;
            }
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
        if (editor != null) {
            tabContent.put(Tab.DESIGN, editor.panel());
        }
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
        fieldLabel.setId("field");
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
        district.setId("district-card");
        for (MeasureType type : MeasureType.values()) {
            if (type == MeasureType.SIGNAL_RETIMING || type == MeasureType.REBUILD
                    || !level.offeredMeasures().contains(type)) {
                continue;                           // retiming has the TIMING tab, a rebuild the DESIGN tab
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
            setPendingOrder(null);
            changed("");
        });
        HBox buttons = new HBox(6, confirm, cancel);
        confirmBox.getChildren().addAll(confirmText, buttons);
        confirmBox.getStyleClass().add("jt-warning");
        if (editor != null) {
            Button open = new Button("REBUILD THIS INTERSECTION: OPEN THE ROAD EDITOR");
            open.setId("open-editor");
            open.setMaxWidth(Double.MAX_VALUE);
            open.setWrapText(true);
            open.setOnAction(e -> showTab(Tab.DESIGN));
            Label how = new Label("Lanes, turn lanes, slip lanes, signal heads and stages are drawn up on the "
                    + "DESIGN tab and priced item by item. A rebuild takes a day.");
            how.setWrapText(true);
            how.getStyleClass().add("jt-caption");
            box.getChildren().addAll(open, how);
        }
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
        logGrid.setId("log");
        VBox box = new VBox(logGrid);
        box.setPadding(new Insets(6));
        return box;
    }

    // ------------------------------------------------------------------ frame loop

    @Override
    public void update(double dtSeconds, long flip, boolean flipAdvanced) {
        boolean mapMoved = camera.step(dtSeconds);
        tour.update(dtSeconds, flip);
        if (fastForward != null) {
            advance(fastForward.advance(dtSeconds));
            if (fastForward.finished()) {
                // Landed: carry on at 1x from here.
                fastForward = null;
                setSpeed(PlaySpeed.X1);
            }
        } else {
            advance(simClock.advance(dtSeconds, speed.multiplier()));
        }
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
        } else if (mapMoved || speed != PlaySpeed.PAUSED) {
            // Cars and the camera move smoothly at the display's own rate; the panel, the HUD
            // and the hand-drawn wobble keep to the flipbook rate.
            drawMap();
        }
    }

    /** Runs simulation ticks now. The frame loop calls this; so does the scripted smoke run. */
    void advance(long ticks) {
        for (long i = 0; i < ticks && !session.finished(); i++) {
            session.tick();
            vehicles.update();
        }
        com.micharski.jerseytraffic.sim.Scene scene = session.sim().scene();
        if (!sceneShown && scene != null && scene.live()) {
            // The demonstration crash is a few seconds off: bring the map in close to watch it.
            sceneShown = true;
            camera.glideTo(geometry.drawX(scene.intersection()), 0, SCENE_SPAN);
            dirty = true;
        }
    }

    private void draw() {
        dirty = false;
        long boil = flipFrame / 3;
        drawMap();
        Hud.draw(hudPane.gc(), hudPane.canvas().getWidth(), hudPane.canvas().getHeight(), theme, session, boil);
        if (tab == Tab.TIMING) {
            SignalPlan[] shown = new SignalPlan[drafts.length];
            com.micharski.jerseytraffic.sim.IntersectionDesign[] stages =
                    new com.micharski.jerseytraffic.sim.IntersectionDesign[drafts.length];
            for (int i = 0; i < shown.length; i++) {
                shown[i] = session.isRoundabout(i) ? null : drafts[i];
                stages[i] = shown[i] == null ? null : session.sim().design(i);
            }
            TimeSpaceDiagram.draw(diagramPane.gc(), diagramPane.canvas().getWidth(),
                    diagramPane.canvas().getHeight(), theme, level.corridor(), cfg, shown, stages, selected, boil);
        }
    }

    private void drawMap() {
        frame.proposal = proposal;
        frame.geometry = proposal != null ? proposalGeometry : geometry;
        frame.banner = proposal != null ? proposalBanner : null;
        frame.overlay = editor != null && tab == Tab.DESIGN ? editor::drawOverlay : null;
        frame.overlayWithSelection = editor != null && !editor.open();
        frame.selected = selected;
        frame.flipFrame = flipFrame;
        frame.animSeconds = flipFrame / (double) JerseyTrafficApp.FLIPBOOK_FPS;
        frame.vehicleAlpha = fastForward != null ? fastForward.fraction() : simClock.fraction();
        renderer.draw(mapPane.gc(), mapPane.canvas().getWidth(), mapPane.canvas().getHeight(), frame);
        mapDraws++;
    }

    /** Map repaints since the screen opened, for the smoke test's frame-rate check. */
    long mapDraws() {
        return mapDraws;
    }

    // ------------------------------------------------------------------ actions

    GameSession session() {
        return session;
    }

    VehicleVisualizer vehicles() {
        return vehicles;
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

    /** World x of an intersection's centre on the drawing. */
    double nodeX(int i) {
        return geometry.drawX(i);
    }

    /** Canvas position of an intersection's centre, for scripted taps. */
    double[] screenPositionOf(int i) {
        return new double[] {camera.sx(geometry.drawX(i)), camera.sy(0)};
    }

    PlaySpeed speed() {
        return speed;
    }

    void setSpeed(PlaySpeed s) {
        // Any speed button (or the tour pausing) stops a fast forward where it is.
        fastForward = null;
        speed = s;
        for (Map.Entry<PlaySpeed, Button> e : speedButtons.entrySet()) {
            setClass(e.getValue(), "jt-on", e.getKey() == s);
        }
        setClass(fastButton, "jt-on", false);
    }

    /** Simulation ticks one press of the fast-forward button would cover now. */
    long fastForwardTicks() {
        long day = Math.round(cfg.ticksPerDay() * FastForward.CLOCK_HOURS / 24.0);
        return Math.max(0, Math.min(day, session.durationTicks() - session.sessionTick()));
    }

    /** True when a fast forward now would run to the close of the contract, not a full day. */
    boolean fastForwardEndsContract() {
        long day = Math.round(cfg.ticksPerDay() * FastForward.CLOCK_HOURS / 24.0);
        return session.durationTicks() - session.sessionTick() <= day;
    }

    boolean fastForwarding() {
        return fastForward != null;
    }

    /**
     * Runs 24 clock hours (or to the close of the contract, if that is sooner) in five real
     * seconds: up from the present speed, smoothly, and back down to 1x as it lands.
     */
    void fastForward() {
        if (fastForward != null || session.finished() || tour.active()) {
            return;
        }
        double rate = speed.multiplier() * PlaySpeed.TICKS_PER_SECOND_AT_1X;
        boolean toEnd = fastForwardEndsContract();
        fastForward = new FastForward(fastForwardTicks(), rate, PlaySpeed.TICKS_PER_SECOND_AT_1X,
                FastForward.SECONDS);
        speed = PlaySpeed.X1;
        for (Button b : speedButtons.values()) {
            setClass(b, "jt-on", false);
        }
        setClass(fastButton, "jt-on", true);
        changed(toEnd ? "Fast forward to the close of the contract, " + session.closingLabel() + "."
                : "Fast forward 24 hours, then back to 1x.");
    }

    /** The hover text: plain help, or a warning when the press would close the contract. */
    private void refreshFastTip() {
        boolean toEnd = fastForwardEndsContract();
        String text;
        if (toEnd) {
            long hours = Math.round(fastForwardTicks() / (double) cfg.secondsPerClockHour());
            text = "WARNING: THE CONTRACT CLOSES IN " + (hours < 1 ? "UNDER AN HOUR" : hours + " h")
                    + " (" + session.closingLabel() + "). FAST FORWARD WILL RUN RIGHT TO THE END OF THE "
                    + "CONTRACT AND CLOSE IT: THE 5 SECONDS LAND ON " + session.closingLabel()
                    + ", NOT 24 HOURS AHEAD.";
        } else {
            text = "FAST FORWARD 24 HOURS IN 5 SECONDS, THEN BACK TO 1x. KEY: F.";
        }
        fastTip.setText(text);
        fastTip.setStyle("-fx-background-color: " + css(theme.color("paper")) + ";"
                + " -fx-text-fill: " + css(theme.color(toEnd ? "red" : "ink")) + ";"
                + " -fx-border-color: " + css(theme.color(toEnd ? "red" : "ink")) + ";"
                + " -fx-border-width: 1.5; -fx-background-radius: 0; -fx-padding: 6 8 6 8;"
                + " -fx-font-family: \"" + theme.fontFamily() + "\"; -fx-font-size: 12px;");
        setClass(fastButton, "jt-risky", toEnd);
    }

    /** The hover text now, for scripted checks. */
    String fastForwardTip() {
        refreshFastTip();
        return fastTip.getText();
    }

    private static String css(javafx.scene.paint.Color c) {
        return String.format("#%02x%02x%02x", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255),
                Math.round(c.getBlue() * 255));
    }

    void togglePause() {
        setSpeed(speed == PlaySpeed.PAUSED ? PlaySpeed.X1 : PlaySpeed.PAUSED);
    }

    void select(int i) {
        selected = i;
        setPendingOrder(null);
        changed("");
    }

    // ------------------------------------------------------------------ road editor

    /** True while the DESIGN tab is open on an intersection that can be drawn up: the map shows its draft. */
    boolean editing() {
        return editor != null && tab == Tab.DESIGN && proposal != null;
    }

    DesignEditor editor() {
        return editor;
    }

    /** Width of the map canvas, pixels. */
    double mapWidth() {
        return mapPane.canvas().getWidth();
    }

    /** The geometry of whatever road the map is showing: the proposal's while one is up. */
    MapGeometry drawnGeometry() {
        return proposal != null ? proposalGeometry : geometry;
    }

    /** The road the map is showing: a proposal, or the one in the field. */
    FlowSimulation drawnRoad() {
        return proposal != null ? proposal : session.sim();
    }

    /** Puts the editor's draft for the selected intersection on the map (or the live road, where there is nothing to draw up). */
    void editorRoadChanged() {
        if (editor == null || tab != Tab.DESIGN) {
            return;
        }
        int waiting = editor.draftCount();
        if (!editor.open() && waiting == 0) {
            showProposal(null, null);       // a work zone, and nothing drawn up elsewhere: the road in the field
            return;
        }
        // Every draft at once: a lane added between two intersections may belong to either of them.
        String name = level.corridor().intersections().get(selected).name();
        int drafts = waiting;
        String banner = drafts == 0 ? "ROAD EDITOR: " + name + ", AS BUILT"
                : drafts == 1 && editor.changed(selected) ? "DRAFT FOR " + name + " (NOT BUILT)"
                : "DRAFTS AT " + drafts + (drafts == 1 ? " INTERSECTION" : " INTERSECTIONS") + " (NOT BUILT)";
        showProposal(session.previewOf(editor.drafts()), banner);
    }

    /** The editor's draft or tool changed: redraw, with a line for the status bar (null leaves it). */
    void editorChanged(String message) {
        editorRoadChanged();
        if (message != null) {
            status.setText(message);
        }
        dirty = true;
    }

    /** A rebuild was ordered (or refused) from the editor. With a work zone going up, the clock starts again to watch it. */
    void editorOrdered(GameCommand.Result result, boolean construction) {
        if (construction) {
            resumeAfterEditing();
        }
        changed(result.message());
    }

    private void resumeAfterEditing() {
        if (speedBeforeEditing != null && speed == PlaySpeed.PAUSED && fastForward == null) {
            setSpeed(speedBeforeEditing);
        }
        speedBeforeEditing = null;
    }

    /**
     * Draws a proposed road on the map in place of the live one, under a banner, until it is
     * taken down again with null. The simulation carries on underneath.
     */
    private void showProposal(FlowSimulation road, String banner) {
        proposal = road;
        proposalBanner = banner;
        if (road == null) {
            proposalGeometry = null;
        } else {
            proposalGeometry = new MapGeometry(level.corridor());
            proposalGeometry.syncSkew(road);
        }
        dirty = true;
    }

    /** True while the map shows a proposal (a measure's preview) rather than the road in the field. */
    boolean previewing() {
        return proposal != null;
    }

    /** The measure waiting for CONFIRM ORDER, or null. */
    MeasureType pendingOrder() {
        return pendingOrder;
    }

    /**
     * Opens (or, with null, closes) the confirmation for a measure at the selected intersection.
     * While it is open the map shows the road as the measure would leave it.
     */
    private void setPendingOrder(MeasureType type) {
        pendingOrder = type;
        if (type == null) {
            if (proposal != null) {
                showProposal(null, null);
            }
            return;
        }
        FlowSimulation road = session.previewOf(type, selected);
        if (road == null) {
            showProposal(null, null);
            return;
        }
        showProposal(road, "PREVIEW: " + type.label() + " AT "
                + level.corridor().intersections().get(selected).name() + " (NOT BUILT)");
        // Close enough to see what changes; a view already closer keeps its zoom.
        camera.glideTo(proposalGeometry.drawX(selected), 0, type == MeasureType.REALIGNMENT ? HOME_SPAN : PREVIEW_SPAN);
    }

    /** Selects an intersection and glides the map to it. */
    void selectAndShow(int i) {
        select(i);
        camera.glideTo(geometry.drawX(i), 0);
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

    int worstIntersection() {
        int worst = 0;
        for (int i = 1; i < drafts.length; i++) {
            if (session.liveDelay(i) > session.liveDelay(worst)) {
                worst = i;
            }
        }
        return worst;
    }

    private void tapMap(double x, double y) {
        if (editor != null && tab == Tab.DESIGN && editor.tap(x, y)) {
            return;
        }
        int hit = geometry.hitTest(camera.wx(x), camera.wy(y), 26 / camera.zoom());
        if (hit >= 0) {
            select(hit);
        }
    }

    private void zoomBy(double factor) {
        camera.zoomAt(mapPane.canvas().getWidth() / 2, mapPane.canvas().getHeight() / 2, factor);
        dirty = true;
    }

    void showTab(Tab t) {
        if (t == Tab.DESIGN && editor == null) {
            return;
        }
        if (t != Tab.MEASURES) {
            setPendingOrder(null);          // its confirmation is on the MEASURES tab
        }
        boolean opening = t == Tab.DESIGN && tab != Tab.DESIGN;
        boolean closing = t != Tab.DESIGN && tab == Tab.DESIGN;
        tab = t;
        if (opening) {
            // Drawing takes time: the clock stops, and the map closes in on the intersection.
            if (speed != PlaySpeed.PAUSED || fastForward != null) {
                speedBeforeEditing = speed;
                setSpeed(PlaySpeed.PAUSED);
            }
            camera.glideTo(geometry.drawX(selected), 0, EDIT_SPAN);
        } else if (closing) {
            showProposal(null, null);
            resumeAfterEditing();
        }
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

    /**
     * One press of a stepper: a value on the stepper's grid moves a whole step; one that is off
     * it (a signal somebody timed to an odd second) moves onto the nearest grid line that way,
     * so any value on the grid can always be reached.
     */
    static int stepOnGrid(int value, int delta) {
        int step = Math.abs(delta);
        if (step == 0 || Math.floorMod(value, step) == 0) {
            return value + delta;
        }
        return delta > 0 ? Math.floorDiv(value, step) * step + step : Math.floorDiv(value, step) * step;
    }

    private void editCycle(int delta) {
        SignalPlan d = drafts[selected];
        int cycle = Math.max(cfg.minCycleSeconds(), Math.min(cfg.maxCycleSeconds(), stepOnGrid(d.cycleSeconds(), delta)));
        drafts[selected] = d.withCycle(cycle).clamped(cfg);
        changed("");
    }

    private void editSplit(double delta) {
        SignalPlan d = drafts[selected];
        double split = stepOnGrid((int) Math.round(d.mainSplit() * 100.0), (int) Math.round(delta * 100.0)) / 100.0;
        split = Math.max(cfg.minSplit(), Math.min(cfg.maxSplit(), split));
        drafts[selected] = d.withSplit(split).clamped(cfg);
        changed("");
    }

    private void editOffset(int delta) {
        SignalPlan d = drafts[selected];
        drafts[selected] = d.withOffset(Math.floorMod(stepOnGrid(d.offsetSeconds(), delta), d.cycleSeconds()))
                .clamped(cfg);
        changed("");
    }

    boolean draftDiffers(int i) {
        return !session.isRoundabout(i) && !drafts[i].equals(session.sim().plan(i));
    }

    /** True (and says why) while the tour is up: it shows the buttons but spends nothing. */
    private boolean touring() {
        if (tour.active()) {
            changed("The tour only shows this. Finish the tour to issue work orders or order construction.");
            return true;
        }
        return false;
    }

    private void issueSelected() {
        if (touring()) {
            return;
        }
        GameCommand.Result r = session.apply(new GameCommand.Retime(selected, drafts[selected]));
        changed(r.message());
    }

    private void issueAllChanged() {
        if (touring()) {
            return;
        }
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
        setPendingOrder(type);
        changed("");
        // Bring the confirmation into view once it has been laid out.
        javafx.application.Platform.runLater(() -> {
            scroll.layout();
            scroll.setVvalue(1.0);
        });
    }

    private void confirmOrder() {
        if (pendingOrder == null || touring()) {
            return;
        }
        GameCommand.Result r = session.apply(new GameCommand.Build(pendingOrder, selected));
        setPendingOrder(null);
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
        refreshFastTip();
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
        } else if (tab == Tab.DESIGN) {
            editor.refresh();
        } else if (tab == Tab.MEASURES) {
            Demographics demo = district.demographics();
            districtLabel.setText(district.name() + "\n" + district.note()
                    + String.format("%nMEDIAN INCOME    $%,d%nHOMEOWNERSHIP    %s%nCAR OWNERSHIP    %s",
                    Math.round(demo.medianIncome()), pct(demo.homeownership()), pct(demo.carOwnership()))
                    + (work != null ? String.format("%nWORK ZONE: %s, %d h LEFT", work.label(),
                    Math.round(session.constructionHoursLeft(selected))) : "")
                    + safetyNote());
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
                confirmText.setText(orderSummary(session.option(pendingOrder, selected)) + "\n"
                        + (proposal != null ? "THE MAP SHOWS THE ROAD AS IT WOULD BE BUILT."
                        : "NO CHANGE TO THE ROAD LAYOUT: NOTHING NEW TO DRAW."));
            }
        } else if (session.revisions().size() != loggedRevisions) {
            rebuildLog();
        }
    }

    /** Crash figures for the selected intersection, where the level models crashes. */
    private String safetyNote() {
        if (!level.safetyModel()) {
            return "";
        }
        double skew = session.sim().skewDeg(selected);
        long crashes = session.crashes().stream().filter(c -> c.intersection() == selected).count();
        StringBuilder sb = new StringBuilder(String.format("%n%nPREDICTED CRASHES  %.1f A YEAR (WAS %.1f)",
                session.predictedCrashes(selected), session.startCrashes(selected)));
        if (level.crashSite() == selected) {
            sb.append(String.format("%nRENEWAL NEEDS      %.1f OR FEWER", level.maxCrashesPerYear()));
        }
        sb.append(skew > 0 ? String.format("%nCROSSING ANGLE     %.0f DEG (%.0f OFF SQUARE)", 90 - skew, skew)
                : "\nCROSSING ANGLE     SQUARE");
        sb.append(String.format("%nCRASHES THIS WEEK  %d", crashes));
        return sb.toString();
    }

    private String orderSummary(MeasureOption opt) {
        RiskRules.Rule rule = session.config().risk().rule(opt.type());
        RiskRules.Assessment a = opt.assessment();
        StringBuilder sb = new StringBuilder();
        sb.append(opt.type().label()).append(" AT ")
                .append(level.corridor().intersections().get(opt.intersection()).name()).append("\n");
        sb.append(blurb(opt.type())).append("\n");
        if (level.safetyModel()) {
            double cmf = opt.type() == MeasureType.ROUNDABOUT ? session.config().safety().cmfRoundabout()
                    : session.config().safety().cmf(opt.type());
            double skewCmf = com.micharski.jerseytraffic.game.Safety.skewFactor(session.config().safety(),
                    session.sim().skewDeg(opt.intersection()));
            if (opt.type() == MeasureType.ROUNDABOUT || opt.type() == MeasureType.REALIGNMENT) {
                cmf /= skewCmf;
            }
            if (cmf < 1) {
                sb.append(String.format("PREDICTED CRASHES HERE %.1f -> %.1f A YEAR.%n",
                        session.predictedCrashes(opt.intersection()),
                        session.predictedCrashes(opt.intersection()) * cmf));
            }
        }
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

    private String blurb(MeasureType type) {
        switch (type) {
            case ROUNDABOUT:
                return "Replaces the signal. Nothing to time; entries yield, so capacity falls as "
                        + "circulating traffic rises.";
            case ROAD_WIDENING:
                return "Third lane each way on the " + level.corridor().routeName()
                        + " approaches. New capacity draws new traffic.";
            case PHOTO_ENFORCEMENT:
                return "Red-light cameras. Fines offset spending; every ticket costs goodwill.";
            case BIKE_LANE:
                return "Striped bike lanes on the cross street.";
            case REALIGNMENT:
                return "Rebuilds the cross street on a new curve so it meets the route square. "
                        + "Shorter crossing, clear sight lines; land from the corner lots.";
            case SAFETY_UPGRADE:
                return "Retroreflective signal backplates, yellow and all-red times set for the long "
                        + "crossing, high-visibility crosswalks and skew warning signs.";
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
                if (r.bad()) {
                    l.getStyleClass().add("jt-red");
                }
                logGrid.add(l, c, row);
            }
            row++;
        }
    }
}

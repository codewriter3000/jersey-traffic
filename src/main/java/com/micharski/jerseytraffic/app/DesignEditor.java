package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.DesignEdits;
import com.micharski.jerseytraffic.game.DesignPricing;
import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.RightHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.StageTiming;
import com.micharski.jerseytraffic.sim.Turn;
import com.micharski.jerseytraffic.viz.MapGeometry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.TextAlignment;

/**
 * The road editor (Contract 3 on): the DESIGN tab and its handles on the map.
 *
 * <p>It keeps a draft design for each intersection. The draft is drawn on the map in place of
 * the road in the field, and three tools change it:
 *
 * <ul>
 *   <li>LANES: tap the road anywhere between two intersections to add a lane on that side of
 *       it, whichever intersection is selected; every stretch carries a {@code -} and a
 *       {@code +} at its middle, and the selected intersection a {@code -} on each lane at its
 *       stop line. Drag the round grips along the road to pull a turn lane out of the stop
 *       line, lengthen or shorten it, or push it back to the stop line to remove it;</li>
 *   <li>SLIP LANES: tap a corner to add or remove the slip lane round it;</li>
 *   <li>SIGNALS: choose the head over each turn and build the stages the signal steps through,
 *       movement by movement.</li>
 * </ul>
 *
 * <p>Every change can also be made from the panel, with buttons large enough for a phone.
 * Nothing reaches the field until CONFIRM, which orders the rebuild
 * ({@link GameCommand.Redesign}): a day's work zone if pavement or signal heads change, at once
 * if only the stages do.
 *
 * <p>A lane belongs to the intersection it runs up to, so a tap on a stretch of road changes
 * the draft of the intersection at its downstream end and selects it. The map draws every
 * draft at once, and CONFIRM ALL DRAFTS orders them together.
 */
final class DesignEditor {

    enum Tool {
        LANES("LANES"), SLIP("SLIP LANES"), SIGNALS("SIGNALS");

        final String label;

        Tool(String label) {
            this.label = label;
        }
    }

    private enum Kind { REMOVE_LANE, SEGMENT_REMOVE, SEGMENT_ADD, LEFT_GRIP, RIGHT_GRIP, SLIP, HEAD }

    /**
     * Something on the map the player can tap or drag: what it stands for, the intersection and
     * approach it changes, where it is in the world, and how far from there it is drawn, in pixels.
     */
    private record Handle(Kind kind, int node, Direction d, double wx, double wy, double dxPx, double dyPx) {
    }

    /** Half the gap between the - and + at the middle of a stretch of road, pixels: the lane count goes between. */
    private static final double SEGMENT_PAIR_PX = 19;

    private static final double M = MapGeometry.WORLD_PER_METER;

    private final PlayScreen play;
    private final Theme theme;
    private final GameSession session;
    private final Level level;
    /** The draft for each intersection; null where the player has changed nothing. */
    private final IntersectionDesign[] drafts;
    private Tool tool = Tool.LANES;
    /** The stage whose movements are drawn on the map while the SIGNALS tool is out. */
    private int focusStage;
    private Handle grabbed;
    private boolean dragged;
    /** The stretch of road under the mouse and what a click there would do to it (SEGMENT_ADD or SEGMENT_REMOVE), or null. */
    private Handle hover;
    /** What the panel was last laid out for; when it changes the road on the map is redrawn too. */
    private String shownKey = "";

    private final VBox panel = new VBox(6);
    private final Label intro = new Label();
    private final Map<Tool, Button> toolButtons = new EnumMap<>(Tool.class);
    private final Map<Tool, VBox> sections = new EnumMap<>(Tool.class);
    private final HBox tools = new HBox(4);
    private final Map<Direction, Label> approachTitles = new EnumMap<>(Direction.class);
    private final Map<Direction, Stepper> laneSteppers = new EnumMap<>(Direction.class);
    private final Map<Direction, Stepper> leftSteppers = new EnumMap<>(Direction.class);
    private final Map<Direction, Stepper> rightSteppers = new EnumMap<>(Direction.class);
    private final Map<Direction, Button> slipButtons = new EnumMap<>(Direction.class);
    private final Map<Direction, Button> leftHeadButtons = new EnumMap<>(Direction.class);
    private final Map<Direction, Button> rightHeadButtons = new EnumMap<>(Direction.class);
    private final Label headNote = new Label();
    private final VBox stageBox = new VBox(6);
    private final Button addStage = new Button("ADD A STAGE");
    private final Button leftPhaseMain = new Button("ADD LEFT-TURN PHASE: STATE ROUTE");
    private final Button leftPhaseCross = new Button("ADD LEFT-TURN PHASE: CROSS STREET");
    private final Button twoStages = new Button("BACK TO TWO STAGES");
    private final Label quoteText = new Label();
    private final Label problemText = new Label();
    private final Label workZone = new Label();
    private final Button confirm = new Button();
    private final Button confirmAll = new Button();
    private final Button discard = new Button("DISCARD DRAFT");

    DesignEditor(PlayScreen play, Theme theme, GameSession session) {
        this.play = play;
        this.theme = theme;
        this.session = session;
        this.level = session.level();
        this.drafts = new IntersectionDesign[level.intersectionCount()];
        build();
    }

    Node panel() {
        return panel;
    }

    Tool tool() {
        return tool;
    }

    // ------------------------------------------------------------------ the draft

    private int at() {
        return play.selected();
    }

    private IntersectionDesign field(int i) {
        return session.sim().design(i);
    }

    /** The design being drawn up for an intersection: the player's draft, or the road in the field. */
    IntersectionDesign draft(int i) {
        return drafts[i] != null ? drafts[i] : field(i);
    }

    /** True if the draft for an intersection differs from the road in the field. */
    boolean changed(int i) {
        return drafts[i] != null;
    }

    /** True if the selected intersection can be drawn up now: a signal, with no work zone on it. */
    boolean open() {
        return open(at());
    }

    private boolean open(int i) {
        return field(i) != null && session.underConstruction(i) == null && !session.isRoundabout(i);
    }

    private double length(Direction d) {
        return level.corridor().approachLengthsM(at())[d.ordinal()];
    }

    private void edit(IntersectionDesign next, String note) {
        edit(at(), next, note);
    }

    /** Makes a design the draft for an intersection (or drops the draft, if it is the road in the field). */
    private void edit(int i, IntersectionDesign next, String note) {
        if (!open(i)) {
            return;
        }
        IntersectionDesign now = draft(i);
        if (next == null || next.equals(now)) {
            if (note != null) {
                play.editorChanged(note);
            }
            return;
        }
        drafts[i] = next.normalized().equals(field(i).normalized()) ? null : next.normalized();
        focusStage = Math.max(0, Math.min(focusStage, draft(at()).stages().size() - 1));
        sync();
        play.editorChanged(note != null ? note : "");
    }

    void setTool(Tool t) {
        tool = t;
        sync();
        play.editorChanged(null);
    }

    void setLanes(Direction d, int lanes) {
        setLanes(at(), d, lanes, null);
    }

    private void setLanes(int i, Direction d, int lanes, String note) {
        int now = draft(i).approach(d).lanes();
        if (lanes < 1) {
            edit(i, null, "A road needs a lane.");
        } else if (lanes > IntersectionDesign.MAX_LANES) {
            edit(i, null, "At most " + IntersectionDesign.MAX_LANES + " through lanes.");
        } else if (lanes != now) {
            edit(i, DesignEdits.lanes(draft(i), d, lanes), note);
        }
    }

    private String name(int i) {
        return level.corridor().intersections().get(i).name();
    }

    /** "FERRY RD TO MILL LANE": the stretch of road an approach to an intersection runs along. */
    private String stretch(int i, Direction d) {
        int from = d == Direction.EB ? i - 1 : i + 1;
        return (from < 0 || from >= drafts.length ? "THE EDGE OF THE MAP" : name(from)) + " TO " + name(i);
    }

    /**
     * Adds a lane to (or takes one from) the stretch of road that runs up to an intersection
     * from one side. The lane is part of that intersection's design, so it becomes the selected
     * one: its draft and price are then in the panel.
     */
    private void changeStretch(int i, Direction d, int by) {
        if (!open(i)) {
            play.editorChanged(name(i) + (session.underConstruction(i) != null
                    ? " is in a work zone: the road up to it can be redrawn once it opens."
                    : " cannot be redrawn."));
            return;
        }
        if (i != at()) {
            play.select(i);
        }
        int lanes = draft(i).approach(d).lanes() + by;
        setLanes(i, d, lanes, full(d) + ", " + stretch(i, d) + ": " + lanes + (lanes == 1 ? " LANE" : " LANES")
                + ". In the draft for " + name(i) + ".");
    }

    /** The draft for every intersection the player has changed; null entries where nothing is changed. */
    IntersectionDesign[] drafts() {
        return drafts.clone();
    }

    /** How many intersections have a draft waiting to be ordered. */
    int draftCount() {
        int n = 0;
        for (IntersectionDesign d : drafts) {
            n += d != null ? 1 : 0;
        }
        return n;
    }

    void setLeftBay(Direction d, int metres) {
        edit(DesignEdits.leftBay(draft(at()), d, metres, length(d)), null);
    }

    void setRightBay(Direction d, int metres) {
        edit(DesignEdits.rightBay(draft(at()), d, metres, length(d)), null);
    }

    void setSlip(Direction d, boolean on) {
        edit(DesignEdits.slip(draft(at()), d, on), null);
    }

    private void stepBay(Direction d, boolean left, int step) {
        ApproachDesign a = draft(at()).approach(d);
        int now = left ? a.leftBayM() : a.rightBayM();
        int next;
        if (now == 0) {
            next = step > 0 ? DesignEdits.DEFAULT_BAY_M : 0;
        } else if (now + step < IntersectionDesign.MIN_BAY_M) {
            next = 0;
        } else {
            next = now + step;
        }
        if (left) {
            setLeftBay(d, next);
        } else {
            setRightBay(d, next);
        }
    }

    private void cycleLeftHead(Direction d) {
        LeftHead[] all = LeftHead.values();
        LeftHead next = all[(draft(at()).approach(d).leftHead().ordinal() + 1) % all.length];
        IntersectionDesign out = DesignEdits.leftHead(draft(at()), d, next, length(d));
        headNote.setText(d + " LEFT: " + next.label() + ". " + next.note() + ".");
        edit(out, out.approach(d).leftHead() == next ? null : "No room for a left-turn bay here.");
    }

    private void cycleRightHead(Direction d) {
        ApproachDesign a = draft(at()).approach(d);
        RightHead next = a.rightHead() == RightHead.SHARED ? RightHead.ARROW : RightHead.SHARED;
        if (next == RightHead.ARROW && a.slip()) {
            edit(null, "A slip lane runs outside the signal: remove it before hanging a right arrow.");
            return;
        }
        headNote.setText(d + " RIGHT: " + next.label() + ". " + next.note() + ".");
        edit(DesignEdits.rightHead(draft(at()), d, next, length(d)), null);
    }

    private void confirm() {
        int i = at();
        if (!changed(i)) {
            return;
        }
        DesignPricing.Quote q = session.quote(i, drafts[i]);
        GameCommand.Result r = session.apply(new GameCommand.Redesign(i, drafts[i]));
        if (r.accepted()) {
            drafts[i] = null;
        }
        sync();
        play.editorOrdered(r, r.accepted() && q != null && q.construction());
    }

    /** Orders every draft, one rebuild for each intersection that has one. */
    private void confirmAll() {
        int ordered = 0;
        boolean construction = false;
        String refused = null;
        for (int i = 0; i < drafts.length; i++) {
            if (drafts[i] == null) {
                continue;
            }
            DesignPricing.Quote q = session.quote(i, drafts[i]);
            GameCommand.Result r = session.apply(new GameCommand.Redesign(i, drafts[i]));
            if (r.accepted()) {
                drafts[i] = null;
                ordered++;
                construction |= q != null && q.construction();
            } else if (refused == null) {
                refused = name(i) + ": " + r.message();
            }
        }
        sync();
        String message = ordered + (ordered == 1 ? " rebuild ordered." : " rebuilds ordered.")
                + (refused == null ? "" : " NOT ORDERED, " + refused);
        play.editorOrdered(new GameCommand.Result(refused == null, message), construction);
    }

    private void discard() {
        drafts[at()] = null;
        focusStage = 0;
        sync();
        play.editorChanged("Draft discarded: the map shows the road in the field.");
    }

    // ------------------------------------------------------------------ panel

    private static Button wide(String id, Runnable action) {
        Button b = new Button();
        b.setId(id);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setWrapText(true);
        b.getStyleClass().add("jt-wide");
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Label caption(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("jt-caption");
        return l;
    }

    private void build() {
        intro.setWrapText(true);
        intro.getStyleClass().add("jt-caption");
        intro.setId("design-intro");
        tools.setId("design-tools");
        for (Tool t : Tool.values()) {
            Button b = new Button(t.label);
            b.setId("tool-" + t.name());
            b.setMaxWidth(Double.MAX_VALUE);
            b.setOnAction(e -> setTool(t));
            HBox.setHgrow(b, Priority.ALWAYS);
            toolButtons.put(t, b);
            tools.getChildren().add(b);
        }

        VBox lanes = new VBox(6);
        for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
            String id = d.name().toLowerCase();
            Label title = new Label();
            title.getStyleClass().add("jt-heading");
            title.setWrapText(true);
            approachTitles.put(d, title);
            Stepper through = new Stepper(id + "-lanes", "THROUGH LANES",
                    () -> setLanes(d, draft(at()).approach(d).lanes() - 1),
                    () -> setLanes(d, draft(at()).approach(d).lanes() + 1));
            Stepper left = new Stepper(id + "-left", "LEFT-TURN LANE", () -> stepBay(d, true, -DesignEdits.STEP_M),
                    () -> stepBay(d, true, DesignEdits.STEP_M));
            Stepper right = new Stepper(id + "-right", "RIGHT-TURN LANE", () -> stepBay(d, false, -DesignEdits.STEP_M),
                    () -> stepBay(d, false, DesignEdits.STEP_M));
            laneSteppers.put(d, through);
            leftSteppers.put(d, left);
            rightSteppers.put(d, right);
            lanes.getChildren().addAll(title, through, left, right);
        }
        lanes.getChildren().add(caption("ON THE MAP: tap the road anywhere between two intersections to add a "
                + "lane on that side, all the way between them. Each stretch has a - and a + at its middle; a - on "
                + "a lane at the stop line takes that lane out. Drag a round grip along the road to pull a turn "
                + "lane out of the stop line, lengthen it, or push it back to remove it."));
        sections.put(Tool.LANES, lanes);

        VBox slip = new VBox(6);
        for (Direction d : Direction.values()) {
            Button b = wide("slip-" + d.name(), () -> setSlip(d, !draft(at()).approach(d).slip()));
            slipButtons.put(d, b);
            slip.getChildren().add(b);
        }
        slip.getChildren().add(caption("ON THE MAP: tap a corner. A slip lane takes right turns round the corner "
                + "behind an island, outside the signal: they no longer wait at the stop line, and give way where "
                + "they join."));
        sections.put(Tool.SLIP, slip);

        VBox signals = new VBox(6);
        Label heads = new Label("SIGNAL HEADS");
        heads.getStyleClass().add("jt-heading");
        signals.getChildren().add(heads);
        for (Direction d : Direction.values()) {
            Button left = wide("head-left-" + d.name(), () -> cycleLeftHead(d));
            Button right = wide("head-right-" + d.name(), () -> cycleRightHead(d));
            leftHeadButtons.put(d, left);
            rightHeadButtons.put(d, right);
            HBox.setHgrow(left, Priority.ALWAYS);
            HBox.setHgrow(right, Priority.ALWAYS);
            left.setMinWidth(0);
            right.setMinWidth(0);
            left.setPrefWidth(120);
            right.setPrefWidth(120);
            signals.getChildren().add(new HBox(4, left, right));
        }
        headNote.setWrapText(true);
        headNote.getStyleClass().add("jt-caption");
        headNote.setId("head-note");
        Label stages = new Label("STAGES: WHO HAS GREEN TOGETHER");
        stages.getStyleClass().add("jt-heading");
        stageBox.setId("stages");
        addStage.setId("add-stage");
        addStage.setOnAction(e -> {
            IntersectionDesign out = DesignEdits.addStage(draft(at()));
            focusStage = out.stages().size() - 1;
            edit(out, out.stages().size() == draft(at()).stages().size()
                    ? "A signal has at most " + IntersectionDesign.MAX_STAGES + " stages." : null);
        });
        leftPhaseMain.setId("left-phase-main");
        leftPhaseMain.setOnAction(e -> addLeftPhase(true));
        leftPhaseCross.setId("left-phase-cross");
        leftPhaseCross.setOnAction(e -> addLeftPhase(false));
        twoStages.setId("two-stages");
        twoStages.setOnAction(e -> {
            focusStage = 0;
            edit(DesignEdits.twoStages(draft(at())), null);
        });
        for (Button b : new Button[] {addStage, leftPhaseMain, leftPhaseCross, twoStages}) {
            b.setMaxWidth(Double.MAX_VALUE);
            b.setWrapText(true);
        }
        signals.getChildren().addAll(headNote, stages, stageBox, leftPhaseMain, leftPhaseCross, addStage, twoStages,
                caption("L, T, R: left, through, right. A movement drawn faint follows its through traffic: give it "
                        + "a head with an arrow to set it by itself. Stages share the green in proportion to their "
                        + "shares; the cycle and split are set on the TIMING tab. THE MAP shows the stage you pick: "
                        + "green runs free, amber gives way."));
        sections.put(Tool.SIGNALS, signals);

        quoteText.setWrapText(true);
        quoteText.setId("design-quote");
        problemText.setWrapText(true);
        problemText.setId("design-problems");
        problemText.getStyleClass().add("jt-red");
        VBox quote = new VBox(4, quoteText, problemText);
        quote.getStyleClass().addAll("jt-block", "jt-pad");
        quote.setId("design-quote-box");
        workZone.setWrapText(true);
        workZone.setId("design-work-zone");
        confirm.setId("confirm-design");
        confirm.getStyleClass().add("jt-primary");
        confirm.setMaxWidth(Double.MAX_VALUE);
        confirm.setWrapText(true);
        confirm.setOnAction(e -> confirm());
        confirmAll.setId("confirm-all-designs");
        confirmAll.setMaxWidth(Double.MAX_VALUE);
        confirmAll.setWrapText(true);
        confirmAll.setOnAction(e -> confirmAll());
        discard.setId("discard-design");
        discard.setMaxWidth(Double.MAX_VALUE);
        discard.setOnAction(e -> discard());

        panel.getChildren().addAll(intro, workZone, tools);
        for (Tool t : Tool.values()) {
            panel.getChildren().add(sections.get(t));
        }
        panel.getChildren().addAll(quote, confirm, confirmAll, discard);
        panel.setPadding(new Insets(6));
        panel.setId("design");
    }

    private void addLeftPhase(boolean main) {
        IntersectionDesign now = draft(at());
        IntersectionDesign out = DesignEdits.addLeftPhase(now, main, level.corridor().approachLengthsM(at()));
        focusStage = 0;
        edit(out, out.equals(now) ? (now.stages().size() >= IntersectionDesign.MAX_STAGES
                ? "A signal has at most " + IntersectionDesign.MAX_STAGES + " stages."
                : "That left-turn phase is there already.") : "Left-turn phase added: a green arrow for both left turns.");
    }

    private static void show(Node n, boolean visible) {
        n.setVisible(visible);
        n.setManaged(visible);
    }

    private static void mark(Node n, String styleClass, boolean on) {
        boolean has = n.getStyleClass().contains(styleClass);
        if (on && !has) {
            n.getStyleClass().add(styleClass);
        } else if (!on && has) {
            n.getStyleClass().remove(styleClass);
        }
    }

    private static String full(Direction d) {
        return switch (d) {
            case EB -> "EASTBOUND";
            case WB -> "WESTBOUND";
            case NB -> "NORTHBOUND";
            case SB -> "SOUTHBOUND";
        };
    }

    private static String turnsTo(Direction d) {
        return switch (MapGeometry.rightTurnExit(d)) {
            case EAST -> "EAST";
            case WEST -> "WEST";
            case NORTH -> "NORTH";
            default -> "SOUTH";
        };
    }

    /**
     * Brings the panel up to date with the game: called every time the inspector is refreshed.
     * When the intersection, its work zone or the road in the field has changed, it lays the
     * panel out again and has the map redrawn.
     */
    void refresh() {
        int i = at();
        StringBuilder all = new StringBuilder().append(i);
        for (int k = 0; k < drafts.length; k++) {
            all.append('|').append(session.underConstruction(k)).append(session.isRoundabout(k))
                    .append(System.identityHashCode(field(k)));
        }
        String key = all.toString();
        if (!key.equals(shownKey)) {
            shownKey = key;
            focusStage = Math.max(0, Math.min(focusStage, field(i) == null ? 0 : draft(i).stages().size() - 1));
            sync();
            play.editorRoadChanged();
        }
        status();
    }

    /** The lines that change with the clock and the money: the work zone, and whether the draft can be ordered. */
    private void status() {
        int i = at();
        String name = level.corridor().intersections().get(i).name();
        MeasureType work = session.underConstruction(i);
        if (work != null) {
            workZone.setText(String.format("WORK ZONE AT %s: %s, %d h LEFT, %d%% BUILT.%nThe new road goes in on "
                            + "the map as it is built. It can be drawn up again once it opens.", name, work.label(),
                    Math.round(session.constructionHoursLeft(i)), Math.round(session.constructionProgress(i) * 100)));
        } else if (session.isRoundabout(i)) {
            workZone.setText(name + " IS A ROUNDABOUT: THERE IS NOTHING TO DRAW UP.");
        } else if (field(i) == null) {
            workZone.setText("THIS INTERSECTION CANNOT BE REBUILT.");
        }
        // One button for every draft, wherever there is more to order than the one in the panel.
        int waiting = draftCount();
        boolean others = waiting > (changed(i) ? 1 : 0);
        show(confirmAll, others);
        if (others) {
            double total = 0;
            boolean buildable = true;
            StringBuilder names = new StringBuilder();
            for (int k = 0; k < drafts.length; k++) {
                if (drafts[k] == null) {
                    continue;
                }
                total += session.quote(k, drafts[k]).total();
                buildable &= session.redesignProblems(k, drafts[k]).isEmpty();
                names.append(names.length() == 0 ? "" : ", ").append(name(k));
            }
            confirmAll.setText("CONFIRM ALL DRAFTS (" + waiting + ")  " + Hud.money(total) + "\n" + names);
            confirmAll.setDisable(!buildable);
        }
        if (!open(i)) {
            return;
        }
        if (!changed(i)) {
            quoteText.setText(others ? "NO CHANGES AT " + name + ". DRAFTS ARE WAITING ELSEWHERE: SEE BELOW."
                    : "NO CHANGES YET: THE MAP SHOWS THE ROAD IN THE FIELD.");
            problemText.setText("");
            show(problemText, false);
            confirm.setText("CONFIRM");
            confirm.setDisable(true);
            discard.setDisable(true);
            return;
        }
        DesignPricing.Quote q = session.quote(i, drafts[i]);
        List<String> problems = session.redesignProblems(i, drafts[i]);
        StringBuilder sb = new StringBuilder("DRAFT FOR " + name);
        for (DesignPricing.Line l : q.lines()) {
            sb.append('\n').append(String.format("%7s  %s", Hud.money(l.cost()), l.text()));
        }
        sb.append('\n').append(String.format("%7s  TOTAL", Hud.money(q.total())));
        long hours = Math.round(session.config().risk().rule(MeasureType.REBUILD).buildClockHours());
        sb.append('\n').append(q.construction()
                ? hours + " h OF CONSTRUCTION: A WORK ZONE WHILE IT IS BUILT."
                : "CONTROLLER WORK ONLY: IN THE FIELD AT ONCE, NO WORK ZONE.");
        quoteText.setText(sb.toString());
        problemText.setText(problems.isEmpty() ? "" : "CANNOT BE ORDERED YET:\n" + String.join("\n", problems));
        show(problemText, !problems.isEmpty());
        confirm.setText(q.construction() ? "CONFIRM: BUILD IT  " + Hud.money(q.total()) + "  (" + hours + " h)"
                : "CONFIRM: REPHASE  " + Hud.money(q.total()) + "  (AT ONCE)");
        confirm.setDisable(!problems.isEmpty());
        discard.setDisable(false);
    }

    /** Lays the panel out for the selected intersection, its draft and the tool in hand. */
    private void sync() {
        int i = at();
        boolean open = open(i);
        String name = level.corridor().intersections().get(i).name();
        intro.setText("ROAD EDITOR, " + name + ". The clock is stopped while you draw. Nothing is built until "
                + "you confirm.");
        show(intro, open);
        show(workZone, !open);
        show(tools, open);
        for (Tool t : Tool.values()) {
            mark(toolButtons.get(t), "jt-on", t == tool);
            show(sections.get(t), open && t == tool);
        }
        show(quoteText.getParent(), open);
        show(confirm, open);
        show(discard, open);
        if (!open) {
            status();
            return;
        }
        IntersectionDesign design = draft(i);
        for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
            ApproachDesign a = design.approach(d);
            int from = d == Direction.EB ? i - 1 : i + 1;
            String origin = from < 0 || from >= drafts.length ? "THE EDGE OF THE MAP"
                    : level.corridor().intersections().get(from).name();
            approachTitles.get(d).setText(full(d) + " APPROACH, FROM " + origin + " (" + Math.round(length(d)) + " m)");
            laneSteppers.get(d).setValue(Integer.toString(a.lanes()));
            leftSteppers.get(d).setValue(a.leftBay() ? a.leftBayM() + " m" : "NONE");
            rightSteppers.get(d).setValue(a.rightBay() ? a.rightBayM() + " m" : "NONE");
        }
        for (Direction d : Direction.values()) {
            ApproachDesign a = design.approach(d);
            Button s = slipButtons.get(d);
            s.setText(full(d) + ", TURNING " + turnsTo(d) + "\nSLIP LANE: " + (a.slip() ? "YES (TAP TO REMOVE)" : "NONE (TAP TO ADD)"));
            mark(s, "jt-ok", a.slip());
            leftHeadButtons.get(d).setText(d + " LEFT TURN\n" + a.leftHead().label());
            Button r = rightHeadButtons.get(d);
            r.setText(d + " RIGHT TURN\n" + (a.slip() ? "SLIP LANE" : a.rightHead().label()));
            r.setDisable(!DesignEdits.lanesEditable(d) || a.slip());
        }
        layoutStages(design);
        status();
    }

    private void layoutStages(IntersectionDesign design) {
        stageBox.getChildren().clear();
        int[] seconds = StageTiming.stageSeconds(session.sim().plan(at()), design.stages());
        int clearance = session.config().sim().clearanceSeconds();
        for (int k = 0; k < design.stages().size(); k++) {
            int stage = k;
            Stage s = design.stages().get(k);
            Button pick = new Button("STAGE " + (k + 1) + "   " + Math.max(0, seconds[k] - clearance) + " s GREEN");
            pick.setId("stage-" + k);
            pick.setMaxWidth(Double.MAX_VALUE);
            pick.setMinWidth(0);
            pick.getStyleClass().add("jt-wide");
            mark(pick, "jt-on", k == focusStage);
            pick.setOnAction(e -> {
                focusStage = stage;
                sync();
                play.editorChanged(null);
            });
            Label share = new Label("SHARE x" + s.weight());
            share.getStyleClass().add("jt-value");
            share.setMinWidth(70);
            share.setAlignment(Pos.CENTER);
            javafx.scene.layout.Region gap = new javafx.scene.layout.Region();
            HBox.setHgrow(gap, Priority.ALWAYS);
            HBox head = new HBox(3,
                    mini("stage-" + k + "-less", "-", () -> edit(DesignEdits.weight(draft(at()), stage, -1), null)),
                    share,
                    mini("stage-" + k + "-more", "+", () -> edit(DesignEdits.weight(draft(at()), stage, 1), null)),
                    gap,
                    mini("stage-" + k + "-up", "UP", () -> {
                        IntersectionDesign out = DesignEdits.moveStage(draft(at()), stage, -1);
                        focusStage = Math.max(0, stage - 1);
                        edit(out, null);
                    }),
                    mini("stage-" + k + "-remove", "X", () -> {
                        IntersectionDesign now = draft(at());
                        edit(DesignEdits.removeStage(now, stage), now.stages().size() <= 1 ? "A signal needs a stage." : null);
                    }));
            head.setAlignment(Pos.CENTER_LEFT);
            FlowPane groups = new FlowPane(8, 3);
            for (Direction d : Direction.values()) {
                Label who = new Label(d.name());
                who.getStyleClass().add("jt-caption");
                who.setMinWidth(18);
                HBox g = new HBox(2, who);
                g.setAlignment(Pos.CENTER_LEFT);
                for (Turn t : Turn.values()) {
                    Button b = mini("stage-" + k + "-" + d.name() + "-" + t.name(), t.name().substring(0, 1), () -> {
                        focusStage = stage;
                        edit(DesignEdits.toggle(draft(at()), stage, d, t), null);
                    });
                    boolean own = DesignEdits.ownGroup(design, d, t);
                    mark(b, "jt-go", s.green(d, t));
                    mark(b, "jt-follows", !own);
                    b.setDisable(!own);
                    g.getChildren().add(b);
                }
                groups.getChildren().add(g);
            }
            VBox block = new VBox(3, pick, head, groups);
            block.getStyleClass().addAll("jt-block", "jt-pad");
            block.setId("stage-block-" + k);
            stageBox.getChildren().add(block);
        }
        addStage.setDisable(design.stages().size() >= IntersectionDesign.MAX_STAGES);
    }

    private static Button mini(String id, String text, Runnable action) {
        Button b = new Button(text);
        b.setId(id);
        b.getStyleClass().add("jt-mini");
        b.setOnAction(e -> action.run());
        return b;
    }

    // ------------------------------------------------------------------ handles on the map

    private double sign(Direction d) {
        return d == Direction.EB ? 1 : -1;
    }

    /** Across the road, the middle of the left-turn bay: in the median. */
    private double leftBayY(MapGeometry geo, double s) {
        return s * Math.max(0, geo.median() / 2 - MapGeometry.LANE / 2);
    }

    private Handle handle(Kind kind, Direction d, double wx, double wy) {
        return new Handle(kind, at(), d, wx, wy, 0, 0);
    }

    /**
     * World x of the - and + of the stretch of road an approach runs along: the middle of the
     * part of it on screen, so the pair is in view wherever the map is panned to, kept clear of
     * the handles at its stop line and of the intersection it starts from.
     */
    private double stretchMiddle(MapGeometry geo, int i, Direction d) {
        double s = sign(d);
        double stop = geo.stopLineX(i, d);
        double length = Math.abs(stop - geo.approachStartX(i, d));
        double near = Math.min(38 * M, length / 2);
        double far = Math.max(near, length - 25 * M);
        double y = play.camera().sy(s * geo.mainHalfWidth(1));
        double a = (stop - world(40, y)[0]) * s;
        double b = (stop - world(play.mapWidth() - 40, y)[0]) * s;
        double lo = Math.max(near, Math.min(a, b));
        double hi = Math.min(far, Math.max(a, b));
        double back = lo <= hi ? (lo + hi) / 2 : Math.max(near, Math.min(far, (a + b) / 2));
        return stop - s * back;
    }

    /** World y of the - and + of a stretch: the kerb, beyond a right-turn lane or slip lane if there is one. */
    private double stretchKerb(MapGeometry geo, int i, Direction d) {
        ApproachDesign a = draft(i).approach(d);
        return sign(d) * geo.mainHalfWidth(a.lanes() + (a.rightBay() || a.slip() ? 1 : 0));
    }

    private List<Handle> handles() {
        List<Handle> out = new ArrayList<>();
        MapGeometry geo = play.drawnGeometry();
        int i = at();
        if (geo == null) {
            return out;
        }
        if (tool == Tool.LANES) {
            // On every stretch of road that can be redrawn: - and + at its middle, on the verge.
            for (int k = 0; k < drafts.length; k++) {
                if (!open(k)) {
                    continue;
                }
                for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
                    int lanes = draft(k).approach(d).lanes();
                    double s = sign(d);
                    double x = stretchMiddle(geo, k, d);
                    double y = stretchKerb(geo, k, d);
                    if (lanes > 1) {
                        out.add(new Handle(Kind.SEGMENT_REMOVE, k, d, x, y, -SEGMENT_PAIR_PX, s * 16));
                    }
                    if (lanes < IntersectionDesign.MAX_LANES) {
                        out.add(new Handle(Kind.SEGMENT_ADD, k, d, x, y, SEGMENT_PAIR_PX, s * 16));
                    }
                }
            }
        }
        if (!open(i)) {
            return out;
        }
        IntersectionDesign design = draft(i);
        if (tool == Tool.LANES) {
            for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
                ApproachDesign a = design.approach(d);
                double s = sign(d);
                double stop = geo.stopLineX(i, d);
                if (a.lanes() > 1) {
                    for (int lane = 0; lane < a.lanes(); lane++) {
                        out.add(handle(Kind.REMOVE_LANE, d, stop - s * (18 + 9 * lane) * M, s * geo.mainLaneOffset(lane)));
                    }
                }
                if (DesignEdits.maxBay(length(d)) >= IntersectionDesign.MIN_BAY_M) {
                    out.add(handle(Kind.LEFT_GRIP, d, stop - s * Math.max(6, a.leftBayM()) * M, leftBayY(geo, s)));
                    out.add(handle(Kind.RIGHT_GRIP, d, stop - s * Math.max(6, a.rightBayM()) * M,
                            s * geo.mainLaneOffset(a.lanes())));
                }
            }
        } else {
            double cx = geo.nodeX(i);
            double half = geo.crossHalf(i);
            double h = geo.mainHalfWidth(MapGeometry.boxLanes(play.drawnRoad(), i));
            double out0 = MapGeometry.CORNER_RADIUS * (tool == Tool.SLIP ? 0.9 : 1.6);
            for (Direction d : Direction.values()) {
                // SLIP: the corner a right turn from d goes round. SIGNALS: the corner its mast arm stands on.
                double sx;
                double sy;
                if (tool == Tool.SLIP) {
                    sx = d == Direction.WB || d == Direction.NB ? 1 : -1;
                    sy = d == Direction.EB || d == Direction.NB ? 1 : -1;
                } else {
                    sx = d == Direction.EB || d == Direction.NB ? 1 : -1;
                    sy = d == Direction.EB || d == Direction.SB ? 1 : -1;
                }
                out.add(handle(tool == Tool.SLIP ? Kind.SLIP : Kind.HEAD, d, cx + sx * (half + out0), sy * (h + out0)));
            }
        }
        return out;
    }

    private double[] screen(Handle h) {
        MapGeometry geo = play.drawnGeometry();
        Camera cam = play.camera();
        double[] w = geo.warp(h.wx(), h.wy());
        return new double[] {cam.sx(w[0]) + h.dxPx(), cam.sy(w[1]) + h.dyPx()};
    }

    /** Where a handle is on the map canvas, for the scripted run: null if it is not out. */
    double[] handlePoint(String kind, int node, Direction d) {
        for (Handle h : handles()) {
            if (h.kind().name().equals(kind) && h.node() == node && h.d() == d) {
                return screen(h);
            }
        }
        return null;
    }

    private double radius(Handle h) {
        double zoom = play.camera().zoom();
        return switch (h.kind()) {
            case REMOVE_LANE -> Math.max(7, Math.min(12, MapGeometry.LANE * zoom * 0.5));
            case SEGMENT_REMOVE, SEGMENT_ADD -> 10;
            case LEFT_GRIP, RIGHT_GRIP -> Math.max(9, Math.min(13, MapGeometry.LANE * zoom * 0.6));
            case SLIP -> 13;
            case HEAD -> 15;
        };
    }

    private Handle handleAt(double x, double y) {
        Handle best = null;
        double bestD = Double.MAX_VALUE;
        for (Handle h : handles()) {
            double[] p = screen(h);
            double d = Math.hypot(p[0] - x, p[1] - y);
            if (d <= Math.max(16, radius(h) + 5) && d < bestD) {
                best = h;
                bestD = d;
            }
        }
        return best;
    }

    /** World position under a point on the map, in the square layout the handles are placed in. */
    private double[] world(double x, double y) {
        MapGeometry geo = play.drawnGeometry();
        Camera cam = play.camera();
        double wy = cam.wy(y);
        double wx = cam.wx(x);
        wx -= geo.warpX(wx, wy) - wx;               // undo the lean of a skewed crossing, near enough
        return new double[] {wx, wy};
    }

    /** A press on the map: true if it took hold of a grip, so the drag that follows moves the grip, not the map. */
    boolean press(double x, double y) {
        grabbed = null;
        dragged = false;
        if (!open()) {
            return false;
        }
        Handle h = handleAt(x, y);
        if (h != null && (h.kind() == Kind.LEFT_GRIP || h.kind() == Kind.RIGHT_GRIP)) {
            grabbed = h;
            return true;
        }
        return false;
    }

    /** The grip in hand follows the pointer along the road: the bay is as long as the grip is far from the stop line. */
    void drag(double x, double y) {
        if (grabbed == null) {
            return;
        }
        dragged = true;
        Direction d = grabbed.d();
        double stop = play.drawnGeometry().stopLineX(at(), d);
        double metres = (stop - world(x, y)[0]) * sign(d) / M;
        int bay = DesignEdits.snapBay(metres, length(d));
        boolean left = grabbed.kind() == Kind.LEFT_GRIP;
        ApproachDesign a = draft(at()).approach(d);
        if (bay != (left ? a.leftBayM() : a.rightBayM())) {
            String what = (left ? "LEFT" : "RIGHT") + "-TURN LANE, " + full(d) + ": ";
            edit(left ? DesignEdits.leftBay(draft(at()), d, bay, length(d))
                    : DesignEdits.rightBay(draft(at()), d, bay, length(d)), what + (bay == 0 ? "REMOVED" : bay + " m"));
        }
    }

    /** Lets go of the grip. A press and release without a drag is a tap on it. */
    void release(double x, double y) {
        Handle h = grabbed;
        grabbed = null;
        if (h == null || dragged) {
            return;
        }
        ApproachDesign a = draft(at()).approach(h.d());
        boolean left = h.kind() == Kind.LEFT_GRIP;
        if ((left ? a.leftBayM() : a.rightBayM()) == 0) {
            if (left) {
                setLeftBay(h.d(), DesignEdits.DEFAULT_BAY_M);
            } else {
                setRightBay(h.d(), DesignEdits.DEFAULT_BAY_M);
            }
        } else {
            play.editorChanged("Drag the grip along the road: away from the stop line to lengthen the lane, "
                    + "back to it to remove it.");
        }
    }

    /**
     * The state-route approach whose pavement is under a point of the road (square-layout world
     * coordinates): the intersection it runs up to and its direction. Null off the road, in the
     * median, inside an intersection, and on the stubs that leave the map.
     */
    private Handle stretchAt(MapGeometry geo, double wx, double wy) {
        Direction d = wy > 0 ? Direction.EB : Direction.WB;
        double s = sign(d);
        double across = Math.abs(wy);
        for (int k = 0; k < drafts.length; k++) {
            if (field(k) == null) {
                continue;
            }
            double stop = geo.stopLineX(k, d);
            double start = geo.approachStartX(k, d);
            double back = (stop - wx) * s;
            if (back < 0 || back > (stop - start) * s) {
                continue;
            }
            // A tap on or right beside an intersection selects it; the road starts a few metres out.
            int from = d == Direction.EB ? k - 1 : k + 1;
            if (Math.abs(wx - geo.nodeX(k)) <= geo.boxHalfX(k) + 10
                    || from >= 0 && from < drafts.length && Math.abs(wx - geo.nodeX(from)) <= geo.boxHalfX(from) + 10) {
                return null;
            }
            int lanes = draft(k).approach(d).lanes();
            if (across < geo.median() / 2 || across > geo.mainHalfWidth(lanes) + MapGeometry.LANE) {
                return null;
            }
            return new Handle(Kind.SEGMENT_ADD, k, d, wx, wy, 0, 0);
        }
        return null;
    }

    /**
     * The mouse moved over the map: notes the stretch of road a click there would add a lane to
     * (or, on a stretch's -, take one from), so the map can show the lane before the click.
     * True if that changed and the map needs redrawing.
     */
    boolean hover(double x, double y) {
        Handle next = null;
        MapGeometry geo = play.drawnGeometry();
        if (geo != null && tool == Tool.LANES) {
            Handle h = handleAt(x, y);
            if (h == null) {
                double[] w = world(x, y);
                next = stretchAt(geo, w[0], w[1]);
                if (next != null && !open(next.node())) {
                    next = null;
                }
            } else if (h.kind() == Kind.SEGMENT_ADD || h.kind() == Kind.SEGMENT_REMOVE) {
                next = h;
            }
        }
        boolean same = next == null ? hover == null
                : hover != null && hover.kind() == next.kind() && hover.node() == next.node() && hover.d() == next.d();
        hover = next;
        return !same;
    }

    /** The mouse left the map. True if something was lit and the map needs redrawing. */
    boolean hoverOff() {
        boolean was = hover != null;
        hover = null;
        return was;
    }

    /** Tints the lane a click would add to the stretch under the mouse (green), or take from it (red). */
    private void drawHover(GraphicsContext gc, MapGeometry geo) {
        if (hover == null || tool != Tool.LANES || !open(hover.node())) {
            return;
        }
        boolean add = hover.kind() == Kind.SEGMENT_ADD;
        Direction d = hover.d();
        int lanes = draft(hover.node()).approach(d).lanes();
        if (add ? lanes >= IntersectionDesign.MAX_LANES : lanes <= 1) {
            return;
        }
        Camera cam = play.camera();
        double s = sign(d);
        double mid = s * geo.mainLaneOffset(add ? lanes : lanes - 1);
        double half = MapGeometry.LANE / 2;
        double x0 = geo.approachStartX(hover.node(), d);
        double x1 = geo.stopLineX(hover.node(), d);
        double[][] corners = {{x0, mid - half}, {x1, mid - half}, {x1, mid + half}, {x0, mid + half}};
        double[] xs = new double[4];
        double[] ys = new double[4];
        for (int k = 0; k < 4; k++) {
            double[] w = geo.warp(corners[k][0], corners[k][1]);
            xs[k] = cam.sx(w[0]);
            ys[k] = cam.sy(w[1]);
        }
        // Never thinner than a few pixels, so the stretch still lights up on a map zoomed far out.
        double thin = 4 - Math.abs(ys[2] - ys[1]);
        if (thin > 0) {
            ys[0] -= thin / 2;
            ys[1] -= thin / 2;
            ys[2] += thin / 2;
            ys[3] += thin / 2;
        }
        gc.setFill(theme.color(add ? "green" : "red", 0.45));
        gc.fillPolygon(xs, ys, 4);
        gc.setStroke(theme.color(add ? "green" : "red"));
        gc.setLineWidth(1.4);
        gc.strokePolygon(xs, ys, 4);
    }

    /** A tap on the map: true if it landed on something of the editor's. */
    boolean tap(double x, double y) {
        MapGeometry geo = play.drawnGeometry();
        if (geo == null) {
            return false;
        }
        Handle h = handleAt(x, y);
        if (h != null) {
            ApproachDesign a = draft(h.node()).approach(h.d());
            switch (h.kind()) {
                case REMOVE_LANE -> setLanes(h.d(), a.lanes() - 1);
                case SEGMENT_REMOVE -> changeStretch(h.node(), h.d(), -1);
                case SEGMENT_ADD -> changeStretch(h.node(), h.d(), 1);
                case SLIP -> setSlip(h.d(), !a.slip());
                case HEAD -> cycleLeftHead(h.d());
                default -> {
                }
            }
            return true;
        }
        if (tool != Tool.LANES) {
            return false;
        }
        // Anywhere on the road between two intersections: a lane more on that side of it.
        double[] w = world(x, y);
        Handle stretch = stretchAt(geo, w[0], w[1]);
        if (stretch == null) {
            return false;
        }
        changeStretch(stretch.node(), stretch.d(), 1);
        return true;
    }

    // ------------------------------------------------------------------ drawing

    /** The handles of the tool in hand, over the draft road. */
    void drawOverlay(GraphicsContext gc) {
        MapGeometry geo = play.drawnGeometry();
        if (geo == null) {
            return;
        }
        int i = at();
        if (open(i) && tool == Tool.SIGNALS && focusStage < draft(i).stages().size()) {
            drawStage(gc, geo, draft(i), draft(i).stages().get(focusStage));
        }
        drawHover(gc, geo);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setTextBaseline(VPos.CENTER);
        if (tool == Tool.LANES) {
            // The lane count of each stretch, between its - and +.
            Camera cam = play.camera();
            for (int k = 0; k < drafts.length; k++) {
                if (!open(k)) {
                    continue;
                }
                for (Direction d : new Direction[] {Direction.EB, Direction.WB}) {
                    int lanes = draft(k).approach(d).lanes();
                    double s = sign(d);
                    double[] w = geo.warp(stretchMiddle(geo, k, d), stretchKerb(geo, k, d));
                    double px = cam.sx(w[0]);
                    double py = cam.sy(w[1]) + s * 16;
                    boolean differs = lanes != field(k).approach(d).lanes();
                    gc.setFill(theme.color("paper", 0.92));
                    gc.fillRect(px - 8, py - 9, 16, 18);
                    gc.setFill(theme.color(differs ? "blue" : "ink"));
                    gc.setFont(theme.bold(13));
                    gc.fillText(Integer.toString(lanes), px, py + 0.5);
                }
            }
        }
        for (Handle h : handles()) {
            double[] p = screen(h);
            double r = radius(h);
            ApproachDesign a = draft(h.node()).approach(h.d());
            boolean held = grabbed != null && grabbed.kind() == h.kind() && grabbed.d() == h.d();
            switch (h.kind()) {
                case REMOVE_LANE, SEGMENT_REMOVE -> badge(gc, p, r, "red", false, "-");
                case SEGMENT_ADD -> badge(gc, p, r, "green", false, "+");
                case LEFT_GRIP -> grip(gc, p, r, held, a.leftBay(), a.leftBay() ? a.leftBayM() + " m" : "L");
                case RIGHT_GRIP -> grip(gc, p, r, held, a.rightBay(), a.rightBay() ? a.rightBayM() + " m" : "R");
                case SLIP -> badge(gc, p, r, "blue", a.slip(), a.slip() ? "X" : "+");
                case HEAD -> plate(gc, p, h.d() + " " + shortLabel(a.leftHead()));
            }
        }
    }

    private static String shortLabel(LeftHead head) {
        return switch (head) {
            case SHARED -> "SHARED";
            case DOGHOUSE -> "DOGHOUSE";
            case FLASHING_ARROW -> "FLASHING";
            case PROTECTED -> "PROTECTED";
        };
    }

    private void badge(GraphicsContext gc, double[] p, double r, String role, boolean filled, String glyph) {
        gc.setFill(theme.color(filled ? role : "paper", filled ? 1 : 0.94));
        gc.fillOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
        gc.setStroke(theme.color(role));
        gc.setLineWidth(1.8);
        gc.strokeOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
        gc.setFill(theme.color(filled ? "paper" : role));
        gc.setFont(theme.bold(r * 1.5));
        gc.fillText(glyph, p[0], p[1] + r * 0.06);
    }

    /** A round grip at the back end of a turn lane (or at the stop line where there is none yet), lettered with its length. */
    private void grip(GraphicsContext gc, double[] p, double r, boolean held, boolean built, String label) {
        gc.setFill(theme.color("blue", held ? 1 : built ? 0.92 : 0.25));
        gc.fillOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
        gc.setStroke(theme.color(held ? "ink" : "blue"));
        gc.setLineWidth(held ? 2.6 : 1.8);
        gc.strokeOval(p[0] - r, p[1] - r, 2 * r, 2 * r);
        // Two chevrons: it slides along the road.
        gc.setStroke(theme.color(built || held ? "paper" : "blue"));
        gc.setLineWidth(1.6);
        for (int side : new int[] {-1, 1}) {
            double x0 = p[0] + side * r * 0.25;
            double x1 = p[0] + side * r * 0.62;
            gc.strokeLine(x0, p[1] - r * 0.38, x1, p[1]);
            gc.strokeLine(x1, p[1], x0, p[1] + r * 0.38);
        }
        double size = Math.max(9, Math.min(12, r));
        gc.setFont(theme.bold(size));
        double w = label.length() * size * 0.62 + 6;
        double ty = p[1] - r - size * 0.8;
        gc.setFill(theme.color("paper", 0.9));
        gc.fillRect(p[0] - w / 2, ty - size * 0.7, w, size * 1.4);
        gc.setFill(theme.color("blue"));
        gc.fillText(label, p[0], ty);
    }

    private void plate(GraphicsContext gc, double[] p, String text) {
        double size = 10;
        gc.setFont(theme.bold(size));
        double w = text.length() * size * 0.62 + 10;
        double h = size * 1.9;
        gc.setFill(theme.color("paper", 0.94));
        gc.fillRect(p[0] - w / 2, p[1] - h / 2, w, h);
        gc.setStroke(theme.color("blue"));
        gc.setLineWidth(1.6);
        gc.strokeRect(p[0] - w / 2, p[1] - h / 2, w, h);
        gc.setFill(theme.color("blue"));
        gc.fillText(text, p[0], p[1] + 0.5);
    }

    /** The movements of one stage, as arrows through the intersection: green runs free, amber gives way. */
    private void drawStage(GraphicsContext gc, MapGeometry geo, IntersectionDesign design, Stage stage) {
        int i = at();
        Camera cam = play.camera();
        double cx = geo.nodeX(i);
        double bx = geo.boxHalfX(i);
        double by = geo.mainHalfWidth(MapGeometry.boxLanes(play.drawnRoad(), i));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.setLineWidth(Math.max(2.2, Math.min(5, MapGeometry.LANE * cam.zoom() * 0.3)));
        for (Direction d : Direction.values()) {
            // Travel direction, and the driver's right.
            double tx = d == Direction.EB ? 1 : d == Direction.WB ? -1 : 0;
            double ty = d == Direction.SB ? 1 : d == Direction.NB ? -1 : 0;
            double rx = -ty;
            double ry = tx;
            double along = d.isArterial() ? bx : by;       // half the box along the way it travels
            double across = d.isArterial() ? by : bx;
            Direction opp = IntersectionDesign.opposite(d);
            for (Turn t : Turn.values()) {
                if (!stage.green(d, t) || t == Turn.RIGHT && design.approach(d).slip()) {
                    continue;
                }
                boolean givesWay = t == Turn.LEFT && stage.green(opp, Turn.THROUGH);
                gc.setStroke(theme.color(givesWay ? "amber" : "green"));
                double side = t == Turn.LEFT ? 0.14 : t == Turn.THROUGH ? 0.5 : 0.84;
                double[][] path = switch (t) {
                    case THROUGH -> new double[][] {{-0.95 * along, side * across}, {0.8 * along, side * across}};
                    case LEFT -> new double[][] {{-0.95 * along, side * across}, {-0.2 * along, side * across},
                            {0.25 * along, -0.3 * across}, {0.25 * along, -0.85 * across}};
                    case RIGHT -> new double[][] {{-0.95 * along, side * across}, {-0.72 * along, side * across},
                            {-0.72 * along, 1.0 * across}};
                };
                double[] px = new double[path.length];
                double[] py = new double[path.length];
                for (int k = 0; k < path.length; k++) {
                    double wx = cx + tx * path[k][0] + rx * path[k][1];
                    double wy = ty * path[k][0] + ry * path[k][1];
                    double[] w = geo.warp(wx, wy);
                    px[k] = cam.sx(w[0]);
                    py[k] = cam.sy(w[1]);
                }
                if (givesWay) {
                    gc.setLineDashes(6, 6);
                }
                gc.strokePolyline(px, py, path.length);
                gc.setLineDashes();
                int n = path.length;
                double ax = px[n - 1] - px[n - 2];
                double ay = py[n - 1] - py[n - 2];
                double len = Math.max(1e-6, Math.hypot(ax, ay));
                ax /= len;
                ay /= len;
                double head = Math.max(5, gc.getLineWidth() * 2.2);
                gc.strokeLine(px[n - 1], py[n - 1], px[n - 1] - ax * head - ay * head * 0.7, py[n - 1] - ay * head + ax * head * 0.7);
                gc.strokeLine(px[n - 1], py[n - 1], px[n - 1] - ax * head + ay * head * 0.7, py[n - 1] - ay * head - ax * head * 0.7);
            }
        }
        gc.setLineCap(StrokeLineCap.SQUARE);
    }
}

package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.assets.AssetManifest.Sprite;
import com.micharski.jerseytraffic.assets.SpriteNames;
import com.micharski.jerseytraffic.game.Favorability;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.ReportCard;
import com.micharski.jerseytraffic.game.Revision;
import com.micharski.jerseytraffic.sim.DayPeriod;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.geometry.Insets;
import javafx.geometry.VPos;
import javafx.scene.Parent;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

import java.util.ArrayList;
import java.util.List;

/**
 * The report card. The favorability score sits in a title block and the PASS or FAIL rubber
 * stamp lands on top of it as a short flipbook animation. No stars, by design.
 */
final class ReportScreen implements Screen {

    /** Flipbook frames to wait before the stamp comes down. */
    private static final int STAMP_DELAY_FRAMES = 6;

    private final BorderPane root = new BorderPane();
    private final CanvasPane scorePane = new CanvasPane();
    private final Button themeButton = new Button();
    private final Theme theme;
    private final Sprites sprites;
    private final ReportCard card;
    private final Level level;
    private long firstFlip = -1;
    private long flip;

    ReportScreen(JerseyTrafficApp app, Level level, ReportCard card, Favorability.Config weights) {
        this.theme = app.theme();
        this.sprites = app.sprites();
        this.card = card;
        this.level = level;

        scorePane.setId("score");
        scorePane.setPrefHeight(214);
        scorePane.setMinHeight(214);
        scorePane.onResize(this::drawScore);

        String[][] traffic = {
                {"TRAFFIC", "BEFORE", "AFTER"},
                {"CONGESTION INDEX (0-100)", num(card.congestionBefore()), num(card.congestionAfter())},
                {"AVG DELAY PER VEHICLE", num(card.delayBefore()) + " s", num(card.delayAfter()) + " s"},
                {"GREEN-WAVE HIT RATE", pct(card.hitRateBefore()), pct(card.hitRateAfter())},
                periodRow(DayPeriod.AM_RUSH), periodRow(DayPeriod.MIDDAY), periodRow(DayPeriod.PM_RUSH),
                periodRow(DayPeriod.OVERNIGHT)};

        Favorability.Scores s = card.scores();
        String[][] score = {
                {"FAVORABILITY MAKE-UP", "WEIGHT", "SCORE"},
                {"CONGESTION RELIEF", pct(weights.weightCongestion()), num(s.congestion())},
                {"SPENDING", pct(weights.weightSpend()), num(s.spend())},
                {"DISTRICT FIT OF MEASURES", pct(weights.weightDemographics()), num(s.demographics())},
                {"TICKETING", pct(weights.weightTickets()), num(s.tickets())}};

        String[][] money = {
                {"LEDGER", "AMOUNT"},
                {"BUDGET", Hud.money(card.budget())},
                {"SPENT", Hud.money(card.expenses())},
                {"TICKET REVENUE (" + Math.round(card.ticketsIssued()) + " TICKETS)", Hud.money(card.revenue())},
                {"REMAINING", Hud.money(card.budget() - card.expenses() + card.revenue())}};

        List<String[]> revs = new ArrayList<>();
        List<Integer> red = new ArrayList<>();
        revs.add(new String[] {"REVISION", "REV", "AMOUNT"});
        for (Revision r : card.revisions()) {
            if (r.kind() == Revision.Kind.COST_OVERRUN || r.kind() == Revision.Kind.PUSHBACK) {
                red.add(revs.size());
            }
            revs.add(new String[] {r.when() + "  " + r.text(), r.letter(),
                    r.amount() == 0 ? "" : Hud.money(r.amount())});
        }
        if (revs.size() == 1) {
            revs.add(new String[] {"NONE. THE CORRIDOR RAN ON ITS OLD TIMINGS.", "", ""});
        }
        int[] redRows = red.stream().mapToInt(Integer::intValue).toArray();

        VBox sheet = new VBox(8, scorePane, Sheet.table(traffic), Sheet.table(score), Sheet.table(money),
                Sheet.table(revs.toArray(new String[0][]), redRows));
        sheet.setPadding(new Insets(12));
        sheet.setMaxWidth(760);
        HBox.setHgrow(sheet, Priority.SOMETIMES);
        ScrollPane scroll = new ScrollPane(new HBox(grow(), sheet, grow()));
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        Button retry = new Button("RETRY");
        retry.setId("retry");
        retry.getStyleClass().add("jt-primary");
        retry.setOnAction(e -> app.startLevel());
        Button briefing = new Button("BRIEFING");
        briefing.setId("briefing");
        briefing.setOnAction(e -> app.showBriefing());
        themeButton.setId("theme");
        themeButton.setOnAction(e -> app.toggleTheme());
        HBox footer = new HBox(8, retry, briefing, grow(), themeButton);
        footer.getStyleClass().add("jt-footer");
        root.setCenter(scroll);
        root.setBottom(footer);
    }

    private static Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static String num(double v) {
        return String.valueOf(Math.round(v));
    }

    private static String pct(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    private String[] periodRow(DayPeriod p) {
        return new String[] {"  DELAY, " + p.label(),
                num(card.delayByPeriodBefore().getOrDefault(p, 0.0)) + " s",
                num(card.delayByPeriodAfter().getOrDefault(p, 0.0)) + " s"};
    }

    ReportCard card() {
        return card;
    }

    /** True once the stamp animation has reached its last frame. */
    boolean stampLanded() {
        Sprite stamp = sprites.spec(stampName());
        return firstFlip >= 0 && stampSeconds() * stamp.fps() >= stamp.frames() - 1;
    }

    private String stampName() {
        return card.passed() ? SpriteNames.STAMP_PASS : SpriteNames.STAMP_FAIL;
    }

    private double stampSeconds() {
        return (flip - firstFlip - STAMP_DELAY_FRAMES) / (double) JerseyTrafficApp.FLIPBOOK_FPS;
    }

    @Override
    public Parent node() {
        return root;
    }

    @Override
    public void update(double dtSeconds, long flipFrame, boolean flipAdvanced) {
        if (firstFlip < 0) {
            firstFlip = flipFrame;
        }
        if (flipAdvanced) {
            flip = flipFrame;
            themeButton.setText(theme.mode() == ThemeMode.LIGHT ? "DARK" : "LIGHT");
            drawScore();
        }
    }

    private void drawScore() {
        GraphicsContext gc = scorePane.gc();
        double w = scorePane.canvas().getWidth();
        double h = scorePane.canvas().getHeight();
        long boil = flip / 3;
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.6);
        Pencil.rect(gc, 2, 2, w - 4, h - 4, 10, boil, 0.4);
        gc.setLineWidth(1.0);
        Pencil.line(gc, 2, 44, w - 2, 44, 11, boil, 0.3);
        Pencil.line(gc, 2, h - 30, w - 2, h - 30, 12, boil, 0.3);

        gc.setTextBaseline(VPos.CENTER);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(theme.color("ink_soft"));
        gc.setFont(theme.font(9.5));
        gc.fillText("REPORT CARD   CONTRACT " + level.contract(), 12, 14);
        gc.setFill(theme.color("ink"));
        gc.setFont(theme.bold(w < 420 ? 13 : 16));
        gc.fillText(level.title(), 12, 31);

        double cy = 44 + (h - 30 - 44) / 2;
        double numberX = Math.max(84, w * 0.27);
        String number = String.valueOf(card.favorability());
        double numberHalf = number.length() * 78 * 0.31;
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(theme.bold(78));
        gc.fillText(number, numberX, cy + 10);
        gc.setFont(theme.font(10));
        gc.setFill(theme.color("ink_soft"));
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("PUBLIC FAVORABILITY, OUT OF 100", 12, 56);

        // Dimension line across the bottom strip: the pass mark against the score.
        gc.setFill(theme.color("ink"));
        gc.setFont(theme.bold(11));
        gc.fillText("PASS MARK " + card.passMark() + "   SCORED " + card.favorability() + "   "
                + (card.passed() ? "ACCEPTED" : "REJECTED - RETRY"), 12, h - 15);

        double t = stampSeconds();
        if (t >= 0) {
            Sprite stamp = sprites.spec(stampName());
            int frame = stamp.frameAtOnce(t);
            // The stamp lands across the right-hand edge of the score, leaving the figure readable.
            double sw = Math.min(w * 0.56, 264);
            sprites.draw(gc, stampName(), frame, theme.mode(), numberX + numberHalf + sw / 2 - 24, cy, sw, -8);
        }
    }
}

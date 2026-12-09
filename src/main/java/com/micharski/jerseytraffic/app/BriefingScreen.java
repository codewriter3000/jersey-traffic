package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.District;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.PlaySpeed;
import com.micharski.jerseytraffic.game.Renewal;
import com.micharski.jerseytraffic.sim.SimClock;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/** The contract briefing, laid out like the cover sheet of a plan set. */
final class BriefingScreen implements Screen {

    private final BorderPane root = new BorderPane();
    private final Button themeButton = new Button();
    private final Theme theme;

    BriefingScreen(JerseyTrafficApp app, Level level, int secondsPerClockHour) {
        this.theme = app.theme();

        VBox titleBlock = new VBox(2,
                Sheet.label("STATE DEPARTMENT OF TRANSPORTATION   OFFICE OF THE CHIEF HIGHWAY ENGINEER", "jt-caption"),
                Sheet.label(level.title(), "jt-title"),
                Sheet.label(level.subtitle() + "   " + level.contractLabel() + "   SHEET 1 OF 1", "jt-caption"));
        titleBlock.getStyleClass().addAll("jt-block", "jt-pad");

        VBox orders = new VBox(5);
        orders.getStyleClass().addAll("jt-block", "jt-pad");
        orders.getChildren().add(Sheet.label("GENERAL NOTES", "jt-heading"));
        int n = 1;
        for (String line : level.briefing()) {
            orders.getChildren().add(Sheet.label(n++ + ". " + line));
        }

        SimClock clock = new SimClock(secondsPerClockHour, level.startHour());
        long ticks = clock.ticksForClockHours(level.durationClockHours());
        String ends = clock.dayName(ticks) + " " + clock.timeLabel(ticks);
        double perMinute = PlaySpeed.TICKS_PER_SECOND_AT_1X * 60.0;
        long minutes = Math.round(ticks / perMinute);
        long minutesAt2x = Math.round(ticks / perMinute / PlaySpeed.X2.multiplier());
        VBox terms = new VBox(4);
        terms.getStyleClass().addAll("jt-block", "jt-pad");
        terms.getChildren().addAll(
                Sheet.label("TERMS", "jt-heading"),
                Sheet.label("THE CONTRACT CLOSES " + ends + ". IT IS RENEWED ONLY IF, WHEN IT CLOSES:"),
                Sheet.label("  - PUBLIC FAVORABILITY IS " + Math.round(level.passFavorability()) + " OR BETTER"));
        if (level.crashSite() >= 0) {
            terms.getChildren().add(Sheet.label("  - PREDICTED CRASHES AT "
                    + level.corridor().intersections().get(level.crashSite()).name() + " ARE "
                    + Renewal.perYear(level.maxCrashesPerYear()) + " OR FEWER"));
        }
        terms.getChildren().addAll(
                Sheet.label("FAVORABILITY NOW: " + Math.round(level.startFavorability()) + ".   BUDGET: "
                        + Hud.money(level.budget()) + "."),
                Sheet.label("ABOUT " + minutes + " MINUTES AT 1x, " + minutesAt2x
                        + " AT 2x. PAUSE, 2x, 4x AND >>24H (A DAY IN 5 SECONDS) ARE ON THE TOP BAR; THE STRIP UNDER THE READOUTS "
                        + "SHOWS HOW LONG IS LEFT."));

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"DISTRICT", "INCOME", "OWN HOME", "OWN CAR"});
        for (District d : level.districts()) {
            rows.add(new String[] {d.name() + "\n" + d.note(),
                    String.format("$%,d", Math.round(d.demographics().medianIncome())),
                    Math.round(d.demographics().homeownership() * 100) + "%",
                    Math.round(d.demographics().carOwnership() * 100) + "%"});
        }

        HBox contracts = new HBox(6);
        contracts.getStyleClass().addAll("jt-block", "jt-pad");
        contracts.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        contracts.getChildren().add(Sheet.label("CONTRACTS", "jt-heading"));
        for (String id : Level.catalog()) {
            Level other = id.equals(level.id()) ? level : Level.load(id);
            Button b = new Button("CONTRACT " + other.number());
            b.setId("contract-" + id);
            if (id.equals(level.id())) {
                b.getStyleClass().add("jt-on");
            }
            b.setOnAction(e -> app.openContract(id));
            contracts.getChildren().add(b);
        }

        VBox sheet = new VBox(8, contracts, titleBlock, orders, Sheet.table(rows.toArray(new String[0][])), terms);
        sheet.setPadding(new Insets(12));
        sheet.setMaxWidth(760);
        ScrollPane scroll = new ScrollPane(new HBox(grow(), sheet, grow()));
        HBox.setHgrow(sheet, Priority.SOMETIMES);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        Button begin = new Button("BEGIN CONTRACT");
        begin.setId("begin");
        begin.getStyleClass().add("jt-primary");
        begin.setOnAction(e -> app.startLevel());
        themeButton.setId("theme");
        themeButton.setOnAction(e -> {
            app.toggleTheme();
            refresh();
        });
        HBox footer = new HBox(8, begin);
        if (Tour.offeredFor(level)) {
            Button tour = new Button("TAKE THE TOUR");
            tour.setId("tour");
            tour.setOnAction(e -> app.startLevel(true));
            footer.getChildren().add(tour);
        }
        footer.getChildren().addAll(grow(), themeButton);
        footer.getStyleClass().add("jt-footer");
        root.setCenter(scroll);
        root.setBottom(footer);
        refresh();
    }

    private static Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private void refresh() {
        themeButton.setText(theme.mode() == ThemeMode.LIGHT ? "DARK" : "LIGHT");
    }

    @Override
    public Parent node() {
        return root;
    }

    @Override
    public void update(double dtSeconds, long flipFrame, boolean flipAdvanced) {
        if (flipAdvanced) {
            refresh();
        }
    }
}

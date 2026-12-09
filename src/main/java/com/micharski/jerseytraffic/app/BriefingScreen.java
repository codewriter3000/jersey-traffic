package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.District;
import com.micharski.jerseytraffic.game.Level;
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
                Sheet.label(level.subtitle() + "   CONTRACT " + level.contract() + "   SHEET 1 OF 1", "jt-caption"));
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
        String ends = clock.timeLabel(ticks);
        long minutes = Math.round(ticks / com.micharski.jerseytraffic.game.PlaySpeed.TICKS_PER_SECOND_AT_1X / 60.0);
        VBox terms = new VBox(4);
        terms.getStyleClass().addAll("jt-block", "jt-pad");
        terms.getChildren().addAll(
                Sheet.label("TERMS", "jt-heading"),
                Sheet.label("PASS MARK: PUBLIC FAVORABILITY " + Math.round(level.passFavorability())
                        + " OR BETTER WHEN THE CONTRACT CLOSES (" + ends + ")."),
                Sheet.label("FAVORABILITY NOW: " + Math.round(level.startFavorability()) + ".   BUDGET: "
                        + Hud.money(level.budget()) + "."),
                Sheet.label("ABOUT " + minutes + " MINUTES AT 1x. PAUSE AND 2x / 4x ARE ON THE TOP BAR."));

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"DISTRICT", "INCOME", "OWN HOME", "OWN CAR"});
        for (District d : level.districts()) {
            rows.add(new String[] {d.name() + "\n" + d.note(),
                    String.format("$%,d", Math.round(d.demographics().medianIncome())),
                    Math.round(d.demographics().homeownership() * 100) + "%",
                    Math.round(d.demographics().carOwnership() * 100) + "%"});
        }

        VBox sheet = new VBox(8, titleBlock, orders, Sheet.table(rows.toArray(new String[0][])), terms);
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
        HBox footer = new HBox(8, begin, grow(), themeButton);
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

package com.micharski.jerseytraffic.app;

import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

/** Small builders for the drafting-sheet tables used on the briefing and report screens. */
final class Sheet {

    private Sheet() {
    }

    static Label label(String text, String... styleClasses) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().addAll(styleClasses);
        return l;
    }

    /**
     * A ruled table. The first row is the header; the first column grows.
     *
     * @param redRows row indexes (into {@code rows}, header included) to draw in red pencil
     */
    static GridPane table(String[][] rows, int... redRows) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("jt-block");
        int columns = rows[0].length;
        for (int c = 0; c < columns; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            if (c == 0) {
                cc.setHgrow(Priority.ALWAYS);
            }
            grid.getColumnConstraints().add(cc);
        }
        for (int r = 0; r < rows.length; r++) {
            boolean red = false;
            for (int rr : redRows) {
                red |= rr == r;
            }
            for (int c = 0; c < columns; c++) {
                Label l = new Label(rows[r][c]);
                l.setWrapText(true);
                l.setMaxWidth(Double.MAX_VALUE);
                l.setMaxHeight(Double.MAX_VALUE);
                if (c > 0) {
                    // Figure columns keep their natural width; only the first column wraps.
                    l.setWrapText(false);
                    l.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
                }
                l.getStyleClass().add(r == 0 ? "jt-cell-head" : "jt-cell");
                if (r == 0) {
                    l.getStyleClass().add("jt-caption");
                }
                if (red) {
                    l.getStyleClass().add("jt-red");
                }
                grid.add(l, c, r);
            }
        }
        return grid;
    }
}

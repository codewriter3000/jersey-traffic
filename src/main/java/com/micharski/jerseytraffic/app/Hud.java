package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.WinCheck;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.text.TextAlignment;

/** The readout strip in the top bar, drawn as four title-block cells on one canvas. */
final class Hud {

    private Hud() {
    }

    static String money(double dollars) {
        double abs = Math.abs(dollars);
        String sign = dollars < 0 ? "-" : "";
        if (abs >= 999_500) {
            return sign + String.format("$%.2fM", abs / 1_000_000.0);
        }
        if (abs >= 1000) {
            return sign + String.format("$%.0fK", abs / 1000.0);
        }
        return sign + String.format("$%.0f", abs);
    }

    static void draw(GraphicsContext gc, double w, double h, Theme theme, GameSession s, long boil) {
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.3);
        Pencil.rect(gc, 1, 1, w - 2, h - 2, 100, boil, 0.3);
        double cell = (w - 2) / 4.0;
        for (int i = 1; i < 4; i++) {
            Pencil.line(gc, 1 + i * cell, 1, 1 + i * cell, h - 1, 110 + i, boil, 0.3);
        }
        int favor = WinCheck.displayed(s.favorability());
        int pass = (int) Math.round(s.level().passFavorability());
        double congestion = s.liveCongestion();

        cell(gc, theme, 0, cell, h, "CLOCK", s.clockLabel(), "ink");
        bar(gc, theme, 0, cell, h, s.progress(), -1, -1, "ink_soft", boil);

        String congRole = congestion < 35 ? "green" : congestion < 60 ? "amber" : "red";
        cell(gc, theme, 1, cell, h, "CONGESTION", String.valueOf(Math.round(congestion)), congRole);
        bar(gc, theme, 1, cell, h, congestion / 100.0, -1, -1, congRole, boil);

        String favRole = favor >= pass ? "green" : "red";
        cell(gc, theme, 2, cell, h, "FAVOR / " + pass, String.valueOf(favor), favRole);
        bar(gc, theme, 2, cell, h, s.favorability() / 100.0, pass / 100.0, s.favorabilityTarget() / 100.0,
                favRole, boil);

        double left = s.ledger().remaining();
        cell(gc, theme, 3, cell, h, "FUNDS", money(left), left < 0 ? "red" : "ink");
        bar(gc, theme, 3, cell, h, Math.max(0, left) / Math.max(1, s.ledger().budget()), -1, -1, "ink_soft", boil);
    }

    private static void cell(GraphicsContext gc, Theme theme, int index, double cw, double h, String caption,
                             String value, String role) {
        double x = 1 + index * cw;
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setTextBaseline(VPos.CENTER);
        gc.setFill(theme.color("ink_soft"));
        gc.setFont(theme.font(cw < 90 ? 8 : 9));
        gc.fillText(caption, x + 5, 9);
        gc.setFill(theme.color(role));
        gc.setFont(theme.bold(cw < 90 ? 12.5 : 15));
        gc.fillText(value, x + 5, h * 0.5 + 2);
    }

    /** A scale bar under the value. {@code mark} draws a tick (pass mark); {@code ghost} a hollow target. */
    private static void bar(GraphicsContext gc, Theme theme, int index, double cw, double h, double fraction,
                            double mark, double ghost, String role, long boil) {
        double x = 1 + index * cw + 5;
        double bw = cw - 10;
        double y = h - 9;
        double f = Math.max(0, Math.min(1, fraction));
        gc.setStroke(theme.color("ink_faint"));
        gc.setLineWidth(1);
        gc.strokeLine(x, y + 2.5, x + bw, y + 2.5);
        gc.setFill(theme.color(role));
        gc.fillRect(x, y, bw * f, 5);
        if (ghost >= 0) {
            double gx = x + bw * Math.max(0, Math.min(1, ghost));
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(1.2);
            gc.strokeLine(gx - 3, y - 4, gx, y - 1);
            gc.strokeLine(gx + 3, y - 4, gx, y - 1);
        }
        if (mark >= 0) {
            double mx = x + bw * mark;
            gc.setStroke(theme.color("ink"));
            gc.setLineWidth(1.6);
            Pencil.line(gc, mx, y - 3, mx, y + 7, 150 + index, boil, 0.2);
        }
    }
}

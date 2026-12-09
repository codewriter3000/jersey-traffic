package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Renewal;
import com.micharski.jerseytraffic.game.WinCheck;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.text.TextAlignment;

/**
 * The readout strip in the top bar: title-block cells (clock, congestion, favorability, funds and,
 * where crashes are modelled, crash risk) over a contract strip showing when the contract closes
 * and whether it would be renewed.
 */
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

    /** Height of the readout cells; the contract strip sits under them. */
    static final double CELL_H = 42;
    /** Height of the whole HUD canvas: readout cells plus the contract strip. */
    static final double HEIGHT = 66;

    /** Readout cells in the HUD: clock, congestion, favorability, funds, and crashes where modelled. */
    static int cells(GameSession s) {
        return s.level().crashSite() >= 0 ? 5 : 4;
    }

    /** Where a readout cell is on the HUD canvas: x, y, width, height. */
    static double[] cellRect(GameSession s, double w, double h, int index) {
        double cell = (w - 2) / cells(s);
        return new double[] {1 + index * cell, 1, cell, Math.min(CELL_H, h - 2) - 1};
    }

    /** Where the contract strip is on the HUD canvas: x, y, width, height. */
    static double[] stripRect(double w, double h) {
        double ch = Math.min(CELL_H, h - 2);
        return new double[] {1, ch, w - 2, h - ch - 1};
    }

    static void draw(GraphicsContext gc, double w, double h, Theme theme, GameSession s, long boil) {
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.3);
        Pencil.rect(gc, 1, 1, w - 2, h - 2, 100, boil, 0.3);
        boolean safety = s.level().crashSite() >= 0;
        int cells = cells(s);
        double ch = Math.min(CELL_H, h - 2);
        double cell = (w - 2) / cells;
        for (int i = 1; i < cells; i++) {
            Pencil.line(gc, 1 + i * cell, 1, 1 + i * cell, ch, 110 + i, boil, 0.3);
        }
        Pencil.line(gc, 1, ch, w - 1, ch, 119, boil, 0.3);
        int favor = WinCheck.displayed(s.favorability());
        int pass = (int) Math.round(s.level().passFavorability());
        double congestion = s.liveCongestion();

        cell(gc, theme, 0, cell, ch, "CLOCK", s.clockLabel(), "ink");
        caption(gc, theme, 0, cell, ch, s.level().corridor().periodAt(s.hourOfDay()).label());

        String congRole = congestion < 35 ? "green" : congestion < 60 ? "amber" : "red";
        cell(gc, theme, 1, cell, ch, "CONGESTION", String.valueOf(Math.round(congestion)), congRole);
        bar(gc, theme, 1, cell, ch, congestion / 100.0, -1, -1, congRole, boil);

        String favRole = favor >= pass ? "green" : "red";
        cell(gc, theme, 2, cell, ch, "FAVOR / " + pass, String.valueOf(favor), favRole);
        bar(gc, theme, 2, cell, ch, s.favorability() / 100.0, pass / 100.0, s.favorabilityTarget() / 100.0,
                favRole, boil);

        double left = s.ledger().remaining();
        cell(gc, theme, 3, cell, ch, "FUNDS", money(left), left < 0 ? "red" : "ink");
        bar(gc, theme, 3, cell, ch, Math.max(0, left) / Math.max(1, s.ledger().budget()), -1, -1, "ink_soft", boil);

        if (safety) {
            int site = s.level().crashSite();
            double now = s.predictedCrashes(site);
            double max = s.level().maxCrashesPerYear();
            double start = Math.max(max, s.startCrashes(site));
            String role = Math.round(now * 10) / 10.0 <= max ? "green" : "red";
            cell(gc, theme, 4, cell, ch, cell < 100 ? "CRASHES/YR" : "CRASHES / YR, MAX " + fmt1(max), fmt1(now), role);
            bar(gc, theme, 4, cell, ch, now / start, max / start, -1, role, boil);
        }

        contractStrip(gc, theme, w, ch, h, s, boil);
    }

    private static String fmt1(double v) {
        return String.format("%.1f", v);
    }

    /**
     * The contract strip: a schedule bar from the start of the contract to its close, with a tick
     * at each midnight, how long is left, and whether the contract would be renewed if it closed now.
     */
    private static void contractStrip(GraphicsContext gc, Theme theme, double w, double top, double h,
                                      GameSession s, long boil) {
        double mid = top + (h - top) / 2 + 1;
        boolean narrow = w < 560;
        double fontSize = narrow ? 8.5 : 9.5;
        double charW = fontSize * 0.62;
        gc.setTextBaseline(VPos.CENTER);

        String closes = (narrow ? "CLOSES " : "CONTRACT CLOSES ") + s.closingLabel();
        double hoursLeft = s.hoursLeft();
        String left = timeLeft(hoursLeft);
        Renewal outlook = s.renewal();
        Renewal.Term miss = outlook.firstShortfall();
        String verdict;
        if (miss == null) {
            verdict = narrow ? "ON TRACK" : "RENEWAL: ON TRACK";
        } else {
            verdict = narrow ? "AT RISK" : "RENEWAL AT RISK: " + miss.shortfall();
        }
        String right = left + "  " + verdict;

        double x0 = 7;
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(theme.color("ink_soft"));
        gc.setFont(theme.font(fontSize));
        gc.fillText(closes, x0, mid);
        double barX = x0 + closes.length() * charW + 10;
        double rightW = right.length() * charW;
        double rx = w - 7 - rightW;
        gc.setFont(theme.bold(fontSize));
        gc.setFill(theme.color(hoursLeft <= 12 ? "amber" : "ink"));
        gc.fillText(left, rx, mid);
        gc.setFill(theme.color(miss == null ? "green" : "red"));
        gc.fillText(verdict, rx + (left.length() + 2) * charW, mid);

        double barW = rx - 10 - barX;
        if (barW < 40) {
            return;
        }
        double by = mid + 1;
        double total = s.durationTicks();
        double f = s.progress();
        gc.setStroke(theme.color("ink_faint"));
        gc.setLineWidth(1);
        gc.strokeRect(barX, by - 2.5, barW, 6);
        gc.setFill(theme.color(hoursLeft <= 12 ? "amber" : "ink_soft"));
        gc.fillRect(barX, by - 2.5, barW * f, 6);
        // Midnights, with the day that starts there.
        gc.setFont(theme.font(7.5));
        gc.setFill(theme.color("ink_soft"));
        gc.setTextBaseline(VPos.BOTTOM);
        gc.setStroke(theme.color("ink"));
        gc.fillText(s.dayNameAt(0).substring(0, narrow ? 1 : 3), barX + 2, by - 3);
        for (long t : s.midnights()) {
            double tx = barX + barW * t / total;
            gc.strokeLine(tx, by - 4, tx, by + 5);
            gc.fillText(s.dayNameAt(t).substring(0, narrow ? 1 : 3), tx + 2, by - 3);
        }
        // Now.
        double nx = barX + barW * f;
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.6);
        Pencil.line(gc, nx, by - 5, nx, by + 6, 160, boil, 0.2);
        gc.setTextBaseline(VPos.CENTER);
    }

    /** "3d 14h LEFT", "5h 20m LEFT", "CLOSED" */
    static String timeLeft(double hours) {
        if (hours <= 0) {
            return "CLOSED";
        }
        long minutes = (long) Math.ceil(hours * 60);
        long d = minutes / (24 * 60);
        long hh = (minutes / 60) % 24;
        long mm = minutes % 60;
        if (d > 0) {
            return d + "d " + hh + "h LEFT";
        }
        return hh + "h " + (mm < 10 ? "0" : "") + mm + "m LEFT";
    }

    /** Small text under a cell's value. */
    private static void caption(GraphicsContext gc, Theme theme, int index, double cw, double h, String text) {
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setTextBaseline(VPos.CENTER);
        gc.setFill(theme.color("ink_soft"));
        gc.setFont(theme.font(cw < 90 ? 7.5 : 8.5));
        gc.fillText(text, 1 + index * cw + 5, h - 6);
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

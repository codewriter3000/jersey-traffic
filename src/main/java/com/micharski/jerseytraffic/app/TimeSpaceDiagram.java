package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.sim.SimConfig;
import com.micharski.jerseytraffic.sim.StageTiming;
import com.micharski.jerseytraffic.sim.Turn;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.text.TextAlignment;

/**
 * The traffic engineer's time-space diagram: one row per signal (spaced by travel time), time
 * across. Thick bars are main-street green. The slanted lines show a platoon leaving the first
 * green in each direction; where they land on a bar, the wave gets through.
 */
final class TimeSpaceDiagram {

    private TimeSpaceDiagram() {
    }

    /**
     * @param plans      plan to draw for each signal (drafts), or null where there is no signal
     * @param selected   highlighted row, or -1
     */
    static void draw(GraphicsContext gc, double w, double h, Theme theme, CorridorSpec spec, SimConfig cfg,
                     SignalPlan[] plans, int selected, long boil) {
        draw(gc, w, h, theme, spec, cfg, plans, new IntersectionDesign[plans.length], selected, boil);
    }

    /**
     * When the eastbound through traffic at a signal has its green: seconds after the plan's
     * offset that it starts, and how long it lasts. On a signal with stages of the player's own
     * that is the through group's window, which a leading left-turn stage pushes back.
     */
    private static int[] green(SignalPlan p, IntersectionDesign design, SimConfig cfg) {
        if (design == null) {
            return new int[] {0, SignalTiming.mainGreenSeconds(p, cfg)};
        }
        return StageTiming.window(design, p, cfg, Direction.EB, Turn.THROUGH);
    }

    /**
     * @param plans      plan to draw for each signal (drafts), or null where there is no signal
     * @param designs    the stages of each signal on a route the player can rebuild; null entries elsewhere
     * @param selected   highlighted row, or -1
     */
    static void draw(GraphicsContext gc, double w, double h, Theme theme, CorridorSpec spec, SimConfig cfg,
                     SignalPlan[] plans, IntersectionDesign[] designs, int selected, long boil) {
        gc.setFill(theme.color("paper"));
        gc.fillRect(0, 0, w, h);
        int n = plans.length;
        double left = 22;
        double right = w - 8;
        double top = 20;
        double bottom = h - 18;
        int[] cum = new int[n];
        for (int i = 1; i < n; i++) {
            cum[i] = cum[i - 1] + spec.segmentTravelSeconds(i - 1);
        }
        int total = Math.max(1, cum[n - 1]);
        int window = 120;
        for (SignalPlan p : plans) {
            if (p != null) {
                window = Math.max(window, 2 * p.cycleSeconds());
            }
        }
        double pxPerSec = (right - left) / window;

        gc.setFont(theme.font(9));
        gc.setTextBaseline(VPos.CENTER);
        gc.setFill(theme.color("ink_soft"));
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("TIME-SPACE DIAGRAM   BAR = MAIN GREEN", left, 8);
        gc.setTextAlign(TextAlignment.RIGHT);
        gc.fillText(window + " s", right, h - 7);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("0", left, h - 7);

        // Time axis as a dimension line.
        gc.setStroke(theme.color("ink_faint"));
        gc.setLineWidth(1);
        for (int t = 0; t <= window; t += 30) {
            double x = left + t * pxPerSec;
            Pencil.line(gc, x, top - 4, x, bottom + 4, 300 + t, boil, 0.3);
        }

        double[] rowY = new double[n];
        for (int i = 0; i < n; i++) {
            rowY[i] = top + (bottom - top) * cum[i] / (double) total;
        }

        // Progression lines: eastbound from the first signal, westbound from the last.
        gc.save();
        gc.beginPath();
        gc.rect(left, top - 6, right - left, bottom - top + 12);
        gc.clip();
        gc.setLineWidth(1.1);
        if (plans[0] != null) {
            gc.setStroke(theme.color("blue"));
            SignalPlan p = plans[0];
            int lead = green(p, designs[0], cfg)[0];
            for (int k = -2; k * p.cycleSeconds() < window; k++) {
                double t0 = p.offsetSeconds() + lead + (double) k * p.cycleSeconds();
                Pencil.dashed(gc, left + t0 * pxPerSec, rowY[0], left + (t0 + total) * pxPerSec, rowY[n - 1], 5, 3,
                        400 + k, boil, 0.3);
            }
        }
        if (plans[n - 1] != null) {
            gc.setStroke(theme.color("amber"));
            SignalPlan p = plans[n - 1];
            int lead = green(p, designs[n - 1], cfg)[0];
            for (int k = -2; k * p.cycleSeconds() < window; k++) {
                double t0 = p.offsetSeconds() + lead + (double) k * p.cycleSeconds();
                Pencil.dashed(gc, left + t0 * pxPerSec, rowY[n - 1], left + (t0 + total) * pxPerSec, rowY[0], 5, 3,
                        500 + k, boil, 0.3);
            }
        }

        for (int i = 0; i < n; i++) {
            double y = rowY[i];
            gc.setStroke(theme.color("red", 0.55));
            gc.setLineWidth(1.2);
            gc.strokeLine(left, y, right, y);
            SignalPlan p = plans[i];
            if (p == null) {
                continue;
            }
            int[] green = green(p, designs[i], cfg);
            gc.setStroke(theme.color("green"));
            gc.setLineWidth(i == selected ? 6 : 4);
            for (int k = -1; k * p.cycleSeconds() < window; k++) {
                double t0 = p.offsetSeconds() + green[0] + (double) k * p.cycleSeconds();
                gc.strokeLine(left + t0 * pxPerSec, y, left + (t0 + green[1]) * pxPerSec, y);
            }
        }
        gc.restore();

        gc.setTextAlign(TextAlignment.CENTER);
        for (int i = 0; i < n; i++) {
            gc.setFont(i == selected ? theme.bold(11) : theme.font(10));
            gc.setFill(theme.color(i == selected ? "blue" : "ink"));
            gc.fillText(plans[i] == null ? "O" : String.valueOf(i + 1), 10, rowY[i]);
        }
        gc.setStroke(theme.color("ink"));
        gc.setLineWidth(1.2);
        Pencil.line(gc, left, top - 6, left, bottom + 6, 600, boil, 0.3);
    }
}

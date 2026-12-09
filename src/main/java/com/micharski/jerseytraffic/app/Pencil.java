package com.micharski.jerseytraffic.app;

import javafx.scene.canvas.GraphicsContext;

/**
 * Hand-drawn strokes for the canvas: straight lines get a slight wobble that is re-rolled
 * every few flipbook frames ("boil"), the way a pencil line jitters between animation cels.
 * Purely cosmetic and deterministic for a given key and boil step.
 */
final class Pencil {

    private Pencil() {
    }

    private static double noise(long key, long step, long k) {
        long h = key * 0x9E3779B97F4A7C15L ^ step * 0xC2B2AE3D27D4EB4FL ^ k * 0x165667B19E3779F9L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return ((h >>> 11) * 0x1.0p-53) * 2.0 - 1.0;
    }

    /** A wobbly line in screen pixels. Uses the context's current stroke and line width. */
    static void line(GraphicsContext gc, double x1, double y1, double x2, double y2, long key, long boil,
                     double wobble) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double length = Math.hypot(dx, dy);
        if (length < 0.5) {
            return;
        }
        double nx = -dy / length;
        double ny = dx / length;
        int pieces = Math.max(1, Math.min(14, (int) (length / 26)));
        gc.beginPath();
        for (int i = 0; i <= pieces; i++) {
            double t = i / (double) pieces;
            double off = (i == 0 || i == pieces ? 0.45 : 1.0) * wobble * noise(key, boil, i);
            double x = x1 + dx * t + nx * off;
            double y = y1 + dy * t + ny * off;
            if (i == 0) {
                gc.moveTo(x, y);
            } else {
                gc.lineTo(x, y);
            }
        }
        gc.stroke();
    }

    /** A dashed wobbly line. */
    static void dashed(GraphicsContext gc, double x1, double y1, double x2, double y2, double dash, double gap,
                       long key, long boil, double wobble) {
        double length = Math.hypot(x2 - x1, y2 - y1);
        if (length < 0.5) {
            return;
        }
        double ux = (x2 - x1) / length;
        double uy = (y2 - y1) / length;
        int k = 0;
        for (double d = 0; d < length; d += dash + gap) {
            double e = Math.min(length, d + dash);
            line(gc, x1 + ux * d, y1 + uy * d, x1 + ux * e, y1 + uy * e, key + 7919L * (++k), boil, wobble);
        }
    }

    /** Rectangle outline drawn as four separate strokes that overshoot the corners slightly. */
    static void rect(GraphicsContext gc, double x, double y, double w, double h, long key, long boil,
                     double wobble) {
        double o = 1.5;
        line(gc, x - o, y, x + w + o, y, key + 1, boil, wobble);
        line(gc, x + w, y - o, x + w, y + h + o, key + 2, boil, wobble);
        line(gc, x + w + o, y + h, x - o, y + h, key + 3, boil, wobble);
        line(gc, x, y + h + o, x, y - o, key + 4, boil, wobble);
    }

    /** Circle drawn as a slightly uneven closed loop. */
    static void circle(GraphicsContext gc, double cx, double cy, double r, long key, long boil, double wobble) {
        int pieces = Math.max(12, Math.min(40, (int) (r * 0.9)));
        gc.beginPath();
        for (int i = 0; i <= pieces; i++) {
            double a = 2 * Math.PI * i / pieces;
            double rr = r + wobble * noise(key, boil, i % pieces);
            double x = cx + Math.cos(a) * rr;
            double y = cy + Math.sin(a) * rr;
            if (i == 0) {
                gc.moveTo(x, y);
            } else {
                gc.lineTo(x, y);
            }
        }
        gc.closePath();
        gc.stroke();
    }

    /** Diagonal pencil hatching clipped to a rectangle. */
    static void hatch(GraphicsContext gc, double x, double y, double w, double h, double spacing, long key,
                      long boil) {
        if (w <= 0 || h <= 0) {
            return;
        }
        gc.save();
        gc.beginPath();
        gc.rect(x, y, w, h);
        gc.clip();
        int k = 0;
        for (double d = -h; d < w; d += spacing) {
            line(gc, x + d, y + h, x + d + h, y, key + 31L * (++k), boil, 0.5);
        }
        gc.restore();
    }
}

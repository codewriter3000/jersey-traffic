package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.viz.MapGeometry.Bounds;

/** Pan and zoom of the map canvas: converts between world units and canvas pixels. */
final class Camera {

    private double centerX;
    private double centerY;
    private double zoom = 1.0;
    private double viewWidth = 1;
    private double viewHeight = 1;
    private double fitZoom = 1.0;
    private Bounds bounds = new Bounds(0, 0, 1, 1);
    private boolean userMoved;
    private boolean fitted;
    private double homeX;
    private double homeY;
    private double homeSpan = Double.NaN;
    private double homeHeight;
    private double glideX = Double.NaN;
    private double glideY;
    private double glideZoom = Double.NaN;
    /** Canvas pixels at the top and bottom that overlays cover; the map is framed between them. */
    private double insetTop;
    private double insetBottom;

    void setView(double width, double height) {
        setView(width, height, 0, 0);
    }

    /**
     * Sets the canvas size and the bands at its top and bottom that overlays (key map, zoom
     * buttons, title block, legend) cover. Fitting, opening and clamping all frame the map in
     * the clear band between them.
     */
    void setView(double width, double height, double top, double bottom) {
        this.viewWidth = Math.max(1, width);
        this.viewHeight = Math.max(1, height);
        boolean roomy = viewHeight - top - bottom >= viewHeight * 0.5;
        this.insetTop = roomy ? Math.max(0, top) : 0;
        this.insetBottom = roomy ? Math.max(0, bottom) : 0;
        fitZoom = Math.min(viewWidth / bounds.width(), usableHeight() / bounds.height());
        if (fitted) {
            fit();
        } else if (!userMoved) {
            home();
        } else {
            clamp();
        }
    }

    private double usableHeight() {
        return Math.max(1, viewHeight - insetTop - insetBottom);
    }

    /** Canvas y of the middle of the clear band; world {@code centerY} is drawn there. */
    private double bandMiddle() {
        return insetTop + usableHeight() / 2;
    }

    /**
     * The view to open on: centred on a point, showing about {@code span} world units across,
     * zoomed out further (by up to a quarter) if that lets {@code height} world units fit the clear band.
     */
    void setHome(double worldX, double worldY, double span, double height) {
        homeX = worldX;
        homeY = worldY;
        homeSpan = span;
        homeHeight = height;
        if (!userMoved && !fitted) {
            home();
        }
    }

    private void home() {
        if (Double.isNaN(homeSpan)) {
            fit();
            fitted = false;
            return;
        }
        double across = viewWidth / homeSpan;
        double tall = homeHeight > 0 ? usableHeight() / homeHeight : across;
        zoom = Math.max(fitZoom, Math.min(maxZoom(), Math.min(across, Math.max(tall, across * 0.75))));
        centerX = homeX;
        centerY = homeY;
        clamp();
    }

    private double maxZoom() {
        // Close enough to read the pavement markings round a single car.
        return Math.max(fitZoom * 6, 10.0);
    }

    /** Starts a smooth pan to a point; {@link #step} moves the view a little each frame. */
    void glideTo(double worldX, double worldY) {
        glideX = worldX;
        glideY = worldY;
        glideZoom = Double.NaN;
        userMoved = true;
        fitted = false;
    }

    /**
     * Starts a smooth pan to a point that also closes in until about {@code span} world units
     * show across the view. It never zooms out: a view already closer keeps its zoom.
     */
    void glideTo(double worldX, double worldY, double span) {
        glideTo(worldX, worldY);
        double want = Math.min(maxZoom(), viewWidth / span);
        glideZoom = want > zoom ? want : Double.NaN;
    }

    /**
     * Glides to a point and to the zoom that shows about {@code span} world units across,
     * closer or further out than now.
     */
    void glideToSpan(double worldX, double worldY, double span) {
        glideTo(worldX, worldY);
        glideZoom = Math.max(fitZoom * 0.9, Math.min(maxZoom(), viewWidth / span));
    }

    /** Where the view is: enough to put it back exactly. */
    record View(double centerX, double centerY, double zoom, boolean userMoved, boolean fitted) {
    }

    View view() {
        return new View(centerX, centerY, zoom, userMoved, fitted);
    }

    /** Puts the view back where it was, at once. */
    void restore(View v) {
        centerX = v.centerX();
        centerY = v.centerY();
        zoom = v.zoom();
        userMoved = v.userMoved();
        fitted = v.fitted();
        glideX = Double.NaN;
        glideZoom = Double.NaN;
        if (fitted) {
            fit();
        } else if (!userMoved) {
            // Never moved from the opening view: open it again for the window as it is now.
            home();
        } else {
            clamp();
        }
    }

    /** Advances a glide. Returns true if the view moved. */
    boolean step(double dtSeconds) {
        if (Double.isNaN(glideX)) {
            return false;
        }
        double k = 1 - Math.exp(-dtSeconds * 9);
        if (!Double.isNaN(glideZoom)) {
            zoom += (glideZoom - zoom) * k;
            if (Math.abs(glideZoom - zoom) < 0.004 * zoom) {
                zoom = glideZoom;
                glideZoom = Double.NaN;
            }
        }
        // Aim for the nearest view that stays on the sheet, so the glide always ends.
        double tx = clampX(glideX);
        double ty = clampY(glideY);
        centerX += (tx - centerX) * k;
        centerY += (ty - centerY) * k;
        if (Double.isNaN(glideZoom) && Math.abs(tx - centerX) * zoom < 0.5 && Math.abs(ty - centerY) * zoom < 0.5) {
            centerX = tx;
            centerY = ty;
            glideX = Double.NaN;
        }
        return true;
    }

    /** Left and right edges of the visible area, world units. */
    double visibleMinX() {
        return wx(0);
    }

    double visibleMaxX() {
        return wx(viewWidth);
    }

    /** Top and bottom of the clear band between the overlays, world units. */
    double visibleMinY() {
        return wy(insetTop);
    }

    double visibleMaxY() {
        return wy(viewHeight - insetBottom);
    }

    /** Canvas pixels the overlays cover at the top and at the bottom. */
    double insetTop() {
        return insetTop;
    }

    double insetBottom() {
        return insetBottom;
    }

    Bounds bounds() {
        return bounds;
    }

    void setBounds(Bounds b) {
        this.bounds = b;
        setView(viewWidth, viewHeight);
    }

    /** Shows the whole corridor, and keeps showing all of it if the window changes size. */
    void fit() {
        zoom = fitZoom;
        centerX = (bounds.minX() + bounds.maxX()) / 2;
        centerY = (bounds.minY() + bounds.maxY()) / 2;
        fitted = true;
        glideX = Double.NaN;
    }

    double zoom() {
        return zoom;
    }

    double sx(double worldX) {
        return (worldX - centerX) * zoom + viewWidth / 2;
    }

    double sy(double worldY) {
        return (worldY - centerY) * zoom + bandMiddle();
    }

    double wx(double screenX) {
        return (screenX - viewWidth / 2) / zoom + centerX;
    }

    double wy(double screenY) {
        return (screenY - bandMiddle()) / zoom + centerY;
    }

    void panPixels(double dx, double dy) {
        centerX -= dx / zoom;
        centerY -= dy / zoom;
        userMoved = true;
        fitted = false;
        glideX = Double.NaN;
        clamp();
    }

    /** Zooms by {@code factor}, keeping the world point under a screen position fixed. */
    void zoomAt(double screenX, double screenY, double factor) {
        double wx = wx(screenX);
        double wy = wy(screenY);
        zoom = Math.max(fitZoom * 0.9, Math.min(maxZoom(), zoom * factor));
        glideZoom = Double.NaN;
        centerX = wx - (screenX - viewWidth / 2) / zoom;
        centerY = wy - (screenY - bandMiddle()) / zoom;
        userMoved = true;
        fitted = false;
        clamp();
    }

    void centerOn(double worldX, double worldY) {
        centerX = worldX;
        centerY = worldY;
        userMoved = true;
        fitted = false;
        glideX = Double.NaN;
        clamp();
    }

    /**
     * Keeps the view on the sheet: no panning past the ends of the map, and a map smaller than
     * the view sits in its middle.
     */
    private void clamp() {
        centerX = clampX(centerX);
        centerY = clampY(centerY);
    }

    private double clampX(double x) {
        return clampAxis(x, bounds.minX(), bounds.maxX(), viewWidth / zoom);
    }

    private double clampY(double y) {
        return clampAxis(y, bounds.minY(), bounds.maxY(), usableHeight() / zoom);
    }

    private static double clampAxis(double center, double min, double max, double visible) {
        if (max - min <= visible) {
            return (min + max) / 2;
        }
        return Math.max(min + visible / 2, Math.min(max - visible / 2, center));
    }
}

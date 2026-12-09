package com.micharski.jerseytraffic.app;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;

/** A canvas that fills whatever space its parent gives it and reports when its size changes. */
final class CanvasPane extends Pane {

    private final Canvas canvas = new Canvas(1, 1);
    private Runnable onResize = () -> { };

    CanvasPane() {
        getChildren().add(canvas);
        setMinSize(0, 0);
    }

    void onResize(Runnable r) {
        this.onResize = r;
    }

    Canvas canvas() {
        return canvas;
    }

    GraphicsContext gc() {
        return canvas.getGraphicsContext2D();
    }

    @Override
    protected void layoutChildren() {
        double w = Math.max(1, Math.floor(getWidth()));
        double h = Math.max(1, Math.floor(getHeight()));
        if (w != canvas.getWidth() || h != canvas.getHeight()) {
            canvas.setWidth(w);
            canvas.setHeight(h);
            onResize.run();
        }
    }
}

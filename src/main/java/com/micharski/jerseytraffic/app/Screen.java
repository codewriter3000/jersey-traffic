package com.micharski.jerseytraffic.app;

import javafx.scene.Parent;

/** One full-window screen. The application's frame loop calls {@link #update} on the visible one. */
interface Screen {

    Parent node();

    /**
     * @param dtSeconds    real time since the previous render frame
     * @param flipFrame    flipbook frame counter (fixed-step, {@link JerseyTrafficApp#FLIPBOOK_FPS} per second)
     * @param flipAdvanced true when the flipbook counter moved this frame, so animation should redraw
     */
    void update(double dtSeconds, long flipFrame, boolean flipAdvanced);
}

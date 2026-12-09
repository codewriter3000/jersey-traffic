package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.SignalPlan;

import java.util.ArrayList;
import java.util.List;

/** Scripted play used by the solver test and the calibration workbench. */
public final class Solutions {

    /** Common cycle: about twice the travel time between signals (36-48 s), so offsets can alternate. */
    public static final int CYCLE = 70;

    /** Main-street split per intersection, west to east. CR 613 keeps more side-street green. */
    static final double[] SPLITS = {0.72, 0.54, 0.74, 0.66};

    /** Alternating half-cycle offsets give a green wave in both directions at once. */
    static final int[] OFFSETS = {0, 35, 0, 35};

    private Solutions() {
    }

    /**
     * What a competent signal engineer would do on day one: put every signal on one short
     * cycle, give the state route most of the green, and alternate the offsets so platoons
     * in both directions keep meeting green. Found with {@code Calibrate search}, then rounded
     * to numbers a player would plausibly dial in.
     */
    public static List<GameCommand> knownGoodRetiming(Level level) {
        List<GameCommand> out = new ArrayList<>();
        for (int i = 0; i < level.intersectionCount(); i++) {
            out.add(new GameCommand.Retime(i, new SignalPlan(CYCLE, SPLITS[i], OFFSETS[i])));
        }
        return out;
    }
}

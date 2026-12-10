package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.SignalPlan;

/**
 * Everything a player can do to a running session. The UI, the scripted solver test and any
 * future network layer all drive the game through these values, so a recorded list of
 * (tick, command) pairs replays a session exactly.
 */
public sealed interface GameCommand {

    /** Issue a retiming work order for one signal. */
    record Retime(int intersection, SignalPlan plan) implements GameCommand {
    }

    /** Order a measure at an intersection. */
    record Build(MeasureType type, int intersection) implements GameCommand {
    }

    /** Take red-light cameras back down. */
    record RemoveCameras(int intersection) implements GameCommand {
    }

    /** Rebuild an intersection to a new layout and phasing (routes the player can rebuild only). */
    record Redesign(int intersection, IntersectionDesign design) implements GameCommand {
    }

    /** Outcome of submitting a command. */
    record Result(boolean accepted, String message) {

        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result rejected(String message) {
            return new Result(false, message);
        }
    }

    /** A command with the session tick it was accepted on. */
    record Logged(long tick, GameCommand command) {
    }
}

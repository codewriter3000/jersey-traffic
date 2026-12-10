package com.micharski.jerseytraffic.sim;

/** What a vehicle does at a signalized intersection the player can redesign, and the signal group that serves it. */
public enum Turn {
    LEFT, THROUGH, RIGHT;

    /** Index of the signal group for this turn from an approach direction, 0 to 11. */
    public int group(Direction from) {
        return from.ordinal() * 3 + ordinal();
    }

    /** Bit of that group in a stage's mask. */
    public int bit(Direction from) {
        return 1 << group(from);
    }

    public Movement movement() {
        return switch (this) {
            case LEFT -> Movement.LEFT;
            case THROUGH -> Movement.THROUGH;
            case RIGHT -> Movement.RIGHT;
        };
    }
}

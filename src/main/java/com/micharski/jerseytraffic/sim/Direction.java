package com.micharski.jerseytraffic.sim;

/** Direction of travel of an approach. The state route runs east-west. */
public enum Direction {
    EB, WB, NB, SB;

    public boolean isArterial() {
        return this == EB || this == WB;
    }

    /**
     * Roundabout circulation is counter-clockwise, so an entering vehicle passes the legs in
     * the order west, south, east, north. This is the approach entering at the previous leg.
     */
    Direction previousEntry() {
        return switch (this) {
            case EB -> SB;   // west leg  <- north leg
            case NB -> EB;   // south leg <- west leg
            case WB -> NB;   // east leg  <- south leg
            case SB -> WB;   // north leg <- east leg
        };
    }
}

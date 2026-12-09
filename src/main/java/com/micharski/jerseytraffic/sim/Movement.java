package com.micharski.jerseytraffic.sim;

/** What a vehicle arriving on an approach does at the intersection. */
public enum Movement {
    THROUGH,
    RIGHT,
    /** Left turn made in the intersection (cross streets, and the state route at a roundabout). */
    LEFT,
    /** Left turn on the state route at a signal: leaves by the jughandle before the stop line. */
    JUGHANDLE
}

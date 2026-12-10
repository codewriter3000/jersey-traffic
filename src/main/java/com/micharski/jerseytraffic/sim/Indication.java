package com.micharski.jerseytraffic.sim;

/** What a signal tells one movement. */
public enum Indication {
    RED,
    YELLOW,
    /** Go after giving way: a left turn across oncoming traffic, or a right turn down a slip lane. */
    GREEN_PERMITTED,
    /** Go: nothing that conflicts has a green. */
    GREEN_PROTECTED;

    public boolean green() {
        return this == GREEN_PERMITTED || this == GREEN_PROTECTED;
    }
}

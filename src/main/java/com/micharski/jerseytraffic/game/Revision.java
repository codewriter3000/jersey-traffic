package com.micharski.jerseytraffic.game;

/**
 * One line of the drawing's revision table: every order the player issues and every
 * consequence that follows is recorded here in order.
 *
 * @param number   1-based sequence number
 * @param tick     session tick it happened on
 * @param when     clock label, e.g. "TUE 07:30"
 * @param kind     what sort of entry this is
 * @param text     description as shown in the table
 * @param amount   dollars charged (0 if none)
 */
public record Revision(int number, long tick, String when, Kind kind, String text, double amount) {

    /** Category of a revision-table entry. */
    public enum Kind { WORK_ORDER, MEASURE, COMPLETION, COST_OVERRUN, PUSHBACK, NOTE, CRASH, RENEWAL }

    /** Entries printed in red: money lost, opposition, crashes. */
    public boolean bad() {
        return kind == Kind.COST_OVERRUN || kind == Kind.PUSHBACK || kind == Kind.CRASH;
    }

    /** Revision letters as on a drawing: A, B, ... Z, AA, AB ... */
    public String letter() {
        StringBuilder sb = new StringBuilder();
        int n = number;
        while (n > 0) {
            n--;
            sb.insert(0, (char) ('A' + n % 26));
            n /= 26;
        }
        return sb.toString();
    }
}

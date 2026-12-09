package com.micharski.jerseytraffic.game;

import java.util.ArrayList;
import java.util.List;

/**
 * Whether the State renews the contract: every term must be met when it closes. Evaluated live
 * for the outlook on the top bar, and once more at the close for the report card.
 *
 * @param renewed true when every term is met
 * @param terms   the level's renewal terms, in the order they are printed
 */
public record Renewal(boolean renewed, List<Term> terms) {

    /**
     * One renewal term.
     *
     * @param label    what is measured, e.g. "PUBLIC FAVORABILITY"
     * @param required the bar, e.g. "65 OR MORE"
     * @param actual   where it stands, e.g. "58"
     * @param shortfall the one-line reason it is not met, for the top bar, e.g. "FAVOR 58 < 65"
     */
    public record Term(String label, String required, String actual, boolean met, String shortfall) {
    }

    public Renewal {
        terms = List.copyOf(terms);
    }

    /** The first unmet term, or null when the contract would be renewed. */
    public Term firstShortfall() {
        for (Term t : terms) {
            if (!t.met()) {
                return t;
            }
        }
        return null;
    }

    static Renewal evaluate(GameSession s) {
        Level level = s.level();
        List<Term> terms = new ArrayList<>();
        int favor = WinCheck.displayed(s.favorability());
        int pass = (int) Math.round(level.passFavorability());
        terms.add(new Term("PUBLIC FAVORABILITY", pass + " OR MORE", String.valueOf(favor),
                WinCheck.evaluate(s.favorability(), level.passFavorability()) == WinCheck.Verdict.PASS,
                "FAVOR " + favor + " < " + pass));
        if (level.crashSite() >= 0) {
            int i = level.crashSite();
            double predicted = s.predictedCrashes(i);
            String name = level.corridor().intersections().get(i).name();
            // Compared as printed, to one decimal, so the verdict never contradicts the figure.
            double shown = Math.round(predicted * 10) / 10.0;
            terms.add(new Term("PREDICTED CRASHES AT " + name, perYear(level.maxCrashesPerYear()) + " OR FEWER",
                    perYear(shown), shown <= level.maxCrashesPerYear() + 1e-9,
                    String.format("CRASHES %.1f/YR > %.1f", shown, level.maxCrashesPerYear())));
        }
        boolean renewed = terms.stream().allMatch(Term::met);
        return new Renewal(renewed, terms);
    }

    /** "13.9 A YEAR" */
    public static String perYear(double crashes) {
        return String.format("%.1f A YEAR", crashes);
    }
}

package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.WinCheck.Verdict;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WinCheckTest {

    @Test
    void passesAtOrAboveThePassMark() {
        assertEquals(Verdict.PASS, WinCheck.evaluate(65.0, 65));
        assertEquals(Verdict.PASS, WinCheck.evaluate(91.2, 65));
        assertEquals(Verdict.FAIL, WinCheck.evaluate(64.0, 65));
        assertEquals(Verdict.FAIL, WinCheck.evaluate(0.0, 65));
    }

    @Test
    void theStampAlwaysAgreesWithTheNumberPrintedUnderIt() {
        // 64.5 prints as 65, so it must pass; 64.49 prints as 64, so it must fail.
        assertEquals(65, WinCheck.displayed(64.5));
        assertEquals(Verdict.PASS, WinCheck.evaluate(64.5, 65));
        assertEquals(64, WinCheck.displayed(64.49));
        assertEquals(Verdict.FAIL, WinCheck.evaluate(64.49, 65));
    }

    @Test
    void displayedScoreStaysWithinZeroToOneHundred() {
        assertEquals(0, WinCheck.displayed(-12));
        assertEquals(100, WinCheck.displayed(140));
    }

    @Test
    void levelOnePassMarkIsReachableButNotTrivial() {
        Level level = Level.load("level1");
        assertEquals(Verdict.FAIL, WinCheck.evaluate(level.startFavorability(), level.passFavorability()),
                "doing nothing from the starting opinion must not already be a pass");
        assertEquals(Verdict.PASS, WinCheck.evaluate(100, level.passFavorability()));
    }
}

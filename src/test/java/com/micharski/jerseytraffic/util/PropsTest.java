package com.micharski.jerseytraffic.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PropsTest {

    private final Props p = Props.of("test.properties", Map.of(
            "name", "RTE 61", "lanes", "2", "split", "0.55", "list", "a, b ,c", "nums", "1, 2.5, 3",
            "flag", "true", "bad", "x1"));

    @Test
    void readsTypedValues() {
        assertEquals("RTE 61", p.string("name"));
        assertEquals(2, p.integer("lanes"));
        assertEquals(0.55, p.number("split"), 1e-12);
        assertEquals(List.of("a", "b", "c"), p.list("list"));
        assertArrayEquals(new double[] {1, 2.5, 3}, p.numbers("nums"), 1e-12);
        assertTrue(p.bool("flag"));
        assertEquals(7, p.integer("absent", 7));
    }

    @Test
    void errorsNameTheFileAndTheKey() {
        IllegalStateException missing = assertThrows(IllegalStateException.class, () -> p.string("nope"));
        assertTrue(missing.getMessage().contains("test.properties") && missing.getMessage().contains("nope"));
        assertThrows(IllegalStateException.class, () -> p.number("bad"));
        assertThrows(IllegalStateException.class, () -> p.integer("split"));
        assertThrows(IllegalStateException.class, () -> p.bool("name"));
    }

    @Test
    void overridesLeaveTheOriginalUntouched() {
        Props q = p.with("lanes", "3");
        assertEquals(3, q.integer("lanes"));
        assertEquals(2, p.integer("lanes"));
    }

    @Test
    void shippedConfigFilesLoad() {
        for (String f : List.of("config/sim.properties", "config/congestion.properties",
                "config/favorability.properties", "config/measures.properties", "levels/level1.properties")) {
            assertTrue(Props.load(f).asMap().size() > 3, f);
        }
        assertThrows(IllegalStateException.class, () -> Props.load("config/missing.properties"));
    }
}

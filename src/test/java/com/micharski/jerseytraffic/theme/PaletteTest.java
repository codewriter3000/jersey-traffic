package com.micharski.jerseytraffic.theme;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaletteTest {

    private final Palette palette = Palette.load();

    @Test
    void hexRoundTrips() {
        assertEquals("#ede0bf", Rgb.parse("#EDE0BF").hex().toLowerCase());
    }

    @Test
    void invertingLightnessTwiceReturnsTheColour() {
        Rgb c = Rgb.parse("#2E5C88");
        Rgb back = c.invertLightness().invertLightness();
        assertTrue(Math.abs(c.r() - back.r()) <= 2 && Math.abs(c.g() - back.g()) <= 2
                && Math.abs(c.b() - back.b()) <= 2);
    }

    @Test
    void bothThemesDefineTheSameRoles() {
        assertEquals(palette.roles(ThemeMode.LIGHT).keySet(), palette.roles(ThemeMode.DARK).keySet());
        assertTrue(palette.roles(ThemeMode.LIGHT).keySet().containsAll(
                Set.of("paper", "ink", "grid", "road", "red", "green", "amber", "blue", "stamp_pass", "stamp_fail")));
    }

    @Test
    void lightIsCreamPaperWithDarkInkAndDarkIsTheInverse() {
        assertTrue(palette.color("paper", ThemeMode.LIGHT).luminance() > 0.6);
        assertTrue(palette.color("ink", ThemeMode.LIGHT).luminance() < 0.1);
        assertTrue(palette.color("paper", ThemeMode.DARK).luminance() < 0.15);
        assertTrue(palette.color("ink", ThemeMode.DARK).luminance() > 0.5);
    }

    @Test
    void inkIsReadableOnPaperInBothThemes() {
        for (ThemeMode mode : ThemeMode.values()) {
            Rgb paper = palette.color("paper", mode);
            assertTrue(palette.color("ink", mode).contrast(paper) >= 7.0, mode + " ink");
            for (String role : new String[] {"red", "green", "blue", "amber", "ink_soft"}) {
                assertTrue(palette.color(role, mode).contrast(paper) >= 3.0, mode + " " + role);
            }
        }
    }

    @Test
    void darkOverrideWins() {
        assertEquals("#05070d", palette.color("night", ThemeMode.DARK).hex().toLowerCase());
    }

    @Test
    void cssDefinesEveryRoleAsALookedUpColour() {
        String css = palette.toCss(ThemeMode.DARK);
        for (String role : palette.roles(ThemeMode.DARK).keySet()) {
            assertTrue(css.contains(Palette.cssName(role) + ": #"), role);
        }
        assertEquals("-jt-paper-shade", Palette.cssName("paper_shade"));
    }

    /** The theme must stay a skin: the stylesheet may only use palette names, never its own colours. */
    @Test
    void stylesheetContainsNoColourLiteralsAndOnlyKnownRoles() throws IOException {
        String css;
        try (InputStream in = Palette.class.getResourceAsStream("/com/micharski/jerseytraffic/skin/skin.css")) {
            assertNotNull(in, "skin.css is bundled");
            css = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
        }
        assertFalse(Pattern.compile("#[0-9a-fA-F]{3,8}\\b").matcher(css).find(), "hex colour in skin.css");
        assertFalse(Pattern.compile("\\b(rgba?|hsba?|derive|ladder)\\s*\\(").matcher(css).find(),
                "colour function in skin.css");
        assertFalse(Pattern.compile(":\\s*(white|black|gray|grey|red|green|blue|yellow|orange)\\b").matcher(css)
                .find(), "named colour in skin.css");
        Set<String> known = new java.util.HashSet<>();
        for (String role : palette.roles(ThemeMode.LIGHT).keySet()) {
            known.add(Palette.cssName(role));
        }
        Matcher m = Pattern.compile("-jt-[a-z-]+").matcher(css);
        while (m.find()) {
            assertTrue(known.contains(m.group()), "skin.css uses unknown palette role " + m.group());
        }
    }
}

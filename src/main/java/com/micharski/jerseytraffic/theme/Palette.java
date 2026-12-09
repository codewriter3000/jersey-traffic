package com.micharski.jerseytraffic.theme;

import com.micharski.jerseytraffic.util.Props;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The single source of colour for both themes, read from {@code skin/palette.properties}.
 * The file lists light-theme colours by role; dark colours are those with lightness inverted
 * unless a role carries an explicit {@code .dark} override.
 */
public final class Palette {

    public static final String RESOURCE = "skin/palette.properties";
    private static final String DARK_SUFFIX = ".dark";

    private final Map<String, Rgb> light = new TreeMap<>();
    private final Map<String, Rgb> dark = new TreeMap<>();

    private Palette(Props p) {
        for (Map.Entry<String, String> e : p.asMap().entrySet()) {
            if (!e.getKey().endsWith(DARK_SUFFIX)) {
                Rgb c = Rgb.parse(e.getValue());
                light.put(e.getKey(), c);
                dark.put(e.getKey(), c.invertLightness());
            }
        }
        for (Map.Entry<String, String> e : p.asMap().entrySet()) {
            if (e.getKey().endsWith(DARK_SUFFIX)) {
                String role = e.getKey().substring(0, e.getKey().length() - DARK_SUFFIX.length());
                if (!light.containsKey(role)) {
                    throw new IllegalStateException(p.source() + ": '" + e.getKey() + "' overrides an undefined role");
                }
                dark.put(role, Rgb.parse(e.getValue()));
            }
        }
    }

    public static Palette load() {
        return new Palette(Props.load(RESOURCE));
    }

    public static Palette from(Props p) {
        return new Palette(p);
    }

    public Rgb color(String role, ThemeMode mode) {
        Rgb c = (mode == ThemeMode.LIGHT ? light : dark).get(role);
        if (c == null) {
            throw new IllegalArgumentException("no palette role '" + role + "'");
        }
        return c;
    }

    public Map<String, Rgb> roles(ThemeMode mode) {
        return Collections.unmodifiableMap(mode == ThemeMode.LIGHT ? light : dark);
    }

    /** CSS variable name the skin stylesheet uses for a role: {@code paper_shade -> -jt-paper-shade}. */
    public static String cssName(String role) {
        return "-jt-" + role.replace('_', '-');
    }

    /**
     * Inline style that defines every role as a JavaFX looked-up colour. Set on the scene root;
     * {@code skin.css} refers only to these names and contains no colour literals of its own.
     */
    public String toCss(ThemeMode mode) {
        Map<String, String> ordered = new LinkedHashMap<>();
        for (Map.Entry<String, Rgb> e : roles(mode).entrySet()) {
            ordered.put(cssName(e.getKey()), e.getValue().hex());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : ordered.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("; ");
        }
        return sb.toString().trim();
    }
}

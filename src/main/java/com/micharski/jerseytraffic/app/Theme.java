package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.theme.Palette;
import com.micharski.jerseytraffic.theme.Rgb;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.scene.Parent;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runtime skin: feeds the central {@link Palette} to the JavaFX stylesheet (as looked-up
 * colours on the scene root) and to canvas drawing (as {@link Color}s). Holds no game state.
 */
public final class Theme {

    public static final String FONT_FAMILY = "Overpass Mono";
    private static final String FONT_DIR = "/com/micharski/jerseytraffic/fonts/";
    private static final String STYLESHEET = "/com/micharski/jerseytraffic/skin/skin.css";

    private final Palette palette = Palette.load();
    private final Map<ThemeMode, Map<String, Color>> cache = new EnumMap<>(ThemeMode.class);
    private final List<Runnable> listeners = new ArrayList<>();
    private ThemeMode mode = ThemeMode.LIGHT;
    private Parent root;
    private String loadedFamily = FONT_FAMILY;

    public Theme() {
        for (String file : new String[] {"OverpassMono-Regular.ttf", "OverpassMono-SemiBold.ttf",
                "OverpassMono-Bold.ttf"}) {
            Font f = Font.loadFont(Theme.class.getResourceAsStream(FONT_DIR + file), 12);
            if (f == null) {
                System.err.println("WARNING: could not load bundled font " + file);
            } else if (file.contains("Regular")) {
                loadedFamily = f.getFamily();
            }
        }
        for (ThemeMode m : ThemeMode.values()) {
            Map<String, Color> colors = new HashMap<>();
            for (Map.Entry<String, Rgb> e : palette.roles(m).entrySet()) {
                colors.put(e.getKey(), Color.rgb(e.getValue().r(), e.getValue().g(), e.getValue().b()));
            }
            cache.put(m, colors);
        }
    }

    /** Attaches the skin to the scene root. Call once. */
    public void install(Parent sceneRoot) {
        this.root = sceneRoot;
        sceneRoot.getStylesheets().add(Theme.class.getResource(STYLESHEET).toExternalForm());
        sceneRoot.getStyleClass().add("jt-root");
        applyCss();
    }

    private void applyCss() {
        if (root != null) {
            root.setStyle(palette.toCss(mode) + " -fx-font-family: \"" + loadedFamily + "\";");
        }
    }

    public ThemeMode mode() {
        return mode;
    }

    public void setMode(ThemeMode newMode) {
        if (newMode != mode) {
            mode = newMode;
            applyCss();
            for (Runnable r : List.copyOf(listeners)) {
                r.run();
            }
        }
    }

    public void toggle() {
        setMode(mode.other());
    }

    /** Runs after every theme switch, so canvases can repaint. */
    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    public Color color(String role) {
        Color c = cache.get(mode).get(role);
        if (c == null) {
            throw new IllegalArgumentException("no palette role '" + role + "'");
        }
        return c;
    }

    public Color color(String role, double alpha) {
        Color c = color(role);
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    }

    public Font font(double size) {
        return Font.font(loadedFamily, size);
    }

    public Font bold(double size) {
        return Font.font(loadedFamily, FontWeight.BOLD, size);
    }

    public String fontFamily() {
        return loadedFamily;
    }
}

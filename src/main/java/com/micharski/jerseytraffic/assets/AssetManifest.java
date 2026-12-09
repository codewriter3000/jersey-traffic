package com.micharski.jerseytraffic.assets;

import com.micharski.jerseytraffic.util.Props;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The asset manifest: one row per sprite, read from {@code assets/manifest.csv}.
 * Code asks for sprites by logical name only, so final art is dropped in by replacing a
 * file (or pointing a row at a new file) without touching Java. Plain Java, no JavaFX.
 */
public final class AssetManifest {

    public static final String RESOURCE = "assets/manifest.csv";
    public static final String SPRITE_DIR = "assets/sprites/";
    private static final String HEADER = "name,file,frame_width,frame_height,frames,fps,tint,dark_file";

    /** How a sprite follows the theme. */
    public enum Tint {
        /** Drawn in pencil: lightness is inverted in the dark theme unless a dark file is given. */
        INK,
        /** Colours are part of the art and stay as drawn. */
        NONE
    }

    /**
     * One sprite sheet: {@code frames} cells of {@code frameWidth x frameHeight} laid left to right.
     *
     * @param fps      flipbook rate; 0 means the frame is picked by game state, not by time
     * @param darkFile optional replacement sheet for the dark theme, or empty
     */
    public record Sprite(String name, String file, int frameWidth, int frameHeight, int frames, double fps,
                         Tint tint, String darkFile) {

        public Sprite {
            if (name.isBlank() || file.isBlank()) {
                throw new IllegalArgumentException("sprite needs a name and a file");
            }
            if (frameWidth <= 0 || frameHeight <= 0 || frames <= 0 || fps < 0) {
                throw new IllegalArgumentException("bad size, frame count or fps for sprite '" + name + "'");
            }
        }

        public int sheetWidth() {
            return frameWidth * frames;
        }

        public boolean animated() {
            return fps > 0 && frames > 1;
        }

        /** Frame shown after {@code seconds} of animation time, looping. */
        public int frameAt(double seconds) {
            if (!animated()) {
                return 0;
            }
            return (int) Math.floorMod((long) Math.floor(seconds * fps + 1e-9), (long) frames);
        }

        /** Frame shown after {@code seconds}, holding on the last frame instead of looping. */
        public int frameAtOnce(double seconds) {
            if (!animated()) {
                return 0;
            }
            return (int) Math.max(0, Math.min(frames - 1, Math.floor(seconds * fps + 1e-9)));
        }

        public String resourcePath() {
            return Props.ROOT + SPRITE_DIR + file;
        }

        public String darkResourcePath() {
            return darkFile.isEmpty() ? null : Props.ROOT + SPRITE_DIR + darkFile;
        }
    }

    private final Map<String, Sprite> sprites = new LinkedHashMap<>();

    private AssetManifest() {
    }

    public static AssetManifest load() {
        String path = Props.ROOT + RESOURCE;
        try (InputStream in = AssetManifest.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            return parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
    }

    public static AssetManifest parse(BufferedReader reader) throws IOException {
        AssetManifest m = new AssetManifest();
        String line;
        int lineNo = 0;
        boolean headerSeen = false;
        while ((line = reader.readLine()) != null) {
            lineNo++;
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (!headerSeen) {
                if (!t.replace(" ", "").equals(HEADER)) {
                    throw new IllegalStateException("manifest line " + lineNo + ": header must be " + HEADER);
                }
                headerSeen = true;
                continue;
            }
            String[] c = t.split(",", -1);
            if (c.length != 8) {
                throw new IllegalStateException("manifest line " + lineNo + ": expected 8 columns, got " + c.length);
            }
            try {
                Sprite s = new Sprite(c[0].trim(), c[1].trim(), Integer.parseInt(c[2].trim()),
                        Integer.parseInt(c[3].trim()), Integer.parseInt(c[4].trim()), Double.parseDouble(c[5].trim()),
                        Tint.valueOf(c[6].trim().toUpperCase(java.util.Locale.ROOT)), c[7].trim());
                if (m.sprites.put(s.name(), s) != null) {
                    throw new IllegalStateException("manifest line " + lineNo + ": duplicate sprite '" + s.name() + "'");
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("manifest line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        if (!headerSeen) {
            throw new IllegalStateException("manifest is empty");
        }
        return m;
    }

    public Sprite sprite(String name) {
        Sprite s = sprites.get(name);
        if (s == null) {
            throw new IllegalArgumentException("no sprite '" + name + "' in " + RESOURCE);
        }
        return s;
    }

    public boolean has(String name) {
        return sprites.containsKey(name);
    }

    public Collection<Sprite> all() {
        return Collections.unmodifiableCollection(sprites.values());
    }
}

package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.assets.AssetManifest;
import com.micharski.jerseytraffic.assets.AssetManifest.Sprite;
import com.micharski.jerseytraffic.assets.AssetManifest.Tint;
import com.micharski.jerseytraffic.theme.Rgb;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.PixelReader;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads every sheet named in the manifest and draws frames from them. Dark-theme versions of
 * pencil ("ink") art are produced here by inverting lightness, unless the manifest names a
 * hand-drawn dark sheet.
 */
public final class Sprites {

    private record Sheet(Sprite spec, Image light, Image dark) {
    }

    private final AssetManifest manifest;
    private final Map<String, Sheet> sheets = new HashMap<>();

    public Sprites(AssetManifest manifest) {
        this.manifest = manifest;
        for (Sprite s : manifest.all()) {
            Image light = load(s, s.resourcePath());
            Image dark;
            if (s.darkResourcePath() != null) {
                dark = load(s, s.darkResourcePath());
            } else if (s.tint() == Tint.INK) {
                dark = invertLightness(light);
            } else {
                dark = light;
            }
            sheets.put(s.name(), new Sheet(s, light, dark));
        }
    }

    private static Image load(Sprite s, String path) {
        try (InputStream in = Sprites.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Sprite '" + s.name() + "': missing file " + path);
            }
            Image image = new Image(in);
            if (image.isError()) {
                throw new IllegalStateException("Sprite '" + s.name() + "': cannot decode " + path);
            }
            if ((int) image.getWidth() != s.sheetWidth() || (int) image.getHeight() != s.frameHeight()) {
                throw new IllegalStateException("Sprite '" + s.name() + "': " + path + " is "
                        + (int) image.getWidth() + "x" + (int) image.getHeight() + " but the manifest says "
                        + s.frames() + " frame(s) of " + s.frameWidth() + "x" + s.frameHeight());
            }
            return image;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Sprite '" + s.name() + "': cannot read " + path, e);
        }
    }

    private static Image invertLightness(Image source) {
        int w = (int) source.getWidth();
        int h = (int) source.getHeight();
        WritableImage out = new WritableImage(w, h);
        PixelReader reader = source.getPixelReader();
        PixelWriter writer = out.getPixelWriter();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = reader.getArgb(x, y);
                int a = argb >>> 24;
                if (a == 0) {
                    writer.setArgb(x, y, 0);
                    continue;
                }
                Rgb c = new Rgb((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF).invertLightness();
                writer.setArgb(x, y, (a << 24) | (c.r() << 16) | (c.g() << 8) | c.b());
            }
        }
        return out;
    }

    public Sprite spec(String name) {
        return manifest.sprite(name);
    }

    public Image sheet(String name, ThemeMode mode) {
        Sheet s = sheets.get(name);
        if (s == null) {
            throw new IllegalArgumentException("no sprite '" + name + "'");
        }
        return mode == ThemeMode.DARK ? s.dark() : s.light();
    }

    /**
     * Draws one frame centred on a point.
     *
     * @param width       drawn width in canvas pixels (height follows the frame's aspect ratio)
     * @param rotationDeg clockwise rotation about the centre
     */
    public void draw(GraphicsContext gc, String name, int frame, ThemeMode mode, double cx, double cy,
                     double width, double rotationDeg) {
        Sprite spec = spec(name);
        draw(gc, name, frame, mode, cx, cy, width, width * spec.frameHeight() / spec.frameWidth(), rotationDeg);
    }

    /**
     * Draws one frame centred on a point, stretched to a given size: vehicles are drawn at their
     * true length and width whatever the art's proportions.
     */
    public void draw(GraphicsContext gc, String name, int frame, ThemeMode mode, double cx, double cy,
                     double width, double height, double rotationDeg) {
        Sheet s = sheets.get(name);
        if (s == null) {
            throw new IllegalArgumentException("no sprite '" + name + "'");
        }
        Sprite spec = s.spec();
        int f = Math.max(0, Math.min(spec.frames() - 1, frame));
        Image image = mode == ThemeMode.DARK ? s.dark() : s.light();
        gc.save();
        gc.translate(cx, cy);
        if (rotationDeg != 0) {
            gc.rotate(rotationDeg);
        }
        gc.drawImage(image, f * (double) spec.frameWidth(), 0, spec.frameWidth(), spec.frameHeight(),
                -width / 2, -height / 2, width, height);
        gc.restore();
    }
}

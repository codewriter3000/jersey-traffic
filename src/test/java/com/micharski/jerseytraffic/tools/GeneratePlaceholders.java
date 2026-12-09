package com.micharski.jerseytraffic.tools;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;

/**
 * Draws the placeholder sprite sheets listed in {@code assets/manifest.csv}. Development tool,
 * not part of the game: run it only to regenerate placeholders.
 *
 * <pre>mvn -q test-compile &amp;&amp; java -Djava.awt.headless=true -cp target/classes:target/test-classes \
 *     com.micharski.jerseytraffic.tools.GeneratePlaceholders \
 *     src/main/resources/com/micharski/jerseytraffic/assets/sprites</pre>
 */
public final class GeneratePlaceholders {

    private static final Color INK = new Color(0x33, 0x31, 0x2E);
    private static final Color INK_SOFT = new Color(0x33, 0x31, 0x2E, 150);

    private GeneratePlaceholders() {
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args.length > 0 ? args[0]
                : "src/main/resources/com/micharski/jerseytraffic/assets/sprites");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        write(dir, "placeholder_vehicle_car_a.png", vehicle(32, 16, 4, 0));
        write(dir, "placeholder_vehicle_car_b.png", vehicle(32, 16, 4, 1));
        write(dir, "placeholder_vehicle_truck.png", vehicle(44, 16, 4, 2));
        write(dir, "placeholder_signal_head.png", signalHead());
        write(dir, "placeholder_roundabout_island.png", island());
        write(dir, "placeholder_work_zone_barrel.png", barrel());
        write(dir, "placeholder_camera_pole.png", cameraPole());
        write(dir, "placeholder_north_arrow.png", northArrow());
        write(dir, "placeholder_paper_grain.png", paperGrain());
        write(dir, "placeholder_stamp_pass.png", stamp("PASS", new Color(0x2F, 0x6B, 0x3C)));
        write(dir, "placeholder_stamp_fail.png", stamp("FAIL", new Color(0xA3, 0x26, 0x1C)));
    }

    private static void write(File dir, String name, BufferedImage image) throws IOException {
        File f = new File(dir, name);
        ImageIO.write(image, "png", f);
        System.out.println(f + "  " + image.getWidth() + "x" + image.getHeight());
    }

    private static BufferedImage sheet(int w, int h) {
        return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    }

    private static Graphics2D pen(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g;
    }

    /** Top-down vehicle facing right; each frame redraws the outline with a slightly different hand. */
    private static BufferedImage vehicle(int fw, int fh, int frames, int kind) {
        BufferedImage image = sheet(fw * frames, fh);
        Graphics2D g = pen(image);
        Random rnd = new Random(100 + kind);
        for (int f = 0; f < frames; f++) {
            double ox = f * fw + (rnd.nextDouble() - 0.5) * 0.8;
            double oy = (rnd.nextDouble() - 0.5) * 0.8;
            g.setColor(new Color(0xED, 0xE0, 0xBF, 235));
            RoundRectangle2D body = new RoundRectangle2D.Double(ox + 2, oy + 3, fw - 4, fh - 6, 5, 5);
            g.fill(body);
            g.setColor(INK);
            g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(body);
            g.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(INK_SOFT);
            if (kind == 0) {
                g.draw(new RoundRectangle2D.Double(ox + 10, oy + 4.5, 10, fh - 9, 3, 3));
                g.draw(new Line2D.Double(ox + 22, oy + 5, ox + 22, oy + fh - 5));
            } else if (kind == 1) {
                g.draw(new RoundRectangle2D.Double(ox + 8, oy + 4.5, 15, fh - 9, 2, 2));
                g.draw(new Line2D.Double(ox + 15, oy + 5, ox + 15, oy + fh - 5));
            } else {
                g.draw(new Line2D.Double(ox + fw - 13, oy + 3.5, ox + fw - 13, oy + fh - 3.5));
                for (int x = 7; x < fw - 16; x += 6) {
                    g.draw(new Line2D.Double(ox + x, oy + 5, ox + x + 3, oy + fh - 5));
                }
            }
            // Headlights mark the front.
            g.setColor(INK);
            g.fill(new Ellipse2D.Double(ox + fw - 4.2, oy + 4, 1.6, 1.6));
            g.fill(new Ellipse2D.Double(ox + fw - 4.2, oy + fh - 5.6, 1.6, 1.6));
        }
        g.dispose();
        return image;
    }

    private static BufferedImage signalHead() {
        Color[] colours = {new Color(0x3E, 0x9A, 0x4F), new Color(0xD9, 0xA4, 0x1E), new Color(0xC2, 0x3A, 0x2B)};
        BufferedImage image = sheet(60, 20);
        Graphics2D g = pen(image);
        for (int f = 0; f < 3; f++) {
            double ox = f * 20;
            g.setColor(new Color(0x33, 0x31, 0x2E));
            g.fill(new RoundRectangle2D.Double(ox + 2, 2, 16, 16, 5, 5));
            g.setColor(colours[f]);
            g.fill(new Ellipse2D.Double(ox + 5, 5, 10, 10));
            g.setColor(new Color(255, 255, 255, 110));
            g.fill(new Ellipse2D.Double(ox + 7, 6.5, 3.5, 3.5));
        }
        g.dispose();
        return image;
    }

    private static BufferedImage island() {
        BufferedImage image = sheet(64, 64);
        Graphics2D g = pen(image);
        g.setColor(new Color(0xED, 0xE0, 0xBF, 240));
        g.fill(new Ellipse2D.Double(4, 4, 56, 56));
        g.setColor(INK);
        g.setStroke(new BasicStroke(1.6f));
        g.draw(new Ellipse2D.Double(4, 4, 56, 56));
        g.setStroke(new BasicStroke(1.0f));
        g.setColor(INK_SOFT);
        g.setClip(new Ellipse2D.Double(8, 8, 48, 48));
        for (int i = -64; i < 64; i += 6) {
            g.draw(new Line2D.Double(i, 64, i + 64, 0));
        }
        g.setClip(null);
        g.draw(new Ellipse2D.Double(20, 20, 24, 24));
        g.dispose();
        return image;
    }

    private static BufferedImage barrel() {
        BufferedImage image = sheet(32, 16);
        Graphics2D g = pen(image);
        Color[] body = {new Color(0xE0, 0x7A, 0x1F), new Color(0xF2, 0xA6, 0x3C)};
        for (int f = 0; f < 2; f++) {
            double ox = f * 16;
            g.setColor(body[f]);
            g.fill(new Ellipse2D.Double(ox + 2.5, 2.5, 11, 11));
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(1.6f));
            g.draw(new Ellipse2D.Double(ox + 5, 5, 6, 6));
            g.setColor(INK);
            g.setStroke(new BasicStroke(1.1f));
            g.draw(new Ellipse2D.Double(ox + 2.5, 2.5, 11, 11));
        }
        g.dispose();
        return image;
    }

    private static BufferedImage cameraPole() {
        BufferedImage image = sheet(16, 24);
        Graphics2D g = pen(image);
        g.setColor(INK);
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(8, 22, 8, 9));
        g.draw(new RoundRectangle2D.Double(2.5, 2.5, 11, 7, 2, 2));
        g.draw(new Ellipse2D.Double(6, 4, 4, 4));
        g.draw(new Line2D.Double(4, 22, 12, 22));
        g.dispose();
        return image;
    }

    private static BufferedImage northArrow() {
        BufferedImage image = sheet(48, 48);
        Graphics2D g = pen(image);
        g.setColor(INK);
        g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Ellipse2D.Double(8, 14, 32, 32));
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(24, 16);
        arrow.lineTo(31, 40);
        arrow.lineTo(24, 34);
        arrow.lineTo(17, 40);
        arrow.closePath();
        g.draw(arrow);
        Path2D half = new Path2D.Double();
        half.moveTo(24, 16);
        half.lineTo(31, 40);
        half.lineTo(24, 34);
        half.closePath();
        g.fill(half);
        g.setFont(bold(12f));
        FontMetrics fm = g.getFontMetrics();
        g.drawString("N", 24 - fm.stringWidth("N") / 2f, 11);
        g.dispose();
        return image;
    }

    /** Tileable speckle and fibre texture; drawn over the paper at low opacity. */
    private static BufferedImage paperGrain() {
        int size = 256;
        BufferedImage image = sheet(size, size);
        Graphics2D g = pen(image);
        Random rnd = new Random(7);
        for (int i = 0; i < 2600; i++) {
            int x = rnd.nextInt(size);
            int y = rnd.nextInt(size);
            int alpha = 10 + rnd.nextInt(38);
            image.setRGB(x, y, (alpha << 24) | 0x33312E);
        }
        g.setStroke(new BasicStroke(0.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 70; i++) {
            double x = rnd.nextDouble() * size;
            double y = rnd.nextDouble() * size;
            double a = rnd.nextDouble() * Math.PI;
            double len = 4 + rnd.nextDouble() * 9;
            g.setColor(new Color(0x33, 0x31, 0x2E, 14 + rnd.nextInt(18)));
            for (int dx = -size; dx <= size; dx += size) {
                for (int dy = -size; dy <= size; dy += size) {
                    g.draw(new Line2D.Double(x + dx, y + dy, x + dx + Math.cos(a) * len, y + dy + Math.sin(a) * len));
                }
            }
        }
        g.dispose();
        return image;
    }

    /** Six frames: the stamp comes down from oversized and faint to full size and solid. */
    private static BufferedImage stamp(String word, Color colour) {
        int fw = 320;
        int fh = 160;
        int frames = 6;
        double[] scale = {1.9, 1.5, 1.2, 0.94, 1.03, 1.0};
        float[] alpha = {0.0f, 0.25f, 0.6f, 1.0f, 1.0f, 1.0f};
        BufferedImage image = sheet(fw * frames, fh);
        Font big = bold(78f);
        Font small = bold(11f);
        for (int f = 0; f < frames; f++) {
            BufferedImage cell = sheet(fw, fh);
            Graphics2D g = pen(cell);
            AffineTransform t = new AffineTransform();
            t.translate(fw / 2.0, fh / 2.0);
            t.scale(scale[f], scale[f]);
            t.translate(-fw / 2.0, -fh / 2.0);
            g.setTransform(t);
            g.setColor(colour);
            g.setStroke(new BasicStroke(7f));
            g.draw(new RoundRectangle2D.Double(26, 26, fw - 52, fh - 52, 18, 18));
            g.setStroke(new BasicStroke(2.2f));
            g.draw(new RoundRectangle2D.Double(38, 38, fw - 76, fh - 76, 10, 10));
            g.setFont(big);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(word, (fw - fm.stringWidth(word)) / 2f, fh / 2f + fm.getAscent() / 2f - 12);
            g.setFont(small);
            FontMetrics sm = g.getFontMetrics();
            String note = "PLACEHOLDER ART";
            g.drawString(note, (fw - sm.stringWidth(note)) / 2f, fh - 46);
            g.dispose();

            // Knock out specks so it reads as an inked rubber stamp, then apply the frame's opacity.
            Random rnd = new Random(31 + word.hashCode());
            for (int i = 0; i < 5200; i++) {
                int x = rnd.nextInt(fw);
                int y = rnd.nextInt(fh);
                int r = rnd.nextInt(10) == 0 ? 2 : 1;
                for (int dx = 0; dx < r; dx++) {
                    for (int dy = 0; dy < r; dy++) {
                        if (x + dx < fw && y + dy < fh) {
                            cell.setRGB(x + dx, y + dy, 0);
                        }
                    }
                }
            }
            Graphics2D out = image.createGraphics();
            out.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha[f]));
            out.drawImage(cell, f * fw, 0, null);
            out.dispose();
        }
        return image;
    }

    private static Font bold(float size) {
        String path = "/com/micharski/jerseytraffic/fonts/OverpassMono-Bold.ttf";
        try (InputStream in = GeneratePlaceholders.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing " + path);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(size);
        } catch (Exception e) {
            throw new IllegalStateException("cannot load Overpass Mono", e);
        }
    }
}

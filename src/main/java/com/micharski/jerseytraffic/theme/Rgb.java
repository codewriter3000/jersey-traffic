package com.micharski.jerseytraffic.theme;

/** An sRGB colour with 0..255 channels. Plain Java so the palette can be tested without JavaFX. */
public record Rgb(int r, int g, int b) {

    public Rgb {
        if (r < 0 || r > 255 || g < 0 || g > 255 || b < 0 || b > 255) {
            throw new IllegalArgumentException("channel out of range");
        }
    }

    public static Rgb parse(String hex) {
        String h = hex.trim();
        if (!h.matches("#[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("colour must be #rrggbb, got '" + hex + "'");
        }
        return new Rgb(Integer.parseInt(h.substring(1, 3), 16), Integer.parseInt(h.substring(3, 5), 16),
                Integer.parseInt(h.substring(5, 7), 16));
    }

    public String hex() {
        return String.format("#%02X%02X%02X", r, g, b);
    }

    /** Hue 0..360, saturation 0..1, lightness 0..1. */
    public double[] hsl() {
        double rf = r / 255.0;
        double gf = g / 255.0;
        double bf = b / 255.0;
        double max = Math.max(rf, Math.max(gf, bf));
        double min = Math.min(rf, Math.min(gf, bf));
        double l = (max + min) / 2.0;
        double d = max - min;
        if (d < 1e-12) {
            return new double[] {0, 0, l};
        }
        double s = d / (1.0 - Math.abs(2.0 * l - 1.0));
        double h;
        if (max == rf) {
            h = ((gf - bf) / d) % 6.0;
        } else if (max == gf) {
            h = (bf - rf) / d + 2.0;
        } else {
            h = (rf - gf) / d + 4.0;
        }
        h *= 60.0;
        if (h < 0) {
            h += 360.0;
        }
        return new double[] {h, Math.min(1.0, s), l};
    }

    public static Rgb fromHsl(double h, double s, double l) {
        double c = (1.0 - Math.abs(2.0 * l - 1.0)) * s;
        double hp = ((h % 360.0) + 360.0) % 360.0 / 60.0;
        double x = c * (1.0 - Math.abs(hp % 2.0 - 1.0));
        double r1;
        double g1;
        double b1;
        if (hp < 1) {
            r1 = c; g1 = x; b1 = 0;
        } else if (hp < 2) {
            r1 = x; g1 = c; b1 = 0;
        } else if (hp < 3) {
            r1 = 0; g1 = c; b1 = x;
        } else if (hp < 4) {
            r1 = 0; g1 = x; b1 = c;
        } else if (hp < 5) {
            r1 = x; g1 = 0; b1 = c;
        } else {
            r1 = c; g1 = 0; b1 = x;
        }
        double m = l - c / 2.0;
        return new Rgb(channel(r1 + m), channel(g1 + m), channel(b1 + m));
    }

    private static int channel(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v * 255.0)));
    }

    /** Same hue and saturation, lightness flipped: light paper becomes dark paper, dark ink becomes light ink. */
    public Rgb invertLightness() {
        double[] hsl = hsl();
        return fromHsl(hsl[0], hsl[1], 1.0 - hsl[2]);
    }

    /** WCAG relative luminance, 0 (black) to 1 (white). */
    public double luminance() {
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio between two colours, 1..21. */
    public double contrast(Rgb other) {
        double a = luminance();
        double b2 = other.luminance();
        return (Math.max(a, b2) + 0.05) / (Math.min(a, b2) + 0.05);
    }
}

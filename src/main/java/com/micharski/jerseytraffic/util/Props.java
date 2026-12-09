package com.micharski.jerseytraffic.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * Typed, fail-loud view over a {@code .properties} file. Every tunable in the game lives in
 * a properties file on the classpath, so a missing or malformed key names the file and key.
 */
public final class Props {

    public static final String ROOT = "/com/micharski/jerseytraffic/";

    private final String source;
    private final Map<String, String> values = new TreeMap<>();

    private Props(String source, Map<String, String> values) {
        this.source = source;
        this.values.putAll(values);
    }

    /** Loads a classpath resource relative to {@link #ROOT}, e.g. {@code config/sim.properties}. */
    public static Props load(String relativePath) {
        String path = ROOT + relativePath;
        try (InputStream in = Props.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource: " + path);
            }
            try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                Properties p = new Properties();
                p.load(reader);
                Map<String, String> map = new TreeMap<>();
                for (String name : p.stringPropertyNames()) {
                    map.put(name, p.getProperty(name).trim());
                }
                return new Props(relativePath, map);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
    }

    public static Props of(String source, Map<String, String> values) {
        return new Props(source, values);
    }

    /** Copy with some keys replaced; used by tests to probe a single tunable. */
    public Props with(String key, String value) {
        Map<String, String> copy = new TreeMap<>(values);
        copy.put(key, value);
        return new Props(source, copy);
    }

    public String source() {
        return source;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public Map<String, String> asMap() {
        return java.util.Collections.unmodifiableMap(values);
    }

    public String string(String key) {
        String v = values.get(key);
        if (v == null) {
            throw new IllegalStateException(source + ": missing key '" + key + "'");
        }
        return v;
    }

    public String string(String key, String fallback) {
        return values.getOrDefault(key, fallback);
    }

    public double number(String key) {
        String v = string(key);
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            throw new IllegalStateException(source + ": key '" + key + "' is not a number: " + v);
        }
    }

    public double number(String key, double fallback) {
        return has(key) ? number(key) : fallback;
    }

    public int integer(String key) {
        double d = number(key);
        if (d != Math.rint(d)) {
            throw new IllegalStateException(source + ": key '" + key + "' is not an integer: " + d);
        }
        return (int) d;
    }

    public int integer(String key, int fallback) {
        return has(key) ? integer(key) : fallback;
    }

    public long longInt(String key) {
        String v = string(key);
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalStateException(source + ": key '" + key + "' is not a whole number: " + v);
        }
    }

    public boolean bool(String key) {
        String v = string(key);
        if (v.equalsIgnoreCase("true")) {
            return true;
        }
        if (v.equalsIgnoreCase("false")) {
            return false;
        }
        throw new IllegalStateException(source + ": key '" + key + "' is not true/false: " + v);
    }

    public boolean bool(String key, boolean fallback) {
        return has(key) ? bool(key) : fallback;
    }

    /** Comma-separated list, trimmed, empty entries dropped. */
    public List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (String part : string(key).split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    public double[] numbers(String key) {
        List<String> parts = list(key);
        double[] out = new double[parts.size()];
        for (int i = 0; i < out.length; i++) {
            try {
                out[i] = Double.parseDouble(parts.get(i));
            } catch (NumberFormatException e) {
                throw new IllegalStateException(source + ": key '" + key + "' has a non-number: " + parts.get(i));
            }
        }
        return out;
    }

    /** All entries whose key starts with {@code prefix}, with the prefix removed. */
    public Map<String, String> under(String prefix) {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                out.put(e.getKey().substring(prefix.length()), e.getValue());
            }
        }
        return out;
    }
}

package com.micharski.jerseytraffic.level.interpreter;

import org.yaml.snakeyaml.Yaml;

import com.micharski.jerseytraffic.level.Level;
import com.micharski.jerseytraffic.scene.road.OneLaneRoad;
import com.micharski.jerseytraffic.scene.road.Road;

import javafx.geometry.Point2D;
import javafx.scene.shape.Line;
import javafx.scene.shape.Shape;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class LevelParser {
    // "bin/main/com/micharski/jerseytraffic/level/levels/level1.yaml"

    private static final Map<String, Supplier<Road>> ROAD_TYPES = Map.of(
        "OneLaneRoad", OneLaneRoad::new
    );

    public static Level parse(String filePath) throws Exception {
        Yaml yaml = new Yaml();

        try (InputStream input = new FileInputStream(filePath)) {
            Map<String, Object> data = yaml.load(input);

            String levelName = (String) data.get("name");

            List<Map<String, Object>> rawRoads = (List<Map<String, Object>>) data.get("roads");
            List<Road> roads = new ArrayList<>();
            for (Map<String, Object> rawRoad : rawRoads) {
                roads.add(buildRoad(rawRoad));
            }

            return new Level.Builder(levelName, roads).build();
        }
    }

    private static Road buildRoad(Map<String, Object> rawRoad) {
        String type = (String) rawRoad.get("type");

        Supplier<Road> factory = ROAD_TYPES.get(type);
        if (factory == null) {
            throw new IllegalArgumentException("Unknown road type: " + type);
        }

        Road road = factory.get();
        road.setPoints(parsePoints((List<String>) rawRoad.get("points")));
        road.setLines(parseLines((List<String>) rawRoad.get("lines")));

        return road;
    }

    private static List<Point2D> parsePoints(List<String> rawPoints) {
        List<Point2D> points = new ArrayList<>();

        for (String raw : rawPoints) {
            String cleaned = raw.replaceAll("[()]", "");
            String[] parts = cleaned.split(",");
            double x = Double.parseDouble(parts[0].trim());
            double y = Double.parseDouble(parts[1].trim());
            points.add(new Point2D(x, y));
        }

        return points;
    }

    private static List<Class<Shape>> parseLines(List<String> rawLines) {
        List<Class<Shape>> lines = new ArrayList<>();

        for (String raw : rawLines) {
            switch (raw) {
                case "straight":
                    lines.add((Class<Shape>) (Class<?>) Line.class);
                    break;
                default:
                    throw new IllegalArgumentException("Unknown line type: " + raw);
            }
        }

        return lines;
    }
}
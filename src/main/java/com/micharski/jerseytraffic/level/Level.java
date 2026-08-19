package com.micharski.jerseytraffic.level;

import java.util.List;

import com.micharski.jerseytraffic.scene.road.Road;

public class Level {
    private final String name;
    private final List<Road> roads;

    public String getName() {
        return name;
    }

    public List<Road> getRoads() {
        return roads;
    }

    private Level(Builder builder) {
        this.name = builder.name;
        this.roads = builder.roads;
    }

    @Override
    public String toString() {
        return new StringBuilder()
            .append("Level{")
            .append("name='" + name + '\'')
            .append("roads='" + roads + '\'')
            .toString();
    }

    public static class Builder {
        private String name;
        private List<Road> roads;

        public Builder(String name, List<Road> roads) {
            this.name = name;
            this.roads = roads;
        }

        public Level build() {
            return new Level(this);
        }
    }
}

package com.micharski.jerseytraffic.scene.road;

import java.util.ArrayList;
import java.util.List;

import com.micharski.jerseytraffic.scene.SceneManager;

import javafx.geometry.Point2D;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.shape.Shape;

public abstract class Road {
    private static final double DOUBLE_SOLID = 1.5;
    private static final double ROAD_WIDTH = 30.0;

    private List<Point2D> points;
    private List<Class<Shape>> lines;
    private List<Shape> travelLines;
    
    public List<Point2D> getPoints() {
        return points;
    }

    public void setPoints(List<Point2D> points) {
        this.points = points;
    }

    public List<Class<Shape>> getLines() {
        return lines;
    }

    public void setLines(List<Class<Shape>>lines) {
        this.lines = lines;
    }

    public List<Shape> getTravelLines() {
        return travelLines;
    }

    public Road() {
        travelLines = new ArrayList<Shape>();
    }

    public void draw() {
        for (int i = 0; i < points.size() - 1; i++) {
            Class<Shape> lineType = lines.get(i);

            Point2D p1 = points.get(i);
            Point2D p2 = points.get(i + 1);

            if (lineType.equals(Line.class)) {
                // Shoulder markings
                SceneManager.getInstance().getRoot().getChildren()
                    .add(new Line(p1.getX(), p1.getY() - (DOUBLE_SOLID + ROAD_WIDTH), p2.getX(), p2.getY() - (DOUBLE_SOLID + ROAD_WIDTH)));
                SceneManager.getInstance().getRoot().getChildren()
                    .add(new Line(p1.getX(), p1.getY() + (DOUBLE_SOLID + ROAD_WIDTH), p2.getX(), p2.getY() + (DOUBLE_SOLID + ROAD_WIDTH)));

                // Median markings
                SceneManager.getInstance().getRoot().getChildren()
                    .add(new Line(p1.getX(), p1.getY() - DOUBLE_SOLID, p2.getX(), p2.getY() - DOUBLE_SOLID));
                SceneManager.getInstance().getRoot().getChildren()
                    .add(new Line(p1.getX(), p1.getY() + DOUBLE_SOLID, p2.getX(), p2.getY() + DOUBLE_SOLID));

                // Travel lines
                travelLines.add(
                    new Line(p1.getX(), p1.getY() + (DOUBLE_SOLID + ROAD_WIDTH) / 2,
                        p2.getX(), p2.getY() + (DOUBLE_SOLID + ROAD_WIDTH) / 2));
                travelLines.add(
                    new Line(p1.getX(), p1.getY() - (DOUBLE_SOLID + ROAD_WIDTH) / 2, 
                        p2.getX(), p2.getY() - (DOUBLE_SOLID + ROAD_WIDTH) / 2));
            }
        }

        travelLines.forEach(line -> line.setStroke(Color.GREEN));
        SceneManager.getInstance().getRoot().getChildren()
            .addAll(travelLines);
    }

    abstract public void draw(Point2D p1, Point2D p2);
}

package com.micharski.jerseytraffic.scene.car;

import com.micharski.jerseytraffic.scene.SceneManager;
import com.micharski.jerseytraffic.scene.road.Road;

import javafx.animation.AnimationTimer;
import javafx.geometry.Point2D;
import javafx.scene.paint.Color;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Shape;
import javafx.scene.transform.Rotate;

import java.util.ArrayList;
import java.util.List;

public class Car {
    private double speed;
    private Point2D frontCenter;
    private Polygon carPolygon;
    private Rotate rotateTransform;

    private static final double DT = 5.0 / 1_000_000_000.0;

    public double getSpeed() {
        return speed;
    }

    public void setSpeed(double speed) {
        this.speed = speed;
    }

    public Point2D getFrontCenter() {
        return this.frontCenter;
    }

    public void setFrontCenter(Point2D frontCenter) {
        this.frontCenter = frontCenter;
        draw();
    }

    public Polygon getCarPolygon() {
        return carPolygon;
    }

    public void setCarPolygon() {
        draw();
    }

    public void setCarPolygon(Polygon carPolygon) {
        this.carPolygon = carPolygon;

        rotateTransform = new Rotate(0, frontCenter.getX(), frontCenter.getY());
        carPolygon.getTransforms().add(rotateTransform);

        SceneManager.getInstance().getRoot().getChildren()
            .add(carPolygon);
    }

    public Car(Point2D frontCenter) {
        this.frontCenter = frontCenter;
    }

    public Car(double x, double y) {
        this.frontCenter = new Point2D(x, y);
        this.speed = 35;
    }

    private void draw() {
        Polygon carPolygon = new Polygon(frontCenter.getX(), frontCenter.getY(),
            frontCenter.getX(), frontCenter.getY() - 7,
            frontCenter.getX() - 5, frontCenter.getY() - 12.5,
            frontCenter.getX() - 50, frontCenter.getY() - 12.5,
            frontCenter.getX() - 51, frontCenter.getY() - 9,
            frontCenter.getX() - 51, frontCenter.getY() + 9,
            frontCenter.getX() - 50, frontCenter.getY() + 12.5,

            // trunk line
            frontCenter.getX() - 35, frontCenter.getY() + 12.5,
            frontCenter.getX() - 35, frontCenter.getY() - 12.5,
            frontCenter.getX() - 35, frontCenter.getY() + 12.5,

            // hood line
            frontCenter.getX() - 15, frontCenter.getY() + 12.5,
            frontCenter.getX() - 15, frontCenter.getY() - 12.5,
            frontCenter.getX() - 15, frontCenter.getY() + 12.5,

            frontCenter.getX() - 5, frontCenter.getY() + 12.5,
            frontCenter.getX(), frontCenter.getY() + 7);

        carPolygon.setFill(Color.TRANSPARENT);
        carPolygon.setStroke(Color.BLACK);

        this.carPolygon = carPolygon;

        rotateTransform = new Rotate(0, frontCenter.getX(), frontCenter.getY());
        carPolygon.getTransforms().add(rotateTransform);

        SceneManager.getInstance().getRoot().getChildren()
            .add(carPolygon);
    }

    public void move() {
        AnimationTimer timer = new AnimationTimer() {
            private long lastTime = -1;

            @Override
            public void handle(long now) {
                if (lastTime < 0) {
                    lastTime = now;
                    return;
                }

                double elapsedSeconds = (now - lastTime) * DT;
                lastTime = now;

                double dx = speed * elapsedSeconds;
                double dy = 0;

                carPolygon.setTranslateX(carPolygon.getTranslateX() + dx);
                carPolygon.setTranslateY(carPolygon.getTranslateY() + dy);

                frontCenter = frontCenter.add(dx, dy);
            }
        };
        timer.start();
    }

    public void moveAlongRoad(Road road) {
        moveAlongRoad(road, false);
    }

    public void moveAlongRoad(Road road, boolean reverseDirection) {
        List<Point2D> path = buildTravelPath(road, reverseDirection);

        if (path.size() < 2) {
            throw new IllegalStateException("Road has no usable travel path for this direction");
        }

        AnimationTimer timer = new AnimationTimer() {
            private long lastTime = -1;
            private int segmentIndex = 0;
            private double distanceIntoSegment = 0;

            @Override
            public void handle(long now) {
                if (lastTime < 0) {
                    lastTime = now;
                    orientToSegment(path.get(0), path.get(1));
                    return;
                }

                double elapsedSeconds = (now - lastTime) * DT;
                lastTime = now;

                double distanceToTravel = speed * elapsedSeconds;

                while (distanceToTravel > 0 && segmentIndex < path.size() - 1) {
                    Point2D segStart = path.get(segmentIndex);
                    Point2D segEnd = path.get(segmentIndex + 1);
                    double segmentLength = segStart.distance(segEnd);
                    double remainingInSegment = segmentLength - distanceIntoSegment;

                    if (distanceToTravel < remainingInSegment) {
                        distanceIntoSegment += distanceToTravel;
                        distanceToTravel = 0;
                    } else {
                        distanceToTravel -= remainingInSegment;
                        segmentIndex++;
                        distanceIntoSegment = 0;

                        if (segmentIndex < path.size() - 1) {
                            orientToSegment(path.get(segmentIndex), path.get(segmentIndex + 1));
                        } else {
                            stop();
                            return;
                        }
                    }
                }

                Point2D segStart = path.get(segmentIndex);
                Point2D segEnd = path.get(segmentIndex + 1);
                double segmentLength = segStart.distance(segEnd);
                double t = segmentLength == 0 ? 0 : distanceIntoSegment / segmentLength;

                double currentX = segStart.getX() + (segEnd.getX() - segStart.getX()) * t;
                double currentY = segStart.getY() + (segEnd.getY() - segStart.getY()) * t;

                carPolygon.setTranslateX(currentX - frontCenter.getX());
                carPolygon.setTranslateY(currentY - frontCenter.getY());
            }

            private void orientToSegment(Point2D start, Point2D end) {
                double dx = end.getX() - start.getX();
                double dy = end.getY() - start.getY();
                rotateTransform.setAngle(Math.toDegrees(Math.atan2(dy, dx)));
            }
        };

        timer.start();
    }

    private List<Point2D> buildTravelPath(Road road, boolean reverseDirection) {
        List<Shape> travelLines = road.getTravelLines();
        List<Point2D> path = new ArrayList<>();

        int startIndex = reverseDirection ? 1 : 0;

        for (int i = startIndex; i < travelLines.size(); i += 2) {
            Line line = (Line) travelLines.get(i);

            if (path.isEmpty()) {
                path.add(new Point2D(line.getStartX(), line.getStartY()));
            }
            path.add(new Point2D(line.getEndX(), line.getEndY()));
        }

        return path;
    }
}
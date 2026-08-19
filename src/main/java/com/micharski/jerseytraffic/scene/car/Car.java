package com.micharski.jerseytraffic.scene.car;

import com.micharski.jerseytraffic.scene.SceneManager;

import javafx.animation.AnimationTimer;
import javafx.geometry.Point2D;
import javafx.scene.paint.Color;
import javafx.scene.shape.Polygon;

public class Car {
    private double speed;
    private Point2D frontCenter;
    private Polygon carPolygon;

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
    }

    public Polygon getCarPolygon() {
        return carPolygon;
    }

    public void setCarPolygon() {
        draw();
    }

    public void setCarPolygon(Polygon carPolygon) {
        this.carPolygon = carPolygon;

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

            frontCenter.getX() - 5 , frontCenter.getY() + 12.5,
            frontCenter.getX(), frontCenter.getY() + 7);
        
        carPolygon.setFill(Color.TRANSPARENT);
        carPolygon.setStroke(Color.BLACK);

        this.carPolygon = carPolygon;
        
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
}

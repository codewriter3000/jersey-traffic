package com.micharski.jerseytraffic.scene.road;

import com.micharski.jerseytraffic.scene.SceneManager;

import javafx.geometry.Point2D;
import javafx.scene.shape.Line;

public class OneLaneRoad extends Road {

    private static final double DOUBLE_SOLID = 1.5;
    
    public void draw(Point2D p1, Point2D p2) {
        // Shoulder markings
        SceneManager.getInstance().getRoot().getChildren()
            .add(new Line(p1.getX(), p1.getY() - 31.5, p2.getX(), p2.getY() - 31.5));
        SceneManager.getInstance().getRoot().getChildren()
            .add(new Line(p1.getX(), p1.getY() + 31.5, p2.getX(), p2.getY() + 31.5));
        
        // Median markings
        SceneManager.getInstance().getRoot().getChildren()
            .add(new Line(p1.getX(), p1.getY() - DOUBLE_SOLID, p2.getX(), p2.getY() - DOUBLE_SOLID));
        SceneManager.getInstance().getRoot().getChildren()
            .add(new Line(p1.getX(), p1.getY() + DOUBLE_SOLID, p2.getX(), p2.getY() + DOUBLE_SOLID));
    }
}

package com.micharski.jerseytraffic;

import javafx.application.Application;
import javafx.geometry.Point2D;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.shape.Line;
import javafx.stage.Stage;

import java.util.*;

import com.micharski.jerseytraffic.scene.SceneManager;

public class Driver extends Application {

    static final int MARGIN_WIDTH = 100;
    static ArrayList<Point2D> points;
    static ArrayList<Line> lines;
    static int width = 600;
    static int height = 600;
    static int pointQuantity = 4;
    
    SceneManager sceneManager;

    KeyCombination regen = new KeyCodeCombination(KeyCode.ENTER);

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        try {
            SceneManager sceneManager = SceneManager.initialize(primaryStage);
            sceneManager.draw();
        } catch (Exception ex){
            ex.printStackTrace();
        }
    }
}
package com.micharski.jerseytraffic.scene;

import com.micharski.jerseytraffic.level.Level;
import com.micharski.jerseytraffic.level.interpreter.LevelParser;
import com.micharski.jerseytraffic.scene.car.Car;
import com.micharski.jerseytraffic.scene.road.Road;

import javafx.scene.Group;
import javafx.stage.Stage;
import javafx.scene.Scene;

public final class SceneManager {

    private final Group root;
    private final Stage primaryStage;
    private final Scene scene;

    static final int MARGIN = 200;
    static final int WIDTH = 600;
    static final int HEIGHT = 600;
    static final String TITLE = "Jersey Traffic";

    private SceneManager(Stage primaryStage) {
        this.primaryStage = primaryStage;
        this.root = new Group();
        this.scene = new Scene(this.getRoot(), WIDTH + MARGIN, HEIGHT + MARGIN);

        primaryStage.setScene(scene);
        primaryStage.setTitle(TITLE);
        primaryStage.show();
    }

    public Group getRoot() {
        return root;
    }

    public Stage getPrimaryStage() {
        return primaryStage;
    }

    public Scene getScene() {
        return scene;
    }

    public void draw() {
        try {
            Level level = LevelParser.parse("bin/main/com/micharski/jerseytraffic/level/levels/level1.yaml");
            level.getRoads().forEach(Road::draw);

            Car car = new Car(100.0, 316.5);
            car.setCarPolygon();
            car.moveAlongRoad(level.getRoads().get(0));
        } catch (Exception ex) {
            System.out.println("Exception thrown on parsing LevelParser");
            ex.printStackTrace();
        }
    }

    // Singleton stuff

    private static volatile SceneManager instance;

    public static SceneManager initialize(Stage primaryStage) {
        if (instance != null)   throw new IllegalStateException("Please don't initialize the SceneManager again");

        synchronized (SceneManager.class) {
            if (instance != null)   throw new IllegalStateException("Please don't initialize the SceneManager again");
            instance = new SceneManager(primaryStage);
        }

        return instance;
    }

    public static SceneManager getInstance() {
        SceneManager result = instance;
        if (result == null) throw new IllegalStateException("Please don't get the SceneManager without initializing it");

        return result;
    }

    @Override
    protected Object clone() throws CloneNotSupportedException {
        throw new CloneNotSupportedException("Please don't clone the SceneManager");
    }
}

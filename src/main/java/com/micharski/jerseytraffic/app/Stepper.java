package com.micharski.jerseytraffic.app;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Minus / value / plus control with 44 px buttons. Tap for one step; press and hold to repeat.
 * Works the same with a finger or a mouse.
 */
final class Stepper extends HBox {

    private final Label value = new Label();
    private final Button minus = new Button("-");
    private final Button plus = new Button("+");

    Stepper(String id, String caption, Runnable decrement, Runnable increment) {
        Label cap = new Label(caption);
        cap.getStyleClass().add("jt-caption");
        value.getStyleClass().add("jt-value");
        VBox middle = new VBox(cap, value);
        middle.setAlignment(Pos.CENTER);
        HBox.setHgrow(middle, Priority.ALWAYS);
        minus.setId(id + "-minus");
        plus.setId(id + "-plus");
        wire(minus, decrement);
        wire(plus, increment);
        getChildren().addAll(minus, middle, plus);
        setAlignment(Pos.CENTER);
        setSpacing(6);
        getStyleClass().add("jt-block");
        setId(id);
    }

    private static void wire(Button button, Runnable step) {
        boolean[] repeated = {false};
        Timeline repeat = new Timeline(new KeyFrame(Duration.millis(90), e -> {
            repeated[0] = true;
            step.run();
        }));
        repeat.setCycleCount(Timeline.INDEFINITE);
        repeat.setDelay(Duration.millis(420));
        button.addEventHandler(MouseEvent.MOUSE_PRESSED, e -> {
            repeated[0] = false;
            repeat.playFromStart();
        });
        button.addEventHandler(MouseEvent.MOUSE_RELEASED, e -> repeat.stop());
        button.addEventHandler(MouseEvent.MOUSE_EXITED, e -> repeat.stop());
        button.setOnAction(e -> {
            // The release after a held repeat would otherwise add one more step.
            if (repeated[0]) {
                repeated[0] = false;
            } else {
                step.run();
            }
        });
    }

    void setValue(String text) {
        value.setText(text);
    }

    void setEnabled(boolean enabled) {
        minus.setDisable(!enabled);
        plus.setDisable(!enabled);
    }
}

package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.assets.AssetManifest;
import com.micharski.jerseytraffic.game.GameConfig;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.PlaySpeed;
import com.micharski.jerseytraffic.theme.ThemeMode;
import com.micharski.jerseytraffic.util.FixedStepClock;
import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Entry point. Owns the window, the theme, the frame loop and the three screens
 * (briefing, play, report card).
 *
 * <p>Options: {@code --theme=dark}, {@code --size=WIDTHxHEIGHT}, {@code --level=level1} (or level2),
 * {@code --skip-briefing} (open straight into play), {@code --insets=TOP,BOTTOM} (padding kept
 * clear for system bars; defaults to {@value #MOBILE_INSETS} on a phone and none on desktop).
 */
public class JerseyTrafficApp extends Application {

    /** Flipbook rate: sprite frames, pencil boil and map repaints all step at this fixed rate. */
    public static final int FLIPBOOK_FPS = 10;

    /**
     * Space left for the status bar and the gesture bar on a phone, in logical pixels. JavaFX on
     * Android draws edge to edge and does not report the real insets, so this is a fixed allowance.
     */
    static final String MOBILE_INSETS = "28,24";

    private final StackPane root = new StackPane();
    /** Animation clock: fixed steps, separate from the simulation clock in {@link PlayScreen}. */
    private final FixedStepClock flipClock = new FixedStepClock(FLIPBOOK_FPS, 2);
    private Theme theme;
    private Sprites sprites;
    private GameConfig config;
    private Level level;
    private int attempt;
    private com.micharski.jerseytraffic.app.Screen current;
    private long lastNanos = -1;

    @Override
    public void start(Stage stage) {
        Map<String, String> args = getParameters().getNamed();
        theme = new Theme();
        sprites = new Sprites(AssetManifest.load());
        config = GameConfig.load();
        level = Level.load(args.getOrDefault("level", "level1"));
        if ("dark".equalsIgnoreCase(args.get("theme"))) {
            theme.setMode(ThemeMode.DARK);
        }

        double width = 1120;
        double height = 700;
        boolean mobile = isMobile();
        if (mobile) {
            Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
            width = bounds.getWidth();
            height = bounds.getHeight();
        } else if (args.containsKey("size")) {
            String[] wh = args.get("size").toLowerCase().split("x");
            width = Double.parseDouble(wh[0]);
            height = Double.parseDouble(wh[1]);
        }

        String[] insets = args.getOrDefault("insets", mobile ? MOBILE_INSETS : "0,0").split(",");
        root.setPadding(new Insets(Double.parseDouble(insets[0]), 0, Double.parseDouble(insets[1]), 0));

        Scene scene = new Scene(root, width, height);
        theme.install(root);
        scene.setOnKeyPressed(e -> {
            if (current instanceof PlayScreen p && p.tour().key(e.getCode())) {
                e.consume();
            } else if (e.getCode() == KeyCode.T) {
                toggleTheme();
            } else if (current instanceof PlayScreen p) {
                if (e.getCode() == KeyCode.SPACE || e.getCode() == KeyCode.P) {
                    p.togglePause();
                } else if (e.getCode() == KeyCode.DIGIT1) {
                    p.setSpeed(PlaySpeed.X1);
                } else if (e.getCode() == KeyCode.DIGIT2) {
                    p.setSpeed(PlaySpeed.X2);
                } else if (e.getCode() == KeyCode.DIGIT4) {
                    p.setSpeed(PlaySpeed.X4);
                } else if (e.getCode() == KeyCode.F) {
                    p.fastForward();
                }
            }
        });
        stage.setScene(scene);
        stage.setTitle("Jersey Traffic");
        if (!mobile) {
            stage.setMinWidth(340);
            stage.setMinHeight(340);
        }
        if (getParameters().getRaw().contains("--skip-briefing")) {
            startLevel();
        } else {
            showBriefing();
        }
        stage.show();

        new AnimationTimer() {
            @Override
            public void handle(long now) {
                double dt = lastNanos < 0 ? 0 : Math.min(0.25, (now - lastNanos) / 1e9);
                lastNanos = now;
                int flips = flipClock.advance(dt, 1.0);
                if (current != null) {
                    current.update(dt, flipClock.totalSteps(), flips > 0);
                }
            }
        }.start();
    }

    private static boolean isMobile() {
        String platform = System.getProperty("javafx.platform", "");
        String os = System.getProperty("os.name", "").toLowerCase();
        return platform.equals("android") || platform.equals("ios") || os.contains("android");
    }

    Theme theme() {
        return theme;
    }

    Sprites sprites() {
        return sprites;
    }

    Level level() {
        return level;
    }

    com.micharski.jerseytraffic.app.Screen current() {
        return current;
    }

    /** Number of times the level has been started since launch. */
    int attempt() {
        return attempt;
    }

    void toggleTheme() {
        theme.toggle();
    }

    private void show(com.micharski.jerseytraffic.app.Screen screen) {
        current = screen;
        root.getChildren().setAll(screen.node());
    }

    void showBriefing() {
        show(new BriefingScreen(this, level, config.sim().secondsPerClockHour()));
    }

    /** Switches to another contract and shows its briefing. */
    void openContract(String id) {
        if (!id.equals(level.id())) {
            level = Level.load(id);
            attempt = 0;
        }
        showBriefing();
    }

    /** Starts (or retries) the level. Each attempt gets the next seed, so retries are not identical. */
    void startLevel() {
        startLevel(false);
    }

    /** Starts the level, opening with the guided tour if asked and the contract has one. */
    void startLevel(boolean tour) {
        GameSession session = GameSession.start(level, config, level.seed() + attempt);
        attempt++;
        PlayScreen play = new PlayScreen(this, session);
        show(play);
        if (tour) {
            play.startTour();
        }
    }

    void showReport(GameSession session) {
        show(new ReportScreen(this, level, session.report()));
    }

    public static void main(String[] args) {
        launch(args);
    }
}

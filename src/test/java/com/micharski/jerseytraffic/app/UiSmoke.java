package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.game.PlaySpeed;
import com.micharski.jerseytraffic.game.Safety;
import com.micharski.jerseytraffic.game.Solutions;
import com.micharski.jerseytraffic.game.Solutions3;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.Turn;
import com.micharski.jerseytraffic.viz.MapGeometry;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

/**
 * Scripted end-to-end run of the real application: it presses the same buttons a player would,
 * checks what happened, and saves screenshots. Needs a display (use {@code xvfb-run} on a
 * headless machine).
 *
 * <p>Usage: {@code UiSmoke <output-dir> [--size=WxH] [--theme=dark]}. Exit code 0 means every
 * check passed; the checks and their results are written to {@code result.txt}.
 */
public class UiSmoke extends JerseyTrafficApp {

    private static Path out;
    private static final List<String> LOG = new ArrayList<>();
    private static volatile boolean failed;
    private Stage stage;
    private int shot;

    public static void main(String[] args) {
        out = Path.of(args[0]);
        String[] rest = new String[args.length - 1];
        System.arraycopy(args, 1, rest, 0, rest.length);
        launch(UiSmoke.class, rest);
        try {
            Files.createDirectories(out);
            Files.write(out.resolve("result.txt"), LOG);
        } catch (java.io.IOException e) {
            e.printStackTrace();
            failed = true;
        }
        System.exit(failed ? 1 : 0);
    }

    @Override
    public void start(Stage stage) {
        super.start(stage);
        this.stage = stage;
        Thread t = new Thread(() -> {
            try {
                script();
                log("RESULT: ALL CHECKS PASSED");
            } catch (Throwable e) {
                failed = true;
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                log("RESULT: FAILED - " + sw);
                try {
                    snap("failure");
                } catch (Throwable ignored) {
                    // the failure above is the one to report
                }
            }
            Platform.exit();
        }, "ui-smoke");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ helpers

    private static synchronized void log(String line) {
        LOG.add(line);
        System.out.println("[ui-smoke] " + line);
    }

    private static void check(boolean ok, String what) {
        log((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    private static <T> T fx(Callable<T> body) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try {
                f.complete(body.call());
            } catch (Throwable e) {
                f.completeExceptionally(e);
            }
        });
        return f.get();
    }

    private static void fxRun(Runnable body) throws Exception {
        fx(() -> {
            body.run();
            return null;
        });
    }

    private static void pause(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    private Scene scene() {
        return stage.getScene();
    }

    private void click(String id) throws Exception {
        // A node swapped into a scroll pane joins the scene on the next layout pulse; wait for it.
        for (int i = 0; i < 40 && !fx(() -> scene().lookup("#" + id) instanceof Button); i++) {
            pause(50);
        }
        fxRun(() -> {
            Node n = scene().lookup("#" + id);
            if (!(n instanceof Button)) {
                throw new AssertionError("no button #" + id);
            }
            Button b = (Button) n;
            if (b.isDisabled()) {
                throw new AssertionError("button #" + id + " is disabled");
            }
            b.fire();
        });
    }

    /** Fires a press and release at a point in a node's own coordinates (call on the FX thread). */
    private void tapLocal(String id, double x, double y) {
        Node node = scene().lookup(id);
        javafx.geometry.Point2D p = node.localToScene(x, y);
        for (javafx.event.EventType<MouseEvent> type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
            // A hand-built event's x and y are scene coordinates; JavaFX converts them for the target.
            Event.fireEvent(node, new MouseEvent(type, p.getX(), p.getY(), p.getX(), p.getY(), MouseButton.PRIMARY, 1,
                    false, false, false, false, type == MouseEvent.MOUSE_PRESSED, false, false, true, false,
                    true, null));
        }
    }

    private WritableImage snap(String name) throws Exception {
        pause(350);
        WritableImage image = fx(() -> scene().snapshot(null));
        PngWriter.write(image, out.resolve(String.format("%02d-%s.png", ++shot, name)));
        return image;
    }

    /** Runs on to a moment in the crash scene (a sim tick) and takes a picture. */
    private void sceneShot(PlayScreen p, GameSession s, long simTick, String name) throws Exception {
        long now = fx(() -> s.sim().now());
        advance(p, Math.max(0, simTick - now));
        pause(400);
        snap(name);
    }

    private PlayScreen play() throws Exception {
        return fx(() -> (PlayScreen) current());
    }

    private void advance(PlayScreen p, long ticks) throws Exception {
        long left = ticks;
        while (left > 0) {
            long chunk = Math.min(left, 720);
            fxRun(() -> p.advance(chunk));
            left -= chunk;
        }
    }

    private void auditButtons(String where) throws Exception {
        String problem = fx(() -> {
            // Buttons made a moment ago (the editor's stage grid) have no size until they are laid out.
            scene().getRoot().applyCss();
            scene().getRoot().layout();
            for (Node n : scene().getRoot().lookupAll(".button")) {
                boolean shown = n.getScene() != null;
                for (Node a = n; a != null && shown; a = a.getParent()) {
                    shown = a.isVisible();
                }
                if (!shown) {
                    continue;
                }
                double w = n.getLayoutBounds().getWidth();
                double h = n.getLayoutBounds().getHeight();
                if (w < 43.5 || h < 43.5) {
                    return "#" + n.getId() + " is " + w + " x " + h;
                }
            }
            return null;
        });
        check(problem == null, "every button on " + where + " is at least 44 x 44 px"
                + (problem == null ? "" : " (" + problem + ")"));
    }

    // ------------------------------------------------------------------ fast forward

    /** Presses fast forward from pause and watches it: a day in 5 s, speeding up then easing to 1x. */
    private void fastForwardADay(PlayScreen p, GameSession s) throws Exception {
        check(fx(p::speed) == PlaySpeed.PAUSED, "paused before fast forward");
        check(!fx(p::fastForwardEndsContract) && fx(p::fastForwardTip).startsWith("FAST FORWARD 24 HOURS"),
                "early in the week the fast-forward hover text promises 24 hours");
        long start = fx(s::sessionTick);
        long day = fx(() -> (long) s.config().sim().ticksPerDay());
        long began = System.nanoTime();
        click("fast-forward");
        List<double[]> samples = new ArrayList<>();
        long landedAt = -1;
        double landedSeconds = 0;
        PlaySpeed landedSpeed = null;
        while ((System.nanoTime() - began) / 1e9 < 8) {
            pause(100);
            double t = (System.nanoTime() - began) / 1e9;
            long tick = fx(s::sessionTick) - start;
            samples.add(new double[] {t, tick});
            if (!fx(p::fastForwarding)) {
                landedAt = tick;
                landedSeconds = t;
                landedSpeed = fx(p::speed);
                break;
            }
        }
        click("speed-PAUSED");
        check(landedAt >= day && landedAt <= day + 6,
                "fast forward covers 24 clock hours (" + landedAt + " ticks, a day is " + day + ")");
        check(landedSeconds > 4.7 && landedSeconds < 5.8,
                String.format("fast forward takes about 5 s (%.2f s)", landedSeconds));
        // Speed through it, sample to sample: one rise then one fall, fastest near the middle.
        double peak = 0;
        double peakAt = 0;
        int turns = 0;
        double lastRate = 0;
        boolean rising = true;
        for (int k = 1; k < samples.size(); k++) {
            double rate = (samples.get(k)[1] - samples.get(k - 1)[1]) / (samples.get(k)[0] - samples.get(k - 1)[0]);
            if (rate > peak) {
                peak = rate;
                peakAt = samples.get(k)[0];
            }
            if (rising && rate < lastRate * 0.8 && lastRate > 100) {
                rising = false;
                turns++;
            } else if (!rising && rate > lastRate * 1.25 && rate > 100) {
                rising = true;
                turns++;
            }
            lastRate = rate;
        }
        log(String.format("  fast forward: peak %.0f ticks/s at %.2f s", peak, peakAt));
        check(turns == 1 && peakAt > 1.8 && peakAt < 3.4 && peak > 900,
                String.format("fast forward speeds up, peaks mid-way (%.0f ticks/s at %.2f s) and slows down", peak,
                        peakAt));
        PlaySpeed landed = landedSpeed;
        check(landed == PlaySpeed.X1, "fast forward lands at 1x (" + landed + ")");
    }

    // ------------------------------------------------------------------ the guided tour

    /** Walks the whole tour, doing each thing it asks, and checks it leaves the screen as it found it. */
    private void tour(PlayScreen p, GameSession s) throws Exception {
        Tour t = fx(p::tour);
        pause(600);
        check(fx(t::active), "the tour opens over the play screen");
        check(fx(p::speed) == PlaySpeed.PAUSED, "the tour pauses the contract");
        long tick0 = fx(s::sessionTick);
        int selected0 = fx(p::selected);
        int steps = fx(t::stepCount);
        check(steps >= 24, "the tour has a stop for every tool and readout (" + steps + ")");
        auditButtons("the tour card");
        double sw = fx(() -> scene().getWidth());
        double sh = fx(() -> scene().getHeight());
        List<String> lost = new ArrayList<>();
        List<String> covered = new ArrayList<>();
        List<String> offScreen = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        java.util.Set<String> pictures = java.util.Set.of("WELCOME, ENGINEER", "FAVORABILITY",
                "LEVEL OF SERVICE AND QUEUES", "SIGNALS UP CLOSE", "CYCLE LENGTH", "TIME-SPACE DIAGRAM",
                "MEASURES");
        boolean tried = true;
        for (int guard = 0; guard < 60 && fx(t::active); guard++) {
            pause(guard == 0 ? 0 : 900);
            String title = fx(() -> t.current().title());
            seen.add(title);
            boolean centred = fx(() -> t.current().target() == null);
            Bounds target = fx(t::currentTarget);
            Bounds card = fx(() -> {
                Node c = scene().lookup("#tour-card");
                return c.localToScene(c.getBoundsInLocal());
            });
            if (!centred && (target == null || target.getMaxX() < 0 || target.getMaxY() < 0
                    || target.getMinX() > sw || target.getMinY() > sh)) {
                lost.add(title);
            }
            if (target != null && card.contains(target.getCenterX(), target.getCenterY())
                    && target.getWidth() * target.getHeight() < sw * sh * 0.4) {
                covered.add(title);
            }
            if (card.getMinX() < -0.5 || card.getMinY() < -0.5 || card.getMaxX() > sw + 0.5
                    || card.getMaxY() > sh + 0.5) {
                offScreen.add(title);
            }
            if (pictures.contains(title)) {
                snap("tour-" + title.toLowerCase().replaceAll("[^a-z]+", "-"));
            }
            int at = fx(t::index);
            String task = null;
            if (title.equals("THE INSPECTOR")) {
                task = "next";
            } else if (title.equals("CYCLE LENGTH")) {
                task = "cycle-plus";
            } else if (title.equals("WORK ORDERS")) {
                // ISSUE is in the highlight here; the tour must not let it spend anything.
                click("issue");
                check(fx(() -> s.revisions().size()) == 0 && fx(t::active),
                        "ISSUE is refused while the tour is up");
                task = "revert";
            }
            if (task == null) {
                click("tour-next");
                continue;
            }
            // A step with something to try moves on by itself once it is done.
            click(task);
            boolean moved = false;
            for (int k = 0; k < 40 && !moved; k++) {
                pause(100);
                moved = !fx(t::active) || fx(t::index) != at;
            }
            tried &= moved;
            if (!moved) {
                log("  tour step " + title + " did not move on after " + task);
                click("tour-next");
            }
        }
        log("  tour: " + String.join(" | ", seen));
        check(!fx(t::active), "FINISH closes the tour");
        check(seen.size() == steps, "the tour visits every step once (" + seen.size() + " of " + steps + ")");
        check(lost.isEmpty(), "every step points at something on screen" + (lost.isEmpty() ? "" : " " + lost));
        check(covered.isEmpty(), "the card never sits on what it points at" + (covered.isEmpty() ? "" : " " + covered));
        check(offScreen.isEmpty(), "the card stays inside the window" + (offScreen.isEmpty() ? "" : " " + offScreen));
        check(tried, "each try-it step moves on by itself once it is done");
        check(fx(s::sessionTick) == tick0, "no contract time passes during the tour");
        check(fx(p::speed) == PlaySpeed.X1, "after the tour the contract runs at 1x again");
        check(fx(p::selected) == selected0, "after the tour the selection is back where it was");
        boolean anyDraft = false;
        for (int i = 0; i < 4; i++) {
            final int k = i;
            anyDraft |= fx(() -> p.draftDiffers(k));
        }
        check(!anyDraft && fx(() -> s.revisions().size()) == 0, "the tour leaves no drafts and issues nothing");

        // The ? button runs it again; Esc leaves.
        click("help");
        check(fx(t::active) && fx(p::speed) == PlaySpeed.PAUSED, "the ? button reopens the tour, paused");
        fxRun(() -> t.key(javafx.scene.input.KeyCode.RIGHT));
        check(fx(t::index) > 0, "the right arrow key moves the tour on");
        fxRun(() -> t.key(javafx.scene.input.KeyCode.ESCAPE));
        check(!fx(t::active) && fx(p::speed) == PlaySpeed.X1, "Esc ends the tour and the contract runs again");
    }

    // ------------------------------------------------------------------ the script

    private void script() throws Exception {
        if (getParameters().getRaw().contains("--only=contract3")) {
            // A short run while working on Contract 3: straight to it from the briefing.
            pause(800);
            click("contract-level3");
            contractThree(false);
            return;
        }
        pause(700);
        log("window " + scene().getWidth() + " x " + scene().getHeight());

        // Briefing and theme switch.
        check(fx(() -> current() instanceof BriefingScreen), "app opens on the briefing screen");
        ThemeMode startMode = fx(() -> theme().mode());
        WritableImage first = snap("briefing");
        auditButtons("the briefing");
        click("theme");
        check(fx(() -> theme().mode()) == startMode.other(), "theme button switches the theme at runtime");
        WritableImage second = snap("briefing-other-theme");
        check(first.getPixelReader().getArgb(4, 4) != second.getPixelReader().getArgb(4, 4),
                "the paper colour on screen changes with the theme");
        click("theme");

        // Into Level 1 by way of the guided tour (Contract 2 below goes in by BEGIN CONTRACT).
        click("tour");
        check(fx(() -> current() instanceof PlayScreen), "TAKE THE TOUR opens the play screen");
        PlayScreen p = play();
        GameSession s = p.session();
        check(s.level().id().equals("level1"), "the session is Level 1");
        tour(p, s);
        pause(400);
        snap("play-start");
        auditButtons("the play screen");

        check(fx(s::closingLabel).equals("FRI 21:00"), "the contract strip says the contract closes FRI 21:00");
        check(!fx(() -> s.renewal().renewed()), "at the start the renewal outlook is AT RISK ("
                + fx(() -> s.renewal().firstShortfall().shortfall()) + ")");

        // Real-time loop: 1x, 4x, pause.
        long t0 = fx(s::sessionTick);
        long d0 = fx(p::mapDraws);
        pause(2000);
        long t1 = fx(s::sessionTick);
        long d1 = fx(p::mapDraws);
        check(t1 - t0 >= 6 && t1 - t0 <= 18, "1x runs about 6 sim ticks per second (" + (t1 - t0) + " in 2 s)");
        check(d1 - d0 >= 60, "while running, the map repaints at the display rate, not the 10 fps flipbook ("
                + (d1 - d0) + " repaints in 2 s)");
        click("speed-X4");
        pause(2000);
        long t2 = fx(s::sessionTick);
        check(t2 - t1 >= 24 && t2 - t1 <= 65, "4x runs about 24 sim ticks per second (" + (t2 - t1) + " in 2 s)");
        check(fx(() -> scene().lookup("#speed-X8")) == null, "there is no 8x button any more");
        click("speed-PAUSED");
        pause(300);
        long t3 = fx(s::sessionTick);
        long d3 = fx(p::mapDraws);
        pause(1000);
        long t4 = fx(s::sessionTick);
        long d4 = fx(p::mapDraws);
        check(t4 == t3, "pause stops the simulation");
        check(d4 - d3 <= 15, "paused, the map repaints only at the flipbook rate (" + (d4 - d3) + " in 1 s)");

        // Monday morning rush on the old timings.
        long toRush = Math.max(0, 630 - fx(s::sessionTick));
        advance(p, toRush);
        double before = fx(s::liveCongestion);
        snap("monday-am-rush-default-timing");

        // The map opens zoomed in on the worst intersection.
        int opened = fx(p::selected);
        check(Math.abs(fx(p::viewCenterX) - fx(() -> p.nodeX(opened))) < 5,
                "the map opens centred on the selected (worst) intersection");

        // The arrows glide the view to the intersection they select.
        click("next");
        pause(1200);
        int afterNext = fx(p::selected);
        check(afterNext == (opened + 1) % 4 && Math.abs(fx(p::viewCenterX) - fx(() -> p.nodeX(afterNext))) < 5,
                "the > button selects the next intersection and moves the map to it");
        snap("glided-to-next");

        // Close up on the signals: heads over every lane, pedestrian signals, signs, the cabinet.
        for (int k = 0; k < 7; k++) {
            click("zoom-in");
            if (k == 2) {
                snap("signals-near");
            }
        }
        snap("signals-closeup");
        for (int k = 0; k < 7; k++) {
            click("zoom-out");
        }

        // The key map moves the view: tap its west end.
        double before0 = fx(p::viewCenterX);
        fxRun(() -> {
            double[] r = MapRenderer.keyMapRect(((javafx.scene.canvas.Canvas) ((CanvasPane) scene().lookup("#map"))
                    .canvas()).getWidth(), ((CanvasPane) scene().lookup("#map")).canvas().getHeight());
            if (r == null) {
                throw new AssertionError("no key map at this size");
            }
            tapLocal("#map", r[0] + 8, r[1] + r[3] / 2);
        });
        pause(1200);
        check(fx(p::viewCenterX) < before0 - 200, "tapping the key map moves the view along the corridor");

        // Fit the whole corridor, tap intersection 1 on the map, then dial in the known-good plan.
        click("zoom-fit");
        pause(300);
        fxRun(() -> {
            double[] local = p.screenPositionOf(0);
            tapLocal("#map", local[0], local[1]);
        });
        check(fx(p::selected) == 0, "tapping an intersection on the map selects it");

        List<GameCommand> target = Solutions.knownGoodRetiming(s.level());
        for (int i = 0; i < target.size(); i++) {
            SignalPlan want = ((GameCommand.Retime) target.get(i)).plan();
            while (fx(p::selected) != i) {
                click("next");
            }
            if (i == 0) {
                dial(p, i, want, true);
                click("copy-cycle");
            }
            dial(p, i, want, false);
            int index = i;
            check(fx(() -> p.draft(index)).equals(want), "steppers set the draft for signal " + (i + 1) + " to " + want);
        }
        double fundsBefore = fx(() -> s.ledger().remaining());
        check(fx(() -> s.revisions().size()) == 0, "editing drafts issues nothing");
        snap("drafts-ready");
        click("issue-all");
        for (int i = 0; i < target.size(); i++) {
            int index = i;
            check(fx(() -> s.sim().plan(index)).equals(((GameCommand.Retime) target.get(i)).plan()),
                    "work order put the plan in the field at signal " + (i + 1));
        }
        check(fx(() -> s.revisions().size()) == 4, "four revisions were logged");
        check(fx(() -> s.ledger().remaining()) < fundsBefore, "work orders cost money");
        snap("retimed");
        click("tab-LOG");
        snap("revision-table");

        // The same hour on Tuesday, retimed, seen close up: the fast-forward button, from pause.
        click("prev");
        click("next");
        pause(1000);
        fastForwardADay(p, s);
        double after = fx(s::liveCongestion);
        log(String.format("congestion index at 08:30: %.1f on old timings, %.1f retimed", before, after));
        check(after < before - 5, "retiming lowers the congestion index");
        snap("tuesday-am-rush-retimed");

        // Measures tab: a risky measure asks for confirmation; cancel it.
        while (fx(p::selected) != 1) {
            click("next");
        }
        click("tab-MEASURES");
        check(fx(() -> s.option(MeasureType.ROUNDABOUT, 1).status()) == GameSession.OptionStatus.RISKY,
                "a roundabout at CR 613 (Marlow) is available but risky");
        check(fx(() -> s.option(MeasureType.ROUNDABOUT, 3).status()) == GameSession.OptionStatus.AVAILABLE,
                "a roundabout at Gifflin Commons is available");
        click("measure-ROUNDABOUT");
        snap("risky-measure-confirm");
        click("cancel-order");
        check(fx(() -> s.underConstruction(1)) == null, "cancel orders nothing");

        // Dark (or light) theme during play.
        click("theme");
        snap("play-other-theme");
        click("theme");
        click("tab-TIMING");

        // Night shot, then run out the week.
        advance(p, fx(() -> s.config().sim().secondsPerClockHour()) * 14L);
        snap("night");
        advance(p, fx(s::durationTicks));
        pause(600);
        check(fx(() -> current() instanceof ReportScreen), "the report card appears when the week ends");
        ReportScreen report = fx(() -> (ReportScreen) current());
        pause(1800);
        check(fx(report::stampLanded), "the stamp animation plays to its last frame");
        check(report.card().passed(), "known-good retiming is stamped RENEWED (favorability "
                + report.card().favorability() + ", pass mark " + report.card().passMark() + ")");
        check(fx(() -> scene().lookup("#next-contract") instanceof Button),
                "a renewed contract offers NEXT CONTRACT");
        check(fx(() -> s.revisions().get(s.revisions().size() - 1).text()).equals("CONTRACT CLOSED: RENEWED"),
                "the revision table records the renewal");
        snap("report-pass");
        auditButtons("the report card");
        click("theme");
        pause(300);
        snap("report-pass-other-theme");
        click("theme");

        // Retry: a fresh session, this time a roundabout and nothing else.
        click("retry");
        check(fx(() -> current() instanceof PlayScreen), "RETRY starts the level again at once");
        PlayScreen p2 = play();
        GameSession s2 = p2.session();
        check(s2 != s && fx(s2::sessionTick) < 60 && s2.seed() == s.seed() + 1,
                "the retry is a fresh session with the next seed");
        check(fx(() -> s2.sim().plan(1)).equals(s2.level().corridor().intersections().get(1).defaultPlan()),
                "the retry starts on the default timings again");
        click("speed-PAUSED");
        while (fx(p2::selected) != 1) {
            click("next");
        }
        click("tab-MEASURES");
        click("measure-ROUNDABOUT");
        click("confirm-order");
        check(fx(() -> s2.underConstruction(1)) == MeasureType.ROUNDABOUT, "confirming starts roundabout work");
        advance(p2, 900);
        snap("work-zone");
        advance(p2, 4320);
        check(fx(() -> s2.isRoundabout(1)), "the roundabout opens when construction ends");
        snap("roundabout-open");
        click("tab-LOG");
        snap("roundabout-log");
        // Nine hours before the close: fast forward warns, then runs to the end in 5 s.
        long nineBefore = fx(() -> s2.durationTicks() - 9L * s2.config().sim().secondsPerClockHour());
        advance(p2, nineBefore - fx(s2::sessionTick));
        check(fx(p2::fastForwardEndsContract), "nine hours from the close, fast forward would end the contract");
        String tip = fx(p2::fastForwardTip);
        check(tip.startsWith("WARNING") && tip.contains("END OF THE CONTRACT") && tip.contains("FRI 21:00"),
                "hovering over fast forward warns that it runs to the end of the contract (" + tip + ")");
        check(fx(() -> scene().lookup("#fast-forward").getStyleClass().contains("jt-risky")),
                "the fast-forward button is marked in red when it would end the contract");
        // A picture of the warning as it pops up over the button (the tooltip is its own window).
        fxRun(() -> {
            Button ff = (Button) scene().lookup("#fast-forward");
            javafx.geometry.Point2D at = ff.localToScreen(0, ff.getHeight() + 4);
            ff.getTooltip().show(ff, at.getX(), at.getY());
        });
        pause(400);
        WritableImage tipImage = fx(() -> ((Button) scene().lookup("#fast-forward")).getTooltip().getScene()
                .snapshot(null));
        PngWriter.write(tipImage, out.resolve(String.format("%02d-%s.png", ++shot, "fast-forward-warning")));
        snap("fast-forward-warning-bar");
        fxRun(() -> ((Button) scene().lookup("#fast-forward")).getTooltip().hide());
        double tipStarted = System.nanoTime();
        click("fast-forward");
        for (int k = 0; k < 160 && !fx(() -> current() instanceof ReportScreen); k++) {
            pause(50);
        }
        double tookEnd = (System.nanoTime() - tipStarted) / 1e9;
        check(fx(() -> current() instanceof ReportScreen) && tookEnd > 4.6 && tookEnd < 6.0,
                String.format("fast forward lands on the close of the contract in about 5 s (%.2f s)", tookEnd));
        pause(600);
        ReportScreen report2 = fx(() -> (ReportScreen) current());
        pause(1800);
        check(!report2.card().passed(), "old timings plus a risky roundabout is stamped NOT RENEWED (favorability "
                + report2.card().favorability() + ")");
        check(fx(() -> scene().lookup("#next-contract")) == null, "a contract not renewed offers no next contract");
        snap("report-fail");

        click("briefing");
        check(fx(() -> current() instanceof BriefingScreen), "BRIEFING returns to the briefing");
        contractTwo();
    }

    /** Contract 2: the skewed crossing, a crash, and a roundabout that gets the contract renewed. */
    private void contractTwo() throws Exception {
        click("contract-level2");
        check(fx(() -> level().id()).equals("level2"), "the CONTRACT 2 button opens Contract 2's briefing");
        snap("briefing-contract-2");
        click("begin");
        PlayScreen p = play();
        GameSession s = p.session();
        click("speed-PAUSED");
        int site = s.level().crashSite();
        check(fx(() -> s.sim().skewDeg(site)) == 40.0, "Hollow Brook Rd crosses 40 degrees off square");
        check(fx(() -> s.predictedCrashes(site)) > s.level().maxCrashesPerYear(),
                "predicted crashes start above the renewal limit (" + fx(() -> s.predictedCrashes(site)) + ")");
        while (fx(p::selected) != site) {
            click("next");
        }
        pause(1200);
        snap("contract-2-skewed-crossing");
        // The demonstration crash: a left turn across oncoming traffic in the first clock hour.
        long hour = fx(() -> s.config().sim().secondsPerClockHour());
        for (long i = 0; i < hour && !fx(() -> s.sim().scene().live()); i++) {
            advance(p, 1);
        }
        com.micharski.jerseytraffic.sim.Scene scene = fx(() -> s.sim().scene());
        check(scene.live() && scene.intersection() == site, "a crash is scheduled at Hollow Brook Rd in the first hour");
        sceneShot(p, s, scene.crashTick() + 5, "contract-2-scene-crash");
        check(fx(() -> s.crashes().size()) == 1
                        && fx(() -> s.crashes().get(0).type()) == Safety.CrashType.LEFT_TURN,
                "the first crash is the left turn across oncoming traffic");
        sceneShot(p, s, scene.crashTick() + 24, "contract-2-scene-passing");
        check(fx(() -> p.vehicles().sceneProps()) != null, "the picture shows the scene");
        sceneShot(p, s, scene.policeTick() + 16, "contract-2-scene-police");
        check(fx(() -> p.vehicles().sceneProps().officers().size()) == 2, "two officers direct traffic");
        check(scene.policeTick() - scene.crashTick() == 30, "police arrive 10 clock minutes after the crash");
        check(scene.holdTick() - scene.crashTick() <= 90 && scene.towTick() - scene.crashTick() >= 90,
                "the tow truck is in place 30 clock minutes after the crash");
        sceneShot(p, s, scene.towTick() + 6, "contract-2-scene-tow");
        sceneShot(p, s, scene.clearTick() + 5, "contract-2-scene-cleared");
        sceneShot(p, s, scene.clearTick() + 150, "contract-2-scene-over");
        check(fx(() -> p.vehicles().sceneProps()) == null, "the scene is gone once the tow truck and police have left");
        while (fx(p::selected) != site) {
            click("next");
        }
        check(fx(() -> scene().lookup("#tab-DESIGN")) == null, "Contract 2 has no road editor: that starts with Contract 3");
        click("tab-MEASURES");
        // Every predefined project is drawn on the map before it is confirmed.
        check(!fx(p::previewing), "the map shows the road in the field until a project is picked");
        click("measure-REALIGNMENT");
        pause(900);
        check(fx(p::previewing) && fx(p::pendingOrder) == MeasureType.REALIGNMENT,
                "picking REALIGN CROSS STREET previews it on the map");
        check(fx(() -> p.drawnRoad().skewDeg(site)) == 0.0 && fx(() -> p.drawnGeometry().realigned(site)),
                "the preview squares the crossing on a curve");
        check(fx(() -> s.sim().skewDeg(site)) == 40.0, "the road in the field is untouched by the preview");
        check(fx(() -> ((Label) scene().lookup("#confirm-text")).getText()).contains("THE MAP SHOWS THE ROAD AS IT WOULD BE BUILT"),
                "the confirmation says the map is showing the proposal");
        snap("contract-2-realignment-preview");
        click("measure-SAFETY_UPGRADE");
        check(!fx(p::previewing), "a project that leaves the layout alone has nothing to preview");
        click("measure-ROUNDABOUT");
        pause(900);
        check(fx(p::previewing) && fx(() -> p.drawnRoad().control(site)) == FlowSimulation.Control.ROUNDABOUT,
                "picking ROUNDABOUT CONVERSION previews the roundabout");
        snap("contract-2-roundabout-preview");
        click("cancel-order");
        check(!fx(p::previewing), "CANCEL puts the road in the field back on the map");
        click("measure-ROUNDABOUT");
        click("confirm-order");
        check(!fx(p::previewing), "confirming the order ends the preview");
        check(fx(() -> s.underConstruction(site)) == MeasureType.ROUNDABOUT, "a roundabout is ordered at Hollow Brook Rd");
        advance(p, fx(() -> s.config().sim().secondsPerClockHour()) * 17L);
        check(fx(() -> s.sim().skewDeg(site)) == 0.0 && fx(() -> s.isRoundabout(site)),
                "the roundabout opens and squares the crossing");
        check(fx(() -> s.predictedCrashes(site)) <= s.level().maxCrashesPerYear(),
                "predicted crashes fall below the limit (" + fx(() -> s.predictedCrashes(site)) + ")");
        pause(1200);
        snap("contract-2-roundabout");
        advance(p, fx(s::durationTicks));
        pause(600);
        ReportScreen report = fx(() -> (ReportScreen) current());
        pause(1800);
        check(report.card().passed(), "Contract 2 with a roundabout is RENEWED (favorability "
                + report.card().favorability() + ", crashes " + report.card().crashesAfter() + ")");
        check(report.card().renewal().terms().size() == 2, "Contract 2 has two renewal terms");
        snap("contract-2-report");
        contractThree(true);
    }

    /** Fires a press, a drag in steps and a release across a node, in its own coordinates (call on the FX thread). */
    private void dragLocal(String id, double x0, double y0, double x1, double y1) {
        Node node = scene().lookup(id);
        int steps = 8;
        for (int k = 0; k <= steps + 1; k++) {
            javafx.event.EventType<MouseEvent> type = k == 0 ? MouseEvent.MOUSE_PRESSED
                    : k == steps + 1 ? MouseEvent.MOUSE_RELEASED : MouseEvent.MOUSE_DRAGGED;
            double f = Math.min(1.0, k / (double) steps);
            javafx.geometry.Point2D q = node.localToScene(x0 + (x1 - x0) * f, y0 + (y1 - y0) * f);
            Event.fireEvent(node, new MouseEvent(type, q.getX(), q.getY(), q.getX(), q.getY(), MouseButton.PRIMARY, 1,
                    false, false, false, false, type != MouseEvent.MOUSE_RELEASED, false, false, true, false,
                    true, null));
        }
    }

    /** Where a point of the road on the map (square-layout world coordinates) is on the map canvas. */
    private double[] onMap(PlayScreen p, double wx, double wy) throws Exception {
        return fx(() -> {
            double[] w = p.drawnGeometry().warp(wx, wy);
            return new double[] {p.camera().sx(w[0]), p.camera().sy(w[1])};
        });
    }

    private void goTo(PlayScreen p, int i) throws Exception {
        for (int guard = 0; guard < 12 && fx(p::selected) != i; guard++) {
            click("next");
        }
        pause(900);                                 // the map glides there
    }

    /**
     * Contract 3: five signals out of step and a road with three faults. The signals are put in
     * step from the TIMING tab; the road is redrawn in the editor (a lane by a tap on the map, a
     * turn lane by a drag, a left-turn phase, a slip lane by a tap on a corner), built over a
     * day, and the contract is renewed.
     */
    private void contractThree(boolean fromReport) throws Exception {
        if (fromReport) {
            click("next-contract");
        }
        check(fx(() -> level().id()).equals("level3"), fromReport
                ? "NEXT CONTRACT after Contract 2 opens Contract 3's briefing" : "the CONTRACT 3 button opens its briefing");
        snap("briefing-contract-3");
        click("begin");
        PlayScreen p = play();
        GameSession s = p.session();
        click("speed-PAUSED");
        int n = fx(() -> s.sim().size());
        double m = MapGeometry.WORLD_PER_METER;
        check(fx(() -> scene().lookup("#tab-DESIGN")) instanceof Button, "Contract 3 has a DESIGN tab");
        java.util.Set<Integer> cycles = new java.util.TreeSet<>();
        for (int i = 0; i < n; i++) {
            int at = i;
            cycles.add(fx(() -> s.sim().plan(at).cycleSeconds()));
        }
        check(cycles.size() >= 4, "the signals start out of step, on cycles of " + cycles + " s");
        advance(p, fx(() -> s.config().sim().secondsPerClockHour()) * 2L);
        fxRun(() -> p.showAt(Solutions3.MILL, 900));
        pause(1500);
        snap("contract-3-out-of-step");

        // Put the signals in step: one cycle, alternate offsets.
        List<GameCommand> answer = Solutions3.full(s.level());
        for (int i = 0; i < n; i++) {
            goTo(p, i);
            dial(p, i, ((GameCommand.Retime) answer.get(i)).plan(), false);
        }
        click("issue-all");
        for (int i = 0; i < n; i++) {
            int at = i;
            check(fx(() -> s.sim().plan(at)).equals(((GameCommand.Retime) answer.get(at)).plan()),
                    "signal " + (i + 1) + " is retimed to the common cycle");
        }

        // Mill Lane: the missing lane each way. Eastbound by a tap on the map, westbound from the panel.
        goTo(p, Solutions3.MILL);
        click("tab-DESIGN");
        pause(1200);
        check(fx(p::editing) && !fx(() -> p.editor().changed(Solutions3.MILL)), "the DESIGN tab opens the road editor on the road as built");
        check(fx(p::speed) == PlaySpeed.PAUSED, "the clock is stopped in the editor");
        auditButtons("the road editor (lanes)");
        snap("contract-3-editor-open");
        check(fx(() -> p.editor().draft(Solutions3.MILL).eb().lanes()) == 1, "Mill Lane has one lane each way");
        double stopEb = fx(() -> p.drawnGeometry().stopLineX(Solutions3.MILL, Direction.EB));
        double[] plus = fx(() -> p.editor().handlePoint("SEGMENT_ADD", Solutions3.MILL, Direction.EB));
        check(plus != null && plus[0] > 0 && plus[0] < fx(p::mapWidth), "the road up to Mill Lane has a + in view, close in as the editor opens");
        fxRun(() -> tapLocal("#map", plus[0], plus[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).eb().lanes()) == 2, "tapping the + beside the road adds an eastbound lane");
        check(fx(() -> p.drawnRoad().approach(Solutions3.MILL, Direction.EB).lanes()) == 2
                        && fx(() -> s.sim().approach(Solutions3.MILL, Direction.EB).lanes()) == 1,
                "the map shows the draft; the road in the field is as it was");
        double[] minus = onMap(p, stopEb - 18 * m, fx(() -> p.drawnGeometry().mainLaneOffset(0)));
        fxRun(() -> tapLocal("#map", minus[0], minus[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).eb().lanes()) == 1, "tapping - on a lane at the stop line takes it out");

        // The quick way: with another intersection selected, tap the road between two intersections.
        goTo(p, Solutions3.FERRY);
        fxRun(() -> p.showAt(Solutions3.MILL, 1500));
        pause(1500);
        double ferryX = fx(() -> p.drawnGeometry().nodeX(Solutions3.FERRY));
        double millX = fx(() -> p.drawnGeometry().nodeX(Solutions3.MILL));
        double depotX = fx(() -> p.drawnGeometry().nodeX(Solutions3.DEPOT));
        double[] south = onMap(p, ferryX + (millX - ferryX) * 0.3, fx(() -> p.drawnGeometry().mainLaneOffset(0)));
        check(fx(() -> p.editor().hover(south[0], south[1])) && !fx(() -> p.editor().hover(south[0], south[1]))
                        && fx(() -> p.editor().hoverOff()),
                "the stretch of road under the mouse lights up before the click");
        fxRun(() -> p.editor().hover(south[0], south[1]));
        pause(300);
        snap("contract-3-editor-hover");
        fxRun(() -> p.editor().hoverOff());
        fxRun(() -> tapLocal("#map", south[0], south[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).eb().lanes()) == 2 && fx(p::selected) == Solutions3.MILL,
                "one tap on the eastbound side between Ferry Rd and Mill Lane adds the lane there, and selects Mill Lane");
        check(!fx(() -> p.editor().changed(Solutions3.FERRY)), "the intersection that was selected is not changed by it");
        goTo(p, Solutions3.FERRY);
        fxRun(() -> p.showAt(Solutions3.MILL, 1500));
        pause(1500);
        double[] north = onMap(p, millX + (depotX - millX) * 0.6, -fx(() -> p.drawnGeometry().mainLaneOffset(0)));
        fxRun(() -> tapLocal("#map", north[0], north[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).wb().lanes()) == 2 && fx(p::selected) == Solutions3.MILL,
                "one tap on the westbound side between Mill Lane and Depot Rd adds the lane there");
        // Each stretch has a - and a + of its own, whichever intersection is selected.
        goTo(p, Solutions3.DEPOT);
        fxRun(() -> p.showAt(Solutions3.MILL, 1500));
        pause(1500);
        double[] less = fx(() -> p.editor().handlePoint("SEGMENT_REMOVE", Solutions3.MILL, Direction.WB));
        check(less != null && less[0] > 0 && less[0] < fx(p::mapWidth), "the stretch from Depot Rd to Mill Lane has a - in view");
        fxRun(() -> tapLocal("#map", less[0], less[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).wb().lanes()) == 1 && fx(p::selected) == Solutions3.MILL,
                "the - at the middle of a stretch takes a lane out of it");
        double[] more = fx(() -> p.editor().handlePoint("SEGMENT_ADD", Solutions3.MILL, Direction.WB));
        fxRun(() -> tapLocal("#map", more[0], more[1]));
        check(fx(() -> p.editor().draft(Solutions3.MILL).wb().lanes()) == 2, "and the + beside it puts one back");
        // A lane on a stretch that belongs to another intersection: both drafts are on the map, one button orders both.
        double[] east = onMap(p, millX + (depotX - millX) * 0.5, fx(() -> p.drawnGeometry().mainLaneOffset(0)));
        int depotLanes = fx(() -> p.editor().draft(Solutions3.DEPOT).eb().lanes());
        fxRun(() -> tapLocal("#map", east[0], east[1]));
        check(fx(() -> p.editor().draft(Solutions3.DEPOT).eb().lanes()) == depotLanes + 1 && fx(p::selected) == Solutions3.DEPOT,
                "a tap on the eastbound side between Mill Lane and Depot Rd adds a lane to the road up to Depot Rd");
        check(fx(() -> p.drawnRoad().approach(Solutions3.MILL, Direction.EB).lanes()) == 2
                        && fx(() -> p.drawnRoad().approach(Solutions3.DEPOT, Direction.EB).lanes()) == depotLanes + 1,
                "the map shows the drafts for both intersections at once");
        Button all = (Button) fx(() -> scene().lookup("#confirm-all-designs"));
        check(fx(all::isVisible) && fx(all::getText).startsWith("CONFIRM ALL DRAFTS (2)"),
                "CONFIRM ALL DRAFTS offers both in one press");
        pause(400);
        snap("contract-3-editor-stretches");
        auditButtons("the road editor (drafts at two intersections)");
        double[] back = fx(() -> p.editor().handlePoint("SEGMENT_REMOVE", Solutions3.DEPOT, Direction.EB));
        fxRun(() -> tapLocal("#map", back[0], back[1]));
        check(!fx(() -> p.editor().changed(Solutions3.DEPOT)) && fx(all::getText).startsWith("CONFIRM ALL DRAFTS (1)"),
                "taking the lane out again drops the draft for Depot Rd; Mill Lane's is still waiting");
        goTo(p, Solutions3.MILL);
        fxRun(() -> p.showAt(Solutions3.MILL, 360));
        pause(1200);
        check(fx(() -> p.editor().draft(Solutions3.MILL)).equals(Solutions3.millLanes(fx(() -> s.sim().design(Solutions3.MILL)))),
                "the draft for Mill Lane has two lanes each way");
        String quote = fx(() -> ((Label) scene().lookup("#design-quote")).getText());
        check(quote.contains("EB: ADD 1 LANE") && quote.contains("WB: ADD 1 LANE") && quote.contains("24 h OF CONSTRUCTION"),
                "the draft is priced item by item, with a day's construction");
        snap("contract-3-editor-lanes");
        double before = fx(() -> s.ledger().remaining());
        click("confirm-design");
        check(fx(() -> s.underConstruction(Solutions3.MILL)) == MeasureType.REBUILD
                        && fx(() -> s.pendingDesign(Solutions3.MILL)) != null && fx(() -> s.ledger().remaining()) < before,
                "CONFIRM orders the rebuild at Mill Lane and charges for it");
        check(!fx(p::editing), "an intersection under construction cannot be drawn up again until it opens");

        // Ferry Rd: left-turn lanes (one dragged out on the map), doghouse heads, a left-turn phase.
        goTo(p, Solutions3.FERRY);
        check(fx(p::editing), "the editor moves to Ferry Rd");
        double stopFerry = fx(() -> p.drawnGeometry().stopLineX(Solutions3.FERRY, Direction.EB));
        double[] grip = onMap(p, stopFerry - 6 * m, 0);
        double[] pulled = onMap(p, stopFerry - 60 * m, 0);
        fxRun(() -> dragLocal("#map", grip[0], grip[1], pulled[0], pulled[1]));
        check(fx(() -> p.editor().draft(Solutions3.FERRY).eb().leftBayM()) == 60,
                "dragging the grip out of the stop line builds a 60 m left-turn lane ("
                        + fx(() -> p.editor().draft(Solutions3.FERRY).eb().leftBayM()) + " m)");
        fxRun(() -> dragLocal("#map", pulled[0], pulled[1], grip[0], grip[1]));
        check(fx(() -> p.editor().draft(Solutions3.FERRY).eb().leftBayM()) == 0, "dragging it back to the stop line removes it");
        fxRun(() -> dragLocal("#map", grip[0], grip[1], pulled[0], pulled[1]));
        for (int k = 0; k < 4; k++) {
            click("wb-left-plus");
        }
        check(fx(() -> p.editor().draft(Solutions3.FERRY).wb().leftBayM()) == 60, "the panel's stepper builds the westbound one");
        snap("contract-3-editor-turn-lanes");
        click("tool-SIGNALS");
        click("left-phase-main");
        click("stage-1-more");
        click("stage-1-more");
        check(fx(() -> p.editor().draft(Solutions3.FERRY)).equals(Solutions3.ferryLefts(fx(() -> s.sim().design(Solutions3.FERRY)))),
                "ADD LEFT-TURN PHASE hangs doghouse heads and adds a stage for both left turns");
        check(fx(() -> scene().lookup("#stage-0-EB-LEFT").getStyleClass().contains("jt-go"))
                        && !fx(() -> scene().lookup("#stage-0-EB-THROUGH").getStyleClass().contains("jt-go")),
                "the stage grid shows the left turns alone in stage 1");
        auditButtons("the road editor (signals)");
        pause(400);
        snap("contract-3-editor-signals");
        fxRun(() -> p.reveal(scene().lookup("#stage-block-0")));
        pause(300);
        snap("contract-3-editor-stages");
        click("stage-0-WB-LEFT");
        check(!fx(() -> p.editor().draft(Solutions3.FERRY).stages().get(0).green(Direction.WB, Turn.LEFT))
                        && !fx(() -> scene().lookup("#confirm-design").isDisabled()),
                "a movement is taken out of a stage with a tap; the westbound left turn still has its permitted green");
        click("stage-0-WB-LEFT");
        // Left as a draft: it is ordered together with Depot Rd's, below.

        // Depot Rd: a slip lane for the right turns off the cross street, by a tap on its corner.
        goTo(p, Solutions3.DEPOT);
        click("tool-SLIP");
        double[] corner = fx(() -> {
            MapGeometry geo = p.drawnGeometry();
            double out = MapGeometry.CORNER_RADIUS * 0.9;
            double h = geo.mainHalfWidth(MapGeometry.boxLanes(p.drawnRoad(), Solutions3.DEPOT));
            return new double[] {geo.nodeX(Solutions3.DEPOT) + geo.crossHalf(Solutions3.DEPOT) + out, h + out};
        });
        double[] tapAt = onMap(p, corner[0], corner[1]);
        fxRun(() -> tapLocal("#map", tapAt[0], tapAt[1]));
        check(fx(() -> p.editor().draft(Solutions3.DEPOT).nb().slip()), "tapping the south-east corner adds a slip lane for northbound right turns");
        auditButtons("the road editor (slip lanes)");
        pause(400);
        snap("contract-3-editor-slip");
        check(fx(() -> p.editor().draftCount()) == 2 && fx(() -> p.editor().changed(Solutions3.FERRY)),
                "the draft for Ferry Rd is kept while Depot Rd is drawn up");
        double funds = fx(() -> s.ledger().remaining());
        click("confirm-all-designs");
        check(fx(() -> s.underConstruction(Solutions3.FERRY)) == MeasureType.REBUILD
                        && fx(() -> s.underConstruction(Solutions3.DEPOT)) == MeasureType.REBUILD
                        && fx(() -> p.editor().draftCount()) == 0 && fx(() -> s.ledger().remaining()) < funds,
                "CONFIRM ALL DRAFTS orders the rebuilds at Ferry Rd and Depot Rd in one press");

        // A day of construction: the new road goes in from each intersection outwards.
        click("tab-TIMING");
        check(!fx(p::previewing), "leaving the editor puts the live road back on the map");
        long hour = fx(() -> s.config().sim().secondsPerClockHour());
        advance(p, hour * 12);
        fxRun(() -> p.selectAndShow(Solutions3.MILL));
        fxRun(() -> p.showAt(Solutions3.MILL, 420));
        pause(1500);
        double built = fx(() -> s.constructionProgress(Solutions3.MILL));
        check(built > 0.45 && built < 0.55, String.format("twelve hours in, Mill Lane is half built (%.0f%%)", built * 100));
        snap("contract-3-construction");
        advance(p, hour * 13);
        check(fx(() -> s.underConstruction(Solutions3.MILL)) == null && fx(() -> s.sim().approach(Solutions3.MILL, Direction.EB).lanes()) == 2,
                "after 24 hours Mill Lane opens with two lanes each way");
        check(fx(() -> s.sim().design(Solutions3.FERRY).eb().leftBayM()) == 60
                        && fx(() -> s.sim().design(Solutions3.FERRY).stages().size()) == 3,
                "Ferry Rd opens with its left-turn lanes and three stages");
        check(fx(() -> s.sim().design(Solutions3.DEPOT).nb().slip()), "Depot Rd opens with its slip lane");
        fxRun(() -> p.selectAndShow(Solutions3.FERRY));
        fxRun(() -> p.showAt(Solutions3.FERRY, 170));
        pause(1500);
        snap("contract-3-ferry-rebuilt");
        fxRun(() -> p.selectAndShow(Solutions3.DEPOT));
        fxRun(() -> p.showAt(Solutions3.DEPOT, 260));
        pause(1500);
        snap("contract-3-depot-rebuilt");

        advance(p, fx(s::durationTicks));
        pause(600);
        ReportScreen report = fx(() -> (ReportScreen) current());
        pause(1800);
        check(report.card().passed(), "Contract 3, signals in step and the road rebuilt, is RENEWED (favorability "
                + report.card().favorability() + ")");
        snap("contract-3-report");
    }

    /** Presses stepper buttons until the draft matches. */
    private void dial(PlayScreen p, int i, SignalPlan want, boolean cycleOnly) throws Exception {
        for (int guard = 0; guard < 200 && fx(() -> p.draft(i)).cycleSeconds() != want.cycleSeconds(); guard++) {
            click(fx(() -> p.draft(i)).cycleSeconds() > want.cycleSeconds() ? "cycle-minus" : "cycle-plus");
        }
        if (cycleOnly) {
            return;
        }
        for (int guard = 0; guard < 200 && Math.abs(fx(() -> p.draft(i)).mainSplit() - want.mainSplit()) > 0.005;
             guard++) {
            click(fx(() -> p.draft(i)).mainSplit() > want.mainSplit() ? "split-minus" : "split-plus");
        }
        for (int guard = 0; guard < 200 && fx(() -> p.draft(i)).offsetSeconds() != want.offsetSeconds(); guard++) {
            click("offset-plus");
        }
    }
}

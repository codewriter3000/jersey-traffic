package com.micharski.jerseytraffic.app;

import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.game.Solutions;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.theme.ThemeMode;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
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

    // ------------------------------------------------------------------ the script

    private void script() throws Exception {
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

        // Into Level 1.
        click("begin");
        check(fx(() -> current() instanceof PlayScreen), "BEGIN CONTRACT opens the play screen");
        PlayScreen p = play();
        GameSession s = p.session();
        check(s.level().id().equals("level1"), "the session is Level 1");
        pause(400);
        snap("play-start");
        auditButtons("the play screen");

        // Real-time loop: 1x, 4x, pause.
        long t0 = fx(s::sessionTick);
        pause(2000);
        long t1 = fx(s::sessionTick);
        check(t1 - t0 >= 12 && t1 - t0 <= 36, "1x runs about 12 sim ticks per second (" + (t1 - t0) + " in 2 s)");
        click("speed-X4");
        pause(2000);
        long t2 = fx(s::sessionTick);
        check(t2 - t1 >= 48 && t2 - t1 <= 130, "4x runs about 48 sim ticks per second (" + (t2 - t1) + " in 2 s)");
        click("speed-PAUSED");
        pause(300);
        long t3 = fx(s::sessionTick);
        pause(700);
        long t4 = fx(s::sessionTick);
        check(t4 == t3, "pause stops the simulation");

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

        // The same hour on Tuesday, retimed, seen close up.
        click("prev");
        click("next");
        pause(1000);
        advance(p, 4320);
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
        check(report.card().passed(), "known-good retiming is stamped PASS (favorability "
                + report.card().favorability() + ", pass mark " + report.card().passMark() + ")");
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
        advance(p2, fx(s2::durationTicks));
        pause(600);
        ReportScreen report2 = fx(() -> (ReportScreen) current());
        pause(1800);
        check(!report2.card().passed(), "old timings plus a risky roundabout is stamped FAIL (favorability "
                + report2.card().favorability() + ")");
        snap("report-fail");

        click("briefing");
        check(fx(() -> current() instanceof BriefingScreen), "BRIEFING returns to the briefing");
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

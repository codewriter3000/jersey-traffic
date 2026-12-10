package com.micharski.jerseytraffic.tools;

import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameConfig;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.ReportCard;
import com.micharski.jerseytraffic.game.Solutions3;
import com.micharski.jerseytraffic.sim.Bucket;
import com.micharski.jerseytraffic.sim.DayPeriod;
import com.micharski.jerseytraffic.sim.StatsCollector;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Balance workbench for Contract 3, not a test: plays it headless under several scripted
 * strategies and prints the report-card figures.
 *
 * <pre>mvn -q test-compile &amp;&amp; java -cp target/classes:target/test-classes \
 *     com.micharski.jerseytraffic.tools.Calibrate3 [seeds]</pre>
 */
public final class Calibrate3 {

    private Calibrate3() {
    }

    public static void main(String[] args) {
        Level level = Level.load("level3");
        GameConfig config = GameConfig.load();
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 2;
        var specs = level.corridor().intersections();
        GameCommand mill = new GameCommand.Redesign(Solutions3.MILL,
                Solutions3.millLanes(specs.get(Solutions3.MILL).design()));
        GameCommand ferry = new GameCommand.Redesign(Solutions3.FERRY,
                Solutions3.ferryLefts(specs.get(Solutions3.FERRY).design()));
        GameCommand depot = new GameCommand.Redesign(Solutions3.DEPOT,
                Solutions3.depotSlip(specs.get(Solutions3.DEPOT).design()));

        Map<String, List<GameCommand>> strategies = new LinkedHashMap<>();
        strategies.put("default", List.of());
        strategies.put("sync only", Solutions3.sync(level));
        strategies.put("rebuilds only, no sync", List.of(mill, ferry, depot));
        strategies.put("sync + mill lanes", plus(Solutions3.sync(level), mill));
        strategies.put("sync + mill + ferry", plus(Solutions3.sync(level), mill, ferry));
        strategies.put("sync + mill + depot", plus(Solutions3.sync(level), mill, depot));
        strategies.put("sync + ferry + depot", plus(Solutions3.sync(level), ferry, depot));
        strategies.put("sync + mill + ferry, ferry split 0.62", Solutions3.withoutSlip(level));
        strategies.put("full", Solutions3.full(level));
        GameCommand ferryBays = new GameCommand.Redesign(Solutions3.FERRY,
                Solutions3.ferryBays(specs.get(Solutions3.FERRY).design()));
        strategies.put("full, but ferry bays without arrows", plus(Solutions3.sync(level), mill, ferryBays, depot));
        if (args.length > 1) {
            strategies.keySet().removeIf(k -> !k.contains(args[1]));
        }

        for (Map.Entry<String, List<GameCommand>> e : strategies.entrySet()) {
            System.out.println("== " + e.getKey());
            for (int k = 0; k < seeds; k++) {
                long seed = level.seed() + k;
                GameSession s = GameSession.start(level, config, seed);
                for (GameCommand c : e.getValue()) {
                    GameCommand.Result r = s.apply(c);
                    if (!r.accepted()) {
                        System.out.println("   REJECTED " + c + ": " + r.message());
                    }
                }
                s.runToEnd();
                ReportCard r = s.report();
                System.out.printf("  seed %d  %s  fav %3d (pass %d) | cong %5.1f spend %5.1f | CI %4.1f->%4.1f"
                                + "  delay %5.1f->%5.1f s  wave %3.0f%%->%3.0f%% | spent $%,.0f%n",
                        seed, r.verdict(), r.favorability(), r.passMark(), r.scores().congestion(), r.scores().spend(),
                        r.congestionBefore(), r.congestionAfter(), r.delayBefore(), r.delayAfter(),
                        r.hitRateBefore() * 100, r.hitRateAfter() * 100, r.expenses());
                if (k == 0) {
                    StringBuilder nb = new StringBuilder("        final-day delay by node (all / am / pm): ");
                    List<Bucket> day = s.trailingDayHistory();
                    List<Bucket> am = day.stream().filter(x -> x.period() == DayPeriod.AM_RUSH).toList();
                    List<Bucket> pm = day.stream().filter(x -> x.period() == DayPeriod.PM_RUSH).toList();
                    for (int i = 0; i < level.intersectionCount(); i++) {
                        nb.append(String.format("%.0f/%.0f/%.0f  ", StatsCollector.nodeAvgDelay(day, i),
                                StatsCollector.nodeAvgDelay(am, i), StatsCollector.nodeAvgDelay(pm, i)));
                    }
                    System.out.println(nb);
                }
            }
        }
    }

    @SafeVarargs
    private static List<GameCommand> plus(List<GameCommand> base, GameCommand... more) {
        List<GameCommand> out = new ArrayList<>(base);
        out.addAll(List.of(more));
        return out;
    }
}

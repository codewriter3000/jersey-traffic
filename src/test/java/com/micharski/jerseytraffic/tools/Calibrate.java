package com.micharski.jerseytraffic.tools;

import com.micharski.jerseytraffic.game.GameCommand;
import com.micharski.jerseytraffic.game.GameConfig;
import com.micharski.jerseytraffic.game.GameSession;
import com.micharski.jerseytraffic.game.Level;
import com.micharski.jerseytraffic.game.MeasureType;
import com.micharski.jerseytraffic.game.ReportCard;
import com.micharski.jerseytraffic.game.Solutions;
import com.micharski.jerseytraffic.sim.DayPeriod;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.SignalPlan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Balance workbench, not a test: plays Level 1 headless under several scripted strategies
 * and prints the report-card figures. Run after changing any config file:
 *
 * <pre>mvn -q test-compile &amp;&amp; java -cp target/classes:target/test-classes \
 *     com.micharski.jerseytraffic.tools.Calibrate [seeds]</pre>
 */
public final class Calibrate {

    private Calibrate() {
    }

    public static void main(String[] args) {
        Level level = Level.load("level1");
        GameConfig config = GameConfig.load();
        if (args.length > 0 && args[0].equals("search")) {
            search(level, config, args.length > 1 && args[1].equals("roundabout"));
            return;
        }
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 3;

        Map<String, List<GameCommand>> strategies = new LinkedHashMap<>();
        strategies.put("default timings", List.of());
        strategies.put("known-good retiming", Solutions.knownGoodRetiming(level));
        strategies.put("splits only (no coordination)", splitsOnly(level));
        strategies.put("roundabout at CR 613 only", List.of(new GameCommand.Build(MeasureType.ROUNDABOUT, 1)));
        strategies.put("widen at CR 613 only", List.of(new GameCommand.Build(MeasureType.ROAD_WIDENING, 1)));
        List<GameCommand> both = new ArrayList<>(Solutions.knownGoodRetiming(level));
        both.add(new GameCommand.Build(MeasureType.ROUNDABOUT, 1));
        strategies.put("good retiming + roundabout at CR 613", both);
        List<GameCommand> gifflin = new ArrayList<>(Solutions.knownGoodRetiming(level));
        gifflin.add(new GameCommand.Build(MeasureType.ROUNDABOUT, 3));
        strategies.put("good retiming + roundabout at Commons", gifflin);
        List<GameCommand> cams = new ArrayList<>(Solutions.knownGoodRetiming(level));
        for (int i = 0; i < level.intersectionCount(); i++) {
            cams.add(new GameCommand.Build(MeasureType.PHOTO_ENFORCEMENT, i));
        }
        strategies.put("good retiming + cameras everywhere", cams);

        if (args.length > 1 && args[1].equals("plans")) {
            strategies.clear();
            strategies.put("default timings", List.of());
            double[] sp = {0.66, 0.54, 0.72, 0.62};
            strategies.put("A  C60 alt 0/30/0/30", plan(60, new double[] {0.68, 0.54, 0.70, 0.64}, new int[] {0, 30, 0, 30}));
            strategies.put("B  C50 searched 0/28/2/26", plan(50, sp, new int[] {0, 28, 2, 26}));
            strategies.put("C  C50 alt 0/25/0/25", plan(50, sp, new int[] {0, 25, 0, 25}));
            strategies.put("D  C56 alt 0/28/0/28", plan(56, sp, new int[] {0, 28, 0, 28}));
            strategies.put("E  C60 offsets all 0", plan(60, new double[] {0.68, 0.54, 0.70, 0.64}, new int[] {0, 0, 0, 0}));
            strategies.put("F  C90 one-way EB", plan(90, new double[] {0.70, 0.54, 0.72, 0.66}, new int[] {0, 28, 52, 84}));
            List<GameCommand> br = new ArrayList<>(plan(50, sp, new int[] {0, 28, 2, 26}));
            br.add(new GameCommand.Build(MeasureType.ROUNDABOUT, 1));
            strategies.put("B + roundabout CR 613", br);
            List<GameCommand> er = new ArrayList<>(plan(60, new double[] {0.68, 0.54, 0.70, 0.64}, new int[] {0, 0, 0, 0}));
            er.add(new GameCommand.Build(MeasureType.ROUNDABOUT, 1));
            strategies.put("E + roundabout CR 613", er);
            strategies.put("roundabout CR 613 only", List.of(new GameCommand.Build(MeasureType.ROUNDABOUT, 1)));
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
                System.out.printf(
                        "  seed %d  %s  fav %3d  | cong %5.1f spend %5.1f demo %5.1f tix %5.1f"
                                + " | CI %4.1f->%4.1f  delay %5.1f->%5.1f s  wave %3.0f%%->%3.0f%%"
                                + " | spent $%,.0f rev $%,.0f | induced EB %.2f WB %.2f%n",
                        seed, r.verdict(), r.favorability(),
                        r.scores().congestion(), r.scores().spend(), r.scores().demographics(), r.scores().tickets(),
                        r.congestionBefore(), r.congestionAfter(), r.delayBefore(), r.delayAfter(),
                        r.hitRateBefore() * 100, r.hitRateAfter() * 100, r.expenses(), r.revenue(),
                        s.sim().inducedMultiplier(Direction.EB), s.sim().inducedMultiplier(Direction.WB));
                if (k == 0) {
                    StringBuilder sb = new StringBuilder("        delay by period (after): ");
                    for (DayPeriod p : DayPeriod.values()) {
                        sb.append(String.format("%s %.1f->%.1f  ", p.key(), r.delayByPeriodBefore().get(p),
                                r.delayByPeriodAfter().get(p)));
                    }
                    System.out.println(sb);
                    StringBuilder nb = new StringBuilder("        final-day delay by node (all / pm): ");
                    java.util.List<com.micharski.jerseytraffic.sim.Bucket> day = s.trailingDayHistory();
                    java.util.List<com.micharski.jerseytraffic.sim.Bucket> pm = day.stream()
                            .filter(x -> x.period() == DayPeriod.PM_RUSH).toList();
                    for (int i = 0; i < level.intersectionCount(); i++) {
                        nb.append(String.format("%.0f/%.0f  ",
                                com.micharski.jerseytraffic.sim.StatsCollector.nodeAvgDelay(day, i),
                                com.micharski.jerseytraffic.sim.StatsCollector.nodeAvgDelay(pm, i)));
                    }
                    System.out.println(nb);
                    r.revisions().stream().filter(v -> v.kind() != com.micharski.jerseytraffic.game.Revision.Kind.WORK_ORDER)
                            .forEach(v -> System.out.println("        " + v.when() + "  " + v.text()));
                }
            }
        }
    }

    /** Coordinate search for a strong one-shot retiming; prints the best plan found per cycle length. */
    private static void search(Level level, GameConfig config, boolean withRoundabout) {
        int n = level.intersectionCount();
        long[] seeds = {level.seed(), level.seed() + 1, level.seed() + 2};
        for (int cycle : new int[] {50, 60, 70, 80, 90, 100, 120}) {
            double[] split = new double[n];
            int[] offset = new int[n];
            java.util.Arrays.fill(split, 0.60);
            double best = score(level, config, seeds, cycle, split, offset, withRoundabout);
            for (int pass = 0; pass < 3; pass++) {
                for (int i = 0; i < n; i++) {
                    for (double sp = 0.40; sp <= 0.741; sp += 0.02) {
                        double keep = split[i];
                        split[i] = sp;
                        double v = score(level, config, seeds, cycle, split, offset, withRoundabout);
                        if (v > best + 1e-9) {
                            best = v;
                        } else {
                            split[i] = keep;
                        }
                    }
                    for (int off = 0; off < cycle; off += 2) {
                        int keep = offset[i];
                        offset[i] = off;
                        double v = score(level, config, seeds, cycle, split, offset, withRoundabout);
                        if (v > best + 1e-9) {
                            best = v;
                        } else {
                            offset[i] = keep;
                        }
                    }
                }
            }
            System.out.printf("cycle %3d  mean congestion score %.2f  splits %s  offsets %s%n", cycle, best,
                    java.util.Arrays.toString(split), java.util.Arrays.toString(offset));
        }
    }

    private static double score(Level level, GameConfig config, long[] seeds, int cycle, double[] split,
                                int[] offset, boolean withRoundabout) {
        double sum = 0;
        for (long seed : seeds) {
            GameSession s = GameSession.start(level, config, seed);
            for (int i = 0; i < split.length; i++) {
                s.apply(new GameCommand.Retime(i, new SignalPlan(cycle, split[i], offset[i])));
            }
            if (withRoundabout) {
                s.apply(new GameCommand.Build(MeasureType.ROUNDABOUT, 1));
            }
            s.runToEnd();
            sum += s.scores().congestion();
        }
        return sum / seeds.length;
    }

    private static List<GameCommand> plan(int cycle, double[] splits, int[] offsets) {
        List<GameCommand> out = new ArrayList<>();
        for (int i = 0; i < splits.length; i++) {
            out.add(new GameCommand.Retime(i, new SignalPlan(cycle, splits[i], offsets[i])));
        }
        return out;
    }

    private static List<GameCommand> splitsOnly(Level level) {
        List<GameCommand> out = new ArrayList<>();
        List<GameCommand> good = Solutions.knownGoodRetiming(level);
        for (int i = 0; i < level.intersectionCount(); i++) {
            SignalPlan def = level.corridor().intersections().get(i).defaultPlan();
            SignalPlan g = ((GameCommand.Retime) good.get(i)).plan();
            out.add(new GameCommand.Retime(i, def.withSplit(g.mainSplit())));
        }
        return out;
    }
}

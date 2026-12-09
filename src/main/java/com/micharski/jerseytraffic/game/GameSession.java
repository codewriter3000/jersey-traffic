package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.GameCommand.Logged;
import com.micharski.jerseytraffic.game.GameCommand.RemoveCameras;
import com.micharski.jerseytraffic.game.GameCommand.Result;
import com.micharski.jerseytraffic.game.GameCommand.Retime;
import com.micharski.jerseytraffic.game.ext.Extensions;
import com.micharski.jerseytraffic.sim.Bucket;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Rng;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.SimClock;
import com.micharski.jerseytraffic.sim.StatsCollector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * One attempt at a level: the flow simulation plus money, measures, public opinion and the
 * clock that ends it. Headless; the UI only calls {@link #tick()}, {@link #apply} and getters.
 *
 * <p>Before play starts the corridor runs one full day on its default timings. That gives the
 * statistics a baseline, so favorability reacts to yesterday's traffic from the first tick.
 */
public final class GameSession {

    /** Whether a measure can be ordered at an intersection right now. */
    public enum OptionStatus { AVAILABLE, RISKY, UNAVAILABLE }

    /**
     * What the player sees on a measure button.
     *
     * @param reason     why it is unavailable, or a short note otherwise
     * @param cost       contract price
     * @param assessment demographic assessment for the intersection's district
     */
    public record MeasureOption(MeasureType type, int intersection, OptionStatus status, String reason,
                                double cost, RiskRules.Assessment assessment) {

        public boolean canOrder() {
            return status != OptionStatus.UNAVAILABLE;
        }
    }

    private static final class Site {
        boolean roundabout;
        boolean widened;
        boolean cameras;
        MeasureType underConstruction;
        long completionTick;
        double pendingOverrun;
        long pushbackTick = -1;
        double pendingPushbackPoints;
        MeasureType pushbackMeasure;
        int ordersPlaced;
    }

    private final Level level;
    private final GameConfig config;
    private final Extensions extensions;
    private final long seed;
    private final FlowSimulation sim;
    private final SimClock clock;
    private final Ledger ledger;
    private final Site[] sites;
    private final List<Revision> revisions = new ArrayList<>();
    private final List<Logged> commandLog = new ArrayList<>();
    private final Deque<double[]> ticketWindow = new ArrayDeque<>();

    private final long warmupTicks;
    private final long durationTicks;
    private final int baselineBuckets;
    private final double inertiaTicks;
    private final int congestionWindowBuckets;
    private final int ticketWindowBuckets;
    /** Real vehicles represented by one simulated vehicle over the compressed day. */
    private final double dayCompression;

    private long sessionTick;
    private int bucketsSeen;
    private double demographicPoints;
    private double ticketsIssued;
    private double weightedTicketsInWindow;
    private double favorability;
    private Favorability.Scores scores;
    private double target;
    private boolean finished;
    private ReportCard report;

    public GameSession(Level level, GameConfig config, long seed, Extensions extensions) {
        this.level = level;
        this.config = config;
        this.extensions = extensions;
        this.seed = seed;
        this.sim = new FlowSimulation(config.sim(), level.corridor(), level.startHour(), seed);
        this.clock = new SimClock(config.sim().secondsPerClockHour(), level.startHour());
        this.ledger = new Ledger(level.budget());
        this.sites = new Site[level.intersectionCount()];
        for (int i = 0; i < sites.length; i++) {
            sites[i] = new Site();
        }
        this.warmupTicks = config.sim().ticksPerDay();
        this.durationTicks = clock.ticksForClockHours(level.durationClockHours());
        this.inertiaTicks = config.favorability().inertiaClockHours() * config.sim().secondsPerClockHour();
        int bucketTicks = config.sim().statsBucketSeconds();
        this.congestionWindowBuckets = Math.max(1, (int) Math.round(
                config.favorability().congestionWindowClockHours() * config.sim().secondsPerClockHour() / bucketTicks));
        this.ticketWindowBuckets = Math.max(1, (int) Math.round(
                config.favorability().ticketWindowClockHours() * config.sim().secondsPerClockHour() / bucketTicks));

        this.dayCompression = 3600.0 / config.sim().secondsPerClockHour();

        sim.run(warmupTicks);
        this.baselineBuckets = sim.stats().history().size();
        this.bucketsSeen = baselineBuckets;
        this.favorability = level.startFavorability();
        refreshScores();
    }

    public static GameSession start(Level level, GameConfig config, long seed) {
        return new GameSession(level, config, seed, Extensions.mvp());
    }

    // ------------------------------------------------------------------ time

    /** Advances one second of traffic time. Does nothing once the level has ended. */
    public void tick() {
        if (finished) {
            return;
        }
        sim.tick();
        sessionTick++;
        processSites();
        int buckets = sim.stats().history().size();
        if (buckets > bucketsSeen) {
            bucketsSeen = buckets;
            accrueTickets(sim.stats().latest());
            refreshScores();
        }
        favorability = Favorability.drift(favorability, target, inertiaTicks);
        if (sessionTick >= durationTicks) {
            finish();
        }
    }

    public void run(long ticks) {
        for (long i = 0; i < ticks && !finished; i++) {
            tick();
        }
    }

    public void runToEnd() {
        while (!finished) {
            tick();
        }
    }

    private void processSites() {
        for (int i = 0; i < sites.length; i++) {
            Site s = sites[i];
            if (s.pushbackTick >= 0 && sessionTick >= s.pushbackTick) {
                demographicPoints -= s.pendingPushbackPoints;
                log(Revision.Kind.PUSHBACK, "PUSHBACK: " + level.districtOf(i).name() + " RESIDENTS OPPOSE "
                        + s.pushbackMeasure.label() + " AT " + siteName(i), 0);
                s.pushbackTick = -1;
                s.pendingPushbackPoints = 0;
                refreshScores();
            }
            if (s.underConstruction != null && sessionTick >= s.completionTick) {
                MeasureType done = s.underConstruction;
                s.underConstruction = null;
                sim.setCapacityFactor(i, 1.0);
                if (done == MeasureType.ROUNDABOUT) {
                    s.roundabout = true;
                    s.cameras = false;
                    sim.setControl(i, FlowSimulation.Control.ROUNDABOUT);
                } else if (done == MeasureType.ROAD_WIDENING) {
                    s.widened = true;
                    sim.setMainLanes(i, level.corridor().intersections().get(i).mainLanes() + 1);
                }
                log(Revision.Kind.COMPLETION, done.label() + " OPENED AT " + siteName(i), 0);
                if (s.pendingOverrun > 0) {
                    ledger.charge(sessionTick, "Cost overrun, " + done.label() + " at " + siteName(i), s.pendingOverrun);
                    log(Revision.Kind.COST_OVERRUN, "CHANGE ORDER: COST OVERRUN ON " + done.label() + " AT "
                            + siteName(i), s.pendingOverrun);
                    s.pendingOverrun = 0;
                }
                refreshScores();
            }
        }
    }

    private void accrueTickets(Bucket bucket) {
        Favorability.Config f = config.favorability();
        double tickets = 0;
        double weighted = 0;
        if (f.ticketsEnabled()) {
            for (int i = 0; i < sites.length; i++) {
                if (!sites[i].cameras) {
                    continue;
                }
                double t = bucket.nodeStopped()[i] * f.ticketViolationRate() * dayCompression;
                double incomeNorm = config.risk().incomeNorm(level.districtOf(i).demographics());
                tickets += t;
                weighted += t * (1.0 + f.ticketRegressivity() * (1.0 - incomeNorm));
            }
        }
        ticketsIssued += tickets;
        ledger.accrueRevenue(tickets * f.ticketFineDollars());
        ticketWindow.addLast(new double[] {weighted});
        weightedTicketsInWindow += weighted;
        while (ticketWindow.size() > ticketWindowBuckets) {
            weightedTicketsInWindow -= ticketWindow.removeFirst()[0];
        }
        weightedTicketsInWindow = Math.max(0, weightedTicketsInWindow);
    }

    private void refreshScores() {
        Favorability.Config f = config.favorability();
        double index = config.congestion().index(sim.stats().recent(congestionWindowBuckets));
        scores = new Favorability.Scores(
                Favorability.congestionScore(index),
                Favorability.spendScore(ledger.netSpend(), ledger.budget()),
                Favorability.demographicScore(f, demographicPoints),
                Favorability.ticketScore(f, weightedTicketsInWindow));
        target = Favorability.target(f, scores);
    }

    private void finish() {
        finished = true;
        refreshScores();
        report = ReportCard.build(this);
    }

    // ------------------------------------------------------------------ commands

    /** Applies a player command now. Rejected commands change nothing and are not logged. */
    public Result apply(GameCommand command) {
        if (finished) {
            return Result.rejected("The level is over.");
        }
        Result result;
        if (command instanceof Retime r) {
            result = retime(r.intersection(), r.plan());
        } else if (command instanceof Build b) {
            result = build(b.type(), b.intersection());
        } else if (command instanceof RemoveCameras c) {
            result = removeCameras(c.intersection());
        } else {
            result = Result.rejected("Unknown command.");
        }
        if (result.accepted()) {
            commandLog.add(new Logged(sessionTick, command));
            refreshScores();
        }
        return result;
    }

    private Result retime(int i, SignalPlan plan) {
        if (i < 0 || i >= sites.length) {
            return Result.rejected("No such intersection.");
        }
        MeasureOption option = option(MeasureType.SIGNAL_RETIMING, i);
        if (!option.canOrder()) {
            return Result.rejected(option.reason());
        }
        if (!plan.isValid(config.sim())) {
            return Result.rejected("Timing is outside the allowed limits.");
        }
        if (plan.equals(sim.plan(i))) {
            return Result.rejected("That is already the timing in the field.");
        }
        sim.setPlan(i, plan);
        ledger.charge(sessionTick, "Retiming work order, " + siteName(i), option.cost());
        log(Revision.Kind.WORK_ORDER, "RETIME " + siteName(i) + ": CYCLE " + plan.cycleSeconds() + "s, SPLIT "
                + Math.round(plan.mainSplit() * 100) + "%, OFFSET " + plan.offsetSeconds() + "s", option.cost());
        return Result.ok("Work order issued.");
    }

    private Result build(MeasureType type, int i) {
        if (i < 0 || i >= sites.length) {
            return Result.rejected("No such intersection.");
        }
        if (type == MeasureType.SIGNAL_RETIMING) {
            return Result.rejected("Retiming needs a signal plan.");
        }
        MeasureOption option = option(type, i);
        if (!option.canOrder()) {
            return Result.rejected(option.reason());
        }
        Site s = sites[i];
        RiskRules.Rule rule = config.risk().rule(type);
        RiskRules.Assessment a = option.assessment();
        Rng rng = Rng.stream(seed, "risk:" + type.name() + ":" + i + ":" + s.ordersPlaced);
        RiskRules.Outcome outcome = config.risk().resolve(a, option.cost(), rng);
        s.ordersPlaced++;

        ledger.charge(sessionTick, type.label() + ", " + siteName(i), option.cost());
        demographicPoints += a.fitPoints();
        log(Revision.Kind.MEASURE, type.label() + " ORDERED AT " + siteName(i)
                + (a.risky() ? " (RISKY IN " + level.districtOf(i).name() + ")" : ""), option.cost());

        long buildTicks = clock.ticksForClockHours(rule.buildClockHours());
        if (outcome.pushback()) {
            s.pushbackTick = sessionTick + Math.max(1, buildTicks / 4);
            s.pendingPushbackPoints = outcome.pushbackPoints();
            s.pushbackMeasure = type;
        }
        if (type == MeasureType.PHOTO_ENFORCEMENT) {
            s.cameras = true;
        } else {
            s.underConstruction = type;
            s.completionTick = sessionTick + buildTicks;
            s.pendingOverrun = outcome.extraCost();
            sim.setCapacityFactor(i, config.risk().constructionCapacityFactor());
        }
        return Result.ok(type.label() + " ordered.");
    }

    private Result removeCameras(int i) {
        if (i < 0 || i >= sites.length || !sites[i].cameras) {
            return Result.rejected("No cameras to remove there.");
        }
        sites[i].cameras = false;
        log(Revision.Kind.NOTE, "RED-LIGHT CAMERAS REMOVED AT " + siteName(i), 0);
        return Result.ok("Cameras removed.");
    }

    /** Availability, price and demographic risk of a measure at an intersection, as of now. */
    public MeasureOption option(MeasureType type, int i) {
        Site s = sites[i];
        District district = level.districtOf(i);
        RiskRules.Assessment a = config.risk().assess(type, district);
        double cost = extensions.procurement().price(type, district, config.risk().rule(type).cost());
        String blocked = null;
        if (!level.offeredMeasures().contains(type)) {
            blocked = "Not part of this contract.";
        } else if (finished) {
            blocked = "The level is over.";
        } else if (s.underConstruction != null) {
            blocked = "Work zone active here.";
        } else if (type == MeasureType.SIGNAL_RETIMING && s.roundabout) {
            blocked = "No signal: this is a roundabout.";
        } else if (type == MeasureType.ROUNDABOUT && s.roundabout) {
            blocked = "Already a roundabout.";
        } else if (type == MeasureType.ROAD_WIDENING && s.widened) {
            blocked = "Already widened.";
        } else if (type == MeasureType.PHOTO_ENFORCEMENT && s.cameras) {
            blocked = "Cameras already installed.";
        } else if (type == MeasureType.PHOTO_ENFORCEMENT && s.roundabout) {
            blocked = "Cameras need a signal.";
        } else if (!extensions.financing().canFund(ledger, cost)) {
            blocked = "Not enough money left.";
        }
        if (blocked != null) {
            return new MeasureOption(type, i, OptionStatus.UNAVAILABLE, blocked, cost, a);
        }
        if (a.risky()) {
            return new MeasureOption(type, i, OptionStatus.RISKY, "Risky in " + district.name(), cost, a);
        }
        return new MeasureOption(type, i, OptionStatus.AVAILABLE, "Supported in " + district.name(), cost, a);
    }

    private void log(Revision.Kind kind, String text, double amount) {
        Revision r = new Revision(revisions.size() + 1, sessionTick, clockLabel(), kind, text, amount);
        revisions.add(r);
        extensions.oversight().onRevision(r);
    }

    private String siteName(int i) {
        return level.corridor().intersections().get(i).name();
    }

    // ------------------------------------------------------------------ read-only views

    public Level level() {
        return level;
    }

    public GameConfig config() {
        return config;
    }

    public long seed() {
        return seed;
    }

    public FlowSimulation sim() {
        return sim;
    }

    public Ledger ledger() {
        return ledger;
    }

    /** Ticks played, not counting the baseline day. */
    public long sessionTick() {
        return sessionTick;
    }

    public long durationTicks() {
        return durationTicks;
    }

    public double progress() {
        return Math.min(1.0, sessionTick / (double) durationTicks);
    }

    public boolean finished() {
        return finished;
    }

    public double hourOfDay() {
        return clock.hourOfDay(sessionTick);
    }

    /** e.g. "TUE 07:30" */
    public String clockLabel() {
        return clock.dayName(sessionTick) + " " + clock.timeLabel(sessionTick);
    }

    public double favorability() {
        return favorability;
    }

    public double favorabilityTarget() {
        return target;
    }

    public Favorability.Scores scores() {
        return scores;
    }

    public double demographicPoints() {
        return demographicPoints;
    }

    public double ticketsIssued() {
        return ticketsIssued;
    }

    /** Congestion index over the last few buckets, for the live gauge. */
    public double liveCongestion() {
        return config.congestion().live(sim.stats());
    }

    /** Congestion index over the trailing window that feeds favorability. */
    public double windowCongestion() {
        return config.congestion().index(sim.stats().recent(congestionWindowBuckets));
    }

    /** Statistics of the day simulated before play began. */
    public List<Bucket> baselineHistory() {
        return sim.stats().history().subList(0, baselineBuckets);
    }

    public List<Bucket> trailingDayHistory() {
        return sim.stats().recent(congestionWindowBuckets);
    }

    /** Average delay at an intersection over the live window, seconds per vehicle. */
    public double liveDelay(int intersection) {
        return StatsCollector.nodeAvgDelay(sim.stats().recent(config.congestion().liveWindowBuckets()), intersection);
    }

    public boolean isRoundabout(int i) {
        return sites[i].roundabout;
    }

    public boolean isWidened(int i) {
        return sites[i].widened;
    }

    public boolean hasCameras(int i) {
        return sites[i].cameras;
    }

    /** The measure being built at an intersection, or null. */
    public MeasureType underConstruction(int i) {
        return sites[i].underConstruction;
    }

    /** Clock hours until the work zone at an intersection clears (0 if none). */
    public double constructionHoursLeft(int i) {
        Site s = sites[i];
        return s.underConstruction == null ? 0
                : Math.max(0, (s.completionTick - sessionTick) / (double) config.sim().secondsPerClockHour());
    }

    public List<Revision> revisions() {
        return Collections.unmodifiableList(revisions);
    }

    public List<Logged> commandLog() {
        return Collections.unmodifiableList(commandLog);
    }

    /** The report card; null until the level has ended. */
    public ReportCard report() {
        return report;
    }
}

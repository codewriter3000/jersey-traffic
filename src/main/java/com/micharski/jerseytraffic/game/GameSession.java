package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.game.GameCommand.Build;
import com.micharski.jerseytraffic.game.GameCommand.Logged;
import com.micharski.jerseytraffic.game.GameCommand.Redesign;
import com.micharski.jerseytraffic.game.GameCommand.RemoveCameras;
import com.micharski.jerseytraffic.game.GameCommand.Result;
import com.micharski.jerseytraffic.game.GameCommand.Retime;
import com.micharski.jerseytraffic.game.ext.Extensions;
import com.micharski.jerseytraffic.sim.Bucket;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.Rng;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.Scene;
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
        boolean realigned;
        boolean upgraded;
        /** A crash scene is slowing discharge here. */
        boolean crashBlocked;
        MeasureType underConstruction;
        long startTick;
        long completionTick;
        /** The layout a rebuild is building; in the field when the work zone clears. */
        IntersectionDesign pendingDesign;
        double pendingOverrun;
        long pushbackTick = -1;
        double pendingPushbackPoints;
        MeasureType pushbackMeasure;
        int ordersPlaced;
    }

    private final Level level;
    private final GameConfig config;
    /** Favorability tunables with the level's own weights applied. */
    private final Favorability.Config favorabilityConfig;
    private final Safety.Config safety;
    /** Predicted crashes a year at each intersection if it were square, signalized and bare. */
    private final double[] baseCrashes;
    /** Predicted crashes a year at each intersection when play began. */
    private final double[] startCrashes;
    private final Rng[] crashRolls;
    private final Rng[] crashDetails;
    private final List<Safety.Crash> crashes = new ArrayList<>();
    /** Stages of the scripted crash scene logged so far: crash, police, tow truck, cleared. */
    private int sceneLogged;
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
    private Renewal renewal;

    public GameSession(Level level, GameConfig config, long seed, Extensions extensions) {
        this.level = level;
        this.config = config;
        this.favorabilityConfig = level.weights() == null ? config.favorability()
                : config.favorability().withWeights(level.weights());
        this.safety = config.safety();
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
        this.inertiaTicks = favorabilityConfig.inertiaClockHours() * config.sim().secondsPerClockHour();
        int bucketTicks = config.sim().statsBucketSeconds();
        this.congestionWindowBuckets = Math.max(1, (int) Math.round(
                favorabilityConfig.congestionWindowClockHours() * config.sim().secondsPerClockHour() / bucketTicks));
        this.ticketWindowBuckets = Math.max(1, (int) Math.round(
                favorabilityConfig.ticketWindowClockHours() * config.sim().secondsPerClockHour() / bucketTicks));

        int n = level.intersectionCount();
        this.baseCrashes = new double[n];
        this.startCrashes = new double[n];
        this.crashRolls = new Rng[n];
        this.crashDetails = new Rng[n];
        double major = Safety.aadtMajor(level.corridor());
        for (int i = 0; i < n; i++) {
            baseCrashes[i] = level.safetyCalibration()
                    * Safety.baseCrashesPerYear(safety, major, Safety.aadtMinor(level.corridor(), i));
            startCrashes[i] = predictedCrashes(i);
            crashRolls[i] = Rng.stream(seed, "crash:" + i);
            crashDetails[i] = Rng.stream(seed, "crash-detail:" + i);
        }

        this.dayCompression = 3600.0 / config.sim().secondsPerClockHour();

        sim.run(warmupTicks);
        if (level.incidentSite() >= 0) {
            sim.scheduleScene(level.incidentSite(),
                    sim.now() + config.sim().ticksForClockMinutes(level.incidentWithinMinutes()));
        }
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
        processScene();
        if (level.safetyModel()) {
            processCrashes();
        }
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
                updateCapacity(i);
                if (done == MeasureType.ROUNDABOUT) {
                    s.roundabout = true;
                    s.cameras = false;
                    s.upgraded = false;
                    // The approaches are rebuilt to meet the circle head-on, so any skew goes too.
                    sim.setSkewDeg(i, 0);
                    sim.setControl(i, FlowSimulation.Control.ROUNDABOUT);
                } else if (done == MeasureType.ROAD_WIDENING) {
                    s.widened = true;
                    sim.setMainLanes(i, level.corridor().intersections().get(i).mainLanes() + 1);
                } else if (done == MeasureType.REALIGNMENT) {
                    s.realigned = true;
                    sim.setSkewDeg(i, 0);
                } else if (done == MeasureType.SAFETY_UPGRADE) {
                    s.upgraded = true;
                } else if (done == MeasureType.REBUILD) {
                    openRebuild(i, s);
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

    /** Puts a finished rebuild into the field. */
    private void openRebuild(int i, Site s) {
        IntersectionDesign design = s.pendingDesign;
        s.pendingDesign = null;
        SignalPlan plan = sim.plan(i);
        // Nothing can be retimed in a work zone, so the plan the design was checked against still
        // stands; this only guards a design ordered through some other path.
        SignalPlan fits = plan;
        while (!sim.designProblems(i, design).isEmpty() && fits.cycleSeconds() < config.sim().maxCycleSeconds()) {
            fits = new SignalPlan(fits.cycleSeconds() + 5, fits.mainSplit(), fits.offsetSeconds());
            if (fits.isValid(config.sim())) {
                sim.setPlan(i, fits);
            }
        }
        if (!fits.equals(plan)) {
            log(Revision.Kind.NOTE, "CYCLE AT " + siteName(i) + " LENGTHENED TO " + sim.plan(i).cycleSeconds()
                    + "s TO FIT THE NEW STAGES", 0);
        }
        if (sim.designProblems(i, design).isEmpty()) {
            sim.setDesign(i, design);
        } else {
            log(Revision.Kind.NOTE, "REBUILD AT " + siteName(i) + " COULD NOT OPEN: "
                    + sim.designProblems(i, design).get(0), 0);
        }
    }

    /**
     * The scripted crash scene: records the crash when it happens and logs each stage. The
     * traffic model runs the scene itself (lanes blocked, officers, the hold for the tow truck).
     */
    private void processScene() {
        Scene sc = sim.scene();
        if (sc == null || !sc.live()) {
            return;
        }
        long t = sim.now() - 1;                      // the tick just simulated
        int i = sc.intersection();
        if (sceneLogged == 0 && t >= sc.crashTick()) {
            sceneLogged = 1;
            crashes.add(new Safety.Crash(i, sessionTick, Safety.CrashType.LEFT_TURN, false,
                    sessionTick + sc.clearTick() - sc.crashTick()));
            sites[i].crashBlocked = true;
            log(Revision.Kind.CRASH, "CRASH AT " + siteName(i) + ": LEFT TURN ACROSS ONCOMING TRAFFIC, "
                    + "PROPERTY DAMAGE ONLY. BOTH INSIDE LANES BLOCKED", 0);
            refreshScores();
        }
        if (sceneLogged == 1 && t >= sc.policeTick()) {
            sceneLogged = 2;
            log(Revision.Kind.NOTE, "POLICE ON SCENE AT " + siteName(i) + ": OFFICERS DIRECT TRAFFIC PAST THE CRASH", 0);
        }
        if (sceneLogged == 2 && t >= sc.towTick()) {
            sceneLogged = 3;
            log(Revision.Kind.NOTE, "TOW TRUCK AT " + siteName(i) + ": ALL TRAFFIC HELD WHILE IT LOADS", 0);
        }
        if (sceneLogged == 3 && t >= sc.clearTick()) {
            sceneLogged = 4;
            log(Revision.Kind.NOTE, "CRASH CLEARED AT " + siteName(i) + ": SIGNAL BACK IN CONTROL", 0);
        }
    }

    /** Rolls for a crash at each intersection; clears crashes whose scene is cleared. */
    private void processCrashes() {
        int perHour = config.sim().secondsPerClockHour();
        for (int i = 0; i < sites.length; i++) {
            Site site = sites[i];
            if (site.crashBlocked && activeCrash(i) == null) {
                site.crashBlocked = false;
                updateCapacity(i);
            }
            double chance = Safety.chancePerTick(safety, predictedCrashes(i), perHour);
            // One draw per tick per intersection, whatever happens, so the stream stays aligned
            // and a player's actions change only the odds, not the dice.
            double roll = crashRolls[i].nextDouble();
            if (roll < chance && !site.crashBlocked && site.underConstruction == null) {
                Safety.Crash c = Safety.roll(safety, i, sessionTick, sim.skewDeg(i), site.roundabout,
                        crashDetails[i], perHour);
                crashes.add(c);
                site.crashBlocked = true;
                log(Revision.Kind.CRASH, "CRASH AT " + siteName(i) + ": " + c.type().label()
                        + (c.injury() ? ", INJURIES" : ", PROPERTY DAMAGE ONLY") + ". LANE BLOCKED", 0);
                updateCapacity(i);
                refreshScores();
            }
        }
    }

    /** Discharge at an intersection: slowed by a work zone, a crash scene, or both. */
    private void updateCapacity(int i) {
        double f = 1.0;
        if (sites[i].underConstruction != null) {
            f *= config.risk().constructionCapacityFactor();
        }
        Safety.Crash crash = activeCrash(i);
        if (crash != null && crash.type() != Safety.CrashType.LEFT_TURN) {
            f *= safety.blockedCapacityFactor();     // the scripted scene is slowed by the traffic model itself
        }
        sim.setCapacityFactor(i, f);
    }

    private void accrueTickets(Bucket bucket) {
        Favorability.Config f = favorabilityConfig;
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
        Favorability.Config f = favorabilityConfig;
        double index = config.congestion().index(sim.stats().recent(congestionWindowBuckets));
        scores = new Favorability.Scores(
                Favorability.congestionScore(index),
                Favorability.spendScore(ledger.netSpend(), ledger.budget()),
                Favorability.demographicScore(f, demographicPoints),
                Favorability.ticketScore(f, weightedTicketsInWindow),
                safetyScore());
        target = Favorability.target(f, scores);
    }

    private double safetyScore() {
        if (!level.safetyModel()) {
            return 100;
        }
        long window = Math.round(safety.windowClockHours() * config.sim().secondsPerClockHour());
        int recent = 0;
        int injured = 0;
        for (Safety.Crash c : crashes) {
            if (c.tick() > sessionTick - window) {
                recent++;
                injured += c.injury() ? 1 : 0;
            }
        }
        double start = 0;
        for (double v : startCrashes) {
            start += v;
        }
        return Safety.score(safety, predictedCrashesTotal(), start, recent, injured);
    }

    private void finish() {
        finished = true;
        refreshScores();
        renewal = Renewal.evaluate(this);
        log(Revision.Kind.RENEWAL, renewal.renewed() ? "CONTRACT CLOSED: RENEWED"
                : "CONTRACT CLOSED: NOT RENEWED (" + renewal.firstShortfall().shortfall() + ")", 0);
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
        } else if (command instanceof Redesign d) {
            result = redesign(d.intersection(), d.design());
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
        if (!sim.planValid(i, plan)) {
            return Result.rejected("That cycle is too short for the signal's " + sim.design(i).stages().size()
                    + " stages.");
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
        if (type == MeasureType.REBUILD) {
            return Result.rejected("A rebuild needs a design.");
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
            s.startTick = sessionTick;
            s.completionTick = sessionTick + buildTicks;
            s.pendingOverrun = outcome.extraCost();
            updateCapacity(i);
        }
        return Result.ok(type.label() + " ordered.");
    }

    /**
     * What a rebuild to {@code design} would cost here, item by item; a quote with no lines if the
     * design is what is already in the field. Null on a route that cannot be rebuilt.
     */
    public DesignPricing.Quote quote(int i, IntersectionDesign design) {
        IntersectionDesign now = sim.design(i);
        if (now == null) {
            return null;
        }
        DesignPricing.Quote q = config.risk().designPricing().quote(now, design,
                level.corridor().approachLengthsM(i), config.risk().rule(MeasureType.REBUILD).cost());
        double price = extensions.procurement().price(MeasureType.REBUILD, level.districtOf(i), q.total());
        return price == q.total() ? q : new DesignPricing.Quote(q.lines(), price, q.construction());
    }

    /**
     * Why a rebuild to {@code design} cannot be ordered here now, in words for the player; empty
     * if it can.
     */
    public List<String> redesignProblems(int i, IntersectionDesign design) {
        if (sim.design(i) == null) {
            return List.of("This intersection cannot be rebuilt.");
        }
        MeasureOption option = option(MeasureType.REBUILD, i);
        if (!option.canOrder()) {
            return List.of(option.reason());
        }
        List<String> problems = new ArrayList<>(sim.designProblems(i, design));
        if (!problems.isEmpty()) {
            return problems;
        }
        DesignPricing.Quote q = quote(i, design);
        if (q.nothing()) {
            return List.of("Nothing to build: this is the layout in the field.");
        }
        if (!extensions.financing().canFund(ledger, q.total())) {
            return List.of("Not enough money left.");
        }
        return List.of();
    }

    private Result redesign(int i, IntersectionDesign design) {
        if (i < 0 || i >= sites.length) {
            return Result.rejected("No such intersection.");
        }
        if (design == null) {
            return Result.rejected("A rebuild needs a design.");
        }
        List<String> problems = redesignProblems(i, design);
        if (!problems.isEmpty()) {
            return Result.rejected(problems.get(0));
        }
        IntersectionDesign target = design.normalized();
        DesignPricing.Quote q = quote(i, target);
        Site s = sites[i];
        s.ordersPlaced++;
        if (!q.construction()) {
            sim.setDesign(i, target);
            ledger.charge(sessionTick, "Signal phasing, " + siteName(i), q.total());
            log(Revision.Kind.WORK_ORDER, "REPHASE " + siteName(i) + ": " + target.stages().size() + " STAGES",
                    q.total());
            return Result.ok("Phasing work order issued.");
        }
        ledger.charge(sessionTick, MeasureType.REBUILD.label() + ", " + siteName(i), q.total());
        log(Revision.Kind.MEASURE, MeasureType.REBUILD.label() + " ORDERED AT " + siteName(i) + ": "
                + summary(q), q.total());
        s.underConstruction = MeasureType.REBUILD;
        s.pendingDesign = target;
        s.startTick = sessionTick;
        s.completionTick = sessionTick
                + clock.ticksForClockHours(config.risk().rule(MeasureType.REBUILD).buildClockHours());
        s.pendingOverrun = 0;
        updateCapacity(i);
        return Result.ok("Rebuild ordered: 24 hours of construction.");
    }

    /**
     * The road as it would stand once a measure ordered at an intersection opened, to draw a
     * preview from: an empty copy that cannot be run. Null if the measure leaves the road layout
     * as it is.
     */
    public FlowSimulation previewOf(MeasureType type, int i) {
        if (i < 0 || i >= sites.length || type == null) {
            return null;
        }
        boolean roundabout = sim.control(i) == FlowSimulation.Control.ROUNDABOUT;
        FlowSimulation copy;
        switch (type) {
            case ROUNDABOUT -> {
                if (roundabout) {
                    return null;
                }
                copy = sim.drawingCopy();
                copy.setSkewDeg(i, 0);
                copy.setControl(i, FlowSimulation.Control.ROUNDABOUT);
            }
            case ROAD_WIDENING -> {
                int lanes = level.corridor().intersections().get(i).mainLanes() + 1;
                if (sites[i].widened || sim.approach(i, Direction.EB).lanes() >= lanes) {
                    return null;
                }
                copy = sim.drawingCopy();
                if (copy.design(i) != null) {
                    IntersectionDesign d = copy.design(i);
                    copy.sketchDesign(i, d.with(Direction.EB, d.eb().withLanes(lanes))
                            .with(Direction.WB, d.wb().withLanes(lanes)));
                } else {
                    copy.setMainLanes(i, lanes);
                }
            }
            case REALIGNMENT -> {
                if (sim.skewDeg(i) == 0) {
                    return null;
                }
                copy = sim.drawingCopy();
                copy.setSkewDeg(i, 0);
            }
            default -> {
                return null;
            }
        }
        return copy;
    }

    /**
     * The road as it would stand with an intersection rebuilt to a design, to draw a draft from:
     * an empty copy that cannot be run. The design need not be finished (its phasing is not
     * checked). Null on a route that cannot be rebuilt.
     */
    public FlowSimulation previewOf(int i, IntersectionDesign design) {
        if (i < 0 || i >= sites.length || design == null || sim.design(i) == null) {
            return null;
        }
        FlowSimulation copy = sim.drawingCopy();
        copy.sketchDesign(i, design);
        return copy;
    }

    /**
     * The road as it would stand with several intersections rebuilt at once, to draw the road
     * editor's drafts from: {@code designs[i]} is the draft for intersection {@code i}, or null
     * to leave it as it is. An empty copy that cannot be run; null on a route that cannot be rebuilt.
     */
    public FlowSimulation previewOf(IntersectionDesign[] designs) {
        if (designs == null || designs.length != sites.length || !level.corridor().designed()) {
            return null;
        }
        FlowSimulation copy = sim.drawingCopy();
        for (int i = 0; i < designs.length; i++) {
            if (designs[i] != null && copy.design(i) != null) {
                copy.sketchDesign(i, designs[i]);
            }
        }
        return copy;
    }

    /** "EB: ADD 1 LANE (540 m); EB: SLIP LANE" */
    private static String summary(DesignPricing.Quote q) {
        StringBuilder b = new StringBuilder();
        for (DesignPricing.Line l : q.lines()) {
            if (l.text().startsWith("MOBILISATION")) {
                continue;
            }
            if (b.length() > 0) {
                b.append("; ");
            }
            b.append(l.text());
        }
        return b.toString();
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
        } else if (type == MeasureType.REALIGNMENT && s.roundabout) {
            blocked = "The roundabout already squared it.";
        } else if (type == MeasureType.REALIGNMENT && sim.skewDeg(i) <= 0) {
            blocked = s.realigned ? "Already realigned." : "Already square.";
        } else if (type == MeasureType.SAFETY_UPGRADE && s.roundabout) {
            blocked = "Needs a signal.";
        } else if (type == MeasureType.SAFETY_UPGRADE && s.upgraded) {
            blocked = "Already upgraded.";
        } else if (type == MeasureType.REBUILD && sim.design(i) == null) {
            blocked = "This route cannot be rebuilt.";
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

    /** Favorability tunables in force: the defaults, or the level's own weights. */
    public Favorability.Config favorabilityConfig() {
        return favorabilityConfig;
    }

    /** Clock hours left until the contract closes. */
    public double hoursLeft() {
        return Math.max(0, (durationTicks - sessionTick) / (double) config.sim().secondsPerClockHour());
    }

    /** e.g. "FRI 21:00": when the contract closes. */
    public String closingLabel() {
        return clock.dayName(durationTicks) + " " + clock.timeLabel(durationTicks);
    }

    /** Session tick of each midnight before the close, for the schedule bar. */
    public List<Long> midnights() {
        List<Long> out = new ArrayList<>();
        double start = level.startHour();
        for (int day = 1; ; day++) {
            long t = clock.ticksForClockHours(day * 24.0 - start);
            if (t >= durationTicks) {
                return out;
            }
            out.add(t);
        }
    }

    /** Day name at a session tick. */
    public String dayNameAt(long tick) {
        return clock.dayName(tick);
    }

    /**
     * Whether the contract would be renewed if it closed now. Once it has closed, the final
     * decision.
     */
    public Renewal renewal() {
        return finished ? renewal : Renewal.evaluate(this);
    }

    // ------------------------------------------------------------------ safety

    /** Predicted crashes a year at an intersection as it stands now. */
    public double predictedCrashes(int i) {
        Site s = sites[i];
        return Safety.predicted(safety, baseCrashes[i], sim.skewDeg(i), s.roundabout, s.cameras, s.upgraded);
    }

    /** Predicted crashes a year at an intersection when play began. */
    public double startCrashes(int i) {
        return startCrashes[i];
    }

    public double predictedCrashesTotal() {
        double sum = 0;
        for (int i = 0; i < sites.length; i++) {
            sum += predictedCrashes(i);
        }
        return sum;
    }

    /** Every crash so far this contract (empty when the level has no crash model). */
    public List<Safety.Crash> crashes() {
        return Collections.unmodifiableList(crashes);
    }

    /** The crash blocking a lane at an intersection now, or null. */
    public Safety.Crash activeCrash(int i) {
        for (int k = crashes.size() - 1; k >= 0; k--) {
            Safety.Crash c = crashes.get(k);
            if (c.intersection() == i && c.activeAt(sessionTick)) {
                return c;
            }
        }
        return null;
    }

    public boolean isRealigned(int i) {
        return sites[i].realigned;
    }

    public boolean hasSafetyUpgrade(int i) {
        return sites[i].upgraded;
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

    /** The layout a rebuild is building at an intersection, or null when none is under way. */
    public IntersectionDesign pendingDesign(int i) {
        return sites[i].pendingDesign;
    }

    /** How far along the work zone at an intersection is, 0 to 1 (0 if none). */
    public double constructionProgress(int i) {
        Site s = sites[i];
        if (s.underConstruction == null || s.completionTick <= s.startTick) {
            return 0;
        }
        return Math.max(0, Math.min(1, (sessionTick - s.startTick) / (double) (s.completionTick - s.startTick)));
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

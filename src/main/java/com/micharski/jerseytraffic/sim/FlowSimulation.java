package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Abstracted traffic-flow model of a signalized corridor. Headless and deterministic:
 * no JavaFX, no wall clock, and all randomness comes from the seed.
 *
 * <p>Each call to {@link #tick()} advances one second of traffic time:
 * <ol>
 *   <li>work out how many vehicles each approach may discharge (signal phase or roundabout gap);</li>
 *   <li>vehicles finishing their free-flow run arrive at the stop line and join the queue;</li>
 *   <li>time-of-day demand enters at the map edges;</li>
 *   <li>queues discharge into the next segment, limited by its remaining storage;</li>
 *   <li>delay, queue and green-wave statistics are recorded.</li>
 * </ol>
 * Anything drawn on screen is derived from this state; nothing here knows about rendering.
 */
public final class FlowSimulation {

    /** How an intersection is controlled. */
    public enum Control { SIGNAL, ROUNDABOUT }

    private static final Direction[] APPROACH_ORDER = {Direction.EB, Direction.WB, Direction.NB, Direction.SB};

    private static final class Node {
        final IntersectionSpec spec;
        Control control = Control.SIGNAL;
        SignalPlan plan;
        double capacityFactor = 1.0;
        double skewDeg;
        /** Layout and phasing on a route the player can rebuild; null where the layout is fixed. */
        IntersectionDesign design;
        /** The signal groups' colours ({@link StageTiming#masks}) at {@link #masksTick}. */
        int masks;
        long masksTick = -1;
        /** Share of the cycle each approach's through group is green, by direction; null when stale. */
        double[] throughRatio;
        Link eb;
        Link wb;
        Link nb;
        Link sb;

        Node(IntersectionSpec spec) {
            this.spec = spec;
            this.plan = spec.defaultPlan();
            this.skewDeg = spec.skewDeg();
            this.design = spec.design() == null ? null : spec.design().normalized();
        }

        Link approach(Direction d) {
            return switch (d) {
                case EB -> eb;
                case WB -> wb;
                case NB -> nb;
                case SB -> sb;
            };
        }
    }

    private final SimConfig cfg;
    private final CorridorSpec spec;
    private final SimClock clock;
    private final int n;
    private final Node[] nodes;
    private final List<Link> links = new ArrayList<>();
    private final StatsCollector stats;

    private final double[] exitNorth;
    private final double[] exitSouth;
    private double exitEast;
    private double exitWest;
    private double totalEntered;

    private final Rng noiseRng;
    private final double[] noiseState;
    private final double[] noiseMultiplier;
    private final double[] streamVph;

    private final double baseCapacityEb;
    private final double baseCapacityWb;
    private double inducedEb = 1.0;
    private double inducedWb = 1.0;

    private final double[] arrivals;
    private final double[] space;
    private long tick;
    /** A copy made to draw a proposal from ({@link #drawingCopy}): it has a layout but is never run. */
    private boolean drawing;

    /** Intersection a crash scene is scheduled for, or -1; the latest tick it should happen by. */
    private int sceneNode = -1;
    private long sceneLatest;
    /** The scene once its timetable is fixed, shortly before the crash; null before, when {@link #scene()} forecasts it. */
    private Scene scene;

    public FlowSimulation(SimConfig cfg, CorridorSpec spec, double startHour, long seed) {
        this.cfg = cfg;
        this.spec = spec;
        this.clock = new SimClock(cfg.secondsPerClockHour(), startHour);
        this.n = spec.size();
        this.nodes = new Node[n];
        int id = 0;
        for (int i = 0; i < n; i++) {
            IntersectionSpec is = spec.intersections().get(i);
            if (!is.defaultPlan().isValid(cfg)) {
                throw new IllegalArgumentException("default plan out of limits at " + is.name());
            }
            Node node = new Node(is);
            if (node.design != null) {
                List<String> problems = node.design.problems(spec.approachLengthsM(i), is.crossLanes());
                if (!problems.isEmpty() || !StageTiming.valid(node.design, node.plan, cfg)) {
                    throw new IllegalArgumentException("design cannot be built at " + is.name() + ": " + problems);
                }
            }
            int ebLanes = node.design == null ? is.mainLanes() : node.design.eb().lanes();
            int wbLanes = node.design == null ? is.mainLanes() : node.design.wb().lanes();
            boolean first = i == 0;
            boolean last = i == n - 1;
            double ebLength = first ? spec.entryLengthM() : spec.segmentLengthsM()[i - 1];
            double wbLength = last ? spec.entryLengthM() : spec.segmentLengthsM()[i];
            node.eb = new Link(id++, first ? Link.Kind.ARTERIAL_ENTRY : Link.Kind.ARTERIAL_INTERNAL,
                    Direction.EB, i, ebLength, spec.travelSeconds(ebLength), ebLanes);
            node.wb = new Link(id++, last ? Link.Kind.ARTERIAL_ENTRY : Link.Kind.ARTERIAL_INTERNAL,
                    Direction.WB, i, wbLength, spec.travelSeconds(wbLength), wbLanes);
            node.nb = new Link(id++, Link.Kind.CROSS_ENTRY, Direction.NB, i, spec.crossLengthM(),
                    spec.travelSeconds(spec.crossLengthM()), is.crossLanes());
            node.sb = new Link(id++, Link.Kind.CROSS_ENTRY, Direction.SB, i, spec.crossLengthM(),
                    spec.travelSeconds(spec.crossLengthM()), is.crossLanes());
            if (node.design != null) {
                for (Direction d : APPROACH_ORDER) {
                    node.approach(d).groupQueue = new double[3];
                    node.approach(d).groupCapacity = new double[3];
                }
            }
            nodes[i] = node;
            links.add(node.eb);
            links.add(node.wb);
            links.add(node.nb);
            links.add(node.sb);
        }
        this.stats = new StatsCollector(n, cfg.statsBucketSeconds());
        this.exitNorth = new double[n];
        this.exitSouth = new double[n];
        this.noiseRng = Rng.stream(seed, "demand-noise");
        int streams = 2 + 2 * n;
        this.noiseState = new double[streams];
        this.noiseMultiplier = new double[streams];
        this.streamVph = new double[streams];
        java.util.Arrays.fill(noiseMultiplier, 1.0);
        this.arrivals = new double[links.size()];
        this.space = new double[links.size()];
        this.baseCapacityEb = bottleneckCapacityVph(Direction.EB);
        this.baseCapacityWb = bottleneckCapacityVph(Direction.WB);
    }

    // ------------------------------------------------------------------ stepping

    public void tick() {
        if (drawing) {
            throw new IllegalStateException("a drawing copy carries no traffic and cannot be run");
        }
        final long t = tick;
        final double hour = clock.hourOfDay(t);

        if (sceneNode >= 0 && scene == null) {
            Scene forecast = forecastScene();
            if (forecast.crashTick() - cfg.sceneNoticeSeconds() <= t) {
                scene = forecast.locked();
            }
        }
        computeCapacities(t);

        for (Link l : links) {
            arrivals[l.id()] = l.popArrivals(t);
        }

        enterDemand(t, hour);
        processArrivals();
        discharge(t);

        double ratioSum = 0;
        for (Link l : links) {
            stats.recordQueued(l.intersection(), l.queue);
            ratioSum += Math.min(1.0, l.queue / l.storageVehicles(cfg.jamSpacingMeters()));
        }
        stats.endTick(t, ratioSum / links.size(), spec.periodAt(hour));
        tick = t + 1;
    }

    public void run(long ticks) {
        for (long i = 0; i < ticks; i++) {
            tick();
        }
    }

    private void computeCapacities(long t) {
        double sat = cfg.saturationFlowVpsPerLane();
        for (Node node : nodes) {
            if (node.design != null) {
                designedCapacities(node, t);
            } else if (node.control == Control.SIGNAL) {
                int i = node.eb.intersection();
                SignalTiming.Phase phase = phaseAt(i, t);
                double main = phase.mainDischarges() ? sat * node.capacityFactor : 0;
                double cross = phase.crossDischarges() ? sat * node.capacityFactor : 0;
                if (stageAt(i, t).blocking()) {
                    // Both lanes take turns through the one lane left beside the wrecks.
                    main *= cfg.scenePassFactor();
                    cross *= cfg.sceneCrossFactor();
                } else {
                    main *= sharedLeftFactor(node);
                }
                node.eb.capacityThisTick = main * node.eb.lanes();
                node.wb.capacityThisTick = main * node.wb.lanes();
                node.nb.capacityThisTick = cross * node.nb.lanes();
                node.sb.capacityThisTick = cross * node.sb.lanes();
            } else {
                for (Direction d : APPROACH_ORDER) {
                    Direction prev = d.previousEntry();
                    Direction prevPrev = prev.previousEntry();
                    double conflictVps = node.approach(prev).smoothedOutRate * (1.0 - rightShare(node, prev))
                            + node.approach(prevPrev).smoothedOutRate * leftShare(node, prevPrev);
                    Link l = node.approach(d);
                    l.capacityThisTick = roundaboutCapacityVph(l.lanes(), conflictVps * 3600.0) / 3600.0
                            * node.capacityFactor;
                }
            }
        }
    }

    private static final int L = Turn.LEFT.ordinal();
    private static final int T = Turn.THROUGH.ordinal();
    private static final int R = Turn.RIGHT.ordinal();

    private int masks(Node node, long t) {
        if (node.masksTick != t) {
            node.masks = StageTiming.masks(node.design, node.plan, cfg, t);
            node.masksTick = t;
        }
        return node.masks;
    }

    /**
     * What each lane group of a rebuilt intersection may discharge this tick. The through lanes
     * run on their group's green. A left-turn bay runs at a turn lane's rate on a protected green
     * and at a fraction of it when left-turners must give way; without a bay, left-turners giving
     * way hold up the lane they share. A slip lane runs all the time; a right-turn bay runs with
     * its signal. A bay shorter than the queue beside it is partly cut off from its traffic, and
     * a left-turn bay that overflows blocks the lane beside it.
     */
    private void designedCapacities(Node node, long t) {
        int before = StageTiming.masks(node.design, node.plan, cfg, t - 1);
        int m = masks(node, t);
        double sat = cfg.saturationFlowVpsPerLane() * node.capacityFactor;
        double jam = cfg.jamSpacingMeters();
        for (Direction d : APPROACH_ORDER) {
            Link l = node.approach(d);
            ApproachDesign a = node.design.approach(d);
            double[] q = l.groupQueue;
            Indication through = StageTiming.indication(node.design, m, d, Turn.THROUGH);
            Indication left = StageTiming.indication(node.design, m, d, Turn.LEFT);
            Indication right = StageTiming.indication(node.design, m, d, Turn.RIGHT);
            // Through traffic crosses into as many lanes as the road beyond has: where that road
            // is narrower the lanes merge inside the intersection, and one lane's worth gets through.
            double capT = through.green() ? sat * Math.min(a.lanes(), lanesBeyond(node, d)) : 0;
            double throughQueueM = q[T] * jam / a.lanes();
            // A left turn on a plain green needs a gap in the traffic coming the other way. There
            // is none while that traffic's queue is still discharging: turners only get through
            // as the light changes.
            Direction facing = IntersectionDesign.opposite(d);
            boolean oncomingQueue = StageTiming.indication(node.design, m, facing, Turn.THROUGH) != Indication.RED
                    && node.approach(facing).groupQueue[T] > cfg.gapQueueVehicles();
            double permitted = oncomingQueue ? sat * cfg.sneakLeftFactor() : sat / cfg.permittedLeftEquivalent();
            double capL = 0;
            if (a.leftBay()) {
                if (left == Indication.GREEN_PROTECTED) {
                    capL = sat * cfg.turnLaneFactor();
                } else if (left == Indication.GREEN_PERMITTED) {
                    capL = oncomingQueue ? 0 : permitted;
                } else if (left == Indication.YELLOW
                        && StageTiming.indication(node.design, before, d, Turn.LEFT) == Indication.GREEN_PERMITTED) {
                    capL = cfg.sneakersPerCycle();   // the ones waiting in the intersection clear it on the yellow
                }
                capL *= bayAccess(a.leftBayM(), throughQueueM);
                // Left-turners who do not fit in the bay stand in the lane beside it: the further
                // they spill, the more of that lane's green they waste.
                double spill = Math.min(1.0, Math.max(0, q[L] * jam - a.leftBayM()) / a.leftBayM());
                capT *= 1.0 - spill * (1.0 - Math.max(a.lanes() - 1, 0.5) / a.lanes());
            } else if (left == Indication.GREEN_PERMITTED) {
                // No bay: left-turners wait in the inside lane, each holding it for as long as
                // sat / permitted through cars would take. The other lanes run free, but traffic
                // is first come first served: once the inside lane is all turners, the approach
                // moves only as fast as they do.
                double pl = leftInThroughLanes(node, d);
                double each = sat / permitted;
                double lanesWorth = a.lanes() / (1.0 + pl * (each - 1.0));
                if (pl > 0) {
                    lanesWorth = Math.min(lanesWorth, 1.0 / (pl * each));
                }
                capT = sat * lanesWorth;
            }
            double capR = 0;
            if (!a.rightLane()) {
                // Right-turners share the kerb lane and slow it down as they turn.
                capT /= 1.0 + rightShare(node, d) * (cfg.sharedRightEquivalent() - 1.0) / a.lanes();
            }
            if (a.rightLane()) {
                if (a.slip()) {
                    capR = cfg.slipCapacityVph() / 3600.0 * node.capacityFactor;
                } else if (right.green()) {
                    capR = sat * cfg.turnLaneFactor();
                }
                capR *= bayAccess(a.rightBay() ? a.rightBayM() : cfg.slipAccessMeters(), throughQueueM);
            }
            l.groupCapacity[L] = capL;
            l.groupCapacity[T] = capT;
            l.groupCapacity[R] = capR;
            l.capacityThisTick = capL + capT + capR;
        }
    }

    /** Through lanes of the road an approach's through traffic drives into; no limit where it leaves the map. */
    private int lanesBeyond(Node node, Direction d) {
        int i = node.eb.intersection();
        if (d == Direction.EB && i + 1 < n) {
            return nodes[i + 1].eb.lanes();
        }
        if (d == Direction.WB && i > 0) {
            return nodes[i - 1].wb.lanes();
        }
        return Integer.MAX_VALUE;
    }

    /**
     * How much of its green a turn bay can use when the queue in the lanes beside it is longer
     * than the bay: turners caught in that queue reach the bay only as it moves up. Never less
     * than {@link #MIN_BAY_ACCESS}: each cycle the through queue advances and refills the bay.
     */
    private static double bayAccess(double bayM, double throughQueueM) {
        return throughQueueM <= bayM ? 1.0 : Math.max(MIN_BAY_ACCESS, bayM / throughQueueM);
    }

    private static final double MIN_BAY_ACCESS = 0.5;

    /** Share of the traffic in an approach's through lanes that turns left from them (no left-turn bay). */
    private double leftInThroughLanes(Node node, Direction d) {
        ApproachDesign a = node.design.approach(d);
        if (a.leftBay()) {
            return 0;
        }
        double inLanes = 1.0 - (a.rightLane() ? rightShare(node, d) : 0);
        return inLanes <= 0 ? 0 : leftShare(node, d) / inLanes;
    }

    private double roundaboutCapacityVph(int lanes, double conflictVph) {
        return lanes * cfg.roundaboutCapacityVphPerLane()
                * StrictMath.exp(-cfg.roundaboutConflictDecay() * conflictVph);
    }

    private void enterDemand(long t, double hour) {
        if (t % cfg.noiseBlockSeconds() == 0) {
            double rho = cfg.noisePersistence();
            double fresh = StrictMath.sqrt(Math.max(0, 1 - rho * rho));
            for (int s = 0; s < noiseState.length; s++) {
                noiseState[s] = rho * noiseState[s] + fresh * noiseRng.nextGaussian();
                noiseMultiplier[s] = Math.max(0.5, 1.0 + cfg.noiseSigma() * noiseState[s]);
            }
        }
        updateInducedDemand();

        streamVph[0] = spec.demandVph(spec.eastboundVph(), hour) * noiseMultiplier[0] * inducedEb;
        streamVph[1] = spec.demandVph(spec.westboundVph(), hour) * noiseMultiplier[1] * inducedWb;
        enterAtEdge(t, nodes[0].eb, streamVph[0]);
        enterAtEdge(t, nodes[n - 1].wb, streamVph[1]);
        for (int i = 0; i < n; i++) {
            Node node = nodes[i];
            streamVph[2 + 2 * i] = spec.demandVph(node.spec.northboundVph(), hour) * noiseMultiplier[2 + 2 * i];
            streamVph[3 + 2 * i] = spec.demandVph(node.spec.southboundVph(), hour) * noiseMultiplier[3 + 2 * i];
            enterAtEdge(t, node.nb, streamVph[2 + 2 * i]);
            enterAtEdge(t, node.sb, streamVph[3 + 2 * i]);
        }
    }

    private void enterAtEdge(long t, Link link, double vph) {
        double vehicles = vph / 3600.0;
        link.enter(t, vehicles);
        totalEntered += vehicles;
        stats.recordEntered(vehicles);
    }

    private void updateInducedDemand() {
        double lagTicks = Math.max(1.0, cfg.inducedLagClockHours() * cfg.secondsPerClockHour());
        inducedEb += (inducedTarget(bottleneckCapacityVph(Direction.EB), baseCapacityEb) - inducedEb) / lagTicks;
        inducedWb += (inducedTarget(bottleneckCapacityVph(Direction.WB), baseCapacityWb) - inducedWb) / lagTicks;
    }

    private double inducedTarget(double capacity, double baseCapacity) {
        double target = 1.0 + cfg.inducedElasticity() * (capacity / baseCapacity - 1.0);
        return Math.max(cfg.inducedMinMultiplier(), Math.min(cfg.inducedMaxMultiplier(), target));
    }

    private void processArrivals() {
        for (Node node : nodes) {
            for (Direction d : APPROACH_ORDER) {
                Link l = node.approach(d);
                double a = arrivals[l.id()];
                if (a <= 0) {
                    continue;
                }
                if (node.design != null) {
                    designedArrival(node, d, l, a);
                    continue;
                }
                double stay = a;
                if (d.isArterial() && jughandles(node)) {
                    // Jughandle: left-turners peel off before the stop line and wait with the side street.
                    double jug = a * node.spec.jughandleShare();
                    stay = a - jug;
                    l.cumOut += jug;
                    l.cumPeel += jug;
                    node.approach(d == Direction.EB ? Direction.NB : Direction.SB).enterAtQueue(jug);
                }
                // Passes without stopping if the signal is discharging and any queue ahead is about to clear.
                double pass = Math.min(stay, Math.max(0,
                        l.capacityThisTick * (1.0 + cfg.waveQueueToleranceSeconds()) - l.queue));
                l.queue += stay;
                stats.recordArrival(l.intersection(), stay, pass, l.kind() == Link.Kind.ARTERIAL_INTERNAL);
            }
        }
    }

    /** Arrivals at a rebuilt intersection join the queue of their lane group. */
    private void designedArrival(Node node, Direction d, Link l, double a) {
        double[] part = split(node, d, a);
        double pass = 0;
        for (int g = 0; g < 3; g++) {
            pass += Math.min(part[g], Math.max(0,
                    l.groupCapacity[g] * (1.0 + cfg.waveQueueToleranceSeconds()) - l.groupQueue[g]));
            l.groupQueue[g] += part[g];
        }
        l.queue += a;
        stats.recordArrival(l.intersection(), a, pass, l.kind() == Link.Kind.ARTERIAL_INTERNAL);
    }

    /** Splits an approach's traffic among its lane groups, by the turns it makes and the bays it has. */
    private double[] split(Node node, Direction d, double vehicles) {
        ApproachDesign ad = node.design.approach(d);
        double pl = leftShare(node, d);
        double pr = rightShare(node, d);
        double[] part = {vehicles * pl, vehicles * Math.max(0, 1 - pl - pr), vehicles * pr};
        if (!ad.leftBay()) {
            part[T] += part[L];
            part[L] = 0;
        }
        if (!ad.rightLane()) {
            part[T] += part[R];
            part[R] = 0;
        }
        return part;
    }

    /** Lane groups of a rebuilt intersection discharge on their own signals, each to where its turn leads. */
    private void dischargeDesigned(int i, Node node, long t, Link downEast, Link downWest, double alpha) {
        for (Direction d : APPROACH_ORDER) {
            Link l = node.approach(d);
            ApproachDesign ad = node.design.approach(d);
            double pl = leftShare(node, d);
            double pr = rightShare(node, d);
            double total = 0;
            for (int g = 0; g < 3; g++) {
                double out = Math.min(l.groupQueue[g], l.groupCapacity[g]);
                if (out <= 0) {
                    continue;
                }
                // What this lane group's traffic does: a bay holds one turn, the through lanes the rest.
                double fl = g == L ? 1 : 0;
                double ft = 0;
                double fr = g == R ? 1 : 0;
                if (g == T) {
                    double wl = ad.leftBay() ? 0 : pl;
                    double wr = ad.rightLane() ? 0 : pr;
                    double wt = Math.max(0, 1 - pl - pr);
                    double sum = wl + wt + wr;
                    fl = sum <= 0 ? 0 : wl / sum;
                    ft = sum <= 0 ? 1 : wt / sum;
                    fr = sum <= 0 ? 0 : wr / sum;
                }
                double east = switch (d) {
                    case EB -> ft;
                    case NB -> fr;
                    case SB -> fl;
                    case WB -> 0;
                };
                double west = switch (d) {
                    case WB -> ft;
                    case NB -> fl;
                    case SB -> fr;
                    case EB -> 0;
                };
                if (downEast != null && east > 0) {
                    out = Math.min(out, space[downEast.id()] / east);
                }
                if (downWest != null && west > 0) {
                    out = Math.min(out, space[downWest.id()] / west);
                }
                if (out <= 0) {
                    continue;
                }
                l.groupQueue[g] = Math.max(0, l.groupQueue[g] - out);
                total += out;
                double toEast = out * east;
                double toWest = out * west;
                if (downEast != null) {
                    downEast.enter(t, toEast);
                    space[downEast.id()] -= toEast;
                } else {
                    exitEast += toEast;
                }
                if (downWest != null) {
                    downWest.enter(t, toWest);
                    space[downWest.id()] -= toWest;
                } else {
                    exitWest += toWest;
                }
                exitNorth[i] += out * switch (d) {
                    case NB -> ft;
                    case EB -> fl;
                    case WB -> fr;
                    case SB -> 0;
                };
                exitSouth[i] += out * switch (d) {
                    case SB -> ft;
                    case EB -> fr;
                    case WB -> fl;
                    case NB -> 0;
                };
            }
            if (total > 0) {
                l.queue = l.groupQueue[L] + l.groupQueue[T] + l.groupQueue[R];
                l.cumOut += total;
                stats.recordServed(i, total);
            }
            l.smoothedOutRate += alpha * (total - l.smoothedOutRate);
        }
    }

    private void discharge(long t) {
        double jam = cfg.jamSpacingMeters();
        for (Link l : links) {
            space[l.id()] = l.hasFiniteStorage()
                    ? Math.max(0, l.storageVehicles(jam) - l.occupancy()) : Double.MAX_VALUE;
        }
        double alpha = 1.0 / Math.max(1.0, cfg.roundaboutRateSmoothingSeconds());
        for (int i = 0; i < n; i++) {
            Node node = nodes[i];
            Link downEast = i < n - 1 ? nodes[i + 1].eb : null;
            Link downWest = i > 0 ? nodes[i - 1].wb : null;
            if (node.design != null) {
                dischargeDesigned(i, node, t, downEast, downWest, alpha);
                continue;
            }
            for (Direction d : APPROACH_ORDER) {
                Link l = node.approach(d);
                double out = Math.min(l.queue, l.capacityThisTick);
                double east = eastShare(node, d);
                double west = westShare(node, d);
                if (out > 0) {
                    if (downEast != null && east > 0) {
                        out = Math.min(out, space[downEast.id()] / east);
                    }
                    if (downWest != null && west > 0) {
                        out = Math.min(out, space[downWest.id()] / west);
                    }
                }
                if (out > 0) {
                    l.queue = Math.max(0, l.queue - out);
                    l.cumOut += out;
                    stats.recordServed(i, out);
                    double toEast = out * east;
                    double toWest = out * west;
                    if (downEast != null) {
                        downEast.enter(t, toEast);
                        space[downEast.id()] -= toEast;
                    } else {
                        exitEast += toEast;
                    }
                    if (downWest != null) {
                        downWest.enter(t, toWest);
                        space[downWest.id()] -= toWest;
                    } else {
                        exitWest += toWest;
                    }
                    exitNorth[i] += out * northExitShare(node, d);
                    exitSouth[i] += out * southExitShare(node, d);
                } else {
                    out = 0;
                }
                l.smoothedOutRate += alpha * (out - l.smoothedOutRate);
            }
        }
    }

    // ------------------------------------------------------------------ movement shares

    /**
     * Share of the traffic arriving on an approach that makes a movement. On a state route with
     * jughandles, left-turners at a signal leave by the jughandle ({@link Movement#JUGHANDLE}) and
     * none turn left at the stop line. Shares sum to 1.
     */
    public double movementShare(int intersection, Direction from, Movement movement) {
        Node node = nodes[intersection];
        boolean jughandles = from.isArterial() && jughandles(node);
        double jug = jughandles ? node.spec.jughandleShare() : 0.0;
        double right = from.isArterial() ? node.spec.rightShare() : rightShare(node, from);
        double left = jughandles ? 0.0 : leftShare(node, from);
        return switch (movement) {
            case JUGHANDLE -> jug;
            case RIGHT -> right;
            case LEFT -> left;
            case THROUGH -> Math.max(0, 1.0 - jug - right - left);
        };
    }

    /** True if left turns off the state route here are made by jughandle. */
    private boolean jughandles(Node node) {
        return spec.jughandles() && node.control == Control.SIGNAL;
    }

    /** Left turns are banned at an intersection while a crash scene blocks the middle of it. */
    private boolean leftsBanned(Node node) {
        return scene != null && nodes[scene.intersection()] == node && scene.stageAt(tick).blocking();
    }

    /**
     * Capacity left on a state-route approach where left-turners share the inside through lane
     * and wait in it for a gap in oncoming traffic (no jughandle, no turn lane).
     */
    private double sharedLeftFactor(Node node) {
        if (node.control != Control.SIGNAL || spec.jughandles() || leftsBanned(node)) {
            return 1.0;
        }
        return 1.0 / (1.0 + node.spec.jughandleShare() * (cfg.permittedLeftEquivalent() - 1.0));
    }

    /** Share of an approach's discharge that turns right. */
    private double rightShare(Node node, Direction d) {
        return switch (d) {
            case EB, WB -> jughandles(node)
                    ? node.spec.rightShare() / (1.0 - node.spec.jughandleShare())
                    : node.spec.rightShare();
            case NB -> node.spec.crossToEastShare();
            case SB -> node.spec.crossToWestShare();
        };
    }

    /**
     * Share of an approach's discharge that turns left in the intersection: none on the state
     * route where there is a jughandle, and none anywhere while a crash scene bans left turns
     * (those drivers go straight on).
     */
    private double leftShare(Node node, Direction d) {
        if (leftsBanned(node)) {
            return 0.0;
        }
        return switch (d) {
            case EB, WB -> jughandles(node) ? 0.0 : node.spec.jughandleShare();
            case NB -> node.spec.crossToWestShare();
            case SB -> node.spec.crossToEastShare();
        };
    }

    private double throughShare(Node node, Direction d) {
        return Math.max(0, 1.0 - rightShare(node, d) - leftShare(node, d));
    }

    private double eastShare(Node node, Direction d) {
        return switch (d) {
            case EB -> throughShare(node, d);
            case WB -> 0;
            case NB -> rightShare(node, d);
            case SB -> leftShare(node, d);
        };
    }

    private double westShare(Node node, Direction d) {
        return switch (d) {
            case WB -> throughShare(node, d);
            case EB -> 0;
            case NB -> leftShare(node, d);
            case SB -> rightShare(node, d);
        };
    }

    private double northExitShare(Node node, Direction d) {
        return switch (d) {
            case NB -> throughShare(node, d);
            case SB -> 0;
            case EB -> leftShare(node, d);
            case WB -> rightShare(node, d);
        };
    }

    private double southExitShare(Node node, Direction d) {
        return switch (d) {
            case SB -> throughShare(node, d);
            case NB -> 0;
            case EB -> rightShare(node, d);
            case WB -> leftShare(node, d);
        };
    }

    // ------------------------------------------------------------------ player-facing changes

    public void setPlan(int intersection, SignalPlan plan) {
        if (!planValid(intersection, plan)) {
            throw new IllegalArgumentException("signal plan outside configured limits: " + plan);
        }
        Node node = nodes[intersection];
        node.plan = plan;
        node.masksTick = -1;
        node.throughRatio = null;
    }

    /** True if a plan is within the limits and leaves every stage of the signal here enough time. */
    public boolean planValid(int intersection, SignalPlan plan) {
        Node node = nodes[intersection];
        return plan.isValid(cfg) && (node.design == null || StageTiming.valid(node.design, plan, cfg));
    }

    /** The layout and phasing of an intersection on a route the player can rebuild; null elsewhere. */
    public IntersectionDesign design(int intersection) {
        return nodes[intersection].design;
    }

    /** Why a design cannot be built at an intersection, in words for the player; empty if it can. */
    public List<String> designProblems(int intersection, IntersectionDesign design) {
        Node node = nodes[intersection];
        if (node.design == null) {
            return List.of("This intersection cannot be rebuilt.");
        }
        IntersectionDesign d = design.normalized();
        List<String> out = new ArrayList<>(d.problems(spec.approachLengthsM(intersection), node.spec.crossLanes()));
        if (out.isEmpty() && !StageTiming.valid(d, node.plan, cfg)) {
            out.add("The cycle is too short for " + d.stages().size() + " stages: each needs "
                    + (cfg.clearanceSeconds() + StageTiming.MIN_STAGE_GREEN) + " s. Lengthen the cycle first.");
        }
        return out;
    }

    /**
     * Rebuilds an intersection to a new design. Traffic already queued there is shared out among
     * the new lane groups by the turns it is making.
     */
    public void setDesign(int intersection, IntersectionDesign design) {
        List<String> problems = designProblems(intersection, design);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("design cannot be built: " + problems);
        }
        Node node = nodes[intersection];
        node.design = design.normalized();
        node.masksTick = -1;
        node.throughRatio = null;
        for (Direction d : APPROACH_ORDER) {
            Link l = node.approach(d);
            l.setLanes(node.design.approach(d).lanes());
            double[] part = split(node, d, l.queue);
            System.arraycopy(part, 0, l.groupQueue, 0, 3);
        }
    }

    /**
     * What the signal (or the roundabout's yield line) tells one movement now. On a fixed layout
     * left turns are always permitted on the green; a rebuilt intersection can protect them.
     */
    public Indication indication(int intersection, Direction d, Turn turn) {
        Node node = nodes[intersection];
        if (node.control == Control.ROUNDABOUT) {
            return Indication.GREEN_PERMITTED;
        }
        if (node.design != null) {
            return StageTiming.indication(node.design, masks(node, tick), d, turn);
        }
        SignalTiming.Phase phase = phaseAt(intersection, tick);
        SignalTiming.Aspect aspect = d.isArterial() ? SignalTiming.mainAspect(phase) : SignalTiming.crossAspect(phase);
        if (aspect == SignalTiming.Aspect.RED) {
            return Indication.RED;
        }
        if (aspect == SignalTiming.Aspect.YELLOW) {
            return Indication.YELLOW;
        }
        return turn == Turn.LEFT && !(d.isArterial() && jughandles(node))
                ? Indication.GREEN_PERMITTED : Indication.GREEN_PROTECTED;
    }

    /** Seconds each stage of a rebuilt intersection's signal lasts under its plan; empty elsewhere. */
    public int[] stageSeconds(int intersection) {
        Node node = nodes[intersection];
        return node.design == null ? new int[0] : StageTiming.stageSeconds(node.plan, node.design.stages());
    }

    public void setControl(int intersection, Control control) {
        nodes[intersection].control = control;
    }

    /**
     * An empty copy of the road as it stands, to draw a proposal from: the same layout, control
     * and signal timing at the same moment of the signal cycles, with no traffic on it. It
     * cannot be run, and nothing done to it reaches this simulation.
     */
    public FlowSimulation drawingCopy() {
        FlowSimulation c = new FlowSimulation(cfg, spec, clock.hourOfDay(0), 0);
        c.drawing = true;
        c.tick = tick;
        for (int i = 0; i < n; i++) {
            Node from = nodes[i];
            Node to = c.nodes[i];
            to.control = from.control;
            to.skewDeg = from.skewDeg;
            to.plan = from.plan;
            if (from.design != null) {
                c.sketchDesign(i, from.design);
            } else {
                to.eb.setLanes(from.eb.lanes());
                to.wb.setLanes(from.wb.lanes());
            }
        }
        return c;
    }

    /**
     * Puts a design into a {@linkplain #drawingCopy drawing copy} without asking whether its
     * phasing works, so a half-finished draft can still be drawn.
     */
    public void sketchDesign(int intersection, IntersectionDesign design) {
        if (!drawing) {
            throw new IllegalStateException("only a drawing copy takes an unchecked design");
        }
        Node node = nodes[intersection];
        if (node.design == null) {
            throw new IllegalArgumentException("this intersection cannot be rebuilt");
        }
        node.design = design.normalized();
        node.masksTick = -1;
        node.throughRatio = null;
        for (Direction d : APPROACH_ORDER) {
            node.approach(d).setLanes(node.design.approach(d).lanes());
        }
    }

    /** Scales discharge at an intersection, e.g. below 1 while a work zone is in place. */
    public void setCapacityFactor(int intersection, double factor) {
        nodes[intersection].capacityFactor = Math.max(0.05, factor);
    }

    /**
     * Sets how far the cross street is from square (degrees). Geometry only: it changes what is
     * drawn and the crash model, not discharge rates.
     */
    public void setSkewDeg(int intersection, double degrees) {
        nodes[intersection].skewDeg = Math.max(0, degrees);
    }

    /** Sets the number of through lanes on both state-route approaches to an intersection. */
    public void setMainLanes(int intersection, int lanes) {
        if (lanes < 1) {
            throw new IllegalArgumentException("lanes must be at least 1");
        }
        if (nodes[intersection].design != null) {
            IntersectionDesign d = nodes[intersection].design;
            setDesign(intersection, d.with(Direction.EB, d.eb().withLanes(lanes)).with(Direction.WB, d.wb().withLanes(lanes)));
            return;
        }
        nodes[intersection].eb.setLanes(lanes);
        nodes[intersection].wb.setLanes(lanes);
    }

    // ------------------------------------------------------------------ read-only views

    public SimConfig config() {
        return cfg;
    }

    public CorridorSpec spec() {
        return spec;
    }

    public SimClock clock() {
        return clock;
    }

    /** Ticks simulated so far (seconds of traffic time). */
    public long now() {
        return tick;
    }

    public int size() {
        return n;
    }

    public StatsCollector stats() {
        return stats;
    }

    public List<Link> links() {
        return Collections.unmodifiableList(links);
    }

    public Link approach(int intersection, Direction d) {
        return nodes[intersection].approach(d);
    }

    public SignalPlan plan(int intersection) {
        return nodes[intersection].plan;
    }

    public Control control(int intersection) {
        return nodes[intersection].control;
    }

    /** How far the cross street is from square to the route, degrees. */
    public double skewDeg(int intersection) {
        return nodes[intersection].skewDeg;
    }

    public double capacityFactor(int intersection) {
        return nodes[intersection].capacityFactor;
    }

    /** What the signal, or the officer directing traffic, is showing now. */
    public SignalTiming.Phase phase(int intersection) {
        return phaseAt(intersection, tick);
    }

    private SignalTiming.Phase phaseAt(int intersection, long t) {
        Scene.Stage stage = stageAt(intersection, t);
        if (stage == Scene.Stage.HOLD) {
            return SignalTiming.Phase.ALL_RED_AFTER_MAIN;
        }
        if (stage == Scene.Stage.POLICE) {
            return SignalTiming.phaseAt(policePlan(), cfg, t);
        }
        if (nodes[intersection].design != null) {
            return StageTiming.phase(nodes[intersection].design, nodes[intersection].plan, cfg, t);
        }
        return SignalTiming.phaseAt(nodes[intersection].plan, cfg, t);
    }

    /** How the officers share out the time: their first main-street "go" starts as they arrive. */
    private SignalPlan policePlan() {
        int cycle = cfg.scenePoliceCycleSeconds();
        return new SignalPlan(cycle, cfg.scenePoliceMainSplit(), (int) (scene.policeTick() % cycle));
    }

    private Scene.Stage stageAt(int intersection, long t) {
        return scene != null && scene.intersection() == intersection ? scene.stageAt(t) : Scene.Stage.PENDING;
    }

    // ------------------------------------------------------------------ crash scene

    /**
     * Schedules a crash scene: a left-turner on the state route is hit by an oncoming car in
     * the middle of the intersection. It happens a few seconds into the last main-street green
     * that starts by {@code latestTick}, so that the picture can show it; what follows runs to
     * the timetable in {@link SimConfig}.
     */
    public void scheduleScene(int intersection, long latestTick) {
        if (scene != null) {
            throw new IllegalStateException("a crash scene is already under way");
        }
        sceneNode = intersection;
        sceneLatest = latestTick;
    }

    /** The crash scene: its forecast before the crash, its fixed timetable after. Null if none is scheduled. */
    public Scene scene() {
        if (scene != null) {
            return scene;
        }
        return sceneNode < 0 ? null : forecastScene();
    }

    /** Stage of the crash scene at an intersection now ({@code PENDING} where there is none). */
    public Scene.Stage sceneStage(int intersection) {
        return stageAt(intersection, tick);
    }

    private Scene forecastScene() {
        Node node = nodes[sceneNode];
        long crash = Math.max(tick, sceneLatest);
        if (node.control == Control.SIGNAL) {
            int cycle = node.plan.cycleSeconds();
            int lead = Math.min(cfg.sceneGreenLeadSeconds(), Math.max(0, SignalTiming.mainGreenSeconds(node.plan, cfg) - 1));
            long from = Math.max(tick, sceneLatest - cycle + 1);
            crash = from + Math.floorMod(lead - SignalTiming.secondsIntoCycle(node.plan, from), cycle);
        }
        long police = crash + cfg.ticksForClockMinutes(cfg.scenePoliceAfterMinutes());
        long tow = crash + cfg.ticksForClockMinutes(cfg.sceneTowAfterMinutes());
        long hold = Math.max(police, tow - cfg.sceneHoldLeadSeconds());
        long loaded = tow + cfg.ticksForClockMinutes(cfg.sceneLoadMinutes());
        return new Scene(sceneNode, crash, police, hold, tow, loaded, loaded + cfg.sceneReopenSeconds(), false);
    }

    /** True if left turns off the state route at this intersection are made by jughandle. */
    public boolean hasJughandles(int intersection) {
        return jughandles(nodes[intersection]);
    }

    /**
     * Sustained capacity of one approach in vehicles per hour: lanes times saturation flow times
     * green ratio for a signal, or the gap-acceptance capacity at nominal conflict for a roundabout.
     */
    public double approachCapacityVph(int intersection, Direction d) {
        Node node = nodes[intersection];
        Link l = node.approach(d);
        if (node.control == Control.ROUNDABOUT) {
            return roundaboutCapacityVph(l.lanes(), cfg.roundaboutNominalConflictVph());
        }
        if (node.design != null) {
            if (node.throughRatio == null) {
                node.throughRatio = new double[4];
                for (Direction a : APPROACH_ORDER) {
                    node.throughRatio[a.ordinal()] = StageTiming.greenRatio(node.design, node.plan, cfg, a, Turn.THROUGH);
                }
            }
            return l.lanes() * cfg.saturationFlowVphPerLane() * node.throughRatio[d.ordinal()]
                    / (1.0 + leftInThroughLanes(node, d) * (cfg.permittedLeftEquivalent() - 1.0));
        }
        double ratio = d.isArterial()
                ? SignalTiming.mainGreenRatio(node.plan, cfg) * sharedLeftFactor(node)
                : SignalTiming.crossGreenRatio(node.plan, cfg);
        return l.lanes() * cfg.saturationFlowVphPerLane() * ratio;
    }

    /** Smallest approach capacity along the route in one direction; what induced demand responds to. */
    public double bottleneckCapacityVph(Direction arterialDirection) {
        double min = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            min = Math.min(min, approachCapacityVph(i, arterialDirection));
        }
        return min;
    }

    /** Current induced-demand multiplier for eastbound or westbound entry demand. */
    public double inducedMultiplier(Direction arterialDirection) {
        return arterialDirection == Direction.EB ? inducedEb : inducedWb;
    }

    /** Demand entering this tick for a map-edge approach, vehicles per hour (after noise and induced demand). */
    public double currentDemandVph(int intersection, Direction d) {
        if (d == Direction.EB) {
            return intersection == 0 ? streamVph[0] : 0;
        }
        if (d == Direction.WB) {
            return intersection == n - 1 ? streamVph[1] : 0;
        }
        return streamVph[(d == Direction.NB ? 2 : 3) + 2 * intersection];
    }

    public double exitedNorth(int intersection) {
        return exitNorth[intersection];
    }

    public double exitedSouth(int intersection) {
        return exitSouth[intersection];
    }

    public double exitedEast() {
        return exitEast;
    }

    public double exitedWest() {
        return exitWest;
    }

    public double totalEntered() {
        return totalEntered;
    }

    public double totalExited() {
        double sum = exitEast + exitWest;
        for (int i = 0; i < n; i++) {
            sum += exitNorth[i] + exitSouth[i];
        }
        return sum;
    }

    public double totalInNetwork() {
        double sum = 0;
        for (Link l : links) {
            sum += l.occupancy();
        }
        return sum;
    }
}

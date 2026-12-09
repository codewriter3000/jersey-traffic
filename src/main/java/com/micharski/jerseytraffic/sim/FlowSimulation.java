package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;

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
        Link eb;
        Link wb;
        Link nb;
        Link sb;

        Node(IntersectionSpec spec) {
            this.spec = spec;
            this.plan = spec.defaultPlan();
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
            boolean first = i == 0;
            boolean last = i == n - 1;
            double ebLength = first ? spec.entryLengthM() : spec.segmentLengthsM()[i - 1];
            double wbLength = last ? spec.entryLengthM() : spec.segmentLengthsM()[i];
            node.eb = new Link(id++, first ? Link.Kind.ARTERIAL_ENTRY : Link.Kind.ARTERIAL_INTERNAL,
                    Direction.EB, i, ebLength, spec.travelSeconds(ebLength), is.mainLanes());
            node.wb = new Link(id++, last ? Link.Kind.ARTERIAL_ENTRY : Link.Kind.ARTERIAL_INTERNAL,
                    Direction.WB, i, wbLength, spec.travelSeconds(wbLength), is.mainLanes());
            node.nb = new Link(id++, Link.Kind.CROSS_ENTRY, Direction.NB, i, spec.crossLengthM(),
                    spec.travelSeconds(spec.crossLengthM()), is.crossLanes());
            node.sb = new Link(id++, Link.Kind.CROSS_ENTRY, Direction.SB, i, spec.crossLengthM(),
                    spec.travelSeconds(spec.crossLengthM()), is.crossLanes());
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
        final long t = tick;
        final double hour = clock.hourOfDay(t);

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
            if (node.control == Control.SIGNAL) {
                SignalTiming.Phase phase = SignalTiming.phaseAt(node.plan, cfg, t);
                double main = phase.mainDischarges() ? sat * node.capacityFactor : 0;
                double cross = phase.crossDischarges() ? sat * node.capacityFactor : 0;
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
                double stay = a;
                if (d.isArterial() && node.control == Control.SIGNAL) {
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
     * Share of the traffic arriving on an approach that makes a movement. On the state route at a
     * signal, left-turners leave by the jughandle ({@link Movement#JUGHANDLE}) and none turn left
     * at the stop line. Shares sum to 1.
     */
    public double movementShare(int intersection, Direction from, Movement movement) {
        Node node = nodes[intersection];
        boolean jughandles = from.isArterial() && node.control == Control.SIGNAL;
        double jug = jughandles ? node.spec.jughandleShare() : 0.0;
        double right = from.isArterial() ? node.spec.rightShare() : rightShare(node, from);
        double left = from.isArterial() ? (jughandles ? 0.0 : node.spec.jughandleShare()) : leftShare(node, from);
        return switch (movement) {
            case JUGHANDLE -> jug;
            case RIGHT -> right;
            case LEFT -> left;
            case THROUGH -> Math.max(0, 1.0 - jug - right - left);
        };
    }

    /** Share of an approach's discharge that turns right. */
    private static double rightShare(Node node, Direction d) {
        return switch (d) {
            case EB, WB -> node.control == Control.SIGNAL
                    ? node.spec.rightShare() / (1.0 - node.spec.jughandleShare())
                    : node.spec.rightShare();
            case NB -> node.spec.crossToEastShare();
            case SB -> node.spec.crossToWestShare();
        };
    }

    /** Share of an approach's discharge that turns left (zero on signalized arterial approaches: jughandle). */
    private static double leftShare(Node node, Direction d) {
        return switch (d) {
            case EB, WB -> node.control == Control.SIGNAL ? 0.0 : node.spec.jughandleShare();
            case NB -> node.spec.crossToWestShare();
            case SB -> node.spec.crossToEastShare();
        };
    }

    private static double throughShare(Node node, Direction d) {
        return Math.max(0, 1.0 - rightShare(node, d) - leftShare(node, d));
    }

    private static double eastShare(Node node, Direction d) {
        return switch (d) {
            case EB -> throughShare(node, d);
            case WB -> 0;
            case NB -> rightShare(node, d);
            case SB -> leftShare(node, d);
        };
    }

    private static double westShare(Node node, Direction d) {
        return switch (d) {
            case WB -> throughShare(node, d);
            case EB -> 0;
            case NB -> leftShare(node, d);
            case SB -> rightShare(node, d);
        };
    }

    private static double northExitShare(Node node, Direction d) {
        return switch (d) {
            case NB -> throughShare(node, d);
            case SB -> 0;
            case EB -> leftShare(node, d);
            case WB -> rightShare(node, d);
        };
    }

    private static double southExitShare(Node node, Direction d) {
        return switch (d) {
            case SB -> throughShare(node, d);
            case NB -> 0;
            case EB -> rightShare(node, d);
            case WB -> leftShare(node, d);
        };
    }

    // ------------------------------------------------------------------ player-facing changes

    public void setPlan(int intersection, SignalPlan plan) {
        if (!plan.isValid(cfg)) {
            throw new IllegalArgumentException("signal plan outside configured limits: " + plan);
        }
        nodes[intersection].plan = plan;
    }

    public void setControl(int intersection, Control control) {
        nodes[intersection].control = control;
    }

    /** Scales discharge at an intersection, e.g. below 1 while a work zone is in place. */
    public void setCapacityFactor(int intersection, double factor) {
        nodes[intersection].capacityFactor = Math.max(0.05, factor);
    }

    /** Sets the number of through lanes on both state-route approaches to an intersection. */
    public void setMainLanes(int intersection, int lanes) {
        if (lanes < 1) {
            throw new IllegalArgumentException("lanes must be at least 1");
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

    public double capacityFactor(int intersection) {
        return nodes[intersection].capacityFactor;
    }

    public SignalTiming.Phase phase(int intersection) {
        return SignalTiming.phaseAt(nodes[intersection].plan, cfg, tick);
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
        double ratio = d.isArterial()
                ? SignalTiming.mainGreenRatio(node.plan, cfg) : SignalTiming.crossGreenRatio(node.plan, cfg);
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

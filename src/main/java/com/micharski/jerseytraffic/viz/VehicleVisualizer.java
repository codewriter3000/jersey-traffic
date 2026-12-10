package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Indication;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.Link;
import com.micharski.jerseytraffic.sim.Movement;
import com.micharski.jerseytraffic.sim.Scene;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.sim.Turn;
import com.micharski.jerseytraffic.viz.MapGeometry.ExitSide;
import com.micharski.jerseytraffic.viz.MapGeometry.Pose;
import com.micharski.jerseytraffic.viz.MapGeometry.Ramp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleFunction;

/**
 * Turns the flow model's volumes into vehicle symbols to draw. The simulation has no cars;
 * this class invents just enough of them to show what the numbers are doing, and never feeds
 * anything back. Plain Java, deterministic, safe to run without a display.
 *
 * <p>Every symbol is one vehicle, drawn to scale, and keeps its identity for its whole trip
 * across the map:
 * <ol>
 *   <li>it appears at the edge of the map when that many vehicles have entered there in the model,
 *       and is given a movement (through, right, left, or jughandle) in the model's proportions
 *       for that approach, so it knows where it is going before it gets there;</li>
 *   <li>it drives like a car: it accelerates and brakes at fixed rates, reacts to the car ahead a
 *       second late and keeps a time gap behind it (so a queue moves off at a green one car after
 *       another, as a start-up wave, and runs at saturation headway), brakes to turning speed
 *       before a turn, and stops with its front bumper at the stop bar for a red light unless it
 *       is too close to stop. The model's discharge count keeps the picture in step: cars may run
 *       a few vehicles ahead of it, never further;</li>
 *   <li>left-turners at a signal pull into the middle of the intersection and wait there until
 *       oncoming traffic clears, as drivers do. Cars wait for crossing traffic to clear the box
 *       before entering, and do not enter when the road beyond is full;</li>
 *   <li>at a roundabout, cars yield to circulating traffic and drive round the island
 *       counter-clockwise;</li>
 *   <li>state-route left-turners at a signal leave by the jughandle, come to a full stop at its
 *       STOP sign, turn left into the cross street when both directions are clear, and cross
 *       from there;</li>
 *   <li>on a route the player can rebuild, each movement obeys its own signal head: left-turners
 *       move into their bay as it opens and go on the arrow, or give way on the green; right-turners
 *       use a right-turn bay, or leave by a slip lane before the stop line and give way where it
 *       joins the other road;</li>
 *   <li>it is removed only when it drives off the edge of the map.</li>
 * </ol>
 * So a symbol never vanishes in a queue, on a road, or inside an intersection.
 */
public final class VehicleVisualizer {

    /** Flow-model vehicles represented by one symbol. */
    public static final double VEHICLES_PER_SYMBOL = 1.0;

    // Driving, in world units and ticks (one tick is one second of traffic).
    private static final double W = MapGeometry.WORLD_PER_METER;
    /** Comfortable acceleration, 2 m/s². */
    static final double ACCEL = 2.0 * W;
    /** Comfortable braking, 3 m/s². */
    static final double BRAKE = 3.0 * W;
    /** Speed through a right turn, about 16 km/h. */
    static final double RIGHT_TURN_SPEED = 4.5 * W;
    /** Speed through a left turn, about 22 km/h. */
    static final double LEFT_TURN_SPEED = 6.0 * W;
    /** Speed while pulling up to the waiting point of a left turn. */
    static final double CREEP_SPEED = 3.0 * W;
    static final double RAMP_SPEED = 8.0 * W;
    /** Speed round a slip lane, about 25 km/h. */
    static final double SLIP_SPEED = 7.0 * W;
    /**
     * On a route the player can rebuild, a left-turner waiting in the intersection stops with
     * its nose this far short of the middle, 20 ft, so the one opposite can turn in front of it.
     */
    private static final double LEFT_WAIT_BACK = 20 * 0.3048 * W;
    /** Speed when merging from a jughandle into the cross street. */
    static final double MERGE_SPEED = 4.0 * W;
    static final double ROUNDABOUT_SPEED = 8.0 * W;
    /** Speed a car slows to at a roundabout's yield line while it looks for a gap. */
    static final double YIELD_SPEED = 3.0 * W;
    /** Time gap in oncoming traffic a left-turner accepts. */
    static final double GAP_SECONDS = 6.0;
    /** Time gap a jughandle car at its STOP sign needs in the traffic it turns into, and in the traffic it crosses. */
    private static final double JOIN_GAP_SECONDS = 4.0;
    private static final double CROSS_GAP_SECONDS = 5.0;
    /**
     * Time gap kept behind the car ahead on top of the one-second reaction time: with the
     * standstill gap this gives about 1.9 s per car at 30 mph, a saturation flow of about
     * 1,900 vehicles an hour per lane, a little above the model's 1,800, so the picture is
     * never the slower of the two.
     */
    static final double HEADWAY = 0.3;
    /** Bumper-to-bumper gap in a stopped queue, 5 ft. */
    static final double MIN_GAP = 1.5 * W;
    /** A stopped car's front bumper is this far behind the stop bar. */
    private static final double STOP_CLEAR = 0.3 * W;
    /** Cars may run this many vehicles per lane ahead of the model's discharge count. */
    private static final int DEBT_PER_LANE = 3;
    /** A lane change takes about three seconds at speed, and never less than 10 m of road. */
    private static final double LANE_CHANGE_SECONDS = 3.0;
    private static final double LANE_CHANGE_MIN = 10 * W;
    /** Progress through a lane change at which a car is clear of the lane it is leaving, a truck beside it included. */
    private static final double HALF_OUT = 0.7;
    /** A truck is longer and swings wider: it takes more of the change to clear the lane it is leaving. */
    private static final double TRUCK_HALF_OUT = 0.85;
    /** A left-turner waiting nose to nose with the one opposite stops this far short of the centre line, 12 ft. */
    private static final double NOSE_BACK = 12 * 0.3048 * W;
    /** A car waiting this long at the end of a jughandle is let in by the cross-street traffic. */
    private static final int MERGE_PRIORITY_TICKS = 6;

    /**
     * Furthest a symbol may glide between two ticks, 80 m: more than any car drives in a second,
     * even on a stretched skewed leg. A bigger move is a jump, drawn at once.
     */
    private static final double MAX_GLIDE = 80 * W;

    /** Which sprite a symbol uses. */
    public enum Kind {
        CAR_A, CAR_B, TRUCK,
        /** The two cars of a crash, once they have hit. */
        WRECK_A, WRECK_B,
        POLICE, TOW;

        /** A car that has been in a crash, or is on the back of the tow truck. */
        public boolean wreck() {
            return this == WRECK_A || this == WRECK_B;
        }

        public double length() {
            return switch (this) {
                case TRUCK -> MapGeometry.TRUCK_LENGTH;
                case TOW -> MapGeometry.TOW_LENGTH;
                default -> MapGeometry.CAR_LENGTH;
            };
        }

        public double width() {
            return switch (this) {
                case TRUCK -> MapGeometry.TRUCK_WIDTH;
                case TOW -> MapGeometry.TOW_WIDTH;
                default -> MapGeometry.CAR_WIDTH;
            };
        }
    }

    /** One vehicle symbol, ready to draw. {@code id} is stable for the symbol's whole trip. */
    public record Symbol(double x, double y, double headingDeg, Kind kind, long id, boolean queued) {
    }

    /** A queue that runs off the edge of the map: where to print how many vehicles are out of sight. */
    public record Overflow(double x, double y, double headingDeg, double hiddenVehicles) {
    }

    /** One vehicle symbol. Where it is depends on which list holds it. */
    private static final class Car {
        final long id;
        final Kind kind;
        /** Speed, world units per tick. */
        double v;
        /** On an approach: distance back from the stop line. On an exit leg: distance from its start. */
        double pos;
        int lane;
        /** Lane a lane change started from, and progress through it (1 when settled in {@link #lane}). */
        int laneFrom;
        double shift = 1;
        Movement plan = Movement.THROUGH;
        /** Has decided to cross the stop line; it no longer brakes for it. */
        boolean committed;
        /** Where a committed car is going, chosen when it commits. */
        Target target;
        /** Position and speed at the start of this tick: what the driver behind has had time to react to. */
        double prevPos;
        double prevV;
        /** Seconds spent stopped at a roundabout's yield line; impatience shortens the gap accepted. */
        int waitedAtLine;
        /** A police car at a crash scene: it pulls up to the stop line and stays there. */
        boolean parked;
        /** The tow truck on its way out: the car on its bed and the car hitched behind it. */
        Car[] towing;

        Car(long id, Kind kind) {
            this.id = id;
            this.kind = kind;
        }

        double length() {
            return towing != null ? SceneLayout.TRAIN_LENGTH : kind.length();
        }
    }

    /** Centre-to-centre distance a car keeps behind another when both are stopped. */
    private static double need(Car lead, Car c) {
        return (lead.length() + c.length()) / 2 + MIN_GAP;
    }

    /** Where a car crossing an intersection goes next: a lane of a road beyond, at a distance along it. */
    private record Target(Approach link, ExitTrack exit, int lane, Movement nextPlan, double offset) {
    }

    /** A car following a fixed path: through an intersection, round a roundabout, or along a jughandle. */
    private static final class PathMover {
        final Car car;
        final int node;
        final Direction from;
        int fromLane;
        final Ramp path;
        final double cap;
        /** Distance along the path where a left-turner waits for oncoming traffic, or NaN. */
        final double waitAt;
        /** Length of the opening stretch that the next car from the same lane follows it along. */
        final double shared;
        final Target target;
        final boolean ramp;
        /** On an approach, where the path starts as a distance back from the stop bar. */
        double start;
        double dist;
        int waited;
        /** A left-turner that has seen its gap and left the waiting point. */
        boolean turning;
        /**
         * A left-turner that waits short of the middle, nose to nose with the one opposite, and
         * turns in front of it: the two cannot turn at once.
         */
        boolean facing;
        /** A jughandle car that has come to a full stop at its STOP sign. */
        boolean stopped;
        /** On a slip lane rather than a jughandle or a path through the intersection. */
        boolean slip;
        /** A left-turner from a left-turn bay in the median: it faces the bay opposite head on. */
        boolean fromBay;
        /** The movement this path makes. */
        Movement turn = Movement.THROUGH;
        /** At a roundabout, the circulating lane (0 inside, 1 outside); -1 elsewhere. */
        int ring = -1;
        /**
         * On the inside lane of a roundabout, where the path starts across the outside lane to
         * its exit: it gives way there to cars going round in the outside lane. NaN otherwise.
         */
        double yieldAt = Double.NaN;
        /** At a roundabout: where the path leaves its circulating lane (distance and angle). */
        double leaveAt = Double.NaN;
        double leaveAngle = Double.NaN;
        /** At a roundabout: how far a car goes before its front crosses onto the circle. */
        double edgeAt;

        PathMover(Car car, int node, Direction from, int fromLane, Ramp path, double cap, double waitAt,
                  double shared, Target target, boolean ramp) {
            this.car = car;
            this.node = node;
            this.from = from;
            this.fromLane = fromLane;
            this.path = path;
            this.cap = cap;
            this.waitAt = waitAt;
            this.shared = shared;
            this.target = target;
            this.ramp = ramp;
        }

        double length() {
            return path.length();
        }

        boolean inBox() {
            return dist < path.length() - 2;
        }
    }

    private final class Approach {
        final Link link;
        final List<Car> cars = new ArrayList<>();
        /** Most recent car into the intersection from each lane, followed while it is still ahead. */
        final PathMover[] lastIn = new PathMover[8];
        final int[] planned = new int[Movement.values().length];
        double upstreamDone;
        double servedDone;
        /** Stop-line departures the model has made that no car has taken yet; negative while cars run ahead of it. */
        int credit;
        int assigned;
        int laneCursor;
        /** A jughandle car has waited long enough: cars in lane 0 stop short of the merge point. */
        boolean mergeHold;
        /** Slip-lane cars that have taken their gap and are joining this road: they count as in their lane. */
        final List<PathMover> mergingIn = new ArrayList<>();
        /** Through lanes, left bay and right bay when cars were last moved, to notice a rebuild. */
        int shape = -1;
        /** Where lanes merge beyond a rebuilt intersection: the lane the last car into the merge came from. */
        int zipLast = -1;

        Approach(Link link) {
            this.link = link;
            this.upstreamDone = link.cumulativeIn() - link.cumulativeSideIn();
            this.servedDone = link.cumulativeServed();
        }

        int node() {
            return link.intersection();
        }

        Direction dir() {
            return link.direction();
        }

        /** The layout of this approach on a route the player can rebuild; null elsewhere. */
        ApproachDesign design() {
            IntersectionDesign d = sim.design(node());
            return d == null ? null : d.approach(dir());
        }

        /** Through lanes, the whole length of the approach. */
        int through() {
            return Math.max(1, Math.min(lastIn.length - 1, link.lanes()));
        }

        /** Lanes cars can use, turn lanes by the stop line included. */
        int lanes() {
            return through() + (pocket() ? 1 : 0) + (rightBay() ? 1 : 0);
        }

        /**
         * Left-turners have their own lane (lane 0) by the stop line: on a cross street at a
         * signal, and on a state-route approach that has been given a left-turn bay.
         */
        boolean pocket() {
            if (!signal(node())) {
                return false;
            }
            if (!dir().isArterial()) {
                return true;
            }
            ApproachDesign a = design();
            return a != null && a.leftBay();
        }

        /** A state-route approach with a right-turn bay: the outermost lane, by the stop line only. */
        boolean rightBay() {
            if (!dir().isArterial() || !signal(node())) {
                return false;
            }
            ApproachDesign a = design();
            return a != null && a.rightBay();
        }

        /** Right-turners leave by a slip lane before the stop line. */
        boolean slip() {
            ApproachDesign a = design();
            return a != null && a.slip() && signal(node());
        }

        /** Length of the left-turn lane's storage, back from the stop line. */
        double pocketLength() {
            ApproachDesign a = design();
            return dir().isArterial() && a != null ? a.leftBayM() * W : MapGeometry.POCKET;
        }

        /** How far back from the stop line a left-turner can start moving into the left-turn lane. */
        double pocketEntry() {
            ApproachDesign a = design();
            return dir().isArterial() && a != null ? a.leftBayM() * W + MapGeometry.BAY_TAPER : MapGeometry.POCKET;
        }

        double rightBayLength() {
            ApproachDesign a = design();
            return a == null ? 0 : a.rightBayM() * W;
        }

        double rightBayEntry() {
            return rightBayLength() + MapGeometry.BAY_TAPER;
        }

        /**
         * The drawing's lane for one of this approach's lanes: cross streets always draw the
         * left-turn lane as lane 0; a state route's left-turn bay is lane -1, in the median.
         */
        int geoLane(int lane) {
            if (dir().isArterial()) {
                return pocket() ? lane - 1 : lane;
            }
            return pocket() ? lane : lane + 1;
        }

        /** The inside lane for through traffic. */
        int insideLane() {
            return pocket() ? 1 : 0;
        }

        /** The kerb lane for through traffic: the outermost lane that runs the whole approach. */
        int kerbLane() {
            return lanes() - 1 - (rightBay() ? 1 : 0);
        }

        /** The lane a slip lane leaves from: the right-turn bay where it reaches back far enough, else the kerb lane. */
        int slipLane() {
            return rightBay() && rightBayLength() > MapGeometry.SLIP_DIVERGE + 10 * W ? lanes() - 1 : kerbLane();
        }

        /**
         * A rebuild can add or remove lanes under the cars on a state-route approach: each car
         * keeps its through lane, counted from the inside, and a car in a bay that has gone
         * moves to the lane beside it.
         */
        void syncLayout() {
            int now = through() * 4 + (pocket() ? 2 : 0) + (rightBay() ? 1 : 0);
            if (now == shape) {
                return;
            }
            int was = shape;
            shape = now;
            if (was < 0 || !dir().isArterial() || design() == null) {
                return;
            }
            boolean hadPocket = (was & 2) != 0;
            int hadThrough = was / 4;
            for (Car c : cars) {
                c.lane = remap(c.lane, hadPocket, hadThrough);
                c.laneFrom = remap(c.laneFrom, hadPocket, hadThrough);
            }
            PathMover[] old = Arrays.copyOf(lastIn, lastIn.length);
            Arrays.fill(lastIn, null);
            for (int lane = 0; lane < old.length; lane++) {
                if (old[lane] != null) {
                    int to = remap(lane, hadPocket, hadThrough);
                    old[lane].fromLane = to;
                    lastIn[to] = old[lane];
                }
            }
        }

        private int remap(int lane, boolean hadPocket, int hadThrough) {
            int index = lane - (hadPocket ? 1 : 0);
            if (index < 0) {
                return pocket() ? 0 : insideLane();
            }
            if (index >= hadThrough) {
                return rightBay() ? lanes() - 1 : kerbLane();
            }
            return insideLane() + Math.min(index, through() - 1);
        }

        /** Fed from the edge of the map rather than from an intersection upstream. */
        boolean fedFromEdge() {
            return link.kind() != Link.Kind.ARTERIAL_INTERNAL;
        }

        double drawn() {
            return geometry.drawnLength(node(), dir());
        }

        /** Free-flow speed, world units per tick, so a car takes the model's travel time. */
        double freeSpeed() {
            return drawn() / link.travelTicks();
        }

        boolean hasRamp() {
            return dir().isArterial() && sim.hasJughandles(node());
        }

        /** Where a car stops, as the position of its centre: front bumper just behind the stop bar. */
        double stopFor(Car c) {
            return stopPos(c.lane) + c.length() / 2 + STOP_CLEAR;
        }

        /** The stop bar: the stop line, or the yield line at the edge of the circle at a roundabout. */
        double stopPos(int lane) {
            if (signal(node())) {
                return 0;
            }
            int ml = mainLanes(node());
            Pose p = geometry.atDistance(node(), dir(), geoLane(lane), ml, 0);
            return MapGeometry.distanceToLeaveCircle(p, -1, geometry.nodeX(node()), 0,
                    geometry.roundaboutRadius(ml) + 2);
        }

        /** Picks the next arriving car's movement so the totals follow the model's shares exactly. */
        Movement assignPlan() {
            Movement best = Movement.THROUGH;
            double bestDeficit = -Double.MAX_VALUE;
            for (Movement m : Movement.values()) {
                double share = sim.movementShare(node(), dir(), m);
                if (share <= 0) {
                    continue;
                }
                double deficit = (assigned + 1) * share - planned[m.ordinal()];
                if (deficit > bestDeficit + 1e-9) {
                    bestDeficit = deficit;
                    best = m;
                }
            }
            assigned++;
            planned[best.ordinal()]++;
            return best;
        }

        /**
         * Lane a car arriving at the edge of the map takes: the kerb lane to turn right or use the
         * jughandle, the inside lane to turn left (it moves into the left-turn lane when that opens).
         */
        int laneFor(Movement plan) {
            int inside = insideLane();
            int kerb = kerbLane();
            return switch (plan) {
                case RIGHT, JUGHANDLE -> kerb;
                case LEFT -> inside;
                case THROUGH -> inside + laneCursor++ % (kerb - inside + 1);
            };
        }

        double lastPos(int lane) {
            Car last = last(lane);
            return last == null ? -Double.MAX_VALUE : last.pos;
        }

        /** The car furthest upstream in a lane, counting a car still half in it while changing lanes. */
        Car last(int lane) {
            Car last = null;
            for (Car c : cars) {
                boolean inLane = c.lane == lane || c.shift < halfOut(c) && c.laneFrom == lane;
                if (inLane && (last == null || c.pos > last.pos)) {
                    last = c;
                }
            }
            return last;
        }
    }

    private final class ExitTrack {
        final ExitSide side;
        final int node;
        final List<Car> cars = new ArrayList<>();
        /** Slip-lane cars that have taken their gap and are joining this leg. */
        final List<PathMover> mergingIn = new ArrayList<>();
        int laneCursor;

        ExitTrack(ExitSide side, int node) {
            this.side = side;
            this.node = node;
        }

        int lanes() {
            if (side == ExitSide.EAST || side == ExitSide.WEST) {
                return sim.approach(node, side == ExitSide.EAST ? Direction.EB : Direction.WB).lanes();
            }
            return Math.max(1, sim.spec().intersections().get(node).crossLanes());
        }

        double length() {
            return geometry.exitLength(side);
        }

        Car last(int lane) {
            Car last = null;
            for (Car c : cars) {
                if (c.lane == lane && (last == null || c.pos < last.pos)) {
                    last = c;
                }
            }
            return last;
        }
    }

    private final FlowSimulation sim;
    private final MapGeometry geometry;
    private final List<Approach> approaches = new ArrayList<>();
    private final Map<Integer, Approach> byLink = new HashMap<>();
    /** Jughandle movers keyed by node * 2 + (0 for the eastbound ramp, 1 for westbound), front first. */
    private final Map<Integer, List<PathMover>> ramps = new HashMap<>();
    /** Slip-lane movers keyed by node * 4 + the approach's direction, front first. */
    private final Map<Integer, List<PathMover>> slips = new HashMap<>();
    /** Cars in intersections, oldest first. */
    private final List<PathMover> crossing = new ArrayList<>();
    private final List<ExitTrack> exits = new ArrayList<>();
    /** Per intersection, the road beyond each side: an approach of the next intersection or an exit leg. */
    private final Approach[][] beyondLink;
    private final ExitTrack[][] beyondExit;
    private final List<Symbol> symbols = new ArrayList<>();
    /** The symbols as they stood one tick earlier, ordered by id, for drawing between ticks. */
    private List<Symbol> previous = new ArrayList<>();
    private final List<Overflow> overflows = new ArrayList<>();
    /** Room one vehicle of any kind takes in a lane, for reserving space beyond an intersection. */
    private final double spacing;
    /** Fastest speed seen entering each movement at a signal, for tests. */
    final double[] fastestEntry = new double[Movement.values().length];
    /** Cars that crossed a stop line at a signal, and cars that stopped again on a green before reaching it, for tests. */
    int signalDepartures;
    int stopsOnGreen;
    private long nextId = 1;
    private long lastTick;
    /** The crash scene the model has scheduled, once there is one. */
    private Incident incident;

    public VehicleVisualizer(FlowSimulation sim, MapGeometry geometry) {
        this.sim = sim;
        this.geometry = geometry;
        this.spacing = MapGeometry.TRUCK_LENGTH + MIN_GAP;
        int n = sim.size();
        for (Link l : sim.links()) {
            Approach t = new Approach(l);
            approaches.add(t);
            byLink.put(l.id(), t);
            seed(t);
        }
        ExitTrack east = new ExitTrack(ExitSide.EAST, n - 1);
        ExitTrack west = new ExitTrack(ExitSide.WEST, 0);
        exits.add(east);
        exits.add(west);
        beyondLink = new Approach[n][ExitSide.values().length];
        beyondExit = new ExitTrack[n][ExitSide.values().length];
        for (int i = 0; i < n; i++) {
            ExitTrack north = new ExitTrack(ExitSide.NORTH, i);
            ExitTrack south = new ExitTrack(ExitSide.SOUTH, i);
            exits.add(north);
            exits.add(south);
            beyondExit[i][ExitSide.NORTH.ordinal()] = north;
            beyondExit[i][ExitSide.SOUTH.ordinal()] = south;
            if (i < n - 1) {
                beyondLink[i][ExitSide.EAST.ordinal()] = approach(i + 1, Direction.EB);
            } else {
                beyondExit[i][ExitSide.EAST.ordinal()] = east;
            }
            if (i > 0) {
                beyondLink[i][ExitSide.WEST.ordinal()] = approach(i - 1, Direction.WB);
            } else {
                beyondExit[i][ExitSide.WEST.ordinal()] = west;
            }
            ramps.put(i * 2, new ArrayList<>());
            ramps.put(i * 2 + 1, new ArrayList<>());
            for (Direction d : Direction.values()) {
                slips.put(slipKey(i, d), new ArrayList<>());
            }
        }
        lastTick = sim.now();
        rebuild();
        previous = new ArrayList<>(symbols);
    }

    private Approach approach(int node, Direction d) {
        return byLink.get(sim.approach(node, d).id());
    }

    private boolean signal(int node) {
        return sim.control(node) == FlowSimulation.Control.SIGNAL;
    }

    /** True on a route the player can rebuild, where each movement has its own signal. */
    private boolean designed(int node) {
        return sim.design(node) != null;
    }

    /** Progress through a lane change at which this car is clear of the lane it is leaving. */
    private static double halfOut(Car c) {
        return c.kind == Kind.TRUCK ? TRUCK_HALF_OUT : HALF_OUT;
    }

    private static Turn turnOf(Movement plan) {
        return switch (plan) {
            case LEFT -> Turn.LEFT;
            case RIGHT -> Turn.RIGHT;
            default -> Turn.THROUGH;
        };
    }

    /** The through traffic of an approach has a green light. */
    private boolean green(int node, Direction d) {
        if (designed(node)) {
            return sim.indication(node, d, Turn.THROUGH).green();
        }
        SignalTiming.Phase phase = sim.phase(node);
        return (d.isArterial() ? SignalTiming.mainAspect(phase) : SignalTiming.crossAspect(phase))
                == SignalTiming.Aspect.GREEN;
    }

    /** The through traffic of an approach is moving on its signal: green, or the yellow after it. */
    private boolean discharging(int node, Direction d) {
        if (designed(node)) {
            return sim.indication(node, d, Turn.THROUGH) != Indication.RED;
        }
        SignalTiming.Phase phase = sim.phase(node);
        return d.isArterial() ? phase.mainDischarges() : phase.crossDischarges();
    }

    /** Lanes per direction the intersection box is laid out for. */
    private int mainLanes(int node) {
        return MapGeometry.boxLanes(sim, node);
    }

    private Car newCar() {
        Car c = new Car(nextId, kind(nextId));
        nextId++;
        return c;
    }

    /** Starts mid-run: places symbols for the vehicles already queued and travelling on each approach. */
    private void seed(Approach t) {
        Link l = t.link;
        int queued = (int) Math.round(l.queue() / VEHICLES_PER_SYMBOL);
        int lanes = t.lanes();
        double back = 0;
        for (int k = 0; k < queued; k++) {
            Car c = newCar();
            c.plan = stopLinePlan(t, t.assignPlan());
            c.lane = c.plan == Movement.LEFT && t.pocket() ? 0
                    : t.insideLane() + k % (t.kerbLane() - t.insideLane() + 1);
            Car last = t.last(c.lane);
            c.pos = last == null ? t.stopFor(c) : last.pos + need(last, c);
            if (c.lane == 0 && t.pocket() && c.pos > t.pocketLength()) {
                c.lane = 1;                          // left-turn lane full: wait in the through lane
                last = t.last(c.lane);
                c.pos = last == null ? t.stopFor(c) : last.pos + need(last, c);
            }
            back = Math.max(back, c.pos);
            t.cars.add(c);
        }
        t.shape = t.through() * 4 + (t.pocket() ? 2 : 0) + (t.rightBay() ? 1 : 0);
        int moving = (int) Math.round(l.inTransit() / VEHICLES_PER_SYMBOL);
        back += spacing * 2;
        double room = t.drawn() - back;
        for (int k = 0; k < moving && room > 0; k++) {
            Car c = newCar();
            c.plan = t.assignPlan();
            c.lane = t.laneFor(c.plan);
            c.pos = back + room * (k + 0.5) / moving;
            c.v = t.freeSpeed();
            t.cars.add(c);
        }
    }

    /** A car already past the jughandle turn-off goes through instead. */
    private static Movement stopLinePlan(Approach t, Movement plan) {
        return plan == Movement.JUGHANDLE ? Movement.THROUGH : plan;
    }

    /** Advances every symbol to the simulation's current tick. Call after each simulation tick. */
    public void update() {
        previous = new ArrayList<>(symbols);
        long now = sim.now();
        int dt = (int) Math.max(0, now - lastTick);
        lastTick = now;
        if (dt > 0) {
            for (Approach t : approaches) {
                credit(t);
            }
            if (incident == null && sim.scene() != null) {
                incident = new Incident(sim.scene().intersection());
            }
            for (int step = 0; step < dt; step++) {
                if (incident != null) {
                    incident.step(now - dt + step + 1);
                }
                updateMergeHolds();
                for (Approach t : approaches) {
                    move(t);
                }
                moveRamps();
                moveSlips();
                moveCrossing();
                moveExits();
            }
        }
        rebuild();
    }

    /** Turns new model counts into new cars at the map edge and into permits to cross the stop line. */
    private void credit(Approach t) {
        Link l = t.link;
        double upstream = l.cumulativeIn() - l.cumulativeSideIn();
        while (upstream - t.upstreamDone >= VEHICLES_PER_SYMBOL) {
            t.upstreamDone += VEHICLES_PER_SYMBOL;
            if (!t.fedFromEdge()) {
                continue;       // segments between signals are filled by traffic crossing the intersection
            }
            Car c = newCar();
            c.plan = t.assignPlan();
            c.lane = t.laneFor(c.plan);
            Car last = t.last(c.lane);
            c.v = last == null ? t.freeSpeed() : Math.min(t.freeSpeed(), last.v);
            c.pos = last == null ? t.drawn() : Math.max(t.drawn(), last.pos + need(last, c) + c.v * (1 + HEADWAY));
            c.prevPos = c.pos;
            c.prevV = c.v;
            t.cars.add(c);
        }
        while (l.cumulativeServed() - t.servedDone >= VEHICLES_PER_SYMBOL) {
            t.servedDone += VEHICLES_PER_SYMBOL;
            t.credit++;
        }
        // Never bank more permits than there are cars to use them, on a road fed from the edge of
        // the map, where cars arrive in step with the model. A road fed by an intersection keeps
        // them: its cars may still be on their way through a slower picture upstream.
        if (t.fedFromEdge()) {
            int waiting = 0;
            for (Car c : t.cars) {
                if (!c.committed && c.plan != Movement.JUGHANDLE) {
                    waiting++;
                }
            }
            t.credit = Math.min(t.credit, waiting);
        }
    }

    // ------------------------------------------------------------------ kinematics

    /**
     * Highest speed for this tick that still lets the car slow to {@code endSpeed} within
     * {@code distance}, braking at {@link #BRAKE}.
     */
    private static double safeSpeed(double distance, double endSpeed) {
        if (distance <= 0) {
            return 0;
        }
        return -BRAKE + Math.sqrt(BRAKE * BRAKE + endSpeed * endSpeed + 2 * BRAKE * distance);
    }

    /**
     * Highest speed for this tick that keeps {@code headway} seconds behind a car {@code gap}
     * ahead (beyond the standstill distance) and still lets this car stop behind it if it
     * brakes from {@code leadSpeed}. With the car ahead's position from a tick ago, this is
     * Gipps' car-following rule with a one-second reaction time.
     */
    private static double followSpeed(double gap, double leadSpeed, double headway) {
        if (gap <= 0) {
            return 0;
        }
        double k = BRAKE * (1 + headway);
        return -k + Math.sqrt(k * k + leadSpeed * leadSpeed + 2 * BRAKE * gap);
    }

    private static double brakingDistance(double v) {
        return v * v / (2 * BRAKE);
    }

    // ------------------------------------------------------------------ approaches

    /** One tick on an approach: drive, follow, brake for the light or a turn, turn off, or cross. */
    private void move(Approach t) {
        int node = t.node();
        Direction d = t.dir();
        t.syncLayout();
        int lanes = t.lanes();
        boolean ramped = t.hasRamp();
        boolean slip = t.slip();
        int slipLane = slip ? t.slipLane() : -1;
        boolean bays = d.isArterial() && designed(node);
        // Cars queueing past a jughandle junction keep it clear for the car waiting at the STOP sign.
        double holdPos = MapGeometry.RAMP_JOIN + MapGeometry.RAMP_WIDTH / 2 + MapGeometry.CORNER_RADIUS
                + MapGeometry.TRUCK_LENGTH / 2;
        Car[] ahead = new Car[lanes];
        t.cars.sort(Comparator.comparingDouble(c -> c.pos));
        List<PathMover> turningIn = d.isArterial() || !signal(node) ? List.of() : turningIn(node, d);
        if (!t.mergingIn.isEmpty()) {
            turningIn = new ArrayList<>(turningIn);
            turningIn.addAll(t.mergingIn);
        }
        for (Iterator<Car> it = t.cars.iterator(); it.hasNext(); ) {
            Car c = it.next();
            c.lane = Math.min(c.lane, lanes - 1);
            c.prevPos = c.pos;
            c.prevV = c.v;
            // Measures can change an intersection under a car: keep its plan possible.
            if (c.plan == Movement.JUGHANDLE && (!ramped || c.pos < MapGeometry.RAMP_DIVERGE - 1)) {
                c.plan = ramped ? Movement.THROUGH : Movement.LEFT;
                c.target = null;
            } else if (c.plan == Movement.LEFT && ramped) {
                c.plan = c.pos > MapGeometry.RAMP_DIVERGE ? Movement.JUGHANDLE : Movement.THROUGH;
                c.target = null;
            } else if (c.plan == Movement.RIGHT && slip && c.pos < MapGeometry.SLIP_DIVERGE - 1) {
                c.plan = Movement.THROUGH;           // past the slip lane's nose: straight on
                c.target = null;
            }
            if (incident != null) {
                incident.replan(t, c);
            }
            changeLaneIfNeeded(t, c, ahead);
            Car lead = ahead[c.lane];
            double limit = Math.min(c.v + ACCEL, t.freeSpeed());
            double floor = -Double.MAX_VALUE;
            double stop = t.stopFor(c);
            // Part way through a lane change, a car is still behind the car ahead in the lane it is leaving.
            Car oldLead = c.shift < halfOut(c) && c.laneFrom != c.lane ? ahead[Math.min(c.laneFrom, lanes - 1)] : null;
            if (oldLead != null && oldLead != lead) {
                double gap = need(oldLead, c);
                limit = Math.min(limit, followSpeed(c.pos - oldLead.prevPos - gap, oldLead.prevV, HEADWAY));
                floor = Math.max(floor, oldLead.pos + gap);
            }
            // The jughandle's first stretch runs along the kerb lane: keep behind a car turning off there.
            if (ramped && (c.lane == lanes - 1 || c.laneFrom == lanes - 1 && c.shift < halfOut(c))) {
                PathMover rm = rampTail(node, d);
                if (rm != null && MapGeometry.RAMP_DIVERGE - rm.dist < c.pos) {
                    double gap = need(rm.car, c);
                    double at = MapGeometry.RAMP_DIVERGE - rm.dist;
                    limit = Math.min(limit, followSpeed(c.pos - at - gap, rm.car.v, 1 + HEADWAY));
                    floor = Math.max(floor, at + gap);
                }
            }
            // The slip lane's first stretch runs along the kerb lane too.
            if (slip && (c.lane == slipLane || c.laneFrom == slipLane && c.shift < halfOut(c))) {
                PathMover sm = slipTail(node, d);
                if (sm != null && MapGeometry.SLIP_DIVERGE - sm.dist < c.pos) {
                    double gap = need(sm.car, c);
                    double at = MapGeometry.SLIP_DIVERGE - sm.dist;
                    limit = Math.min(limit, followSpeed(c.pos - at - gap, sm.car.v, 1 + HEADWAY));
                    floor = Math.max(floor, at + gap);
                }
            }
            // A turner slows as it nears its bay, so it has the road to move over into it.
            if (bays && !c.committed) {
                double entry = c.plan == Movement.LEFT && t.pocket() && c.lane != 0 ? t.pocketEntry()
                        : c.plan == Movement.RIGHT && !slip && t.rightBay() && c.lane != lanes - 1 ? t.rightBayEntry()
                        : -1;
                if (entry > 0 && c.pos > entry) {
                    double ready = Math.max(4 * W, (entry - stop - 2) / (0.8 * LANE_CHANGE_SECONDS));
                    limit = Math.min(limit, safeSpeed(c.pos - entry, ready));
                }
            }
            // A jughandle car turning in from its STOP sign, or a car joining from a slip lane,
            // counts as already in the lane, where it will land.
            for (PathMover m : turningIn) {
                double at = m.slip ? t.drawn() - MapGeometry.SLIP_MERGE + (m.length() - m.dist) : virtualPos(m);
                if (m.target.lane == c.lane && at < c.pos) {
                    double gap = need(m.car, c);
                    limit = Math.min(limit, followSpeed(c.pos - at - gap, m.car.v, HEADWAY));
                    floor = Math.max(floor, at + gap);
                }
            }
            if (lead != null) {
                // React to where the car ahead was a second ago; never closer than standstill distance.
                double gap = need(lead, c);
                limit = Math.min(limit, followSpeed(c.pos - lead.prevPos - gap, lead.prevV, HEADWAY));
                floor = Math.max(floor, lead.pos + gap);
            } else {
                PathMover m = t.lastIn[c.lane];
                if (m != null && crossing.contains(m) && m.dist < m.shared) {
                    double leadPos = m.start - m.dist;
                    double gap = need(m.car, c);
                    limit = Math.min(limit, followSpeed(c.pos - leadPos - gap, m.car.v, 1 + HEADWAY));
                    floor = Math.max(floor, leadPos + gap);
                }
            }
            boolean rampOpen = false;
            boolean slipping = c.plan == Movement.RIGHT && slip;
            if (c.plan == Movement.JUGHANDLE || slipping) {
                double diverge = slipping ? MapGeometry.SLIP_DIVERGE : MapGeometry.RAMP_DIVERGE;
                rampOpen = slipping ? slipHasRoom(t, c) : rampHasRoom(node, d, c);
                double toDiverge = c.pos - diverge;
                if (toDiverge >= 0) {
                    limit = Math.min(limit, safeSpeed(toDiverge, rampOpen ? slipping ? SLIP_SPEED : RAMP_SPEED : 0));
                    if (!rampOpen) {
                        floor = Math.max(floor, diverge);
                    }
                }
            } else {
                double toLine = c.pos - stop;
                // At a signal a driver decides while there is still room to stop; at a roundabout,
                // slows to yield speed and judges the gap at the line.
                boolean roundabout = !signal(node);
                double zone = roundabout ? c.v + ACCEL + 2 : brakingDistance(c.v + ACCEL) + c.v + ACCEL + 4;
                if (!c.committed && !c.parked && (lead == null || lead.committed) && toLine <= zone) {
                    decide(t, c, toLine);
                }
                if (roundabout && !c.committed && c.v < 0.5 && toLine < 2) {
                    c.waitedAtLine++;
                }
                if (!c.committed) {
                    limit = Math.min(limit, safeSpeed(toLine, roundabout && toLine > zone ? YIELD_SPEED : 0));
                    floor = Math.max(floor, Math.min(c.pos, stop));
                } else {
                    limit = Math.min(limit, safeSpeed(toLine, entrySpeed(t, c)));
                }
            }
            int inside = t.insideLane();
            if (t.mergeHold && (c.lane == inside || c.laneFrom == inside && c.shift < 1) && c.pos > holdPos) {
                limit = Math.min(limit, safeSpeed(c.pos - holdPos, 0));
                floor = Math.max(floor, holdPos);
            }
            double v = Math.max(0, limit);
            double next = Math.max(c.pos - v, Math.min(c.pos, floor));
            c.v = c.pos - next;
            c.pos = next;
            if (c.prevV > 1 && c.v < 0.05 && c.plan != Movement.JUGHANDLE && signal(node) && green(node, d)) {
                stopsOnGreen++;
            }
            if (c.shift < 1) {
                c.shift = Math.min(1, c.shift + Math.max(c.v, 0.75) / laneChangeRoom(c.v));
            }
            if (c.plan == Movement.JUGHANDLE && rampOpen && c.pos <= MapGeometry.RAMP_DIVERGE
                    && c.lane == lanes - 1 && c.shift >= 1) {
                it.remove();
                enterRamp(t, c);
                continue;
            }
            if (slipping && rampOpen && c.pos <= MapGeometry.SLIP_DIVERGE && c.lane == slipLane && c.shift >= 1) {
                it.remove();
                enterSlip(t, c);
                continue;
            }
            if (c.plan != Movement.JUGHANDLE && !slipping && c.committed && c.pos <= stop) {
                it.remove();
                enterIntersection(t, c, stop);
                continue;
            }
            ahead[c.lane] = c;
            if (c.shift < halfOut(c)) {
                ahead[Math.min(c.laneFrom, lanes - 1)] = c;   // still half in the old lane: followers there keep behind it
            }
        }
    }

    /**
     * Lane a car needs for its movement: the kerb lane to turn right or take the jughandle, the
     * inside lane to turn left, or the left-turn lane once it opens. Through traffic stays out of it.
     */
    private int neededLane(Approach t, Car c) {
        boolean pocket = t.pocket();
        // Past a crash scene left turns are off: a car already in the left-turn lane goes straight on from it.
        boolean stay = pocket && c.lane == 0 && incident != null && incident.obstructs(t.node());
        int kerb = t.kerbLane();
        return switch (c.plan) {
            case JUGHANDLE -> t.lanes() - 1;
            case RIGHT -> {
                int bay = t.lanes() - 1;
                if (bay == kerb) {
                    yield kerb;                      // no right-turn bay
                }
                if (t.slip() && t.slipLane() != bay) {
                    yield kerb;                      // the slip lane leaves before the bay opens
                }
                yield c.pos > t.rightBayEntry() + 2 && c.lane != bay ? kerb : bay;
            }
            case LEFT -> pocket && c.pos > t.pocketEntry() + 2 && c.lane != 0 ? 1 : 0;
            case THROUGH -> Math.min(kerb, pocket && !stay ? Math.max(1, c.lane) : c.lane);
        };
    }

    /** Road a lane change at this speed takes. */
    private static double laneChangeRoom(double v) {
        return Math.max(LANE_CHANGE_MIN, v * LANE_CHANGE_SECONDS);
    }

    /**
     * Moves a car one lane towards the lane its movement needs when there is a gap. A car that
     * runs out of road before it gets there carries on straight instead.
     */
    private void changeLaneIfNeeded(Approach t, Car c, Car[] ahead) {
        int lanes = t.lanes();
        if (c.lane >= lanes) {
            c.lane = lanes - 1;
        }
        int want = neededLane(t, c);
        if (want == c.lane && c.plan == Movement.THROUGH && c.lane == t.insideLane() && c.v < 1
                && stuckBehindLeftTurner(t, c)) {
            want = t.insideLane() + 1;               // pull out and go round on the right
        }
        if (want == c.lane) {
            return;
        }
        double decisionPoint = c.plan == Movement.JUGHANDLE ? MapGeometry.RAMP_DIVERGE
                : c.plan == Movement.RIGHT && t.slip() ? MapGeometry.SLIP_DIVERGE : t.stopFor(c);
        double roadLeft = c.pos - decisionPoint;
        double room = laneChangeRoom(c.v) * 0.8;
        if (roadLeft < room || c.committed) {
            if (roadLeft < room) {
                c.plan = Movement.THROUGH;          // missed the turn: go straight on
                c.target = null;
            }
            return;
        }
        if (c.shift < 1) {
            return;
        }
        int to = c.lane + (want > c.lane ? 1 : -1);
        if (to == lanes - 1 && t.hasRamp()) {
            PathMover rm = rampTail(t.node(), t.dir());
            if (rm != null && Math.abs(c.pos - (MapGeometry.RAMP_DIVERGE - rm.dist)) < need(rm.car, c) * 1.1 + c.v * 2) {
                return;
            }
        }
        if (t.slip() && to == t.slipLane()) {
            PathMover sm = slipTail(t.node(), t.dir());
            if (sm != null && Math.abs(c.pos - (MapGeometry.SLIP_DIVERGE - sm.dist)) < need(sm.car, c) * 1.1 + c.v * 2) {
                return;
            }
        }
        for (Car o : t.cars) {
            if (o == c || o.lane != to && !(o.shift < 1 && o.laneFrom == to)) {
                continue;
            }
            double ahead2 = c.pos - o.pos;           // positive when o is in front
            double gap = need(o, c) * 1.1;
            boolean clear = ahead2 >= 0
                    ? ahead2 > gap + Math.max(0, c.v - o.v) * 2 + c.v * HEADWAY
                    : -ahead2 > gap + Math.max(0, o.v - c.v) * 2 + o.v * HEADWAY;
            if (!clear) {
                return;                              // no gap
            }
        }
        // A car joining from a slip lane counts as already in the lane it is joining.
        for (PathMover m : t.mergingIn) {
            if (m.target.lane != to) {
                continue;
            }
            double ahead2 = c.pos - (t.drawn() - MapGeometry.SLIP_MERGE + (m.length() - m.dist));
            double gap = need(m.car, c) * 1.1;
            boolean clear = ahead2 >= 0
                    ? ahead2 > gap + Math.max(0, c.v - m.car.v) * 2 + c.v * HEADWAY
                    : -ahead2 > gap + Math.max(0, m.car.v - c.v) * 2 + m.car.v * HEADWAY;
            if (!clear) {
                return;
            }
        }
        c.laneFrom = c.lane;
        c.lane = to;
        c.shift = 0;
    }

    /**
     * On a state route without jughandles the inside lane is shared with left-turners: true if
     * this car is queued on a green behind one that is waiting for a gap in oncoming traffic.
     */
    private boolean stuckBehindLeftTurner(Approach t, Car c) {
        int inside = t.insideLane();
        if (!t.dir().isArterial() || t.hasRamp() || t.kerbLane() <= inside || !signal(t.node())
                || !green(t.node(), t.dir())) {
            return false;
        }
        PathMover m = t.lastIn[inside];
        if (m != null && !Double.isNaN(m.waitAt) && !m.turning && crossing.contains(m)) {
            return true;
        }
        for (Car o : t.cars) {
            if (o != c && o.lane == inside && o.plan == Movement.LEFT && o.pos < c.pos && o.v < 1) {
                return true;
            }
        }
        return false;
    }

    /** Speed a committed car should be down to at the stop line, for the movement it is about to make. */
    private double entrySpeed(Approach t, Car c) {
        if (!signal(t.node())) {
            return ROUNDABOUT_SPEED;
        }
        return switch (c.plan) {
            case RIGHT -> RIGHT_TURN_SPEED;
            case LEFT -> CREEP_SPEED;
            default -> t.freeSpeed();
        };
    }

    /**
     * The front car decides whether to cross the stop line. It goes if the light lets it (or it
     * is too close to stop on yellow), the model is not too far behind, the road beyond has
     * room, and nothing is in its way in the intersection.
     */
    private void decide(Approach t, Car c, double toLine) {
        int node = t.node();
        Direction d = t.dir();
        boolean signal = signal(node);
        boolean designed = signal && designed(node);
        if (designed) {
            // Each movement has its own head: a left-turner may face a red arrow beside a green ball.
            Indication head = sim.indication(node, d, turnOf(c.plan));
            if (!(head.green() || head == Indication.YELLOW && brakingDistance(c.v) > toLine + 2)) {
                return;
            }
        } else if (signal) {
            SignalTiming.Phase phase = sim.phase(node);
            SignalTiming.Aspect aspect = d.isArterial()
                    ? SignalTiming.mainAspect(phase) : SignalTiming.crossAspect(phase);
            boolean go = aspect == SignalTiming.Aspect.GREEN
                    || aspect == SignalTiming.Aspect.YELLOW && brakingDistance(c.v) > toLine + 2;
            if (!go) {
                return;
            }
        }
        if (neededLane(t, c) != c.lane || c.shift < 1) {
            return;                                  // not in the lane for this movement yet
        }
        if (incident != null && incident.holds(t, c)) {
            return;                                  // a crash ahead: wait, or take turns past it
        }
        if (signal && laneBlockedByLeftTurner(t, c.lane, c)) {
            return;                                  // wait at the line behind a car turning left
        }
        // Running ahead of the model by more than a car per lane would let the picture drift from it.
        if (t.credit <= -t.lanes() * DEBT_PER_LANE) {
            return;
        }
        if (c.target == null) {
            c.target = chooseTarget(t, c);           // chosen once, so the shares beyond stay exact
        }
        Target target = c.target;
        if (!hasRoom(target, c)) {
            return;                                  // don't block the box
        }
        // A car caught inside the circle when an intersection becomes a roundabout just leaves.
        if (designed) {
            // A right turn on its arrow alone runs beside another street's traffic: it stays in
            // its own corner and only has to mind the road it turns into. A left-turner may pull
            // in while the one opposite is turning.
            boolean arrowOnly = c.plan == Movement.RIGHT && !sim.indication(node, d, Turn.THROUGH).green();
            if (arrowOnly ? roadBusy(t, target) : !boxClearOfCrossTraffic(node, d, target)) {
                return;
            }
            if (c.plan != Movement.LEFT && leftTurnUnderway(node, opposite(d))) {
                return;
            }
        } else if (signal ? !boxClearOfCrossTraffic(node, d, null) || leftTurnUnderway(node, opposite(d))
                : toLine >= 0 && !roundaboutGap(t, c)) {
            return;
        }
        if (signal && mergingIntoBusyLane(t, c, target)) {      // at a roundabout the ring sets the order
            return;
        }
        if (designed && c.plan == Movement.THROUGH) {
            if (yieldsAtLaneDrop(t, c, target)) {
                return;
            }
            t.zipLast = c.lane;
        }
        c.committed = true;
        t.credit--;
    }

    private Target chooseTarget(Approach t, Car c) {
        int node = t.node();
        ExitSide side = exitFor(t.dir(), c.plan);
        Approach link = beyondLink[node][side.ordinal()];
        double offset = 0;
        int ml = mainLanes(node);
        boolean roundabout = !signal(node);
        if (link != null) {
            Movement next = link.assignPlan();
            int lane = roundabout ? ringLane(t, c, link.lanes(), link.insideLane())
                    : designed(link.node()) ? landingLane(t, c, link) : landingLane(t, c, link.lanes());
            if (roundabout) {
                Pose start = geometry.atDistance(link.node(), link.dir(), link.geoLane(lane), mainLanes(link.node()), link.drawn());
                offset = MapGeometry.distanceToLeaveCircle(start, 1, geometry.nodeX(node), 0,
                        geometry.roundaboutRadius(ml) + 2);
            }
            return new Target(link, null, lane, next, offset);
        }
        ExitTrack exit = beyondExit[node][side.ordinal()];
        int lane = roundabout ? ringLane(t, c, exit.lanes(), 0) : landingLane(t, c, exit.lanes());
        if (roundabout) {
            Pose start = geometry.onExit(exit.side, exit.node, lane, ml, 0);
            offset = MapGeometry.distanceToLeaveCircle(start, 1, geometry.nodeX(node), 0,
                    geometry.roundaboutRadius(ml) + 2);
        }
        return new Target(null, exit, lane, null, offset);
    }

    /**
     * Lane a car lands in beyond the intersection: through traffic keeps its lane, so paths
     * never cross; a right turn ends in the kerb lane and a left turn in the inside lane.
     */
    private int landingLane(Approach t, Car c, int lanes) {
        int n = Math.max(1, lanes);
        if (c.plan == Movement.THROUGH && t.dir().isArterial() && incident != null && incident.passing(t.node())) {
            return n - 1;                            // past the wrecks in the outside lane
        }
        // Where the approach has a left-turn lane of its own, through lanes count from the one beside it.
        int index = designed(t.node()) ? Math.max(0, c.lane - t.insideLane()) : c.lane;
        return switch (c.plan) {
            case RIGHT -> n - 1;
            case LEFT, JUGHANDLE -> 0;
            case THROUGH -> Math.min(index, n - 1);
        };
    }

    /**
     * Lane a car lands in on a rebuilt approach beyond the intersection: a through lane, never a
     * turn bay, which only opens near that approach's own stop line.
     */
    private int landingLane(Approach t, Car c, Approach link) {
        int inside = link.insideLane();
        int kerb = link.kerbLane();
        return switch (c.plan) {
            case RIGHT -> kerb;
            case LEFT, JUGHANDLE -> inside;
            case THROUGH -> Math.min(inside + Math.max(0, c.lane - t.insideLane()), kerb);
        };
    }

    /** Lane a car leaving a roundabout takes: the inside lane from the inside ring, the kerb lane from the outside. */
    private int ringLane(Approach t, Car c, int lanes, int inside) {
        int n = Math.max(1, lanes);
        return ringFor(t, c) == 0 ? Math.min(inside, n - 1) : n - 1;
    }

    /** Pose where a car leaving the intersection lands on the road beyond. */
    private Pose targetPose(Target target) {
        if (target.link != null) {
            Approach l = target.link;
            return geometry.atDistance(l.node(), l.dir(), l.geoLane(target.lane), mainLanes(l.node()), l.drawn() - target.offset);
        }
        ExitTrack e = target.exit;
        return geometry.onExit(e.side, e.node, target.lane, mainLanes(e.node), target.offset / e.length());
    }

    /**
     * True if the lane beyond has room for this car as well as every car already on its way
     * there through the intersection.
     */
    private boolean hasRoom(Target target, Car c) {
        double wanted = c.length() + MIN_GAP;
        for (PathMover m : crossing) {
            if (!m.ramp && m.target.lane == target.lane && m.target.link == target.link && m.target.exit == target.exit) {
                wanted += spacing;
            }
        }
        // A car that is driving away makes room as it goes.
        if (target.link != null) {
            Car last = target.link.last(target.lane);
            double entry = target.link.drawn() - target.offset;
            return last == null || entry - last.pos + last.v * 3 >= wanted + last.length() / 2;
        }
        Car last = target.exit.last(target.lane);
        return last == null || last.pos - target.offset + last.v * 3 >= wanted + last.length() / 2;
    }

    /**
     * At a signal: nothing from the crossing street is still in the intersection, or about to
     * enter it (a car that went through on yellow).
     */
    private boolean boxClearOfCrossTraffic(int node, Direction d, Target mine) {
        // On a rebuilt intersection a right turn can run on its own arrow beside the other
        // street: it is in the way only of a car bound for the road it is turning into.
        boolean rightsApart = mine != null && designed(node);
        for (PathMover m : crossing) {
            if (m.node == node && m.from.isArterial() != d.isArterial() && m.inBox()
                    && !(rightsApart && m.turn == Movement.RIGHT && !sameRoad(m.target, mine))) {
                return false;
            }
        }
        Direction[] crossingStreet = d.isArterial()
                ? new Direction[] {Direction.NB, Direction.SB} : new Direction[] {Direction.EB, Direction.WB};
        for (Direction o : crossingStreet) {
            Approach a = approach(node, o);
            for (Car c : a.cars) {
                if (c.committed && c.pos - a.stopPos(c.lane) < c.v * 3 + spacing
                        && !(rightsApart && c.plan == Movement.RIGHT && c.target != null
                        && !sameRoad(c.target, mine))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean sameRoad(Target a, Target b) {
        return a.link == b.link && a.exit == b.exit;
    }

    /**
     * For a right turn on its arrow: true if a car from another approach is in the intersection,
     * or about to enter it, on its way to the road this car turns into.
     */
    private boolean roadBusy(Approach t, Target target) {
        int node = t.node();
        for (PathMover m : crossing) {
            if (m.node == node && !m.ramp && m.inBox() && m.from != t.dir() && sameRoad(m.target, target)) {
                return true;
            }
        }
        for (Direction o : Direction.values()) {
            if (o == t.dir()) {
                continue;
            }
            Approach a = approach(node, o);
            for (Car c : a.cars) {
                if (c.committed && c.target != null && sameRoad(c.target, target)
                        && c.pos - a.stopPos(c.lane) < c.v * 3 + spacing) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * True if a left-turner from this lane is waiting in the intersection or about to enter it:
     * the cars behind it stay at the stop line until it has turned.
     */
    private boolean laneBlockedByLeftTurner(Approach t, int lane, Car self) {
        PathMover m = t.lastIn[lane];
        if (m != null && !Double.isNaN(m.waitAt) && !m.turning && crossing.contains(m)) {
            return true;
        }
        if (onArrow(t.node(), t.dir())) {
            return false;                            // on a green arrow the left-turners follow one another through
        }
        for (Car c : t.cars) {
            if (c != self && c.lane == lane && c.plan == Movement.LEFT && c.committed && c.pos < self.pos) {
                return true;
            }
        }
        return false;
    }

    /** Left turns from this approach of a rebuilt intersection have a green arrow: nothing conflicting moves. */
    private boolean onArrow(int node, Direction from) {
        return designed(node) && sim.indication(node, from, Turn.LEFT) == Indication.GREEN_PROTECTED;
    }

    /**
     * True if another car, from a different lane or street, is crossing the intersection into
     * the same lane this car would land in: wait so the two never meet in the box (a lane drop
     * after a widening, for example).
     */
    /** At a lane drop the next car pulls out once the one from the lane beside is this share of a car's room ahead. */
    private static final double ZIP_LEAD = 0.6;

    private boolean mergingIntoBusyLane(Approach t, Car c, Target target) {
        boolean zipper = designed(t.node()) && c.plan == Movement.THROUGH;
        for (PathMover m : crossing) {
            if (m.node != t.node() || m.ramp || !m.inBox() || m.target.lane != target.lane
                    || m.target.link != target.link || m.target.exit != target.exit) {
                continue;
            }
            if (!Double.isNaN(m.waitAt) && !m.turning) {
                continue;                            // a left-turner still waiting gives way to this car
            }
            if (m.from != t.dir() || m.fromLane != c.lane) {
                // Where two lanes of a rebuilt road merge beyond the intersection, the next car
                // follows from the other lane once this one is a car's room ahead of it.
                if (zipper && m.from == t.dir() && m.turn == Movement.THROUGH
                        && m.dist > need(m.car, c) * ZIP_LEAD) {
                    continue;
                }
                return true;
            }
        }
        if (zipper) {
            // A car from the lane beside this one that has already decided to go, goes first.
            for (Car o : t.cars) {
                if (o != c && o.committed && o.lane != c.lane && o.target != null
                        && o.target.lane == target.lane && sameRoad(o.target, target) && frontOfLane(t, o)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** No car is between this one and the stop line in its lane. */
    private static boolean frontOfLane(Approach t, Car c) {
        for (Car o : t.cars) {
            if (o != c && o.lane == c.lane && o.pos < c.pos) {
                return false;
            }
        }
        return true;
    }

    /**
     * Where two lanes of a rebuilt road merge beyond the intersection they take turns: true if
     * the last car into the merge came from this car's lane and a car is waiting at the line in
     * the lane beside it that could go.
     */
    private boolean yieldsAtLaneDrop(Approach t, Car c, Target target) {
        if (t.zipLast != c.lane) {
            return false;
        }
        for (Car o : t.cars) {
            if (o == c || o.lane == c.lane || o.plan != Movement.THROUGH || o.committed || o.shift < 1) {
                continue;
            }
            if (o.pos - t.stopFor(o) > spacing || laneBlockedByLeftTurner(t, o.lane, o)) {
                continue;
            }
            int lane = target.link != null ? landingLane(t, o, target.link)
                    : landingLane(t, o, target.exit.lanes());
            if (lane == target.lane) {
                return true;
            }
        }
        return false;
    }

    /**
     * The left-turner facing this one is turning in front of it, so this one waits its turn. Two
     * turning from left-turn bays in the median line up head on and pass left side to left side,
     * so they can go together.
     */
    private boolean facingTurnUnderway(PathMover m) {
        Direction o = opposite(m.from);
        for (PathMover x : crossing) {
            if (x.node == m.node && x.from == o && x.turning && x.inBox() && !(m.fromBay && x.fromBay)) {
                return true;
            }
        }
        return false;
    }

    /** A left-turner from {@code from} has left its waiting point and is turning across the oncoming lanes. */
    private boolean leftTurnUnderway(int node, Direction from) {
        for (PathMover m : crossing) {
            if (m.node == node && m.from == from && m.turning && m.inBox()) {
                return true;
            }
        }
        return false;
    }

    /** At a roundabout: no circulating car is about to pass the point where this car would enter. */
    private boolean roundaboutGap(Approach t, Car c) {
        int node = t.node();
        Pose a = geometry.atDistance(node, t.dir(), t.geoLane(c.lane), mainLanes(node), t.stopPos(c.lane));
        double gap = c.waitedAtLine > 15 ? RING_FORCED_SECONDS : c.waitedAtLine > 6 ? RING_PATIENT_SECONDS : RING_GAP_SECONDS;
        return circleClearAt(node, a, t.dir(), ringFor(t, c), null, gap);
    }

    /**
     * Circulating lane a car uses at a two-lane roundabout, by the lane-use markings: left turns
     * and through traffic from the inside entry lane go round on the inside, right turns and
     * through traffic from the outside entry lane on the outside.
     */
    private int ringFor(Approach t, Car c) {
        if (MapGeometry.roundaboutLanes(mainLanes(t.node())) < 2) {
            return 1;
        }
        return switch (c.plan) {
            case LEFT, JUGHANDLE -> 0;
            case RIGHT -> 1;
            case THROUGH -> t.lanes() > 1 && c.lane == 0 ? 0 : 1;
        };
    }

    /** Time gap in circulating traffic a car entering a roundabout accepts (two-lane critical headway). */
    private static final double RING_GAP_SECONDS = 4.5;
    /** Gaps accepted after waiting at the yield line for 6 s and for 15 s. */
    private static final double RING_PATIENT_SECONDS = 3.2;
    private static final double RING_FORCED_SECONDS = 2.3;
    /** A car that has not yet crossed onto the circle still stops if circulating traffic is this close. */
    private static final double RING_ABORT_SECONDS = 2.0;

    /**
     * No car going round will reach the point where a car entering at {@code a} joins the ring
     * within the accepted gap, and none has only just passed it. Cars that leave the ring before
     * that point are no conflict. A car bound for the outside lane only gives way to cars in
     * that lane; one bound for the inside lane crosses the outside lane and gives way to both.
     */
    private boolean circleClearAt(int node, Pose a, Direction from, int ring, PathMover self, double seconds) {
        double cx = geometry.nodeX(node);
        double join = Math.atan2(a.y(), a.x() - cx) - RING_JOIN;
        for (PathMover m : crossing) {
            if (m == self || m.node != node || ring == 1 && m.ring == 0 || Double.isNaN(m.leaveAt)) {
                continue;
            }
            if (self != null && m.dist < m.edgeAt) {
                continue;                            // not on the circle yet either
            }
            if (m.from == from && m.ring != ring && m.dist < m.shared) {
                continue;                            // entering alongside, in the other lane
            }
            if (m.dist > m.leaveAt) {
                continue;                            // on its way out
            }
            Pose p = m.path.poseAt(m.dist);
            double phi = Math.atan2(p.y(), p.x() - cx);
            double toJoin = turn(phi - join);        // still to go round before reaching the join
            double toLeave = turn(phi - m.leaveAngle);
            if (toJoin > toLeave) {
                continue;                            // leaves the ring first
            }
            double radius = Math.hypot(p.x() - cx, p.y());
            if (toJoin * radius < Math.max(m.car.v, YIELD_SPEED) * seconds) {
                return false;
            }
            if (turn(join - phi) < Math.toRadians(18)) {
                return false;                        // just past: too close ahead
            }
        }
        return true;
    }

    /** An angle brought into [0, 2 pi). */
    private static double turn(double rad) {
        double t = rad % (2 * Math.PI);
        return t < 0 ? t + 2 * Math.PI : t;
    }

    private static double wrap(double deg) {
        double a = deg % 360;
        if (a > 180) {
            a -= 360;
        } else if (a <= -180) {
            a += 360;
        }
        return a;
    }

    /** Through, right turn, left turn, for traffic driving on the right. */
    private static ExitSide exitFor(Direction from, Movement plan) {
        ExitSide[] order = switch (from) {
            case EB -> new ExitSide[] {ExitSide.EAST, ExitSide.SOUTH, ExitSide.NORTH};
            case WB -> new ExitSide[] {ExitSide.WEST, ExitSide.NORTH, ExitSide.SOUTH};
            case NB -> new ExitSide[] {ExitSide.NORTH, ExitSide.EAST, ExitSide.WEST};
            case SB -> new ExitSide[] {ExitSide.SOUTH, ExitSide.WEST, ExitSide.EAST};
        };
        return switch (plan) {
            case RIGHT -> order[1];
            case LEFT, JUGHANDLE -> order[2];
            default -> order[0];
        };
    }

    private static Direction opposite(Direction d) {
        return switch (d) {
            case EB -> Direction.WB;
            case WB -> Direction.EB;
            case NB -> Direction.SB;
            case SB -> Direction.NB;
        };
    }

    // ------------------------------------------------------------------ intersections

    /** Starts a committed car across the intersection on the path for its movement. */
    private void enterIntersection(Approach t, Car c, double stop) {
        int node = t.node();
        Direction from = t.dir();
        int ml = mainLanes(node);
        Pose a = geometry.atDistance(node, from, t.geoLane(c.lane), ml, stop);
        Target target = c.target != null ? c.target : chooseTarget(t, c);
        Pose b = targetPose(target);
        Ramp path;
        double cap;
        double waitAt = Double.NaN;
        double shared;
        boolean facing = false;
        int ring = -1;
        double yieldAt = Double.NaN;
        double leaveAt = Double.NaN;
        double leaveAngle = Double.NaN;
        double edgeAt = 0;
        if (!signal(node)) {
            ring = ringFor(t, c);
            RingPath ringPath = roundaboutPoints(a, b, geometry.nodeX(node), geometry.circulatingRadius(ml, ring));
            path = new Ramp(ringPath.points(), ringPath.points().size());
            if (ring == 0 && MapGeometry.roundaboutLanes(ml) == 2) {
                yieldAt = Math.max(0, ringPath.leaveAt() - c.length() / 2);
            }
            leaveAt = ringPath.leaveAt();
            leaveAngle = ringPath.leaveAngle();
            double edge = geometry.roundaboutRadius(ml);
            while (edgeAt < leaveAt) {
                Pose p = path.poseAt(edgeAt + c.length() / 2);
                if (Math.hypot(p.x() - geometry.nodeX(node), p.y()) < edge) {
                    break;
                }
                edgeAt += 1;
            }
            cap = ROUNDABOUT_SPEED;
            shared = Math.min(path.length(), 30);
        } else if (c.plan == Movement.LEFT) {
            double middle = Math.abs(from.isArterial() ? a.x() - geometry.nodeX(node) : a.y());
            double toWait;
            boolean rebuilt = from.isArterial() && designed(node);
            facing = !from.isArterial() && !geometry.divided() || rebuilt;
            if (rebuilt) {
                // Across a painted median the two left turns face each other, from the bays
                // head on: each waits well short of the middle and turns in front of the other.
                toWait = middle - LEFT_WAIT_BACK - c.length() / 2;
            } else if (facing) {
                // From a cross street onto an undivided route the lane to turn into starts at
                // the centre line, so there is no room to pull past the middle. Wait short of
                // it, nose to nose with the left-turner opposite, and turn in front of it.
                toWait = middle - NOSE_BACK - c.length() / 2;
            } else {
                // Pull forward to just past the middle of the intersection, then turn. Opposing
                // left-turners wait side by side there, far enough past the middle that each
                // one's tail is clear of the other's turn.
                double past = Math.max(MapGeometry.LANE * 0.4,
                        c.length() / 2 - (from.isArterial() ? 0 : geometry.median() / 2) + 0.2 * W);
                toWait = middle + past;
            }
            path = leftTurnPath(a, Math.max(4, toWait), b);
            waitAt = Math.max(4, toWait);
            cap = LEFT_TURN_SPEED;
            shared = waitAt + c.length();
        } else if (c.plan == Movement.RIGHT) {
            path = turnPath(a, b);
            cap = RIGHT_TURN_SPEED;
            shared = path.length() * 0.35;
            if (designed(node)) {
                // The car behind may be going straight on: it keeps back until this one's tail has swung clear.
                shared = Math.max(shared, Math.min(path.length(), sharedStretch(path) + c.length() / 2));
            }
        } else if (incident != null && incident.passing(node)) {
            // Past a crash: round the wrecks in the outside lane, slowly.
            if (from.isArterial()) {
                path = incident.layout.passPath(a, from, b);
                cap = PASS_SPEED;
            } else {
                path = t.pocket() && c.lane == 0 ? incident.layout.pocketPath(a, b) : turnPath(a, b);
                cap = Math.min(t.freeSpeed(), PASS_SPEED_CROSS);
            }
            shared = path.length();
        } else {
            path = turnPath(a, b);
            cap = t.freeSpeed();
            shared = path.length();
        }
        PathMover m = new PathMover(c, node, from, c.lane, path, cap, waitAt, shared, target, false);
        m.start = stop;
        m.facing = facing;
        m.turn = c.plan;
        m.fromBay = c.plan == Movement.LEFT && from.isArterial() && designed(node) && t.pocket() && c.lane == 0;
        m.ring = ring;
        m.yieldAt = yieldAt;
        m.leaveAt = leaveAt;
        m.leaveAngle = leaveAngle;
        m.edgeAt = edgeAt;
        m.dist = Math.max(0, stop - c.pos);
        if (signal(node)) {
            fastestEntry[c.plan.ordinal()] = Math.max(fastestEntry[c.plan.ordinal()], c.v);
            signalDepartures++;
        }
        c.target = null;
        c.committed = false;
        t.lastIn[c.lane] = m;
        crossing.add(m);
    }

    /** A smooth path from one pose to another: a straight line, or a curve whose corner is where the headings meet. */
    private static Ramp turnPath(Pose a, Pose b) {
        List<double[]> pts = new ArrayList<>();
        addCurve(pts, a, b);
        return new Ramp(pts, pts.size());
    }

    /** Straight ahead {@code straight} units to the waiting point, then the curve of the turn. */
    private static Ramp leftTurnPath(Pose a, double straight, Pose b) {
        double hx = Math.cos(Math.toRadians(a.headingDeg()));
        double hy = Math.sin(Math.toRadians(a.headingDeg()));
        Pose w = new Pose(a.x() + hx * straight, a.y() + hy * straight, a.headingDeg());
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[] {a.x(), a.y()});
        addCurve(pts, w, b);
        return new Ramp(pts, pts.size());
    }

    private static void addCurve(List<double[]> pts, Pose a, Pose b) {
        double ax = Math.cos(Math.toRadians(a.headingDeg()));
        double ay = Math.sin(Math.toRadians(a.headingDeg()));
        double bx = Math.cos(Math.toRadians(b.headingDeg()));
        double by = Math.sin(Math.toRadians(b.headingDeg()));
        double cross = ax * by - ay * bx;
        double cx;
        double cy;
        if (Math.abs(cross) < 1e-6) {
            cx = (a.x() + b.x()) / 2;
            cy = (a.y() + b.y()) / 2;
        } else {
            double t = ((b.x() - a.x()) * by - (b.y() - a.y()) * bx) / cross;
            cx = a.x() + t * ax;
            cy = a.y() + t * ay;
        }
        int steps = 12;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1 - t;
            pts.add(new double[] {u * u * a.x() + 2 * u * t * cx + t * t * b.x(),
                    u * u * a.y() + 2 * u * t * cy + t * t * b.y()});
        }
    }

    /**
     * Into the circle, counter-clockwise round the island (towards smaller screen angles, since
     * y grows southward), and out to the road beyond.
     */
    /** How far round the ring a car joins it past its entry, and leaves it before its exit. */
    private static final double RING_JOIN = Math.toRadians(18);

    /** A path through a roundabout, and how far along it the car leaves its circulating lane. */
    private record RingPath(List<double[]> points, double leaveAt, double leaveAngle) {
    }

    /**
     * Into the circle, counter-clockwise round the island (towards smaller screen angles, since
     * y grows southward), and out to the road beyond. The car curves right onto its circulating
     * lane and joins it tangentially, as the entry curb steers it, and curves right off it.
     */
    private static RingPath roundaboutPoints(Pose a, Pose b, double cx, double radius) {
        double from = Math.atan2(a.y(), a.x() - cx);
        double to = Math.atan2(b.y(), b.x() - cx);
        double span = from - to;                     // counter-clockwise on screen: angles fall
        while (span <= 0) {
            span += 2 * Math.PI;
        }
        while (span > 2 * Math.PI) {
            span -= 2 * Math.PI;
        }
        double join = Math.min(RING_JOIN, span * 0.4);
        double in = from - join;
        double out = from - span + join;
        List<double[]> pts = new ArrayList<>();
        double[] pIn = {cx + radius * Math.cos(in), radius * Math.sin(in)};
        double[] pOut = {cx + radius * Math.cos(out), radius * Math.sin(out)};
        bezier(pts, new double[] {a.x(), a.y()}, heading(a.headingDeg()), pIn, ringHeading(in), true);
        int steps = Math.max(2, (int) Math.ceil((in - out) / Math.toRadians(10)));
        for (int i = 1; i < steps; i++) {
            double ang = in + (out - in) * i / steps;
            pts.add(new double[] {cx + radius * Math.cos(ang), radius * Math.sin(ang)});
        }
        double leaveAt = 0;
        pts.add(pOut);
        for (int i = 1; i < pts.size(); i++) {
            leaveAt += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
        }
        bezier(pts, pOut, ringHeading(out), new double[] {b.x(), b.y()}, heading(b.headingDeg()), false);
        return new RingPath(pts, leaveAt, out);
    }

    private static double[] heading(double deg) {
        return new double[] {Math.cos(Math.toRadians(deg)), Math.sin(Math.toRadians(deg))};
    }

    /** Direction of travel on the ring at an angle, going round counter-clockwise on screen. */
    private static double[] ringHeading(double angle) {
        return new double[] {Math.sin(angle), -Math.cos(angle)};
    }

    /** Appends a cubic curve leaving {@code p} along {@code hp} and arriving at {@code q} along {@code hq}. */
    private static void bezier(List<double[]> pts, double[] p, double[] hp, double[] q, double[] hq, boolean first) {
        double k = 0.4 * Math.hypot(q[0] - p[0], q[1] - p[1]);
        double c1x = p[0] + hp[0] * k;
        double c1y = p[1] + hp[1] * k;
        double c2x = q[0] - hq[0] * k;
        double c2y = q[1] - hq[1] * k;
        int steps = 10;
        for (int i = first ? 0 : 1; i <= steps; i++) {
            double t = i / (double) steps;
            double u = 1 - t;
            pts.add(new double[] {u * u * u * p[0] + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * q[0],
                    u * u * u * p[1] + 3 * u * u * t * c1y + 3 * u * t * t * c2y + t * t * t * q[1]});
        }
    }

    /**
     * True if a car on the outside lane of a roundabout is coming up to, or alongside, the point
     * where this inside-lane car would cut across to its exit. A car leaving by the same exit
     * beside it is no conflict when the road beyond has a lane for each.
     */
    private boolean outsideLaneComing(PathMover m) {
        double cx = geometry.nodeX(m.node);
        Pose cut = m.path.poseAt(m.yieldAt + m.car.length() / 2);
        double at = Math.toDegrees(Math.atan2(cut.y(), cut.x() - cx));
        int exitLanes = m.target.link != null ? m.target.link.lanes() : m.target.exit.lanes();
        for (PathMover x : crossing) {
            if (x == m || x.node != m.node || x.ring != 1) {
                continue;
            }
            boolean sameExit = x.target.link == m.target.link && x.target.exit == m.target.exit;
            if (sameExit && exitLanes > 1) {
                continue;
            }
            if (x.dist < x.edgeAt || x.dist > x.leaveAt + x.car.length()) {
                continue;                            // not on the circle: it gives way, or has gone
            }
            Pose p = x.path.poseAt(x.dist);
            double radius = Math.hypot(p.x() - cx, p.y());
            double delta = wrap(Math.toDegrees(Math.atan2(p.y(), p.x() - cx)) - at);
            double arrive = Math.toRadians(delta) * radius / Math.max(x.car.v, YIELD_SPEED);
            if (delta > -15 && (delta <= 0 || arrive < RING_ABORT_SECONDS + 1)) {
                return true;
            }
        }
        return false;
    }

    /** Moves cars through intersections; each one joins the road beyond when it gets there. */
    private void moveCrossing() {
        for (int i = 0; i < crossing.size(); i++) {
            PathMover m = crossing.get(i);
            if (incident != null && incident.scripts(m)) {
                continue;                            // the scene moves it
            }
            double length = m.length();
            double limit = Math.min(m.car.v + ACCEL, m.cap);
            double ceiling = Double.MAX_VALUE;
            // Follow the car ahead from the same lane while it is still on the shared stretch.
            for (int j = i - 1; j >= 0; j--) {
                PathMover lead = crossing.get(j);
                if (lead.node == m.node && lead.from == m.from && lead.fromLane == m.fromLane) {
                    if (lead.dist < lead.shared) {
                        // Paths from one lane start where each car stopped, which depends on its length.
                        double offset = m.start - lead.start;
                        double gap = need(lead.car, m.car);
                        limit = Math.min(limit, followSpeed(lead.dist - m.dist + offset - gap, lead.car.v, HEADWAY));
                        ceiling = Math.min(ceiling, lead.dist + offset - gap);
                    }
                    break;
                }
            }
            // A car just ahead going the same way: one queued at an exit, one ahead on the circle.
            // (Crossing conflicts are settled by right of way before a car enters.)
            Pose here = m.path.poseAt(m.dist);
            double hx = Math.cos(Math.toRadians(here.headingDeg()));
            double hy = Math.sin(Math.toRadians(here.headingDeg()));
            boolean onRing = m.ring >= 0 && m.dist >= m.edgeAt && m.dist <= m.leaveAt;
            if (onRing) {
                Room ahead = ringAhead(m, here);
                limit = Math.min(limit, followSpeed(ahead.gap, ahead.speed, HEADWAY));
                ceiling = Math.min(ceiling, m.dist + Math.max(0, ahead.gap));
            }
            for (PathMover x : crossing) {
                if (x == m || x.node != m.node || onRing) {
                    continue;
                }
                Pose there = x.path.poseAt(x.dist);
                double dx = there.x() - here.x();
                double dy = there.y() - here.y();
                double along = dx * hx + dy * hy;
                double lateral = Math.abs(dy * hx - dx * hy);
                double sameWay = Math.cos(Math.toRadians(there.headingDeg() - here.headingDeg()));
                // On a rebuilt road two lanes can merge inside the intersection: follow a car from
                // the lane beside as soon as the two paths start to close.
                boolean merging = designed(m.node) && x.from == m.from && x.target.lane == m.target.lane
                        && sameRoad(x.target, m.target);
                if (merging) {
                    // Two lanes closing into one: whichever has less of the way left is in front,
                    // and the other follows it as if they were already in the same lane.
                    double mine = length - m.dist;
                    double theirs = x.path.length() - x.dist;
                    if (theirs < mine || theirs == mine && x.car.id < m.car.id) {
                        double gap = mine - theirs - need(x.car, m.car);
                        limit = Math.min(limit, safeSpeed(gap, x.car.v));
                        ceiling = Math.min(ceiling, m.dist + Math.max(0, gap));
                    }
                    continue;
                }
                double beside = MapGeometry.LANE * 0.55;
                if (sameWay > 0.7 && along > 0 && along < spacing * 2 + m.car.v * 2 && lateral < beside) {
                    double gap = along - need(x.car, m.car);
                    double theirs = x.car.v * sameWay;
                    limit = Math.min(limit, safeSpeed(gap, theirs));
                    ceiling = Math.min(ceiling, m.dist + Math.max(0, gap));
                }
            }
            // A left-turner edges up to the middle and waits there until oncoming traffic has cleared.
            if (!Double.isNaN(m.waitAt) && !m.turning) {
                boolean oncoming = incident != null && incident.keepsWaiting(m) || oncomingTraffic(m);
                // On a green arrow nothing is coming: turn straight through, without stopping in the middle.
                boolean ready = onArrow(m.node, m.from) || m.dist >= m.waitAt - CREEP_SPEED - 1;
                if (!oncoming && ready && !(m.facing && facingTurnUnderway(m))) {
                    m.turning = true;
                } else {
                    limit = Math.min(limit, safeSpeed(m.waitAt - m.dist, oncoming ? 0 : CREEP_SPEED));
                    ceiling = Math.min(ceiling, m.waitAt);
                }
            }
            // Entering a roundabout: still stop at the edge of the circle if circulating traffic turns up.
            if (m.ring >= 0 && m.dist < m.edgeAt
                    && !circleClearAt(m.node, m.path.poseAt(0), m.from, m.ring, m,
                            m.car.waitedAtLine > 6 ? RING_ABORT_SECONDS / 2 : RING_ABORT_SECONDS)) {
                limit = Math.min(limit, safeSpeed(m.edgeAt - m.dist, 0));
                ceiling = Math.min(ceiling, m.edgeAt);
            }
            // Leaving from the inside lane of a roundabout: give way to the outside lane before cutting across.
            if (!Double.isNaN(m.yieldAt) && m.dist <= m.yieldAt + 0.5 && outsideLaneComing(m)) {
                limit = Math.min(limit, safeSpeed(m.yieldAt - m.dist, 0));
                ceiling = Math.min(ceiling, Math.max(m.dist, m.yieldAt));
            }
            // Slow for a queue on the road beyond.
            Room room = roomBeyond(m);
            limit = Math.min(limit, safeSpeed(length + room.gap - m.dist, room.speed));
            ceiling = Math.min(ceiling, length + Math.max(0, room.gap));
            double v = Math.max(0, limit);
            double next = Math.max(m.dist, Math.min(m.dist + v, ceiling));
            m.car.v = next - m.dist;
            m.dist = next;
            if (m.dist >= length - 1e-9 && room.gap >= m.dist - length - 1e-9) {
                crossing.remove(i);
                i--;
                land(m, m.dist - length);
            }
        }
    }

    private record Room(double gap, double speed) {
    }

    /**
     * The nearest car ahead in a roundabout car's circulating lane, measured round the ring: one
     * going round, or one cutting across the lane on its way in or out.
     */
    private Room ringAhead(PathMover m, Pose here) {
        double cx = geometry.nodeX(m.node);
        int ml = mainLanes(m.node);
        double radius = geometry.circulatingRadius(ml, m.ring);
        double band = MapGeometry.circulatingLane(ml) / 2 + MapGeometry.TRUCK_WIDTH / 2;
        double phi = Math.atan2(here.y(), here.x() - cx);
        double best = Double.MAX_VALUE / 4;
        double speed = 0;
        for (PathMover x : crossing) {
            if (x == m || x.node != m.node || x.ring < 0) {
                continue;
            }
            Pose p = x.path.poseAt(x.dist);
            if (Math.abs(Math.hypot(p.x() - cx, p.y()) - radius) > band) {
                p = x.path.poseAt(x.dist + Math.max(x.car.v, ACCEL));   // about to cut in
                if (Math.abs(Math.hypot(p.x() - cx, p.y()) - radius) > band) {
                    continue;
                }
            }
            double turn = turn(phi - Math.atan2(p.y(), p.x() - cx));
            if (turn > Math.PI) {
                continue;                            // behind
            }
            double gap = turn * radius - need(x.car, m.car);
            if (gap < best) {
                best = gap;
                double along = Math.cos(Math.toRadians(p.headingDeg() - here.headingDeg()));
                speed = x.car.v * Math.max(0, along);
            }
        }
        return new Room(best, speed);
    }

    /** Free distance beyond the end of a path before the last car on the road ahead, and that car's speed. */
    private Room roomBeyond(PathMover m) {
        Room room = roomBehindLast(m);
        // A car joining from a slip lane just beyond counts as already in the lane.
        for (PathMover x : mergingInto(m.target)) {
            if (x.target.lane == m.target.lane) {
                double gap = slipAlong(x) - m.target.offset - need(x.car, m.car);
                if (gap < room.gap) {
                    room = new Room(gap, x.car.v);
                }
            }
        }
        return room;
    }

    private Room roomBehindLast(PathMover m) {
        Target target = m.target;
        if (target.link != null) {
            Car last = target.link.last(target.lane);
            if (last == null) {
                return new Room(Double.MAX_VALUE / 4, 0);
            }
            double entry = target.link.drawn() - target.offset;
            return new Room(entry - last.pos - need(last, m.car), last.v);
        }
        Car last = target.exit.last(target.lane);
        if (last == null) {
            return new Room(Double.MAX_VALUE / 4, 0);
        }
        return new Room(last.pos - target.offset - need(last, m.car), last.v);
    }

    /** Puts a car that has crossed the intersection onto the road beyond. */
    private void land(PathMover m, double overshoot) {
        Car c = m.car;
        c.waitedAtLine = 0;
        Target target = m.target;
        c.lane = target.lane;
        c.shift = 1;
        if (target.link != null) {
            if (designed(target.link.node())) {
                // A rebuild may have changed the lanes while the car was on its way.
                c.lane = Math.max(target.link.insideLane(), Math.min(target.link.kerbLane(), c.lane));
            }
            c.pos = target.link.drawn() - target.offset - overshoot;
            c.plan = target.nextPlan;
            target.link.cars.add(c);
        } else {
            c.pos = target.offset + overshoot;
            target.exit.cars.add(c);
        }
    }

    /** Oncoming traffic that a left-turner must let past: cars in the intersection or arriving soon. */
    private boolean oncomingTraffic(PathMover m) {
        Direction o = opposite(m.from);
        for (PathMover x : crossing) {
            if (x == m || x.node != m.node || x.from != o) {
                continue;
            }
            // Oncoming through and right-turn traffic in the box, or an oncoming left-turner still
            // driving up to its waiting point (it crosses this car's turn on the way).
            if (Double.isNaN(x.waitAt) ? x.inBox() : !x.turning && x.dist < x.waitAt - 1) {
                return true;
            }
        }
        Approach on = approach(m.node, o);
        boolean green = discharging(m.node, o);
        // On a rebuilt road the turner reads the yellow too: a car that is pulling up for it is not coming.
        boolean yellow = designed(m.node) && sim.indication(m.node, o, Turn.THROUGH) == Indication.YELLOW;
        boolean slip = on.slip();
        for (Car c : on.cars) {
            if (c.plan == Movement.JUGHANDLE || slip && c.plan == Movement.RIGHT) {
                continue;
            }
            PathMover blocker = on.lastIn[Math.min(c.lane, on.lanes() - 1)];
            if (blocker != null && !Double.isNaN(blocker.waitAt) && !blocker.turning && crossing.contains(blocker)) {
                continue;                            // held up behind its own waiting left-turner
            }
            double toLine = c.pos - on.stopPos(c.lane);
            if (c.plan == Movement.LEFT) {
                if (c.committed && toLine < c.v * GAP_SECONDS + spacing) {
                    return true;
                }
                continue;
            }
            if (c.committed && toLine < c.v * GAP_SECONDS + spacing) {
                return true;
            }
            if (yellow && brakingDistance(c.v) <= toLine + 2) {
                continue;
            }
            if (green && toLine < Math.max(c.v, on.freeSpeed() * 0.5) * GAP_SECONDS) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ slip lanes

    private static int slipKey(int node, Direction d) {
        return node * 4 + d.ordinal();
    }

    /** Room on the slip lane behind the last car on it, and the model has let this car go. */
    private boolean slipHasRoom(Approach t, Car c) {
        if (t.credit <= -t.lanes() * DEBT_PER_LANE) {
            return false;
        }
        List<PathMover> list = slips.get(slipKey(t.node(), t.dir()));
        if (list.isEmpty()) {
            return true;
        }
        PathMover last = list.get(list.size() - 1);
        return last.dist - (MapGeometry.SLIP_DIVERGE - c.pos) >= need(last.car, c) + c.v * HEADWAY;
    }

    /** The rearmost slip-lane car still on the stretch that runs along the lane it left, or null. */
    private PathMover slipTail(int node, Direction d) {
        List<PathMover> list = slips.get(slipKey(node, d));
        if (list.isEmpty()) {
            return null;
        }
        PathMover m = list.get(list.size() - 1);
        return m.dist < m.shared ? m : null;
    }

    /** Length of the start of a path that still overlaps the lane it leaves. */
    private static double sharedStretch(Ramp path) {
        Pose a = path.poseAt(0);
        double hx = Math.cos(Math.toRadians(a.headingDeg()));
        double hy = Math.sin(Math.toRadians(a.headingDeg()));
        for (double d = 0; d < path.length(); d += 2) {
            Pose p = path.poseAt(d);
            if (Math.abs((p.x() - a.x()) * hy - (p.y() - a.y()) * hx) > MapGeometry.LANE * 0.8) {
                return d;
            }
        }
        return path.length();
    }

    /** A right-turner leaves its approach for the slip lane. That is its departure in the model. */
    private void enterSlip(Approach t, Car c) {
        int node = t.node();
        Direction d = t.dir();
        Ramp path = geometry.slip(sim, node, d);
        ExitSide side = MapGeometry.rightTurnExit(d);
        Approach link = beyondLink[node][side.ordinal()];
        Target target;
        if (link != null) {
            target = new Target(link, null, link.kerbLane(), link.assignPlan(), MapGeometry.SLIP_MERGE);
        } else {
            ExitTrack exit = beyondExit[node][side.ordinal()];
            target = new Target(null, exit, Math.max(0, exit.lanes() - 1), null, MapGeometry.SLIP_MERGE);
        }
        PathMover m = new PathMover(c, node, d, c.lane, path, SLIP_SPEED, Double.NaN, sharedStretch(path), target, true);
        m.slip = true;
        m.turn = Movement.RIGHT;
        m.yieldAt = giveWayLine(path) - c.length() / 2 - STOP_CLEAR;
        m.dist = Math.max(0, MapGeometry.SLIP_DIVERGE - c.pos);
        c.committed = false;
        c.target = null;
        t.credit--;
        slips.get(slipKey(node, d)).add(m);
    }

    /**
     * Where a slip lane's give-way line is, as a distance along it: the last point at which a
     * vehicle on it is still clear of traffic in the lane it joins.
     */
    private static double giveWayLine(Ramp path) {
        Pose end = path.poseAt(path.length());
        double hx = Math.cos(Math.toRadians(end.headingDeg()));
        double hy = Math.sin(Math.toRadians(end.headingDeg()));
        double clear = MapGeometry.LANE / 2 + MapGeometry.TRUCK_WIDTH / 2 + 0.5 * W;
        for (double d = path.length(); d > 0; d -= 1) {
            Pose p = path.poseAt(d);
            if (Math.abs((p.x() - end.x()) * hy - (p.y() - end.y()) * hx) >= clear) {
                return d;
            }
        }
        return 0;
    }

    /** How far a car on the road a slip lane joins is past the edge of the intersection. */
    private static double alongTarget(Target target, Car c) {
        return target.link != null ? target.link.drawn() - c.pos : c.pos;
    }

    private static List<Car> carsOn(Target target) {
        return target.link != null ? target.link.cars : target.exit.cars;
    }

    /** Where a slip-lane car counts as being on the road it joins: its landing point, less the path still to go. */
    private static double slipAlong(PathMover m) {
        return MapGeometry.SLIP_MERGE - (m.length() - m.dist);
    }

    /**
     * True if a slip-lane car can join now: nobody in the kerb lane will reach the place it joins
     * within the gap it wants, nobody is standing there, and nobody crossing the intersection is
     * about to arrive in that lane. A car that has waited a few seconds takes a shorter gap, as
     * the traffic it joins lets it in.
     */
    private boolean slipGap(PathMover m) {
        double at = slipAlong(m);
        boolean pushing = m.waited > MERGE_PRIORITY_TICKS;
        double seconds = pushing ? 1.5 : JOIN_GAP_SECONDS;
        int lane = m.target.lane;
        for (Car c : carsOn(m.target)) {
            boolean inLane = c.lane == lane || c.laneFrom == lane && c.shift < 1;
            if (!inLane) {
                continue;
            }
            double along = alongTarget(m.target, c);
            double gap = need(c, m.car);
            // Even a car that is let in leaves the one behind room to brake.
            double behind = pushing ? c.v + brakingDistance(c.v) : c.v * seconds;
            if (along > at - gap - behind && along < MapGeometry.SLIP_MERGE + gap) {
                return false;
            }
        }
        for (PathMover x : crossing) {
            if (x.ramp || x.target.lane != lane || x.target.link != m.target.link || x.target.exit != m.target.exit) {
                continue;
            }
            if (!Double.isNaN(x.waitAt) && !x.turning) {
                continue;                            // a left-turner still waiting for its own gap
            }
            double along = -(x.length() - x.dist);
            if (along > at - need(x.car, m.car) - Math.max(x.car.v, x.cap * 0.5) * seconds) {
                return false;
            }
        }
        // And nobody who has decided to cross the stop line is on the way to that lane.
        for (Direction o : Direction.values()) {
            Approach a = approach(m.node, o);
            for (Car c : a.cars) {
                if (!c.committed || c.target == null || c.target.lane != lane || !sameRoad(c.target, m.target)) {
                    continue;
                }
                double along = -(c.pos - a.stopPos(c.lane)) - 2 * geometry.boxHalfX(m.node);
                if (along > at - need(c, m.car) - Math.max(c.v, a.freeSpeed() * 0.5) * seconds) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Free distance past the end of a slip lane before the next car in the lane it joins, and that car's speed. */
    private Room slipRoom(PathMover m) {
        double best = Double.MAX_VALUE / 4;
        double speed = 0;
        int lane = m.target.lane;
        for (Car c : carsOn(m.target)) {
            if (c.lane != lane && !(c.laneFrom == lane && c.shift < halfOut(c))) {
                continue;
            }
            double along = alongTarget(m.target, c);
            if (along < slipAlong(m)) {
                continue;                            // behind where this car counts as being: it follows this one
            }
            double gap = along - MapGeometry.SLIP_MERGE - need(c, m.car);
            if (gap < best) {
                best = gap;
                speed = c.v;
            }
        }
        return new Room(best, speed);
    }

    private static List<PathMover> mergingInto(Target target) {
        return target.link != null ? target.link.mergingIn : target.exit.mergingIn;
    }

    /**
     * Slip-lane traffic drives round the corner without stopping for the signal, gives way where
     * the slip lane joins the other road, and merges into its kerb lane.
     */
    private void moveSlips() {
        for (List<PathMover> list : slips.values()) {
            if (list.isEmpty()) {
                continue;
            }
            PathMover lead = null;
            for (Iterator<PathMover> it = list.iterator(); it.hasNext(); ) {
                PathMover m = it.next();
                double length = m.length();
                double limit = Math.min(m.car.v + ACCEL, SLIP_SPEED);
                double ceiling = Double.MAX_VALUE;
                if (lead != null) {
                    double gap = need(lead.car, m.car);
                    limit = Math.min(limit, followSpeed(lead.dist - m.dist - gap, lead.car.v, HEADWAY));
                    ceiling = lead.dist - gap;
                }
                if (m.dist < m.shared) {
                    // Still alongside the lane it is leaving: keep behind the cars queued in it.
                    Approach from = approach(m.node, m.from);
                    double at = MapGeometry.SLIP_DIVERGE - m.dist;
                    Car ahead = null;
                    for (Car c : from.cars) {
                        boolean inLane = c.lane == m.fromLane || c.laneFrom == m.fromLane && c.shift < halfOut(c);
                        if (inLane && c.pos < at && (ahead == null || c.pos > ahead.pos)) {
                            ahead = c;
                        }
                    }
                    if (ahead != null && at - ahead.pos < m.shared + need(ahead, m.car)) {
                        double gap = need(ahead, m.car);
                        limit = Math.min(limit, followSpeed(at - ahead.pos - gap, ahead.v, HEADWAY));
                        ceiling = Math.min(ceiling, m.dist + Math.max(0, at - ahead.pos - gap));
                    }
                }
                // The give-way line: where the slip lane is still clear of the lane it joins.
                double line = m.yieldAt;
                if (!m.turning) {
                    double toLine = line - m.dist;
                    double zone = brakingDistance(m.car.v + ACCEL) + m.car.v + ACCEL + 4;
                    if (toLine <= zone && (lead == null || lead.turning) && slipGap(m)) {
                        m.turning = true;
                        mergingInto(m.target).add(m);
                    } else {
                        limit = Math.min(limit, safeSpeed(toLine, 0));
                        ceiling = Math.min(ceiling, Math.max(m.dist, line));
                    }
                }
                Room room = null;
                if (m.turning) {
                    room = slipRoom(m);
                    limit = Math.min(limit, safeSpeed(length + room.gap - m.dist, room.speed));
                    ceiling = Math.min(ceiling, Math.max(m.dist, length + room.gap));
                }
                double v = Math.max(0, limit);
                double next = Math.max(m.dist, Math.min(m.dist + v, ceiling));
                m.car.v = next - m.dist;
                m.dist = next;
                if (!m.turning && m.car.v < 1e-6 && m.dist >= line - 1) {
                    m.waited++;
                }
                if (m.turning && m.dist >= length - 1e-9 && room.gap >= m.dist - length - 1e-9) {
                    it.remove();
                    mergingInto(m.target).remove(m);
                    Car c = m.car;
                    land(m, m.dist - length);
                    c.prevPos = c.pos;
                    c.prevV = c.v;
                    continue;
                }
                lead = m;
            }
        }
    }

    // ------------------------------------------------------------------ jughandles

    private static int rampKey(int node, Direction arterial) {
        return node * 2 + (arterial == Direction.EB ? 0 : 1);
    }

    private boolean rampHasRoom(int node, Direction arterial, Car c) {
        List<PathMover> list = ramps.get(rampKey(node, arterial));
        if (list.isEmpty()) {
            return true;
        }
        PathMover last = list.get(list.size() - 1);
        return last.dist - (MapGeometry.RAMP_DIVERGE - c.pos) >= need(last.car, c) + c.v * HEADWAY;
    }

    /** The rearmost jughandle car still on the stretch of ramp that runs along the kerb lane, or null. */
    private PathMover rampTail(int node, Direction arterial) {
        List<PathMover> list = ramps.get(rampKey(node, arterial));
        if (list.isEmpty()) {
            return null;
        }
        PathMover m = list.get(list.size() - 1);
        return m.dist < m.shared ? m : null;
    }

    /** Length of the start of a ramp that still overlaps the kerb lane. */
    private static double sharedStretch(Ramp path, double laneY) {
        double step = 2;
        for (double d = 0; d < path.length(); d += step) {
            if (Math.abs(path.poseAt(d).y() - laneY) > MapGeometry.LANE * 0.8) {
                return d;
            }
        }
        return path.length();
    }

    private void enterRamp(Approach t, Car c) {
        int node = t.node();
        Direction d = t.dir();
        Ramp path = geometry.ramp(node, d, mainLanes(node));
        Approach into = approach(node, MapGeometry.rampTarget(d));
        Target target = new Target(into, null, into.insideLane(), Movement.THROUGH, 0);
        double shared = sharedStretch(path, path.poseAt(0).y());
        PathMover m = new PathMover(c, node, d, c.lane, path, RAMP_SPEED, Double.NaN, shared, target, true);
        m.dist = MapGeometry.RAMP_DIVERGE - c.pos;
        c.committed = false;
        ramps.get(rampKey(node, d)).add(m);
    }

    /** Where a jughandle car stops: front bumper at the stop bar. */
    private static double rampStop(PathMover m) {
        return m.path.stopBar() - m.car.length() / 2 - STOP_CLEAR;
    }

    /** Jughandle cars that have left their STOP sign and are turning into this cross-street approach. */
    private List<PathMover> turningIn(int node, Direction cross) {
        Direction arterial = cross == Direction.NB ? Direction.EB : Direction.WB;
        List<PathMover> out = new ArrayList<>();
        for (PathMover m : ramps.get(rampKey(node, arterial))) {
            if (leftStopSign(m)) {
                out.add(m);
            }
        }
        return out;
    }

    /** Where a turning jughandle car is, measured along the lane it is joining: its landing point plus the turn still to go. */
    private static double virtualPos(PathMover m) {
        return m.path.joinPos() + (m.length() - m.dist);
    }

    /** The jughandle car has left its STOP sign and is turning into the cross street. */
    private static boolean leftStopSign(PathMover m) {
        return m.dist > rampStop(m) + 0.5;
    }

    /**
     * Queued cross-street traffic keeps the junction clear for a jughandle car that has waited
     * a few seconds, or is already turning: drivers in a queue leave the gap.
     */
    private void updateMergeHolds() {
        for (Approach t : approaches) {
            t.mergeHold = false;
        }
        for (int node = 0; node < sim.size(); node++) {
            for (Direction arterial : new Direction[] {Direction.EB, Direction.WB}) {
                for (PathMover m : ramps.get(rampKey(node, arterial))) {
                    if (m.waited > MERGE_PRIORITY_TICKS || leftStopSign(m)) {
                        approach(node, MapGeometry.rampTarget(arterial)).mergeHold = true;
                    }
                }
            }
        }
    }

    /**
     * Jughandle traffic drives round the ramp, comes to a full stop at the STOP sign, and turns
     * left into the cross street when traffic both ways is clear.
     */
    private void moveRamps() {
        for (int node = 0; node < sim.size(); node++) {
            for (Direction arterial : new Direction[] {Direction.EB, Direction.WB}) {
                List<PathMover> list = ramps.get(rampKey(node, arterial));
                if (list.isEmpty()) {
                    continue;
                }
                PathMover lead = null;
                for (Iterator<PathMover> it = list.iterator(); it.hasNext(); ) {
                    PathMover m = it.next();
                    Approach target = m.target.link;
                    double length = m.length();
                    double limit = Math.min(m.car.v + ACCEL, RAMP_SPEED);
                    double ceiling = Double.MAX_VALUE;
                    if (lead != null) {
                        double gap = need(lead.car, m.car);
                        limit = Math.min(limit, followSpeed(lead.dist - m.dist - gap, lead.car.v, HEADWAY));
                        ceiling = lead.dist - gap;
                    }
                    if (m.dist < m.shared) {
                        Approach from = approach(node, arterial);
                        int kerb = from.lanes() - 1;
                        double at = MapGeometry.RAMP_DIVERGE - m.dist;
                        Car ahead = null;
                        for (Car c : from.cars) {
                            boolean inKerb = c.lane == kerb || c.laneFrom == kerb && c.shift < halfOut(c);
                            if (inKerb && c.pos < at && (ahead == null || c.pos > ahead.pos)) {
                                ahead = c;
                            }
                        }
                        if (ahead != null) {
                            double gap = need(ahead, m.car);
                            limit = Math.min(limit, followSpeed(at - ahead.pos - gap, ahead.v, HEADWAY));
                            ceiling = Math.min(ceiling, m.dist + Math.max(0, at - ahead.pos - gap));
                        }
                    }
                    double stopAt = rampStop(m);
                    boolean go = leftStopSign(m) || m.stopped && joinGap(target, node, arterial, m);
                    if (go) {
                        limit = Math.min(limit, safeSpeed(length - m.dist, MERGE_SPEED));
                        // Turning in: keep behind the last car ahead of it in that lane.
                        double at = virtualPos(m);
                        Car ahead = null;
                        for (Car c : target.cars) {
                            boolean inLane = c.lane == m.target.lane || c.laneFrom == m.target.lane && c.shift < 1;
                            if (inLane && c.pos < at && (ahead == null || c.pos > ahead.pos)) {
                                ahead = c;
                            }
                        }
                        if (ahead != null) {
                            double room = at - ahead.pos - need(ahead, m.car);
                            limit = Math.min(limit, followSpeed(room, ahead.prevV, HEADWAY));
                            ceiling = Math.min(ceiling, m.dist + Math.max(0, room));
                        }
                    } else {
                        limit = Math.min(limit, safeSpeed(stopAt - m.dist, 0));
                        ceiling = Math.min(ceiling, stopAt);
                    }
                    double v = Math.max(0, limit);
                    double next = Math.max(m.dist, Math.min(m.dist + v, ceiling));
                    m.car.v = next - m.dist;
                    m.dist = next;
                    if (!go && m.dist >= stopAt - 0.5 && m.car.v < 1e-6) {
                        if (m.stopped) {
                            m.waited++;
                        }
                        m.stopped = true;                // a full stop: now it may look for a gap
                    }
                    if (m.dist >= length - 1e-9) {
                        it.remove();
                        Car c = m.car;
                        c.lane = m.target.lane;
                        c.shift = 1;
                        c.pos = m.path.joinPos() - (m.dist - length);
                        c.prevPos = c.pos;
                        c.prevV = c.v;
                        c.plan = Movement.THROUGH;   // across the state route: the left turn the jughandle is for
                        target.cars.add(c);
                        continue;
                    }
                    lead = m;
                }
            }
        }
    }

    /**
     * True if a jughandle car stopped at its STOP sign can turn left now: nothing coming in the
     * near lanes it crosses (traffic leaving the intersection), and a gap in the inside lane of
     * the far side, which it turns into.
     */
    private boolean joinGap(Approach target, int node, Direction arterial, PathMover m) {
        double join = MapGeometry.RAMP_JOIN;
        double half = MapGeometry.RAMP_WIDTH / 2;
        double land = m.path.joinPos();
        int lane = m.target.lane;
        for (Car c : target.cars) {
            boolean inLane = c.lane == lane || c.laneFrom == lane && c.shift < 1;
            if (inLane && c.pos > land - need(c, m.car) && c.pos < join + half + c.length() + c.v * JOIN_GAP_SECONDS) {
                return false;
            }
        }
        ExitTrack leg = beyondExit[node][(arterial == Direction.EB ? ExitSide.SOUTH : ExitSide.NORTH).ordinal()];
        for (Car c : leg.cars) {
            if (c.pos > join - half - c.length() - c.v * CROSS_GAP_SECONDS && c.pos < join + half + c.length()) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ exits

    /** Exit legs: cars accelerate away and leave the map at its edge. */
    private void moveExits() {
        double free = sim.spec().freeSpeedMps() * W;
        for (ExitTrack e : exits) {
            double length = e.length();
            e.cars.sort(Comparator.comparingDouble((Car c) -> c.pos).reversed());
            int lanes = Math.max(1, e.lanes());
            Car[] ahead = new Car[lanes];
            boolean yield = mergeCrossing(e);
            for (Iterator<Car> it = e.cars.iterator(); it.hasNext(); ) {
                Car c = it.next();
                c.lane = Math.min(c.lane, lanes - 1);
                double limit = Math.min(c.v + ACCEL, free);
                Car lead = ahead[c.lane];
                double barrier = MapGeometry.RAMP_JOIN - MapGeometry.RAMP_WIDTH / 2 - c.length() / 2 - MIN_GAP;
                if (yield && c.pos < barrier) {
                    limit = Math.min(limit, safeSpeed(barrier - c.pos, 0));   // let the jughandle car across
                }
                double next = c.pos + Math.max(0, limit);
                if (lead != null) {
                    double gap = need(lead, c);
                    limit = Math.min(limit, followSpeed(lead.pos - c.pos - gap, lead.v, HEADWAY));
                    next = Math.min(c.pos + Math.max(0, limit), lead.pos - gap);
                }
                // A car joining from a slip lane counts as already in the lane, where it will land.
                for (PathMover m : e.mergingIn) {
                    double at = slipAlong(m);
                    if (m.target.lane == c.lane && at > c.pos) {
                        double gap = need(m.car, c);
                        limit = Math.min(limit, followSpeed(at - c.pos - gap, m.car.v, HEADWAY));
                        next = Math.min(next, Math.min(c.pos + Math.max(0, limit), Math.max(c.pos, at - gap)));
                    }
                }
                next = Math.max(c.pos, next);
                c.v = next - c.pos;
                c.pos = next;
                if (c.pos >= length) {
                    it.remove();
                    continue;
                }
                ahead[c.lane] = c;
            }
        }
    }

    /** A jughandle car is crossing this exit leg on its way into the cross street. */
    private boolean mergeCrossing(ExitTrack e) {
        if (e.side != ExitSide.NORTH && e.side != ExitSide.SOUTH) {
            return false;
        }
        Direction arterial = e.side == ExitSide.SOUTH ? Direction.EB : Direction.WB;
        for (PathMover m : ramps.get(rampKey(e.node, arterial))) {
            if (leftStopSign(m)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ crash scene

    private static final double FT = 0.3048 * W;
    /** Speed past the wrecks on the state route, 4.5 m/s (10 mph), and on the cross street. */
    private static final double PASS_SPEED = 4.5 * W;
    private static final double PASS_SPEED_CROSS = 8.0 * W;
    /** One car at a time past the wrecks: the next starts when this one's tail is this far in, 60 ft. */
    private static final double ZIP = 60 * FT;
    /** The car that hits the left-turner is doing at least this, 5 m/s. */
    private static final double STRIKE_MIN_SPEED = 5.0 * W;
    /** Seconds the two cars slide on after they hit. */
    private static final int SLIDE_TICKS = 3;
    /** A car put on the road to be the one that hits, when none is coming: this many seconds away. */
    private static final int RINGER_SECONDS = 8;
    /** Seconds the tow truck takes to winch each car on. */
    private static final int WINCH_TICKS = 3;
    /** Speed of the tow truck across the intersection, 6 m/s. */
    private static final double TOW_SPEED = 6.0 * W;
    /** How far traffic on a cross-street leg pulls over for a police car or the tow truck, 3 ft. */
    private static final double PULL_OVER = 3 * FT;
    /** Speed at which a police car turns into the left-turn lane. */
    private static final double POCKET_ENTRY_SPEED = 8.0 * W;

    /**
     * What a crash scene has besides vehicles, at drawing positions: officers on foot, flares,
     * and whether the police cars' lights are on.
     */
    public record SceneProps(int node, List<Officer> officers, List<double[]> flares, boolean lightsOn) {
    }

    /** An officer directing traffic: where, which way they face, and whether they wave traffic on or hold it. */
    public record Officer(double x, double y, double facingDeg, boolean waving) {
    }

    /** A wreck: the scene moves it from one pose to another. Poses are on the square layout. */
    private static final class Slide {
        final Car car;
        Kind kind;
        Pose pose;
        private Pose from;
        private Pose to;
        private long start;
        private int ticks;
        private boolean easeOut;

        Slide(Car car, Kind kind, Pose pose) {
            this.car = car;
            this.kind = kind;
            this.pose = pose;
            this.from = pose;
            this.to = pose;
        }

        void go(Pose to, long start, int ticks, boolean easeOut) {
            this.from = pose;
            this.to = to;
            this.start = start;
            this.ticks = ticks;
            this.easeOut = easeOut;
        }

        void step(long now) {
            double f = ticks <= 0 ? 1 : Math.max(0, Math.min(1, (now - start) / (double) ticks));
            double e = easeOut ? 1 - (1 - f) * (1 - f) : f;
            double turn = ((to.headingDeg() - from.headingDeg()) % 360 + 540) % 360 - 180;
            Pose next = new Pose(from.x() + (to.x() - from.x()) * e, from.y() + (to.y() - from.y()) * e,
                    from.headingDeg() + turn * e);
            car.v = Math.hypot(next.x() - pose.x(), next.y() - pose.y());
            pose = next;
        }
    }

    /** A police car or the tow truck on its way in: the scene drives it along a path of its own. */
    private static final class Runner {
        final Car car;
        final Ramp path;
        double dist;

        Runner(Car car, Ramp path) {
            this.car = car;
            this.path = path;
        }

        /** One tick towards {@code stopAt}, to be doing {@code endSpeed} there. */
        void drive(double stopAt, double endSpeed, double cap) {
            double limit = car.v > cap ? Math.max(cap, car.v - BRAKE) : Math.min(car.v + ACCEL, cap);
            limit = Math.min(limit, safeSpeed(stopAt - dist, endSpeed));
            double next = Math.max(dist, Math.min(dist + Math.max(0, limit), stopAt));
            car.v = next - dist;
            dist = next;
        }
    }

    /**
     * The crash scene the model has scheduled at one signal, and everything the picture does
     * about it. The model fixes when; this sets it up so that it can be watched:
     * <ol>
     *   <li>an eastbound car is made to turn left, pulls into the middle and waits; when a
     *       westbound car is two or three seconds away it turns in front of it, the two meet,
     *       and they slide to rest across the centre line. Everyone else brakes;</li>
     *   <li>traffic then takes turns past the wrecks in the outside lane, a car at a time, and
     *       nobody turns left: cars already in a left-turn lane go straight on;</li>
     *   <li>two police cars come down the middle of the cross street, one each way, and park in
     *       the left-turn lanes; officers then say who goes (the model's {@code phase});</li>
     *   <li>the tow truck comes down the cross street while the officers hold everyone, backs
     *       up to the wrecks, takes one on its bed and one behind, and drives off west;</li>
     *   <li>the police cars leave and the signal takes over.</li>
     * </ol>
     */
    private final class Incident {
        final int node;
        final SceneLayout layout;
        private final Approach eb;
        private final Approach wb;
        private final boolean possible;
        private final long policeLead;
        private final long towLead;
        private long now;
        /** The left-turner, once chosen, and its path across the intersection once it is on it. */
        private Car actor;
        private PathMover actorMover;
        private boolean ringerSent;
        /** When the crash was set off, how long until the two cars meet, and when they are at rest. */
        private long triggerAt = -1;
        private int strikeTicks;
        private double strikeFrom;
        private double strikeTo;
        private long restAt = -1;
        /** The two cars: 0 the left-turner, 1 the car that hit it. */
        private final Slide[] wrecks = new Slide[2];
        /** The wrecks have gone off on the tow truck. */
        private boolean cleared;
        private final Runner[] policeRun = new Runner[2];
        private final Car[] cruiser = new Car[2];
        private final boolean[] policeSent = new boolean[2];
        private Runner tow;
        private boolean towSent;
        private long towParkedAt = -1;
        private boolean released;
        /** The officers who have got out of their cars. */
        private final boolean[] officerOut = new boolean[2];
        /** The loaded tow truck, and the road it left on. */
        private Car train;
        private Approach trainLink;
        /** How far traffic on the north and south legs has pulled over, 0 to 1. */
        private final double[] pull = new double[2];

        Incident(int node) {
            this.node = node;
            int ml = mainLanes(node);
            this.layout = new SceneLayout(geometry, node, ml);
            this.eb = approach(node, Direction.EB);
            this.wb = approach(node, Direction.WB);
            this.possible = ml >= 2;
            this.policeLead = (long) Math.ceil(layout.policeRun(0).length() / SceneLayout.RESPONSE_SPEED) + 9;
            this.towLead = (long) Math.ceil(layout.towRunLegLength() / SceneLayout.RESPONSE_SPEED) + 4;
        }

        private Scene scene() {
            Scene sc = sim.scene();
            return possible && sc != null && sc.intersection() == node && sc.live() ? sc : null;
        }

        /** The wrecks are in this intersection, or about to be. */
        boolean obstructs(int n) {
            return n == node && triggerAt >= 0 && !cleared;
        }

        /** Traffic is taking turns past the wrecks at this intersection. */
        boolean passing(int n) {
            return obstructs(n) && now >= restAt;
        }

        /** The left-turner stays at its waiting point until the scene sends it. */
        boolean keepsWaiting(PathMover m) {
            return m == actorMover && triggerAt < 0;
        }

        /** The left-turner on its way into the other car's path. */
        boolean scripts(PathMover m) {
            return m == actorMover && triggerAt >= 0;
        }

        double pull(int n, double y) {
            return n == node ? pull[y < 0 ? 0 : 1] : 0;
        }

        // ---- rules for everyone else

        /** Nobody turns left at the scene; before it, nobody but the chosen car turns left off the state route. */
        void replan(Approach t, Car c) {
            if (t.node() != node || c.plan != Movement.LEFT || c == actor || c.committed || c.parked) {
                return;
            }
            Scene sc = scene();
            if (sc == null || sc.stageAt(now) == Scene.Stage.CLEARED && !obstructs(node)) {
                return;
            }
            if (t.dir().isArterial() || obstructs(node)) {
                c.plan = Movement.THROUGH;
                c.target = null;
            }
        }

        /**
         * True if this car must stay behind its stop line: while the crash happens, everyone;
         * afterwards, cars that share the way past the wrecks go one at a time.
         */
        boolean holds(Approach t, Car c) {
            if (t.node() == node && trainInBox()) {
                return true;
            }
            if (!obstructs(t.node())) {
                return false;
            }
            if (now < restAt) {
                return true;
            }
            boolean arterial = t.dir().isArterial();
            boolean merging = arterial || c.lane == 0;
            for (PathMover m : crossing) {
                if (m.node == node && m.from == t.dir() && (merging || m.fromLane == 0)
                        && m.dist - m.car.length() / 2 < ZIP) {
                    return true;
                }
            }
            for (Car o : t.cars) {
                if (o != c && o.committed && (merging || o.lane == 0)) {
                    return true;
                }
            }
            return false;
        }

        // ---- the show

        void step(long tick) {
            now = tick;
            Scene sc = scene();
            if (sc == null) {
                return;
            }
            for (Slide w : wrecks) {
                if (w != null) {
                    w.step(now);
                }
            }
            if (triggerAt < 0) {
                if (!signal(node)) {
                    return;                          // no signal, no left turn across traffic: nothing to show
                }
                stage(sc);
            } else if (now <= restAt) {
                strike();
            }
            if (triggerAt >= 0) {
                respond(sc);
            }
        }

        /** Before the crash: get a left-turner into the middle and wait for a car to hit it. */
        private void stage(Scene sc) {
            if (actorMover != null && !crossing.contains(actorMover)) {
                actor = null;                        // it got away
                actorMover = null;
            }
            if (actor != null && actorMover == null) {
                for (PathMover m : crossing) {
                    if (m.car == actor) {
                        actorMover = m;
                    }
                }
                if (actorMover == null && !eb.cars.contains(actor)
                        || actorMover != null && Double.isNaN(actorMover.waitAt)) {
                    actor = null;                    // it went straight on after all
                    actorMover = null;
                }
            }
            if (actor == null) {
                actor = chooseActor();
            }
            boolean ready = actorMover != null && actorMover.dist >= actorMover.waitAt - 0.5 && actor.v < 0.5;
            if (ready && trigger()) {
                return;
            }
            boolean green = sim.phase(node) == SignalTiming.Phase.MAIN_GREEN;
            int greenLeft = green ? SignalTiming.mainGreenSeconds(sim.plan(node), sim.config())
                    - SignalTiming.secondsIntoCycle(sim.plan(node), now) : 0;
            if (ready && now >= sc.crashTick() - 2 && !ringerSent && greenLeft >= RINGER_SECONDS + 3 && !strikerComing()) {
                sendRinger();
            }
            // Out of green and still no crash: the model has had one, so put the cars there.
            if (now >= sc.crashTick() && greenLeft <= 0 && middleFree()) {
                place();
            }
        }

        /**
         * The eastbound car that will turn left: the nearest one in the inside lane that has not
         * yet decided to cross, or failing that one in the next lane with plenty of road left
         * to move over.
         */
        private Car chooseActor() {
            Car best = null;
            boolean bestInLane = false;
            for (Car c : eb.cars) {
                boolean car = c.kind == Kind.CAR_A || c.kind == Kind.CAR_B;
                boolean inLane = c.lane == 0 && c.shift >= 1;
                boolean canMove = c.pos - eb.stopFor(c) > 2 * laneChangeRoom(c.v) + 20;
                if (!car || c.committed || c.pos > eb.drawn() || !inLane && !canMove) {
                    continue;
                }
                if (best == null || inLane && !bestInLane || inLane == bestInLane && c.pos < best.pos) {
                    best = c;
                    bestInLane = inLane;
                }
            }
            if (best != null) {
                best.plan = Movement.LEFT;
                best.target = null;
            }
            return best;
        }

        /** A westbound car in the inside lane, not a truck, is on its way and will get here on this green. */
        private boolean strikerComing() {
            for (Car c : wb.cars) {
                if (c.kind != Kind.TRUCK && c.lane == 0 && c.pos < wb.freeSpeed() * RINGER_SECONDS) {
                    return true;
                }
            }
            return false;
        }

        /** Nobody westbound is coming: put a car on the road a few seconds upstream. */
        private void sendRinger() {
            double v = wb.freeSpeed();
            double pos = Math.min(v * RINGER_SECONDS, wb.drawn());
            for (Car c : wb.cars) {
                if ((c.lane == 0 || c.laneFrom == 0 && c.shift < 1) && Math.abs(c.pos - pos) < spacing * 2 + v) {
                    return;                          // no room there just now
                }
            }
            Car c = new Car(nextId, pick(nextId, 3, 9) < 0.5 ? Kind.CAR_A : Kind.CAR_B);
            nextId++;
            c.pos = pos;
            c.prevPos = pos;
            c.v = v;
            c.prevV = v;
            wb.cars.add(c);
            ringerSent = true;
        }

        /** How far along its turn the left-turner is when its middle is well into the oncoming inside lane. */
        private double contactDist(PathMover a) {
            double reach = -geometry.mainLaneOffset(0) + 3.75 * FT;
            for (double d = a.waitAt; d < a.length(); d += 0.25) {
                if (turnPose(a.path, a.waitAt, a.car.length(), d).y() <= reach) {
                    return d;
                }
            }
            return a.length() * 0.6;
        }

        /** Furthest east the left-turner's right-hand side reaches across the oncoming car's lane. */
        private double strikeX(Pose hit, double laneY) {
            double h = Math.toRadians(hit.headingDeg());
            double ux = Math.cos(h);
            double uy = Math.sin(h);
            double sx = hit.x() - uy * MapGeometry.CAR_WIDTH / 2;
            double sy = hit.y() + ux * MapGeometry.CAR_WIDTH / 2;
            double best = hit.x();
            for (double y : new double[] {laneY - MapGeometry.CAR_WIDTH / 2, laneY, laneY + MapGeometry.CAR_WIDTH / 2}) {
                double along = Math.abs(uy) < 1e-6 ? 0 : (y - sy) / uy;
                along = Math.max(-MapGeometry.CAR_LENGTH / 2, Math.min(MapGeometry.CAR_LENGTH / 2, along));
                best = Math.max(best, sx + along * ux);
            }
            return best;
        }

        /**
         * Sets the crash off if a westbound car in the inside lane is two or three seconds from
         * where the left-turner will be, at speed, with nothing else in the way.
         */
        private boolean trigger() {
            PathMover a = actorMover;
            for (PathMover m : crossing) {
                if (m != a && m.node == node && (!m.from.isArterial() || !Double.isNaN(m.waitAt))) {
                    return false;                    // cross traffic, or another left-turner, still in the middle
                }
            }
            double to = contactDist(a);
            double laneY = -geometry.mainLaneOffset(0);
            double xb = strikeX(turnPose(a.path, a.waitAt, a.car.length(), to), laneY)
                    + MapGeometry.CAR_LENGTH / 2 - 0.5 * FT;
            int ml = mainLanes(node);
            Car hitter = null;
            PathMover hitterMover = null;
            double hitterX = Double.MAX_VALUE;
            for (PathMover m : crossing) {
                if (m == a || m.node != node || m.from != Direction.WB || m.fromLane != 0) {
                    continue;
                }
                double x = m.path.poseAt(m.dist).x();
                if (x <= xb) {
                    if (m.car.v < PASS_SPEED && x > geometry.nodeX(node) - geometry.boxHalfX(node)) {
                        return false;                // someone dawdling where the wrecks will slide
                    }
                } else if (x < hitterX) {
                    hitterX = x;
                    hitter = m.car;
                    hitterMover = m;
                }
            }
            for (Car c : wb.cars) {
                if (c.lane != 0 && !(c.laneFrom == 0 && c.shift < 1)) {
                    continue;
                }
                double x = geometry.atDistance(node, Direction.WB, 0, ml, c.pos).x();
                if (x > xb && x < hitterX) {
                    hitterX = x;
                    hitter = c;
                    hitterMover = null;
                }
            }
            if (hitter == null || hitter.kind == Kind.TRUCK || hitter.v < STRIKE_MIN_SPEED) {
                return false;
            }
            if (hitterMover == null && !(hitter.committed && hitter.lane == 0 && hitter.shift >= 1
                    && hitter.plan == Movement.THROUGH)) {
                return false;
            }
            double gap = hitterX - xb;
            int k = (int) Math.round(gap / hitter.v);
            if (k < 2 || k > 3 || gap / k < 0.7 * hitter.v || gap / k > 1.3 * hitter.v) {
                return false;
            }
            if (now + k < sim.scene().crashTick()) {
                return false;                        // too soon: the model has its crash later
            }
            if (hitterMover != null) {
                crossing.remove(hitterMover);
            } else {
                wb.cars.remove(hitter);
            }
            triggerAt = now;
            strikeTicks = k;
            strikeFrom = a.dist;
            strikeTo = to;
            restAt = now + k + SLIDE_TICKS;
            a.turning = true;
            wrecks[1] = new Slide(hitter, hitter.kind, new Pose(hitterX, laneY, 180));
            wrecks[1].go(new Pose(xb, laneY, 180), now, k, false);
            freeze();
            return true;
        }

        /** Everyone on the state route who can still stop, stops. */
        private void freeze() {
            for (Approach t : new Approach[] {eb, wb}) {
                for (Car c : t.cars) {
                    if (c.committed && (c.lane == 0 || c.pos - t.stopFor(c) >= brakingDistance(c.v) + 1)) {
                        c.committed = false;
                        t.credit++;
                    }
                }
            }
        }

        /** The left-turner pulls out; the two cars meet; they slide to rest. */
        private void strike() {
            long i = now - triggerAt;
            if (strikeTicks > 0 && i <= strikeTicks) {
                double f = i / (double) strikeTicks;
                double next = strikeFrom + (strikeTo - strikeFrom) * f * f;
                actor.v = next - actorMover.dist;
                actorMover.dist = next;
                if (i == strikeTicks) {
                    crossing.remove(actorMover);
                    wrecks[0] = new Slide(actor, wreckKind(actor.kind), pose(actorMover));
                    wrecks[1].kind = wreckKind(wrecks[1].kind);
                    for (int k = 0; k < 2; k++) {
                        wrecks[k].go(layout.wreck(k), now, SLIDE_TICKS, true);
                    }
                }
            }
            if (now == restAt) {
                // Cars waiting to go pick their lane beyond again: the outside one now.
                for (Approach t : new Approach[] {eb, wb}) {
                    for (Car c : t.cars) {
                        if (!c.committed) {
                            c.target = null;
                        }
                    }
                }
            }
        }

        /** Nothing is where the wrecks will lie. */
        private boolean middleFree() {
            double cx = geometry.nodeX(node);
            for (PathMover m : crossing) {
                if (m == actorMover || m.node != node) {
                    continue;
                }
                Pose p = m.path.poseAt(m.dist);
                if (Math.abs(p.x() - cx) < 17 * FT + m.car.length() / 2 && Math.abs(p.y()) < 17 * FT + m.car.length() / 2) {
                    return false;
                }
            }
            return true;
        }

        /** Last resort: no crash could be staged in time, so the wrecks are put where they would have ended up. */
        private void place() {
            triggerAt = now;
            strikeTicks = 0;
            restAt = now + 2;
            Car a;
            if (actorMover != null) {
                a = actor;
                crossing.remove(actorMover);
                wrecks[0] = new Slide(a, wreckKind(a.kind), pose(actorMover));
                wrecks[0].go(layout.wreck(0), now, 2, true);
            } else {
                if (actor != null) {
                    actor.plan = Movement.THROUGH;
                    actor.target = null;
                    actor = null;
                }
                a = new Car(nextId++, Kind.CAR_A);
                wrecks[0] = new Slide(a, Kind.WRECK_A, layout.wreck(0));
            }
            wrecks[1] = new Slide(new Car(nextId++, Kind.CAR_B), Kind.WRECK_B, layout.wreck(1));
            freeze();
        }

        // ---- police and the tow truck

        private void respond(Scene sc) {
            Scene.Stage stage = sc.stageAt(now);
            for (int k = 0; k < 2; k++) {
                if (!policeSent[k] && now >= sc.policeTick() - policeLead) {
                    policeRun[k] = new Runner(new Car(nextId++, Kind.POLICE), layout.policeRun(k));
                    policeRun[k].car.v = SceneLayout.RESPONSE_SPEED;
                    policeSent[k] = true;
                }
                Runner r = policeRun[k];
                if (r == null) {
                    continue;
                }
                // Down the middle of the leg, then into the left-turn lane like any car.
                Approach leg = approach(node, k == 0 ? Direction.SB : Direction.NB);
                Car last = leg.last(0);
                boolean room = last == null || last.pos + need(last, r.car) <= MapGeometry.POCKET;
                r.drive(r.path.length(), room ? POCKET_ENTRY_SPEED : 0, SceneLayout.RESPONSE_SPEED);
                if (room && r.dist >= r.path.length() - 1e-6) {
                    Car c = r.car;
                    c.pos = MapGeometry.POCKET;
                    c.prevPos = c.pos;
                    c.prevV = c.v;
                    c.plan = Movement.LEFT;
                    c.parked = !released;
                    leg.cars.add(c);
                    cruiser[k] = c;
                    policeRun[k] = null;
                }
            }
            if (!towSent && now >= sc.holdTick() - towLead) {
                tow = new Runner(new Car(nextId++, Kind.TOW), layout.towRun());
                tow.car.v = SceneLayout.RESPONSE_SPEED;
                towSent = true;
            }
            if (tow != null && towParkedAt < 0) {
                // It waits at the edge of the intersection until the officers have emptied it.
                double edge = layout.towRunLegLength() - MapGeometry.TOW_LENGTH / 2 - STOP_CLEAR;
                boolean in = tow.dist > edge + 1e-6;
                boolean go = in || stage == Scene.Stage.HOLD && now >= restAt && boxEmpty();
                if (!in) {
                    tow.drive(go ? edge + 1e-3 : edge, go ? TOW_SPEED : 0, SceneLayout.RESPONSE_SPEED);
                } else {
                    tow.drive(tow.path.length(), 0, TOW_SPEED);
                }
                if (tow.dist >= tow.path.length() - 1e-6) {
                    towParkedAt = now;
                    wrecks[0].go(layout.wreckLoaded(0), now + 1, WINCH_TICKS, false);
                }
            }
            if (towParkedAt >= 0 && !cleared) {
                if (now == towParkedAt + 1 + WINCH_TICKS) {
                    wrecks[1].go(layout.wreckLoaded(1), now, WINCH_TICKS, false);
                }
                if (now >= Math.max(sc.loadedTick(), towParkedAt + 2 + 2 * WINCH_TICKS)) {
                    depart();
                }
            }
            if (cleared && !released && now >= sc.clearTick()) {
                for (Car c : cruiser) {
                    if (c != null) {
                        c.parked = false;
                    }
                }
                released = true;
            }
            for (int k = 0; k < 2; k++) {
                officerOut[k] |= stage.policeInCharge() && cruiser[k] != null && cruiser[k].v < 0.5;
            }
            boolean north = !policeSent[0] && now >= sc.policeTick() - policeLead - 3 || policeRun[0] != null
                    || !towSent && now >= sc.holdTick() - towLead - 3
                    || tow != null && tow.dist < layout.towRunLegLength();
            boolean south = !policeSent[1] && now >= sc.policeTick() - policeLead - 3 || policeRun[1] != null;
            pull[0] = Math.max(0, Math.min(1, pull[0] + (north ? 0.34 : -0.34)));
            pull[1] = Math.max(0, Math.min(1, pull[1] + (south ? 0.34 : -0.34)));
        }

        /** The loaded tow truck's tail has not yet left the intersection. */
        private boolean trainInBox() {
            if (train == null) {
                return false;
            }
            double beyond = trainLink != null ? trainLink.drawn() - train.pos : train.pos;
            return beyond - SceneLayout.TRAIN_LENGTH / 2 < 6 * FT;
        }

        private boolean boxEmpty() {
            for (PathMover m : crossing) {
                if (m.node == node) {
                    return false;
                }
            }
            return true;
        }

        /** The tow truck, loaded, joins the westbound road as one long vehicle and drives off. */
        private void depart() {
            Car t = tow.car;
            t.towing = new Car[] {wrecks[0].car, wrecks[1].car};
            Pose park = layout.towParked();
            double beyond = geometry.nodeX(node) - park.x() - geometry.boxHalfX(node) - SceneLayout.trainOffset(0);
            Approach link = beyondLink[node][ExitSide.WEST.ordinal()];
            t.v = 0;
            t.prevV = 0;
            t.shift = 1;
            t.plan = Movement.THROUGH;
            if (link != null) {
                t.lane = link.lanes() - 1;
                t.pos = link.drawn() - beyond;
                t.prevPos = t.pos;
                link.cars.add(t);
            } else {
                ExitTrack exit = beyondExit[node][ExitSide.WEST.ordinal()];
                t.lane = exit.lanes() - 1;
                t.pos = beyond;
                exit.cars.add(t);
            }
            t.laneFrom = t.lane;
            train = t;
            trainLink = link;
            tow = null;
            wrecks[0] = null;
            wrecks[1] = null;
            cleared = true;
        }

        // ---- drawing

        void addSymbols() {
            for (Slide w : wrecks) {
                if (w != null) {
                    add(w.pose, w.kind, w.car.id, w.car.v < 0.5);
                }
            }
            for (Runner r : policeRun) {
                if (r != null) {
                    add(r.path.poseAt(r.dist), r.car.kind, r.car.id, r.car.v < 0.5);
                }
            }
            if (tow != null) {
                add(tow.path.poseAt(tow.dist), tow.car.kind, tow.car.id, tow.car.v < 0.5);
            }
        }

        SceneProps props() {
            Scene sc = scene();
            if (sc == null || triggerAt < 0 || released) {
                return null;
            }
            List<Officer> officers = new ArrayList<>();
            List<double[]> flares = new ArrayList<>();
            if (sc.stageAt(now).policeInCharge()) {
                // Each officer faces the traffic they are dealing with: the state route's while it
                // goes or is held, the cross street's while that goes.
                SignalTiming.Phase phase = sim.phase(node);
                boolean cross = phase == SignalTiming.Phase.CROSS_GREEN;
                boolean waving = cross || phase == SignalTiming.Phase.MAIN_GREEN;
                for (int k = 0; k < 2; k++) {
                    if (officerOut[k]) {
                        Pose at = layout.officer(k);
                        double facing = cross ? (k == 0 ? -90 : 90) : (k == 0 ? 0 : 180);
                        Pose p = geometry.warp(new Pose(at.x(), at.y(), facing));
                        officers.add(new Officer(p.x(), p.y(), p.headingDeg(), waving));
                    }
                }
                if (!officers.isEmpty() && !cleared) {
                    for (double[] f : layout.flares()) {
                        flares.add(geometry.warp(f[0], f[1]));
                    }
                }
            }
            return new SceneProps(node, officers, flares, true);
        }
    }

    /** Officers and flares at the crash scene, or null when there is none to draw. */
    public SceneProps sceneProps() {
        return incident == null ? null : incident.props();
    }

    // ------------------------------------------------------------------ drawing

    /** Rebuilds the drawable symbol list from the tracked state. */
    private void rebuild() {
        symbols.clear();
        overflows.clear();
        geometry.syncSkew(sim);
        for (Approach t : approaches) {
            int node = t.node();
            int ml = mainLanes(node);
            double drawn = t.drawn();
            int hidden = 0;
            for (Car c : t.cars) {
                if (c.pos > drawn + 1e-6) {
                    hidden++;
                    continue;
                }
                add(c, ahead -> pulledOver(approachPose(t, c, ml, c.pos - ahead), node, c.pos - ahead));
            }
            if (hidden > 0) {
                Pose edge = geometry.warp(geometry.atDistance(node, t.dir(), t.geoLane(t.insideLane()), ml, drawn));
                overflows.add(new Overflow(edge.x(), edge.y(), edge.headingDeg(), hidden * VEHICLES_PER_SYMBOL));
            }
        }
        for (List<PathMover> list : ramps.values()) {
            for (PathMover m : list) {
                add(m.car, ahead -> along(m.path, m.dist + ahead));
            }
        }
        for (List<PathMover> list : slips.values()) {
            for (PathMover m : list) {
                add(m.car, ahead -> along(m.path, m.dist + ahead));
            }
        }
        for (PathMover m : crossing) {
            add(m.car, ahead -> ahead == 0 ? pose(m) : along(m.path, m.dist + ahead));
        }
        for (ExitTrack e : exits) {
            int ml = mainLanes(e.node);
            double length = e.length();
            boolean leg = e.side == ExitSide.NORTH || e.side == ExitSide.SOUTH;
            for (Car c : e.cars) {
                add(c, ahead -> {
                    Pose p = geometry.onExit(e.side, e.node, Math.min(c.lane, e.lanes() - 1), ml,
                            Math.min(1.0, (c.pos + ahead) / length));
                    return leg ? pulledOver(p, e.node, c.pos + ahead) : p;
                });
            }
        }
        if (incident != null) {
            incident.addSymbols();
        }
        symbols.sort(Comparator.comparingLong(Symbol::id));
    }

    /**
     * Where a car crossing an intersection is. A left-turner waits square in its lane; once it
     * turns, its tail follows the path and its nose leads round, as a car's rear wheels track
     * inside its front ones, so a long vehicle does not swing its tail into the lane beside it.
     */
    private static Pose pose(PathMover m) {
        if (Double.isNaN(m.waitAt)) {
            return m.path.poseAt(m.dist);
        }
        return turnPose(m.path, m.waitAt, m.car.length(), m.dist);
    }

    /** Pose of a left-turner of a given length at a distance along its path. */
    private static Pose turnPose(Ramp path, double waitAt, double carLength, double dist) {
        Pose at = path.poseAt(dist);
        if (dist <= waitAt + 1e-6) {
            return new Pose(at.x(), at.y(), path.poseAt(0).headingDeg());
        }
        double half = carLength / 2;
        Pose rear = path.poseAt(dist - half);
        Pose nose = along(path, dist + Math.min(half, dist - waitAt));
        double span = Math.hypot(nose.x() - rear.x(), nose.y() - rear.y());
        if (span < 1e-6) {
            return at;
        }
        double ux = (nose.x() - rear.x()) / span;
        double uy = (nose.y() - rear.y()) / span;
        return new Pose(rear.x() + ux * half, rear.y() + uy * half, Math.toDegrees(Math.atan2(uy, ux)));
    }

    /** Pose at a distance along a path, carried on in a straight line beyond either end. */
    private static Pose along(Ramp path, double dist) {
        double over = dist < 0 ? dist : Math.max(0, dist - path.length());
        Pose p = path.poseAt(dist);
        if (over == 0) {
            return p;
        }
        double h = Math.toRadians(p.headingDeg());
        return new Pose(p.x() + over * Math.cos(h), p.y() + over * Math.sin(h), p.headingDeg());
    }

    /**
     * Adds a car's symbol at its drawing position; {@code at} gives its position on the square
     * layout, or that of a point a distance ahead of its middle. The tow truck on its way out
     * is three symbols in a row: the truck, the car on its bed and the car hitched behind.
     */
    private void add(Car c, DoubleFunction<Pose> at) {
        if (c.towing == null) {
            add(at.apply(0), c.kind, c.id, c.v < 0.5);
            return;
        }
        add(at.apply(SceneLayout.trainOffset(0)), c.kind, c.id, c.v < 0.5);
        for (int k = 0; k < c.towing.length; k++) {
            add(at.apply(SceneLayout.trainOffset(k + 1)), wreckKind(c.towing[k].kind), c.towing[k].id, c.v < 0.5);
        }
    }

    /** Adds a symbol at a position on the square layout: warped where a crossing is skewed. */
    private void add(Pose square, Kind kind, long id, boolean stopped) {
        Pose p = geometry.warp(square);
        symbols.add(new Symbol(p.x(), p.y(), p.headingDeg(), kind, id, stopped));
    }

    private static Kind wreckKind(Kind kind) {
        return kind == Kind.CAR_B || kind == Kind.WRECK_B ? Kind.WRECK_B : Kind.WRECK_A;
    }

    /** Traffic on a cross-street leg pulls over towards the curb for a police car or the tow truck. */
    private Pose pulledOver(Pose p, int node, double fromBox) {
        double level = incident == null ? 0 : incident.pull(node, p.y());
        if (level <= 0) {
            return p;
        }
        double shift = PULL_OVER * level * MapGeometry.pocketClosed(fromBox) * Math.signum(p.x() - geometry.nodeX(node));
        return new Pose(p.x() + shift, p.y(), p.headingDeg());
    }

    /** Where a car on an approach is drawn, part way between lanes while it changes lane. */
    private Pose approachPose(Approach t, Car c, int ml, double pos) {
        int lanes = t.lanes();
        Pose to = geometry.atDistance(t.node(), t.dir(), t.geoLane(Math.min(c.lane, lanes - 1)), ml, pos);
        if (c.shift >= 1) {
            return to;
        }
        Pose from = geometry.atDistance(t.node(), t.dir(), t.geoLane(Math.min(c.laneFrom, lanes - 1)), ml, pos);
        double e = c.shift * c.shift * (3 - 2 * c.shift);
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double hx = Math.cos(Math.toRadians(to.headingDeg()));
        double hy = Math.sin(Math.toRadians(to.headingDeg()));
        double tilt = Math.signum(hx * dy - hy * dx) * 10 * Math.sin(Math.PI * c.shift);
        return new Pose(from.x() + dx * e, from.y() + dy * e, to.headingDeg() + tilt);
    }

    /** Cars drawn against vehicles in the model, road by road, for diagnosing a failed test. */
    String census() {
        StringBuilder b = new StringBuilder();
        for (Approach t : approaches) {
            double model = t.link.queue() + t.link.inTransit();
            int slipping = slips.get(slipKey(t.node(), t.dir())).size();
            b.append(String.format("%d %s: drawn %d (+%d on slip), model %.0f (queue %.0f), credit %d%n", t.node(), t.dir(),
                    t.cars.size(), slipping, model, t.link.queue(), t.credit));
        }
        b.append("crossing ").append(crossing.size());
        int leaving = 0;
        for (ExitTrack e : exits) {
            leaving += e.cars.size();
        }
        return b.append(", leaving ").append(leaving).toString();
    }

    /** Where a symbol's car is in the picture's bookkeeping, for diagnosing a failed test. */
    String describe(long id) {
        for (Approach t : approaches) {
            for (Car c : t.cars) {
                if (c.id == id) {
                    return "approach " + t.node() + " " + t.dir() + " lane " + c.lane + " from " + c.laneFrom
                            + " shift " + c.shift + " pos " + c.pos + " v " + c.v + " plan " + c.plan
                            + (c.committed ? " committed" : "") + " of " + t.lanes() + " lanes";
                }
            }
        }
        for (Map.Entry<Integer, List<PathMover>> e : slips.entrySet()) {
            for (PathMover m : e.getValue()) {
                if (m.car.id == id) {
                    return "slip " + m.node + " " + m.from + " dist " + m.dist + " of " + m.length() + " v " + m.car.v
                            + (m.turning ? " merging" : " waited " + m.waited) + " into lane " + m.target.lane;
                }
            }
        }
        for (Map.Entry<Integer, List<PathMover>> e : ramps.entrySet()) {
            for (PathMover m : e.getValue()) {
                if (m.car.id == id) {
                    return "jughandle " + m.node + " " + m.from + " dist " + m.dist + " of " + m.length();
                }
            }
        }
        for (PathMover m : crossing) {
            if (m.car.id == id) {
                return "crossing " + m.node + " " + m.from + " lane " + m.fromLane + " " + m.turn + " dist " + m.dist
                        + " of " + m.length() + " v " + m.car.v + " waitAt " + m.waitAt + (m.turning ? " turning" : "")
                        + " into lane " + m.target.lane + (m.target.link != null ? " of a link" : " of an exit");
            }
        }
        for (ExitTrack e : exits) {
            for (Car c : e.cars) {
                if (c.id == id) {
                    return "exit " + e.side + " " + e.node + " lane " + c.lane + " pos " + c.pos + " v " + c.v;
                }
            }
        }
        return "gone";
    }

    /** Deterministic pseudo-random value in [0, 1) from two integers. */
    private static double pick(long a, long b, long salt) {
        long h = a * 0x9E3779B97F4A7C15L + b * 0xC2B2AE3D27D4EB4FL + salt;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return (h >>> 11) * 0x1.0p-53;
    }

    private static Kind kind(long id) {
        double r = pick(id, 17, 5);
        if (r < 0.12) {
            return Kind.TRUCK;
        }
        return r < 0.56 ? Kind.CAR_A : Kind.CAR_B;
    }

    /** Left-turners stopped at their waiting point in the middle of an intersection, for tests. */
    List<Pose> waitingLeftTurners() {
        List<Pose> out = new ArrayList<>();
        for (PathMover m : crossing) {
            if (!Double.isNaN(m.waitAt) && !m.turning && m.dist >= m.waitAt - 1 && m.car.v < 0.5) {
                out.add(m.path.poseAt(m.dist));
            }
        }
        return out;
    }

    /** Symbols to draw this frame, ordered by id. */
    public List<Symbol> symbols() {
        return Collections.unmodifiableList(symbols);
    }

    /**
     * Symbols placed a fraction of a tick after the previous tick: {@code alpha} 0 gives the
     * previous tick, 1 the current one. Ticks are a whole second of traffic, so drawing only
     * whole ticks makes cars jump; drawing between them lets the screen repaint at its own rate.
     * A car that is new this tick, or that moved further than any car can drive in one tick,
     * is drawn where it is now. Ordered by id, like {@link #symbols()}.
     */
    public List<Symbol> symbols(double alpha) {
        if (alpha >= 1 || previous.isEmpty()) {
            return symbols();
        }
        double a = Math.max(0, alpha);
        List<Symbol> out = new ArrayList<>(symbols.size());
        int j = 0;
        for (Symbol s : symbols) {
            while (j < previous.size() && previous.get(j).id() < s.id()) {
                j++;
            }
            Symbol p = j < previous.size() && previous.get(j).id() == s.id() ? previous.get(j) : null;
            if (p == null || Math.hypot(s.x() - p.x(), s.y() - p.y()) > MAX_GLIDE) {
                out.add(s);
                continue;
            }
            double turn = ((s.headingDeg() - p.headingDeg()) % 360 + 540) % 360 - 180;
            out.add(new Symbol(p.x() + (s.x() - p.x()) * a, p.y() + (s.y() - p.y()) * a,
                    p.headingDeg() + turn * a, s.kind(), s.id(), s.queued()));
        }
        return out;
    }

    public List<Overflow> overflows() {
        return Collections.unmodifiableList(overflows);
    }

    public MapGeometry geometry() {
        return geometry;
    }
}

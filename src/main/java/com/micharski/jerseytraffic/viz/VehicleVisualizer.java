package com.micharski.jerseytraffic.viz;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.Link;
import com.micharski.jerseytraffic.sim.Movement;
import com.micharski.jerseytraffic.sim.SignalTiming;
import com.micharski.jerseytraffic.viz.MapGeometry.ExitSide;
import com.micharski.jerseytraffic.viz.MapGeometry.Pose;
import com.micharski.jerseytraffic.viz.MapGeometry.Ramp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Turns the flow model's volumes into vehicle symbols to draw. The simulation has no cars;
 * this class invents just enough of them to show what the numbers are doing, and never feeds
 * anything back. Plain Java, deterministic, safe to run without a display.
 *
 * <p>Every symbol stands for {@link #VEHICLES_PER_SYMBOL} vehicles and keeps its identity for its
 * whole trip across the map:
 * <ol>
 *   <li>it appears at the edge of the map when that many vehicles have entered there in the model,
 *       and is given a movement (through, right, left, or jughandle) in the model's proportions
 *       for that approach, so it knows where it is going before it gets there;</li>
 *   <li>it drives like a car: it accelerates and brakes at fixed rates, keeps its distance from
 *       the car ahead, brakes to turning speed before a turn, and stops for a red light unless it
 *       is too close to stop. The model's discharge count is the permit to cross the stop line;</li>
 *   <li>left-turners at a signal pull into the middle of the intersection and wait there until
 *       oncoming traffic clears, as drivers do. Cars wait for crossing traffic to clear the box
 *       before entering, and do not enter when the road beyond is full;</li>
 *   <li>at a roundabout, cars yield to circulating traffic and drive round the island
 *       counter-clockwise;</li>
 *   <li>state-route left-turners at a signal leave by the jughandle, merge into the cross street
 *       and cross from there;</li>
 *   <li>it is removed only when it drives off the edge of the map.</li>
 * </ol>
 * So a symbol never vanishes in a queue, on a road, or inside an intersection.
 */
public final class VehicleVisualizer {

    /** Flow-model vehicles represented by one symbol. */
    public static final double VEHICLES_PER_SYMBOL = 3.0;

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
    /** Speed when merging from a jughandle into the cross street. */
    static final double MERGE_SPEED = 4.0 * W;
    static final double ROUNDABOUT_SPEED = 8.0 * W;
    /** Speed a car slows to at a roundabout's yield line while it looks for a gap. */
    static final double YIELD_SPEED = 3.0 * W;
    /** Time gap in oncoming traffic a left-turner accepts. */
    static final double GAP_SECONDS = 6.0;
    /** Distance travelled while changing lanes. */
    private static final double LANE_CHANGE_LENGTH = 70;
    /** A car waiting this long at the end of a jughandle is let in by the cross-street traffic. */
    private static final int MERGE_PRIORITY_TICKS = 6;

    /** Which sprite a symbol uses. */
    public enum Kind { CAR_A, CAR_B, TRUCK }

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

        Car(long id, Kind kind) {
            this.id = id;
            this.kind = kind;
        }
    }

    /** Where a car crossing an intersection goes next: a lane of a road beyond, at a distance along it. */
    private record Target(Approach link, ExitTrack exit, int lane, Movement nextPlan, double offset) {
    }

    /** A car following a fixed path: through an intersection, round a roundabout, or along a jughandle. */
    private static final class PathMover {
        final Car car;
        final int node;
        final Direction from;
        final int fromLane;
        final Ramp path;
        final double cap;
        /** Distance along the path where a left-turner waits for oncoming traffic, or NaN. */
        final double waitAt;
        /** Length of the opening stretch that the next car from the same lane follows it along. */
        final double shared;
        final Target target;
        final boolean ramp;
        double dist;
        int waited;
        /** A left-turner that has seen its gap and left the waiting point. */
        boolean turning;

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

        int lanes() {
            return Math.max(1, Math.min(lastIn.length, link.lanes()));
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

        /** Distance between queued symbols in one lane: exactly the model's queue length per symbol. */
        double spacing() {
            return VEHICLES_PER_SYMBOL * sim.config().jamSpacingMeters() * drawn() / link.lengthM();
        }

        boolean hasRamp() {
            return dir().isArterial() && signal(node());
        }

        /** Where the front car stops: the stop line, or the edge of the circle at a roundabout. */
        double stopPos(int lane) {
            if (signal(node())) {
                return 0;
            }
            int ml = mainLanes(node());
            Pose p = geometry.atDistance(node(), dir(), lane, ml, 0);
            return MapGeometry.distanceToLeaveCircle(p, -1, geometry.nodeX(node()), 0,
                    MapGeometry.roundaboutRadius(ml) + 2);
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

        /** Right-turners and jughandle users keep to the kerb lane, left-turners to the inside. */
        int laneFor(Movement plan) {
            int lanes = lanes();
            return switch (plan) {
                case RIGHT, JUGHANDLE -> lanes - 1;
                case LEFT -> 0;
                case THROUGH -> laneCursor++ % lanes;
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
                boolean inLane = c.lane == lane || c.shift < 0.6 && c.laneFrom == lane;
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
    /** Cars in intersections, oldest first. */
    private final List<PathMover> crossing = new ArrayList<>();
    private final List<ExitTrack> exits = new ArrayList<>();
    /** Per intersection, the road beyond each side: an approach of the next intersection or an exit leg. */
    private final Approach[][] beyondLink;
    private final ExitTrack[][] beyondExit;
    private final List<Symbol> symbols = new ArrayList<>();
    private final List<Overflow> overflows = new ArrayList<>();
    private final double spacing;
    /** Fastest speed seen entering each movement at a signal, for tests. */
    final double[] fastestEntry = new double[Movement.values().length];
    private long nextId = 1;
    private long lastTick;

    public VehicleVisualizer(FlowSimulation sim, MapGeometry geometry) {
        this.sim = sim;
        this.geometry = geometry;
        this.spacing = VEHICLES_PER_SYMBOL * sim.config().jamSpacingMeters() * W;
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
        }
        lastTick = sim.now();
        rebuild();
    }

    private Approach approach(int node, Direction d) {
        return byLink.get(sim.approach(node, d).id());
    }

    private boolean signal(int node) {
        return sim.control(node) == FlowSimulation.Control.SIGNAL;
    }

    private int mainLanes(int node) {
        return sim.approach(node, Direction.EB).lanes();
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
        double sp = t.spacing();
        for (int k = 0; k < queued; k++) {
            Car c = newCar();
            c.plan = stopLinePlan(t, t.assignPlan());
            c.lane = k % lanes;
            c.pos = t.stopPos(c.lane) + (k / lanes) * sp;
            t.cars.add(c);
        }
        int moving = (int) Math.round(l.inTransit() / VEHICLES_PER_SYMBOL);
        double back = Math.ceil(queued / (double) lanes) * sp + sp;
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
        long now = sim.now();
        int dt = (int) Math.max(0, now - lastTick);
        lastTick = now;
        if (dt > 0) {
            for (Approach t : approaches) {
                credit(t);
            }
            for (int step = 0; step < dt; step++) {
                updateMergeHolds();
                for (Approach t : approaches) {
                    move(t);
                }
                moveRamps();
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
            c.pos = last == null ? t.drawn() : Math.max(t.drawn(), last.pos + t.spacing());
            c.v = last == null ? t.freeSpeed() : Math.min(t.freeSpeed(), last.v);
            t.cars.add(c);
        }
        while (l.cumulativeServed() - t.servedDone >= VEHICLES_PER_SYMBOL) {
            t.servedDone += VEHICLES_PER_SYMBOL;
            t.credit++;
        }
        // Never bank more permits than there are cars to use them.
        int waiting = 0;
        for (Car c : t.cars) {
            if (!c.committed && c.plan != Movement.JUGHANDLE) {
                waiting++;
            }
        }
        t.credit = Math.min(t.credit, waiting);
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

    private static double brakingDistance(double v) {
        return v * v / (2 * BRAKE);
    }

    // ------------------------------------------------------------------ approaches

    /** One tick on an approach: drive, follow, brake for the light or a turn, turn off, or cross. */
    private void move(Approach t) {
        int node = t.node();
        Direction d = t.dir();
        int lanes = t.lanes();
        double sp = t.spacing();
        boolean ramped = t.hasRamp();
        double holdPos = MapGeometry.RAMP_JOIN + sp * 1.6;
        Car[] ahead = new Car[lanes];
        t.cars.sort(Comparator.comparingDouble(c -> c.pos));
        for (Iterator<Car> it = t.cars.iterator(); it.hasNext(); ) {
            Car c = it.next();
            c.lane = Math.min(c.lane, lanes - 1);
            // Measures can change an intersection under a car: keep its plan possible.
            if (c.plan == Movement.JUGHANDLE && (!ramped || c.pos < MapGeometry.RAMP_DIVERGE - 1)) {
                c.plan = ramped ? Movement.THROUGH : Movement.LEFT;
                c.target = null;
            } else if (c.plan == Movement.LEFT && ramped) {
                c.plan = c.pos > MapGeometry.RAMP_DIVERGE ? Movement.JUGHANDLE : Movement.THROUGH;
                c.target = null;
            }
            changeLaneIfNeeded(t, c, ahead);
            Car lead = ahead[c.lane];
            double limit = Math.min(c.v + ACCEL, t.freeSpeed());
            double floor = -Double.MAX_VALUE;
            double stop = t.stopPos(c.lane);
            if (lead != null) {
                limit = Math.min(limit, safeSpeed(c.pos - lead.pos - sp, lead.v));
                floor = lead.pos + sp;
            } else {
                PathMover m = t.lastIn[c.lane];
                if (m != null && crossing.contains(m) && m.dist < m.shared) {
                    double leadPos = stop - m.dist;
                    limit = Math.min(limit, safeSpeed(c.pos - leadPos - sp, m.car.v));
                    floor = leadPos + sp;
                }
            }
            boolean rampOpen = false;
            if (c.plan == Movement.JUGHANDLE) {
                rampOpen = rampHasRoom(node, d);
                double toDiverge = c.pos - MapGeometry.RAMP_DIVERGE;
                if (toDiverge >= 0) {
                    limit = Math.min(limit, safeSpeed(toDiverge, rampOpen ? RAMP_SPEED : 0));
                    if (!rampOpen) {
                        floor = Math.max(floor, MapGeometry.RAMP_DIVERGE);
                    }
                }
            } else {
                double toLine = c.pos - stop;
                // At a signal a driver decides while there is still room to stop; at a roundabout,
                // slows to yield speed and judges the gap at the line.
                boolean roundabout = !signal(node);
                double zone = roundabout ? c.v + ACCEL + 2 : brakingDistance(c.v + ACCEL) + c.v + ACCEL + 4;
                if (!c.committed && (lead == null || lead.committed) && toLine <= zone) {
                    decide(t, c, toLine);
                }
                if (!c.committed) {
                    limit = Math.min(limit, safeSpeed(toLine, roundabout && toLine > zone ? YIELD_SPEED : 0));
                    floor = Math.max(floor, Math.min(c.pos, stop));
                } else {
                    limit = Math.min(limit, safeSpeed(toLine, entrySpeed(t, c)));
                }
            }
            if (t.mergeHold && c.lane == 0 && c.pos > holdPos) {
                limit = Math.min(limit, safeSpeed(c.pos - holdPos, 0));
                floor = Math.max(floor, holdPos);
            }
            double v = Math.max(0, limit);
            double next = Math.max(c.pos - v, Math.min(c.pos, floor));
            c.v = c.pos - next;
            c.pos = next;
            if (c.shift < 1) {
                c.shift = Math.min(1, c.shift + Math.max(c.v, 1.5) / LANE_CHANGE_LENGTH);
            }
            if (c.plan == Movement.JUGHANDLE && rampOpen && c.pos <= MapGeometry.RAMP_DIVERGE
                    && c.lane == lanes - 1 && c.shift >= 1) {
                it.remove();
                enterRamp(t, c);
                continue;
            }
            if (c.plan != Movement.JUGHANDLE && c.committed && c.pos <= stop) {
                it.remove();
                enterIntersection(t, c, stop);
                continue;
            }
            ahead[c.lane] = c;
            if (c.shift < 0.6) {
                ahead[Math.min(c.laneFrom, lanes - 1)] = c;   // still half in the old lane: followers there keep behind it
            }
        }
    }

    /** Lane a car needs for its movement: the kerb lane to turn right or take the jughandle, the inside lane to turn left. */
    private static int neededLane(Approach t, Car c) {
        return switch (c.plan) {
            case RIGHT, JUGHANDLE -> t.lanes() - 1;
            case LEFT -> 0;
            case THROUGH -> c.lane;
        };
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
        if (want == c.lane) {
            return;
        }
        double decisionPoint = c.plan == Movement.JUGHANDLE ? MapGeometry.RAMP_DIVERGE : t.stopPos(c.lane);
        double roadLeft = c.pos - decisionPoint;
        if (roadLeft < LANE_CHANGE_LENGTH * 0.8 || c.committed) {
            if (roadLeft < LANE_CHANGE_LENGTH * 0.8) {
                c.plan = Movement.THROUGH;          // missed the turn: go straight on
                c.target = null;
            }
            return;
        }
        if (c.shift < 1) {
            return;
        }
        int to = c.lane + (want > c.lane ? 1 : -1);
        double sp = t.spacing();
        for (Car o : t.cars) {
            if (o == c || o.lane != to && !(o.shift < 1 && o.laneFrom == to)) {
                continue;
            }
            double ahead2 = c.pos - o.pos;           // positive when o is in front
            if (ahead2 > -sp * 1.1 - Math.max(0, o.v - c.v) * 2 && ahead2 < sp * 1.1) {
                return;                              // no gap
            }
        }
        c.laneFrom = c.lane;
        c.lane = to;
        c.shift = 0;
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
        if (signal) {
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
        if (signal && laneBlockedByLeftTurner(t, c.lane, c)) {
            return;                                  // wait at the line behind a car turning left
        }
        // Running ahead of the model by more than a car per lane would let the picture drift from it.
        if (t.credit <= -t.lanes()) {
            return;
        }
        if (c.target == null) {
            c.target = chooseTarget(t, c);           // chosen once, so the shares beyond stay exact
        }
        Target target = c.target;
        if (!hasRoom(target)) {
            return;                                  // don't block the box
        }
        // A car caught inside the circle when an intersection becomes a roundabout just leaves.
        if (signal ? !boxClearOfCrossTraffic(node, d) || leftTurnUnderway(node, opposite(d))
                : toLine >= 0 && !roundaboutGap(t, c)) {
            return;
        }
        if (mergingIntoBusyLane(t, c, target)) {
            return;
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
            int lane = landingLane(c, link.lanes());
            if (roundabout) {
                Pose start = geometry.atDistance(link.node(), link.dir(), lane, mainLanes(link.node()), link.drawn());
                offset = MapGeometry.distanceToLeaveCircle(start, 1, geometry.nodeX(node), 0,
                        MapGeometry.roundaboutRadius(ml) + 2);
            }
            return new Target(link, null, lane, next, offset);
        }
        ExitTrack exit = beyondExit[node][side.ordinal()];
        int lane = landingLane(c, exit.lanes());
        if (roundabout) {
            Pose start = geometry.onExit(exit.side, exit.node, lane, ml, 0);
            offset = MapGeometry.distanceToLeaveCircle(start, 1, geometry.nodeX(node), 0,
                    MapGeometry.roundaboutRadius(ml) + 2);
        }
        return new Target(null, exit, lane, null, offset);
    }

    /**
     * Lane a car lands in beyond the intersection: through traffic keeps its lane, so paths
     * never cross; a right turn ends in the kerb lane and a left turn in the inside lane.
     */
    private static int landingLane(Car c, int lanes) {
        int n = Math.max(1, lanes);
        return switch (c.plan) {
            case RIGHT -> n - 1;
            case LEFT, JUGHANDLE -> 0;
            case THROUGH -> Math.min(c.lane, n - 1);
        };
    }

    /** Pose where a car leaving the intersection lands on the road beyond. */
    private Pose targetPose(Target target) {
        if (target.link != null) {
            Approach l = target.link;
            return geometry.atDistance(l.node(), l.dir(), target.lane, mainLanes(l.node()), l.drawn() - target.offset);
        }
        ExitTrack e = target.exit;
        return geometry.onExit(e.side, e.node, target.lane, mainLanes(e.node), target.offset / e.length());
    }

    /**
     * True if the lane beyond has room for this car as well as every car already on its way
     * there through the intersection.
     */
    private boolean hasRoom(Target target) {
        int bound = 1;
        for (PathMover m : crossing) {
            if (!m.ramp && m.target.lane == target.lane && m.target.link == target.link && m.target.exit == target.exit) {
                bound++;
            }
        }
        if (target.link != null) {
            double entry = target.link.drawn() - target.offset;
            return target.link.lastPos(target.lane) <= entry - target.link.spacing() * bound;
        }
        Car last = target.exit.last(target.lane);
        return last == null || last.pos >= target.offset + spacing * bound;
    }

    /**
     * At a signal: nothing from the crossing street is still in the intersection, or about to
     * enter it (a car that went through on yellow).
     */
    private boolean boxClearOfCrossTraffic(int node, Direction d) {
        for (PathMover m : crossing) {
            if (m.node == node && m.from.isArterial() != d.isArterial() && m.inBox()) {
                return false;
            }
        }
        Direction[] crossingStreet = d.isArterial()
                ? new Direction[] {Direction.NB, Direction.SB} : new Direction[] {Direction.EB, Direction.WB};
        for (Direction o : crossingStreet) {
            Approach a = approach(node, o);
            for (Car c : a.cars) {
                if (c.committed && c.pos - a.stopPos(c.lane) < c.v * 3 + spacing) {
                    return false;
                }
            }
        }
        return true;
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
        for (Car c : t.cars) {
            if (c != self && c.lane == lane && c.plan == Movement.LEFT && c.committed && c.pos < self.pos) {
                return true;
            }
        }
        return false;
    }

    /**
     * True if another car, from a different lane or street, is crossing the intersection into
     * the same lane this car would land in: wait so the two never meet in the box (a lane drop
     * after a widening, for example).
     */
    private boolean mergingIntoBusyLane(Approach t, Car c, Target target) {
        for (PathMover m : crossing) {
            if (m.node != t.node() || m.ramp || !m.inBox() || m.target.lane != target.lane
                    || m.target.link != target.link || m.target.exit != target.exit) {
                continue;
            }
            if (m.from != t.dir() || m.fromLane != c.lane) {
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
        Pose a = geometry.atDistance(node, t.dir(), c.lane, mainLanes(node), t.stopPos(c.lane));
        return circleClearAt(node, a, null);
    }

    /** No car on the circle at or just upstream of where a car entering at {@code a} joins it. */
    private boolean circleClearAt(int node, Pose a, PathMover self) {
        double cx = geometry.nodeX(node);
        double r = MapGeometry.roundaboutRadius(mainLanes(node));
        double entry = Math.toDegrees(Math.atan2(a.y(), a.x() - cx));
        for (PathMover m : crossing) {
            if (m.node != node || m == self || self != null && m.dist < m.shared) {
                continue;
            }
            Pose p = m.path.poseAt(m.dist);
            if (Math.hypot(p.x() - cx, p.y()) > r * 1.15) {
                continue;
            }
            double delta = wrap(Math.toDegrees(Math.atan2(p.y(), p.x() - cx)) - entry);
            // Circulation runs towards smaller angles, so cars at larger angles are on their way here;
            // a car just ahead (including one that entered from the next lane) must have moved on.
            if (delta > -28 && delta < 80) {
                return false;
            }
        }
        return true;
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
        Pose a = geometry.atDistance(node, from, c.lane, ml, stop);
        Target target = c.target != null ? c.target : chooseTarget(t, c);
        Pose b = targetPose(target);
        Ramp path;
        double cap;
        double waitAt = Double.NaN;
        double shared;
        if (!signal(node)) {
            path = roundaboutPath(a, b, geometry.nodeX(node), MapGeometry.circulatingRadius(ml));
            cap = ROUNDABOUT_SPEED;
            shared = Math.min(path.length(), 30);
        } else if (c.plan == Movement.LEFT) {
            // Pull forward to just past the middle of the intersection, then turn. Opposing
            // left-turners wait side by side there and turn in front of each other.
            double toMiddle = Math.abs(from.isArterial() ? a.x() - geometry.nodeX(node) : a.y())
                    + MapGeometry.LANE * 0.4;
            path = leftTurnPath(a, Math.max(4, toMiddle), b);
            waitAt = Math.max(4, toMiddle);
            cap = LEFT_TURN_SPEED;
            shared = waitAt + spacing * 0.5;
        } else if (c.plan == Movement.RIGHT) {
            path = turnPath(a, b);
            cap = RIGHT_TURN_SPEED;
            shared = path.length() * 0.35;
        } else {
            path = turnPath(a, b);
            cap = t.freeSpeed();
            shared = path.length();
        }
        PathMover m = new PathMover(c, node, from, c.lane, path, cap, waitAt, shared, target, false);
        m.dist = Math.max(0, stop - c.pos);
        if (signal(node)) {
            fastestEntry[c.plan.ordinal()] = Math.max(fastestEntry[c.plan.ordinal()], c.v);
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
    private static Ramp roundaboutPath(Pose a, Pose b, double cx, double radius) {
        double from = Math.atan2(a.y(), a.x() - cx);
        double to = Math.atan2(b.y(), b.x() - cx);
        double span = from - to;                     // counter-clockwise on screen: angles fall
        while (span <= 0) {
            span += 2 * Math.PI;
        }
        while (span > 2 * Math.PI) {
            span -= 2 * Math.PI;
        }
        double ease = Math.min(Math.toRadians(12), span / 3);
        double in = from - ease;
        double out = from - span + ease;
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[] {a.x(), a.y()});
        int steps = Math.max(3, (int) Math.ceil((in - out) / Math.toRadians(12)));
        for (int i = 0; i <= steps; i++) {
            double ang = in + (out - in) * i / steps;
            pts.add(new double[] {cx + radius * Math.cos(ang), radius * Math.sin(ang)});
        }
        pts.add(new double[] {b.x(), b.y()});
        return new Ramp(pts, pts.size());
    }

    /** Moves cars through intersections; each one joins the road beyond when it gets there. */
    private void moveCrossing() {
        for (int i = 0; i < crossing.size(); i++) {
            PathMover m = crossing.get(i);
            double length = m.length();
            double limit = Math.min(m.car.v + ACCEL, m.cap);
            double ceiling = Double.MAX_VALUE;
            // Follow the car ahead from the same lane while it is still on the shared stretch.
            for (int j = i - 1; j >= 0; j--) {
                PathMover lead = crossing.get(j);
                if (lead.node == m.node && lead.from == m.from && lead.fromLane == m.fromLane) {
                    if (lead.dist < lead.shared) {
                        limit = Math.min(limit, safeSpeed(lead.dist - m.dist - spacing, lead.car.v));
                        ceiling = Math.min(ceiling, lead.dist - spacing);
                    }
                    break;
                }
            }
            // A car just ahead going the same way: one queued at an exit, one ahead on the circle.
            // (Crossing conflicts are settled by right of way before a car enters.)
            Pose here = m.path.poseAt(m.dist);
            double hx = Math.cos(Math.toRadians(here.headingDeg()));
            double hy = Math.sin(Math.toRadians(here.headingDeg()));
            for (PathMover x : crossing) {
                if (x == m || x.node != m.node) {
                    continue;
                }
                Pose there = x.path.poseAt(x.dist);
                double dx = there.x() - here.x();
                double dy = there.y() - here.y();
                double along = dx * hx + dy * hy;
                double lateral = Math.abs(dy * hx - dx * hy);
                double sameWay = Math.cos(Math.toRadians(there.headingDeg() - here.headingDeg()));
                if (sameWay > 0.7 && along > 0 && along < spacing * 2 + m.car.v * 2 && lateral < MapGeometry.LANE * 0.55) {
                    double gap = along - MapGeometry.VEHICLE_LENGTH * 1.15;
                    double theirs = x.car.v * sameWay;
                    limit = Math.min(limit, safeSpeed(gap, theirs));
                    ceiling = Math.min(ceiling, m.dist + Math.max(0, gap));
                }
            }
            // A left-turner edges up to the middle and waits there until oncoming traffic has cleared.
            if (!Double.isNaN(m.waitAt) && !m.turning) {
                boolean oncoming = oncomingTraffic(m);
                if (!oncoming && m.dist >= m.waitAt - CREEP_SPEED - 1) {
                    m.turning = true;
                } else {
                    limit = Math.min(limit, safeSpeed(m.waitAt - m.dist, oncoming ? 0 : CREEP_SPEED));
                    ceiling = Math.min(ceiling, m.waitAt);
                }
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

    /** Free distance beyond the end of a path before the last car on the road ahead, and that car's speed. */
    private Room roomBeyond(PathMover m) {
        Target target = m.target;
        if (target.link != null) {
            Car last = target.link.last(target.lane);
            if (last == null) {
                return new Room(Double.MAX_VALUE / 4, 0);
            }
            double entry = target.link.drawn() - target.offset;
            return new Room(entry - last.pos - target.link.spacing(), last.v);
        }
        Car last = target.exit.last(target.lane);
        if (last == null) {
            return new Room(Double.MAX_VALUE / 4, 0);
        }
        return new Room(last.pos - target.offset - spacing, last.v);
    }

    /** Puts a car that has crossed the intersection onto the road beyond. */
    private void land(PathMover m, double overshoot) {
        Car c = m.car;
        Target target = m.target;
        c.lane = target.lane;
        c.shift = 1;
        if (target.link != null) {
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
        SignalTiming.Phase phase = sim.phase(m.node);
        boolean green = o.isArterial() ? phase.mainDischarges() : phase.crossDischarges();
        for (Car c : on.cars) {
            if (c.plan == Movement.JUGHANDLE) {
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
            if (green && toLine < Math.max(c.v, on.freeSpeed() * 0.5) * GAP_SECONDS) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ jughandles

    private static int rampKey(int node, Direction arterial) {
        return node * 2 + (arterial == Direction.EB ? 0 : 1);
    }

    private boolean rampHasRoom(int node, Direction arterial) {
        List<PathMover> list = ramps.get(rampKey(node, arterial));
        return list.isEmpty() || list.get(list.size() - 1).dist >= spacing;
    }

    private void enterRamp(Approach t, Car c) {
        int node = t.node();
        Direction d = t.dir();
        Ramp path = geometry.ramp(node, d, mainLanes(node));
        Approach into = approach(node, MapGeometry.rampTarget(d));
        Target target = new Target(into, null, 0, null, 0);
        PathMover m = new PathMover(c, node, d, c.lane, path, RAMP_SPEED, Double.NaN, 0, target, true);
        m.dist = MapGeometry.RAMP_DIVERGE - c.pos;
        c.committed = false;
        ramps.get(rampKey(node, d)).add(m);
    }

    /** Cross-street traffic lets a jughandle car in once it has waited a few seconds. */
    private void updateMergeHolds() {
        for (Approach t : approaches) {
            t.mergeHold = false;
        }
        for (int node = 0; node < sim.size(); node++) {
            for (Direction arterial : new Direction[] {Direction.EB, Direction.WB}) {
                for (PathMover m : ramps.get(rampKey(node, arterial))) {
                    if (m.waited > MERGE_PRIORITY_TICKS || m.dist > m.path.roadwayLength() + 0.5) {
                        approach(node, MapGeometry.rampTarget(arterial)).mergeHold = true;
                    }
                }
            }
        }
    }

    /** Jughandle traffic drives round the ramp, slows, and merges into the cross street when there is a gap. */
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
                        limit = Math.min(limit, safeSpeed(lead.dist - m.dist - spacing, lead.car.v));
                        ceiling = lead.dist - spacing;
                    }
                    // Wait at the edge of the cross street; once out on it, the merge is under way.
                    double edge = m.path.roadwayLength();
                    boolean gap = m.dist > edge + 0.5 || mergeGap(target, node, arterial);
                    if (gap) {
                        limit = Math.min(limit, safeSpeed(length - m.dist, MERGE_SPEED));
                    } else {
                        limit = Math.min(limit, safeSpeed(edge - m.dist, 0));
                        ceiling = Math.min(ceiling, edge);
                    }
                    double v = Math.max(0, limit);
                    double next = Math.max(m.dist, Math.min(m.dist + v, ceiling));
                    m.car.v = next - m.dist;
                    m.dist = next;
                    if (!gap && m.dist >= edge - 1e-9) {
                        m.waited++;
                    }
                    if (m.dist >= length - 1e-9) {
                        if (gap) {
                            it.remove();
                            Car c = m.car;
                            c.lane = 0;
                            c.shift = 1;
                            c.pos = MapGeometry.RAMP_JOIN - (m.dist - length);
                            c.plan = stopLinePlan(target, target.assignPlan());
                            target.cars.add(c);
                            continue;
                        }
                    }
                    lead = m;
                }
            }
        }
    }

    /**
     * True if a jughandle car can turn into the cross street now: a gap in the lane it joins, and
     * no traffic leaving on the near side of the cross street, which it crosses on the way.
     */
    private boolean mergeGap(Approach target, int node, Direction arterial) {
        double join = MapGeometry.RAMP_JOIN;
        double sp = target.spacing();
        for (Car c : target.cars) {
            if (c.lane == 0 && c.pos > join - sp * 0.9 && c.pos < join + sp + c.v * 1.5) {
                return false;
            }
        }
        ExitTrack leg = beyondExit[node][(arterial == Direction.EB ? ExitSide.SOUTH : ExitSide.NORTH).ordinal()];
        for (Car c : leg.cars) {
            if (c.pos > join - sp - c.v * 5 && c.pos < join + sp) {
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
            double barrier = mergeCrossing(e) ? MapGeometry.RAMP_JOIN - spacing : Double.NaN;
            for (Iterator<Car> it = e.cars.iterator(); it.hasNext(); ) {
                Car c = it.next();
                c.lane = Math.min(c.lane, lanes - 1);
                double limit = Math.min(c.v + ACCEL, free);
                Car lead = ahead[c.lane];
                if (!Double.isNaN(barrier) && c.pos < barrier) {
                    limit = Math.min(limit, safeSpeed(barrier - c.pos, 0));   // let the jughandle car across
                }
                double next = c.pos + Math.max(0, limit);
                if (lead != null) {
                    limit = Math.min(limit, safeSpeed(lead.pos - c.pos - spacing, lead.v));
                    next = Math.min(c.pos + Math.max(0, limit), lead.pos - spacing);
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
            if (m.dist > m.path.roadwayLength() + 0.5) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ drawing

    /** Rebuilds the drawable symbol list from the tracked state. */
    private void rebuild() {
        symbols.clear();
        overflows.clear();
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
                Pose p = approachPose(t, c, ml);
                symbols.add(new Symbol(p.x(), p.y(), p.headingDeg(), c.kind, c.id, c.v < 0.5));
            }
            if (hidden > 0) {
                Pose edge = geometry.atDistance(node, t.dir(), 0, ml, drawn);
                overflows.add(new Overflow(edge.x(), edge.y(), edge.headingDeg(), hidden * VEHICLES_PER_SYMBOL));
            }
        }
        for (List<PathMover> list : ramps.values()) {
            for (PathMover m : list) {
                Pose p = m.path.poseAt(m.dist);
                symbols.add(new Symbol(p.x(), p.y(), p.headingDeg(), m.car.kind, m.car.id, m.car.v < 0.5));
            }
        }
        for (PathMover m : crossing) {
            Pose p = m.path.poseAt(m.dist);
            symbols.add(new Symbol(p.x(), p.y(), p.headingDeg(), m.car.kind, m.car.id, m.car.v < 0.5));
        }
        for (ExitTrack e : exits) {
            int ml = mainLanes(e.node);
            double length = e.length();
            for (Car c : e.cars) {
                Pose p = geometry.onExit(e.side, e.node, Math.min(c.lane, e.lanes() - 1), ml,
                        Math.min(1.0, c.pos / length));
                symbols.add(new Symbol(p.x(), p.y(), p.headingDeg(), c.kind, c.id, c.v < 0.5));
            }
        }
        symbols.sort(Comparator.comparingLong(Symbol::id));
    }

    /** Where a car on an approach is drawn, part way between lanes while it changes lane. */
    private Pose approachPose(Approach t, Car c, int ml) {
        int lanes = t.lanes();
        Pose to = geometry.atDistance(t.node(), t.dir(), Math.min(c.lane, lanes - 1), ml, c.pos);
        if (c.shift >= 1) {
            return to;
        }
        Pose from = geometry.atDistance(t.node(), t.dir(), Math.min(c.laneFrom, lanes - 1), ml, c.pos);
        double e = c.shift * c.shift * (3 - 2 * c.shift);
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double hx = Math.cos(Math.toRadians(to.headingDeg()));
        double hy = Math.sin(Math.toRadians(to.headingDeg()));
        double tilt = Math.signum(hx * dy - hy * dx) * 10 * Math.sin(Math.PI * c.shift);
        return new Pose(from.x() + dx * e, from.y() + dy * e, to.headingDeg() + tilt);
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

    public List<Overflow> overflows() {
        return Collections.unmodifiableList(overflows);
    }

    public MapGeometry geometry() {
        return geometry;
    }
}

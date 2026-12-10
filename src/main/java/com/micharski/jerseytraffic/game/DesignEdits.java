package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.RightHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.Turn;
import java.util.ArrayList;
import java.util.List;

/**
 * The single steps a player takes in the road editor, each turning one design into the next:
 * add or drop a lane, pull out or push back a turn bay, add a slip lane, hang a different
 * signal head, change a stage. Every step keeps the design buildable where it can (a head that
 * needs a bay brings one with it; a bay that goes takes its head with it), so the only problems
 * left for the player are the ones worth thinking about: which movements run together.
 *
 * <p>Nothing here touches a session: the editor keeps the result as a draft and orders it with
 * {@link GameCommand.Redesign}.
 */
public final class DesignEdits {

    /** Length of a bay that an edit has to create without being told how long, metres. */
    public static final int DEFAULT_BAY_M = 45;
    /** Bay lengths move in steps of this many metres. */
    public static final int STEP_M = 5;

    private DesignEdits() {
    }

    /** Longest turn bay that fits an approach of this length, metres. */
    public static int maxBay(double approachLengthM) {
        int room = (int) Math.floor((approachLengthM - 40) / STEP_M) * STEP_M;
        return Math.max(0, Math.min(IntersectionDesign.MAX_BAY_M, room));
    }

    /**
     * A bay length from a free one (a drag along the road): nothing if it is pushed back to
     * within 10 m of the stop line, otherwise the nearest step between the shortest and the
     * longest bay that fit.
     */
    public static int snapBay(double metres, double approachLengthM) {
        int max = maxBay(approachLengthM);
        if (metres < 10 || max < IntersectionDesign.MIN_BAY_M) {
            return 0;
        }
        int stepped = (int) Math.round(metres / STEP_M) * STEP_M;
        return Math.max(IntersectionDesign.MIN_BAY_M, Math.min(max, stepped));
    }

    /** True if the player may change the lanes and bays of an approach: the state route's only. */
    public static boolean lanesEditable(Direction d) {
        return d.isArterial();
    }

    /** Sets the through lanes of a state-route approach, kept between one and the most allowed. */
    public static IntersectionDesign lanes(IntersectionDesign design, Direction d, int lanes) {
        if (!lanesEditable(d)) {
            return design;
        }
        int n = Math.max(1, Math.min(IntersectionDesign.MAX_LANES, lanes));
        return design.with(d, design.approach(d).withLanes(n));
    }

    /**
     * Sets the left-turn bay of a state-route approach (0 removes it). A head with an arrow
     * cannot stay without a bay, so it comes down with it.
     */
    public static IntersectionDesign leftBay(IntersectionDesign design, Direction d, int metres,
                                             double approachLengthM) {
        if (!lanesEditable(d)) {
            return design;
        }
        int m = metres <= 0 ? 0 : snapBay(Math.max(metres, IntersectionDesign.MIN_BAY_M), approachLengthM);
        ApproachDesign a = design.approach(d).withLeftBay(m);
        if (m == 0) {
            a = a.withLeftHead(LeftHead.SHARED);
        }
        return dropEmptyStages(design.with(d, a));
    }

    /** Sets the right-turn bay of a state-route approach (0 removes it, and its arrow with it). */
    public static IntersectionDesign rightBay(IntersectionDesign design, Direction d, int metres,
                                              double approachLengthM) {
        if (!lanesEditable(d)) {
            return design;
        }
        int m = metres <= 0 ? 0 : snapBay(Math.max(metres, IntersectionDesign.MIN_BAY_M), approachLengthM);
        ApproachDesign a = design.approach(d).withRightBay(m);
        if (m == 0) {
            a = a.withRightHead(RightHead.SHARED);
        }
        return dropEmptyStages(design.with(d, a));
    }

    /** Adds or removes the slip lane for right turns from an approach. A slip lane runs outside the signal, so a right arrow goes. */
    public static IntersectionDesign slip(IntersectionDesign design, Direction d, boolean on) {
        ApproachDesign a = design.approach(d).withSlip(on);
        if (on) {
            a = a.withRightHead(RightHead.SHARED);
        }
        return dropEmptyStages(design.with(d, a));
    }

    /**
     * Hangs a different head over the left turn from an approach. A head with an arrow brings a
     * bay with it if there is none. A protected-only head takes the left turn out of every stage
     * where oncoming through traffic runs, and gets a stage of its own if that leaves it none.
     */
    public static IntersectionDesign leftHead(IntersectionDesign design, Direction d, LeftHead head,
                                              double approachLengthM) {
        ApproachDesign a = design.approach(d);
        if (head != LeftHead.SHARED && !a.leftBay()) {
            if (!lanesEditable(d) || maxBay(approachLengthM) < IntersectionDesign.MIN_BAY_M) {
                return design;
            }
            a = a.withLeftBay(snapBay(DEFAULT_BAY_M, approachLengthM));
        }
        IntersectionDesign out = design.with(d, a.withLeftHead(head));
        if (head == LeftHead.PROTECTED) {
            Direction opp = IntersectionDesign.opposite(d);
            List<Stage> stages = new ArrayList<>();
            boolean served = false;
            for (Stage s : out.stages()) {
                Stage t = s.green(opp, Turn.THROUGH) ? s.with(d, Turn.LEFT, false) : s;
                served |= t.green(d, Turn.LEFT);
                stages.add(t);
            }
            if (!served) {
                stages.add(firstStageServing(stages, d), leftStage(out, d));
            }
            out = out.withStages(stages);
        }
        return dropEmptyStages(out);
    }

    /** Hangs a right arrow over (or takes it off) the right-turn bay of an approach; an arrow brings a bay if there is none. */
    public static IntersectionDesign rightHead(IntersectionDesign design, Direction d, RightHead head,
                                               double approachLengthM) {
        ApproachDesign a = design.approach(d);
        if (head == RightHead.ARROW) {
            if (!lanesEditable(d) || a.slip()) {
                return design;
            }
            if (!a.rightBay()) {
                if (maxBay(approachLengthM) < IntersectionDesign.MIN_BAY_M) {
                    return design;
                }
                a = a.withRightBay(snapBay(DEFAULT_BAY_M, approachLengthM));
            }
        }
        return dropEmptyStages(design.with(d, a.withRightHead(head)));
    }

    /**
     * True if a movement has a signal group the player can set stage by stage: through traffic
     * always; a left turn under a head with an arrow; a right turn under a right arrow.
     */
    public static boolean ownGroup(IntersectionDesign design, Direction d, Turn turn) {
        ApproachDesign a = design.approach(d);
        return switch (turn) {
            case THROUGH -> true;
            case LEFT -> a.leftHead().arrow();
            case RIGHT -> a.rightHead() == RightHead.ARROW && !a.slip();
        };
    }

    /** Turns one movement's green on or off in one stage. Movements without a group of their own follow their through traffic. */
    public static IntersectionDesign toggle(IntersectionDesign design, int stage, Direction d, Turn turn) {
        if (stage < 0 || stage >= design.stages().size() || !ownGroup(design, d, turn)) {
            return design;
        }
        List<Stage> stages = new ArrayList<>(design.stages());
        Stage s = stages.get(stage);
        stages.set(stage, s.with(d, turn, !s.green(d, turn)));
        return design.withStages(stages);
    }

    /** Changes a stage's share of its side of the cycle by a step. */
    public static IntersectionDesign weight(IntersectionDesign design, int stage, int delta) {
        if (stage < 0 || stage >= design.stages().size()) {
            return design;
        }
        List<Stage> stages = new ArrayList<>(design.stages());
        stages.set(stage, stages.get(stage).withWeight(stages.get(stage).weight() + delta));
        return design.withStages(stages);
    }

    /** Appends an empty stage for the player to fill, if there is room for another. */
    public static IntersectionDesign addStage(IntersectionDesign design) {
        if (design.stages().size() >= IntersectionDesign.MAX_STAGES) {
            return design;
        }
        List<Stage> stages = new ArrayList<>(design.stages());
        stages.add(new Stage(0, 1));
        return design.withStages(stages);
    }

    /** Removes a stage; the last one stays. */
    public static IntersectionDesign removeStage(IntersectionDesign design, int stage) {
        if (stage < 0 || stage >= design.stages().size() || design.stages().size() <= 1) {
            return design;
        }
        List<Stage> stages = new ArrayList<>(design.stages());
        stages.remove(stage);
        return design.withStages(stages);
    }

    /** Moves a stage one place earlier or later in the cycle. */
    public static IntersectionDesign moveStage(IntersectionDesign design, int stage, int by) {
        int to = stage + by;
        if (stage < 0 || stage >= design.stages().size() || to < 0 || to >= design.stages().size()) {
            return design;
        }
        List<Stage> stages = new ArrayList<>(design.stages());
        Stage s = stages.remove(stage);
        stages.add(to, s);
        return design.withStages(stages);
    }

    /**
     * The usual way to give left turns a phase of their own: both left turns of one street get
     * a green arrow together, in a new stage just before that street's through traffic. Heads
     * without an arrow become doghouses (and get a bay where there is none).
     *
     * @param mainStreet the state route (eastbound and westbound) or the cross street
     * @param lengthsM   length of each approach in {@link Direction} order
     */
    public static IntersectionDesign addLeftPhase(IntersectionDesign design, boolean mainStreet, double[] lengthsM) {
        if (design.stages().size() >= IntersectionDesign.MAX_STAGES) {
            return design;
        }
        Direction a = mainStreet ? Direction.EB : Direction.NB;
        Direction b = IntersectionDesign.opposite(a);
        IntersectionDesign out = design;
        for (Direction d : new Direction[] {a, b}) {
            if (!out.approach(d).leftHead().arrow()) {
                out = leftHead(out, d, LeftHead.DOGHOUSE, lengthsM[d.ordinal()]);
            }
        }
        int lefts = 0;
        for (Direction d : new Direction[] {a, b}) {
            if (out.approach(d).leftHead().arrow()) {
                lefts |= Turn.LEFT.bit(d);
            }
        }
        if (lefts == 0) {
            return design;
        }
        for (Stage s : out.stages()) {
            if (s.greens() == lefts) {
                return out;                         // there is one already
            }
        }
        List<Stage> stages = new ArrayList<>(out.stages());
        stages.add(firstStageServing(stages, a), new Stage(lefts, 1));
        return out.withStages(stages);
    }

    /** The plain two-stage signal: the state route, then the cross street. */
    public static IntersectionDesign twoStages(IntersectionDesign design) {
        return design.withStages(List.of(new Stage(IntersectionDesign.MAIN_MASK, 1),
                new Stage(0xFFF & ~IntersectionDesign.MAIN_MASK, 1)));
    }

    /** A stage for the left turn from {@code d} alone, or with the opposite left turn if that has an arrow too. */
    private static Stage leftStage(IntersectionDesign design, Direction d) {
        Direction opp = IntersectionDesign.opposite(d);
        int greens = Turn.LEFT.bit(d);
        if (design.approach(opp).leftHead().arrow()) {
            greens |= Turn.LEFT.bit(opp);
        }
        return new Stage(greens, 1);
    }

    /** Index of the first stage in which the street of {@code d} has through traffic running (0 if none). */
    private static int firstStageServing(List<Stage> stages, Direction d) {
        Direction opp = IntersectionDesign.opposite(d);
        for (int k = 0; k < stages.size(); k++) {
            if (stages.get(k).green(d, Turn.THROUGH) || stages.get(k).green(opp, Turn.THROUGH)) {
                return k;
            }
        }
        return 0;
    }

    /** Drops stages an edit has left with no green at all (a left-turn stage whose arrow went), keeping at least one. */
    private static IntersectionDesign dropEmptyStages(IntersectionDesign design) {
        List<Stage> stages = new ArrayList<>();
        for (Stage s : design.stages()) {
            if (!s.empty()) {
                stages.add(s);
            }
        }
        if (stages.size() == design.stages().size() || stages.isEmpty()) {
            return design;
        }
        return design.withStages(stages);
    }
}

package com.micharski.jerseytraffic.sim;

import java.util.ArrayList;
import java.util.List;

/**
 * The layout and signal phasing of one intersection the player can rebuild: lanes, turn bays,
 * slip lanes and signal heads on each approach, and the stages the signal steps through.
 *
 * <p>A stage is the set of signal groups that show green together. There are twelve groups, one
 * for each approach direction and turn ({@link Turn#group}); a stage holds them as a bit mask.
 * How long a stage lasts comes from the intersection's {@link SignalPlan}: stages that serve
 * the state route share the main-street part of the cycle in proportion to their weights, and
 * stages that serve only the cross street share the rest ({@link StageTiming}).
 *
 * <p>Designs are kept in a canonical form ({@link #normalized()}): a head that cannot show a
 * turn separately has that turn's group follow its through group, so a stage's mask always says
 * exactly which movements have a green.
 */
public record IntersectionDesign(ApproachDesign eb, ApproachDesign wb, ApproachDesign nb, ApproachDesign sb,
                                 List<Stage> stages) {

    /** Most through lanes an approach can have, and the most stages a signal can step through. */
    public static final int MAX_LANES = 4;
    public static final int MAX_STAGES = 6;
    /** Turn bays are between 15 m and 150 m long. */
    public static final int MIN_BAY_M = 15;
    public static final int MAX_BAY_M = 150;
    /** The left-turn lane every cross street has at a signal (140 ft). */
    public static final int CROSS_BAY_M = 43;

    /** The signal head over a left-turn movement. */
    public enum LeftHead {
        /** No head of its own: left-turners go on the circular green and give way to oncoming traffic. */
        SHARED("SHARED", "circular green only: left turns give way"),
        /** Five-section cluster: a green arrow when protected, the circular green when permitted. */
        DOGHOUSE("DOGHOUSE", "5-section: green arrow, then give way on the circular green"),
        /** Four-section head: a green arrow when protected, a flashing yellow arrow when permitted. */
        FLASHING_ARROW("FLASHING ARROW", "4-section: green arrow, then flashing yellow arrow"),
        /** Three arrows: left turns move only on their own green arrow. */
        PROTECTED("PROTECTED", "3-section arrows: left turns only on the green arrow");

        private final String label;
        private final String note;

        LeftHead(String label, String note) {
            this.label = label;
            this.note = note;
        }

        public String label() {
            return label;
        }

        public String note() {
            return note;
        }

        /** True if the head has a green arrow, so the left turn can have a phase of its own. */
        public boolean arrow() {
            return this != SHARED;
        }

        /** True if left-turners may also go, giving way, while their through traffic has green. */
        public boolean permitted() {
            return this != PROTECTED;
        }
    }

    /** The signal head over a right-turn bay. */
    public enum RightHead {
        /** Right-turners follow the circular green. */
        SHARED("SHARED", "circular green only"),
        /** A green right arrow that can also be lit in other stages. */
        ARROW("RIGHT ARROW", "green right arrow, can run with another phase");

        private final String label;
        private final String note;

        RightHead(String label, String note) {
            this.label = label;
            this.note = note;
        }

        public String label() {
            return label;
        }

        public String note() {
            return note;
        }
    }

    /**
     * One approach.
     *
     * @param lanes     through lanes, the full length of the approach
     * @param leftBayM  length of the left-turn bay, metres (0 = none: left-turners share the inside lane)
     * @param rightBayM length of the right-turn bay, metres (0 = none: right-turners share the kerb lane)
     * @param slip      a channelized right-turn slip lane round the corner, outside the signal
     */
    public record ApproachDesign(int lanes, int leftBayM, int rightBayM, boolean slip, LeftHead leftHead,
                                 RightHead rightHead) {

        public ApproachDesign {
            if (lanes < 1) {
                throw new IllegalArgumentException("an approach needs a lane");
            }
            leftBayM = Math.max(0, leftBayM);
            rightBayM = Math.max(0, rightBayM);
        }

        public static ApproachDesign plain(int lanes) {
            return new ApproachDesign(lanes, 0, 0, false, LeftHead.SHARED, RightHead.SHARED);
        }

        public boolean leftBay() {
            return leftBayM > 0;
        }

        public boolean rightBay() {
            return rightBayM > 0;
        }

        /** Right-turners have a lane of their own at the stop line or round the corner. */
        public boolean rightLane() {
            return rightBayM > 0 || slip;
        }

        public ApproachDesign withLanes(int n) {
            return new ApproachDesign(n, leftBayM, rightBayM, slip, leftHead, rightHead);
        }

        public ApproachDesign withLeftBay(int metres) {
            return new ApproachDesign(lanes, metres, rightBayM, slip, metres > 0 ? leftHead : LeftHead.SHARED, rightHead);
        }

        public ApproachDesign withRightBay(int metres) {
            return new ApproachDesign(lanes, leftBayM, metres, slip, leftHead, metres > 0 ? rightHead : RightHead.SHARED);
        }

        public ApproachDesign withSlip(boolean on) {
            return new ApproachDesign(lanes, leftBayM, rightBayM, on, leftHead, on ? RightHead.SHARED : rightHead);
        }

        public ApproachDesign withLeftHead(LeftHead head) {
            return new ApproachDesign(lanes, leftBayM, rightBayM, slip, head, rightHead);
        }

        public ApproachDesign withRightHead(RightHead head) {
            return new ApproachDesign(lanes, leftBayM, rightBayM, slip, leftHead, head);
        }
    }

    /**
     * One stage of the signal.
     *
     * @param greens bit mask of the groups that show green ({@link Turn#bit})
     * @param weight its share of its side's part of the cycle, relative to the other stages' weights
     */
    public record Stage(int greens, int weight) {

        public Stage {
            greens &= 0xFFF;
            weight = Math.max(1, Math.min(9, weight));
        }

        public boolean green(Direction d, Turn t) {
            return (greens & t.bit(d)) != 0;
        }

        public Stage with(Direction d, Turn t, boolean on) {
            return new Stage(on ? greens | t.bit(d) : greens & ~t.bit(d), weight);
        }

        public Stage withWeight(int w) {
            return new Stage(greens, w);
        }

        /**
         * True if the stage serves the state route, so it is timed out of the main-street split.
         * A cross-street stage stays a cross-street stage when a right arrow off the state route
         * runs with it.
         */
        public boolean mainSide() {
            return (greens & MAIN_LT) != 0 || (greens & CROSS_LT) == 0 && (greens & MAIN_MASK) != 0;
        }

        public boolean empty() {
            return greens == 0;
        }
    }

    /** Every group of the two state-route approaches. */
    public static final int MAIN_MASK = 0x3F;
    /** Left and through groups of the state route, and of the cross street: these can never run together. */
    private static final int MAIN_LT = Turn.LEFT.bit(Direction.EB) | Turn.THROUGH.bit(Direction.EB)
            | Turn.LEFT.bit(Direction.WB) | Turn.THROUGH.bit(Direction.WB);
    private static final int CROSS_LT = Turn.LEFT.bit(Direction.NB) | Turn.THROUGH.bit(Direction.NB)
            | Turn.LEFT.bit(Direction.SB) | Turn.THROUGH.bit(Direction.SB);

    public IntersectionDesign {
        stages = List.copyOf(stages);
    }

    /**
     * The plain layout every intersection starts from: no bays, no slip lanes, circular heads,
     * and two stages, the state route and then the cross street.
     */
    public static IntersectionDesign standard(int mainLanes, int crossLanes) {
        ApproachDesign main = ApproachDesign.plain(mainLanes);
        ApproachDesign cross = new ApproachDesign(crossLanes, CROSS_BAY_M, 0, false, LeftHead.SHARED, RightHead.SHARED);
        return new IntersectionDesign(main, main, cross, cross, List.of(new Stage(0x3F, 1), new Stage(0xFC0, 1)))
                .normalized();
    }

    public ApproachDesign approach(Direction d) {
        return switch (d) {
            case EB -> eb;
            case WB -> wb;
            case NB -> nb;
            case SB -> sb;
        };
    }

    public IntersectionDesign with(Direction d, ApproachDesign a) {
        return new IntersectionDesign(d == Direction.EB ? a : eb, d == Direction.WB ? a : wb,
                d == Direction.NB ? a : nb, d == Direction.SB ? a : sb, stages).normalized();
    }

    public IntersectionDesign withStages(List<Stage> s) {
        return new IntersectionDesign(eb, wb, nb, sb, s).normalized();
    }

    public static Direction opposite(Direction d) {
        return switch (d) {
            case EB -> Direction.WB;
            case WB -> Direction.EB;
            case NB -> Direction.SB;
            case SB -> Direction.NB;
        };
    }

    /** The approach whose through traffic enters the leg a right turn from {@code d} turns into. */
    public static Direction rightMergesWith(Direction d) {
        return switch (d) {
            case EB -> Direction.SB;
            case WB -> Direction.NB;
            case NB -> Direction.EB;
            case SB -> Direction.WB;
        };
    }

    /**
     * The same design with every stage's mask made to say exactly which movements have a green:
     * a turn without a head of its own follows its through group; a doghouse or flashing-arrow
     * head, or a right arrow, also shows green whenever its through group does.
     */
    public IntersectionDesign normalized() {
        List<Stage> out = new ArrayList<>();
        for (Stage s : stages) {
            int g = s.greens();
            for (Direction d : Direction.values()) {
                ApproachDesign a = approach(d);
                boolean through = (g & Turn.THROUGH.bit(d)) != 0;
                int left = Turn.LEFT.bit(d);
                if (a.leftHead() == LeftHead.SHARED) {
                    g = through ? g | left : g & ~left;
                } else if (a.leftHead().permitted() && through) {
                    g |= left;
                }
                int right = Turn.RIGHT.bit(d);
                if (a.rightHead() == RightHead.SHARED || a.slip()) {
                    g = through ? g | right : g & ~right;
                } else if (through) {
                    g |= right;
                }
            }
            out.add(new Stage(g, s.weight()));
        }
        if (out.equals(stages)) {
            return this;
        }
        return new IntersectionDesign(eb, wb, nb, sb, out);
    }

    /** Why two groups cannot be green in the same stage, or null if they can. */
    private String conflict(Stage s) {
        int g = s.greens();
        if ((g & MAIN_LT) != 0 && (g & CROSS_LT) != 0) {
            return "the state route and the cross street have green together";
        }
        for (Direction d : Direction.values()) {
            ApproachDesign a = approach(d);
            Direction opp = opposite(d);
            if (a.leftHead() == LeftHead.PROTECTED && s.green(d, Turn.LEFT) && s.green(opp, Turn.THROUGH)) {
                return "a protected-only left turn from " + d + " runs against oncoming through traffic";
            }
            if (s.green(d, Turn.RIGHT) && !a.slip()) {
                if (s.green(rightMergesWith(d), Turn.THROUGH)) {
                    return "the right turn from " + d + " runs into through traffic on the street it joins";
                }
                if (s.green(opp, Turn.LEFT) && !s.green(d, Turn.THROUGH)) {
                    return "the right arrow from " + d + " runs against the opposite left turn";
                }
            }
        }
        return null;
    }

    /**
     * Everything wrong with this design, in words for the player; empty if it can be built.
     *
     * @param approachLengthsM length of each approach in {@link Direction} order, to keep bays on the road
     * @param crossLanes       lanes each cross-street approach must keep (they cannot be changed)
     */
    public List<String> problems(double[] approachLengthsM, int crossLanes) {
        List<String> out = new ArrayList<>();
        for (Direction d : Direction.values()) {
            ApproachDesign a = approach(d);
            if (a.lanes() > MAX_LANES) {
                out.add(d + ": at most " + MAX_LANES + " through lanes.");
            }
            if (!d.isArterial() && (a.lanes() != crossLanes || a.leftBayM() != CROSS_BAY_M || a.rightBayM() != 0)) {
                out.add(d + ": cross-street lanes cannot be changed.");
            }
            double room = approachLengthsM[d.ordinal()] - 40;
            for (int bay : new int[] {a.leftBayM(), a.rightBayM()}) {
                if (bay > 0 && (bay < MIN_BAY_M || bay > Math.min(MAX_BAY_M, room))) {
                    out.add(d + ": a turn bay must be " + MIN_BAY_M + " to "
                            + (int) Math.min(MAX_BAY_M, room) + " m long.");
                }
            }
            if (a.leftHead() != LeftHead.SHARED && !a.leftBay()) {
                out.add(d + ": a " + a.leftHead().label() + " head needs a left-turn bay.");
            }
            if (a.rightHead() == RightHead.ARROW && (!a.rightBay() || a.slip())) {
                out.add(d + ": a right arrow needs a right-turn bay and no slip lane.");
            }
        }
        if (stages.isEmpty() || stages.size() > MAX_STAGES) {
            out.add("A signal needs 2 to " + MAX_STAGES + " stages.");
        }
        int served = 0;
        for (int k = 0; k < stages.size(); k++) {
            Stage s = stages.get(k);
            if (s.empty()) {
                out.add("Stage " + (k + 1) + " gives nobody a green.");
            }
            String c = conflict(s);
            if (c != null) {
                out.add("Stage " + (k + 1) + ": " + c + ".");
            }
            served |= s.greens();
        }
        for (Direction d : Direction.values()) {
            if ((served & Turn.THROUGH.bit(d)) == 0) {
                out.add(d + " through traffic never gets a green.");
            }
            if ((served & Turn.LEFT.bit(d)) == 0) {
                out.add(d + " left turns never get a green.");
            }
        }
        return out;
    }

    /** True if left-turners from {@code d} have a lane of their own. */
    public boolean leftLane(Direction d) {
        return approach(d).leftBay();
    }
}

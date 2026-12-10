package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.sim.Turn;

import java.util.ArrayList;
import java.util.List;

/** Scripted play for Contract 3 (Route 58), used by its test and the calibration workbench. */
public final class Solutions3 {

    public static final int FERRY = 1;
    public static final int MILL = 2;
    public static final int DEPOT = 3;

    /** One cycle for all five signals: twice the 30 s between them, so half-cycle offsets alternate. */
    public static final int CYCLE = 60;
    /** Main-street splits that suit the road as it stands: Ferry Rd and Depot Rd need side-street green. */
    static final double[] SPLITS = {0.62, 0.60, 0.62, 0.52, 0.62};
    /** Splits once the turn traffic has lanes of its own. */
    static final double[] REBUILT_SPLITS = {0.62, 0.62, 0.62, 0.62, 0.62};
    static final int[] OFFSETS = {0, 30, 0, 30, 0};

    private Solutions3() {
    }

    /** Puts the five signals in step: one cycle, alternate offsets. */
    public static List<GameCommand> sync(Level level) {
        return retime(level, SPLITS);
    }

    private static List<GameCommand> retime(Level level, double[] splits) {
        List<GameCommand> out = new ArrayList<>();
        for (int i = 0; i < level.intersectionCount(); i++) {
            out.add(new GameCommand.Retime(i, new SignalPlan(CYCLE, splits[i], OFFSETS[i])));
        }
        return out;
    }

    /** Mill Lane with the missing second lane built in both directions. */
    public static IntersectionDesign millLanes(IntersectionDesign d) {
        return d.with(Direction.EB, d.eb().withLanes(2)).with(Direction.WB, d.wb().withLanes(2));
    }

    /**
     * Ferry Rd with a left-turn bay and a doghouse head each way, and a leading stage in which
     * both left turns run on their arrows before the through traffic gets its green.
     */
    /** Ferry Rd with left-turn bays only: plain heads, the two stages it has. */
    public static IntersectionDesign ferryBays(IntersectionDesign d) {
        return d.with(Direction.EB, d.eb().withLeftBay(60)).with(Direction.WB, d.wb().withLeftBay(60));
    }

    public static IntersectionDesign ferryLefts(IntersectionDesign d) {
        IntersectionDesign bays = d
                .with(Direction.EB, d.eb().withLeftBay(60).withLeftHead(LeftHead.DOGHOUSE))
                .with(Direction.WB, d.wb().withLeftBay(60).withLeftHead(LeftHead.DOGHOUSE));
        int lefts = Turn.LEFT.bit(Direction.EB) | Turn.LEFT.bit(Direction.WB);
        List<Stage> stages = new ArrayList<>();
        stages.add(new Stage(lefts, 1));
        stages.add(new Stage(0x3F, 3));
        stages.add(new Stage(0xFC0, 1));
        return bays.withStages(stages);
    }

    /** Depot Rd with a slip lane for the trucks turning right off the cross street. */
    public static IntersectionDesign depotSlip(IntersectionDesign d) {
        return d.with(Direction.NB, d.nb().withSlip(true));
    }

    /** Sync, the lanes at Mill Lane and the left-turn lanes at Ferry Rd, but no slip lane. */
    public static List<GameCommand> withoutSlip(Level level) {
        double[] splits = REBUILT_SPLITS.clone();
        splits[DEPOT] = SPLITS[DEPOT];
        List<GameCommand> out = new ArrayList<>(retime(level, splits));
        var specs = level.corridor().intersections();
        out.add(new GameCommand.Redesign(MILL, millLanes(specs.get(MILL).design())));
        out.add(new GameCommand.Redesign(FERRY, ferryLefts(specs.get(FERRY).design())));
        return out;
    }

    /** The full answer: sync the signals, then the three rebuilds. */
    public static List<GameCommand> full(Level level) {
        List<GameCommand> out = new ArrayList<>(retime(level, REBUILT_SPLITS));
        var specs = level.corridor().intersections();
        out.add(new GameCommand.Redesign(MILL, millLanes(specs.get(MILL).design())));
        out.add(new GameCommand.Redesign(FERRY, ferryLefts(specs.get(FERRY).design())));
        out.add(new GameCommand.Redesign(DEPOT, depotSlip(specs.get(DEPOT).design())));
        return out;
    }
}

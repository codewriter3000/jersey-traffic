package com.micharski.jerseytraffic.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.FlowSimulation;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.LeftHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.RightHead;
import com.micharski.jerseytraffic.sim.IntersectionDesign.Stage;
import com.micharski.jerseytraffic.sim.Turn;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The road editor's single steps, and the drawing copies its draft and the measure previews are drawn from. */
class DesignEditsTest {

    private static final double[] LENGTHS = {600, 580, 400, 400};
    private final IntersectionDesign plain = IntersectionDesign.standard(2, 1);

    private static List<String> problems(IntersectionDesign d) {
        return d.problems(LENGTHS, 1);
    }

    @Test
    void aDraggedBaySnapsToStepsAndGoesWhenPushedBackToTheStopLine() {
        assertEquals(0, DesignEdits.snapBay(4, 600));
        assertEquals(0, DesignEdits.snapBay(9.9, 600));
        assertEquals(IntersectionDesign.MIN_BAY_M, DesignEdits.snapBay(11, 600), "a short pull makes the shortest bay");
        assertEquals(45, DesignEdits.snapBay(43.4, 600));
        assertEquals(IntersectionDesign.MAX_BAY_M, DesignEdits.snapBay(900, 600));
        assertEquals(60, DesignEdits.snapBay(900, 100), "a bay leaves 40 m of the approach");
        assertEquals(0, DesignEdits.snapBay(30, 50), "no room for the shortest bay");
    }

    @Test
    void lanesStayWithinLimitsAndOnlyOnTheStateRoute() {
        assertEquals(3, DesignEdits.lanes(plain, Direction.EB, 3).eb().lanes());
        assertEquals(1, DesignEdits.lanes(plain, Direction.EB, 0).eb().lanes());
        assertEquals(IntersectionDesign.MAX_LANES, DesignEdits.lanes(plain, Direction.WB, 9).wb().lanes());
        assertSame(plain, DesignEdits.lanes(plain, Direction.NB, 3), "cross-street lanes cannot be changed");
        assertSame(plain, DesignEdits.leftBay(plain, Direction.SB, 60, 400));
    }

    @Test
    void aHeadWithAnArrowBringsABayAndGoesWhenTheBayGoes() {
        IntersectionDesign d = DesignEdits.leftHead(plain, Direction.EB, LeftHead.DOGHOUSE, 600);
        assertEquals(DesignEdits.DEFAULT_BAY_M, d.eb().leftBayM());
        assertEquals(LeftHead.DOGHOUSE, d.eb().leftHead());
        assertTrue(problems(d).isEmpty(), problems(d).toString());
        IntersectionDesign back = DesignEdits.leftBay(d, Direction.EB, 0, 600);
        assertEquals(LeftHead.SHARED, back.eb().leftHead());
        assertEquals(plain, back);

        IntersectionDesign right = DesignEdits.rightHead(plain, Direction.WB, RightHead.ARROW, 580);
        assertEquals(DesignEdits.DEFAULT_BAY_M, right.wb().rightBayM());
        assertTrue(problems(right).isEmpty(), problems(right).toString());
        IntersectionDesign slip = DesignEdits.slip(right, Direction.WB, true);
        assertEquals(RightHead.SHARED, slip.wb().rightHead(), "a slip lane runs outside the signal");
        assertTrue(problems(slip).isEmpty(), problems(slip).toString());
        assertSame(slip, DesignEdits.rightHead(slip, Direction.WB, RightHead.ARROW, 580));
    }

    @Test
    void aProtectedOnlyHeadGetsAStageOfItsOwn() {
        IntersectionDesign d = DesignEdits.leftHead(plain, Direction.EB, LeftHead.PROTECTED, 600);
        assertTrue(problems(d).isEmpty(), problems(d).toString());
        assertEquals(3, d.stages().size());
        Stage first = d.stages().get(0);
        assertTrue(first.green(Direction.EB, Turn.LEFT));
        assertFalse(first.green(Direction.WB, Turn.THROUGH));
        assertFalse(d.stages().get(1).green(Direction.EB, Turn.LEFT), "not against oncoming traffic");
        // Back to a shared head: the stage that was only its arrow goes with it.
        IntersectionDesign back = DesignEdits.leftHead(d, Direction.EB, LeftHead.SHARED, 600);
        assertEquals(2, back.stages().size());
        assertTrue(problems(back).isEmpty(), problems(back).toString());
    }

    @Test
    void aLeftTurnPhaseServesBothLeftTurnsBeforeTheirThroughTraffic() {
        IntersectionDesign d = DesignEdits.addLeftPhase(plain, true, LENGTHS);
        assertTrue(problems(d).isEmpty(), problems(d).toString());
        assertEquals(LeftHead.DOGHOUSE, d.eb().leftHead());
        assertEquals(LeftHead.DOGHOUSE, d.wb().leftHead());
        assertEquals(3, d.stages().size());
        assertEquals(Turn.LEFT.bit(Direction.EB) | Turn.LEFT.bit(Direction.WB), d.stages().get(0).greens());
        assertTrue(d.stages().get(0).mainSide());
        assertSame(d, DesignEdits.addLeftPhase(d, true, LENGTHS).equals(d) ? d : null, "asking twice adds nothing");

        IntersectionDesign cross = DesignEdits.addLeftPhase(d, false, LENGTHS);
        assertTrue(problems(cross).isEmpty(), problems(cross).toString());
        assertEquals(4, cross.stages().size());
        assertEquals(Turn.LEFT.bit(Direction.NB) | Turn.LEFT.bit(Direction.SB), cross.stages().get(2).greens());
        assertFalse(cross.stages().get(2).mainSide());
    }

    @Test
    void stagesAreBuiltMovementByMovement() {
        IntersectionDesign d = DesignEdits.leftHead(plain, Direction.EB, LeftHead.DOGHOUSE, 600);
        assertFalse(DesignEdits.ownGroup(plain, Direction.EB, Turn.LEFT), "a shared head follows the through signal");
        assertTrue(DesignEdits.ownGroup(d, Direction.EB, Turn.LEFT));
        assertFalse(DesignEdits.ownGroup(d, Direction.EB, Turn.RIGHT));
        assertSame(plain, DesignEdits.toggle(plain, 0, Direction.EB, Turn.LEFT));

        IntersectionDesign more = DesignEdits.addStage(d);
        assertEquals(3, more.stages().size());
        assertFalse(problems(more).isEmpty(), "an empty stage is a problem until it is filled");
        more = DesignEdits.toggle(more, 2, Direction.EB, Turn.LEFT);
        assertTrue(more.stages().get(2).green(Direction.EB, Turn.LEFT));
        assertTrue(problems(more).isEmpty(), problems(more).toString());
        more = DesignEdits.moveStage(more, 2, -2);
        assertTrue(more.stages().get(0).green(Direction.EB, Turn.LEFT));
        assertEquals(4, DesignEdits.weight(more, 1, 3).stages().get(1).weight());
        assertEquals(1, DesignEdits.weight(more, 1, -5).stages().get(1).weight());
        assertEquals(2, DesignEdits.removeStage(more, 0).stages().size());
        assertEquals(plain.stages(), DesignEdits.twoStages(more).stages());
        IntersectionDesign one = DesignEdits.removeStage(plain, 0);
        assertSame(one, DesignEdits.removeStage(one, 0), "the last stage stays");
        IntersectionDesign full = plain;
        for (int k = 0; k < 10; k++) {
            full = DesignEdits.addStage(full);
        }
        assertEquals(IntersectionDesign.MAX_STAGES, full.stages().size());
    }

    @Test
    void theEditorsStepsReachContractThreesSolution() {
        Level level = Level.load("level3");
        GameSession s = GameSession.start(level, GameConfig.load(), level.seed());
        double[] ferry = level.corridor().approachLengthsM(Solutions3.FERRY);
        IntersectionDesign d = s.sim().design(Solutions3.FERRY);
        d = DesignEdits.leftBay(d, Direction.EB, 60, ferry[0]);
        d = DesignEdits.leftBay(d, Direction.WB, 60, ferry[1]);
        d = DesignEdits.addLeftPhase(d, true, ferry);
        assertTrue(s.redesignProblems(Solutions3.FERRY, d).isEmpty(), s.redesignProblems(Solutions3.FERRY, d).toString());
        assertTrue(s.quote(Solutions3.FERRY, d).construction());
        assertTrue(s.apply(new GameCommand.Redesign(Solutions3.FERRY, d)).accepted());
        assertEquals(d, s.pendingDesign(Solutions3.FERRY));

        IntersectionDesign depot = DesignEdits.slip(s.sim().design(Solutions3.DEPOT), Direction.NB, true);
        assertTrue(s.apply(new GameCommand.Redesign(Solutions3.DEPOT, depot)).accepted());
        IntersectionDesign mill = s.sim().design(Solutions3.MILL);
        mill = DesignEdits.lanes(DesignEdits.lanes(mill, Direction.EB, 2), Direction.WB, 2);
        assertTrue(s.apply(new GameCommand.Redesign(Solutions3.MILL, mill)).accepted());
    }

    // ------------------------------------------------------------------ drawing copies

    @Test
    void aMeasuresPreviewIsTheRoadItWouldLeaveAndNeverTheLiveOne() {
        Level level = Level.load("level2");
        GameSession s = GameSession.start(level, GameConfig.load(), level.seed());
        int site = level.crashSite();
        FlowSimulation roundabout = s.previewOf(MeasureType.ROUNDABOUT, site);
        assertNotNull(roundabout);
        assertEquals(FlowSimulation.Control.ROUNDABOUT, roundabout.control(site));
        assertEquals(0.0, roundabout.skewDeg(site), 0.0);
        FlowSimulation realigned = s.previewOf(MeasureType.REALIGNMENT, site);
        assertEquals(0.0, realigned.skewDeg(site), 0.0);
        assertEquals(FlowSimulation.Control.SIGNAL, realigned.control(site));
        assertEquals(40.0, s.sim().skewDeg(site), 0.0, "the road in the field is untouched");
        assertEquals(FlowSimulation.Control.SIGNAL, s.sim().control(site));
        assertNull(s.previewOf(MeasureType.SAFETY_UPGRADE, site), "nothing about the layout changes");
        assertNull(s.previewOf(MeasureType.PHOTO_ENFORCEMENT, site));
        assertNull(s.previewOf(MeasureType.REALIGNMENT, site == 0 ? 1 : 0), "a square crossing has nothing to realign");
        assertThrows(IllegalStateException.class, roundabout::tick, "a drawing copy cannot be run");
    }

    @Test
    void aWideningPreviewHasTheExtraLane() {
        Level level = Level.load("level1");
        GameSession s = GameSession.start(level, GameConfig.load(), level.seed());
        int lanes = s.sim().approach(1, Direction.EB).lanes();
        FlowSimulation wider = s.previewOf(MeasureType.ROAD_WIDENING, 1);
        assertNotNull(wider);
        assertEquals(lanes + 1, wider.approach(1, Direction.EB).lanes());
        assertEquals(lanes + 1, wider.approach(1, Direction.WB).lanes());
        assertEquals(lanes, wider.approach(0, Direction.EB).lanes());
        assertEquals(lanes, s.sim().approach(1, Direction.EB).lanes());
        assertEquals(s.sim().plan(1), wider.plan(1));
        assertNull(s.previewOf(1, IntersectionDesign.standard(2, 1)), "a fixed layout has no draft to draw");
    }

    @Test
    void aDraftIsDrawnEvenWhileItsPhasingIsUnfinished() {
        Level level = Level.load("level3");
        GameSession s = GameSession.start(level, GameConfig.load(), level.seed());
        IntersectionDesign field = s.sim().design(Solutions3.MILL);
        IntersectionDesign draft = DesignEdits.addStage(DesignEdits.lanes(field, Direction.EB, 3));
        assertFalse(s.redesignProblems(Solutions3.MILL, draft).isEmpty());
        FlowSimulation road = s.previewOf(Solutions3.MILL, draft);
        assertNotNull(road);
        assertEquals(3, road.approach(Solutions3.MILL, Direction.EB).lanes());
        assertEquals(draft, road.design(Solutions3.MILL));
        assertEquals(field, s.sim().design(Solutions3.MILL), "the road in the field is untouched");
        // Whatever the draft, every head can be asked what it shows without an error.
        for (Direction d : Direction.values()) {
            for (Turn t : Turn.values()) {
                assertNotNull(road.indication(Solutions3.MILL, d, t));
            }
        }
        IntersectionDesign oneSided = draft.withStages(List.of(new Stage(IntersectionDesign.MAIN_MASK, 1)));
        assertNotNull(s.previewOf(Solutions3.MILL, oneSided).indication(Solutions3.MILL, Direction.NB, Turn.THROUGH));
    }

    @Test
    void draftsForSeveralIntersectionsAreDrawnOnOneRoad() {
        Level level = Level.load("level3");
        GameSession s = GameSession.start(level, GameConfig.load(), level.seed());
        IntersectionDesign[] drafts = new IntersectionDesign[s.sim().size()];
        assertEquals(1, s.previewOf(drafts).approach(Solutions3.MILL, Direction.EB).lanes(), "no drafts: the road as built");
        drafts[Solutions3.MILL] = DesignEdits.lanes(s.sim().design(Solutions3.MILL), Direction.EB, 2);
        int depot = s.sim().approach(Solutions3.DEPOT, Direction.EB).lanes();
        drafts[Solutions3.DEPOT] = DesignEdits.lanes(s.sim().design(Solutions3.DEPOT), Direction.EB, depot + 1);
        FlowSimulation road = s.previewOf(drafts);
        assertEquals(2, road.approach(Solutions3.MILL, Direction.EB).lanes());
        assertEquals(depot + 1, road.approach(Solutions3.DEPOT, Direction.EB).lanes());
        assertEquals(s.sim().design(Solutions3.FERRY), road.design(Solutions3.FERRY), "an intersection without a draft is as built");
        assertEquals(1, s.sim().approach(Solutions3.MILL, Direction.EB).lanes(), "the road in the field is untouched");
        assertThrows(IllegalStateException.class, road::tick, "a drawing copy cannot be run");
        assertNull(s.previewOf(new IntersectionDesign[1]), "one entry for each intersection, or nothing");
        Level fixed = Level.load("level1");
        GameSession one = GameSession.start(fixed, GameConfig.load(), fixed.seed());
        assertNull(one.previewOf(new IntersectionDesign[one.sim().size()]), "a fixed layout has no drafts to draw");
    }
}

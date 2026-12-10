package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.util.Props;

import java.util.ArrayList;
import java.util.List;

/**
 * What a rebuild costs: the difference between the intersection as it stands and the design the
 * player drew, priced item by item. Rates come from {@code config/measures.properties}
 * ({@code design.*}).
 */
public record DesignPricing(
        double addLanePer100m,
        double removeLanePer100m,
        double leftBay,
        double leftBayPerMeter,
        double rightBay,
        double rightBayPerMeter,
        double removeBay,
        double slip,
        double removeSlip,
        double leftHead,
        double rightHead,
        double phasing) {

    /** One priced item, e.g. "EB: ADD 1 LANE (540 m)". */
    public record Line(String text, double cost) {
    }

    /**
     * The price of a rebuild.
     *
     * @param lines        every item, in approach order; empty if nothing changes
     * @param total        dollars, mobilisation included
     * @param construction true if pavement moves or heads are hung, so there is a work zone;
     *                     false if only the controller is reprogrammed
     */
    public record Quote(List<Line> lines, double total, boolean construction) {

        public Quote {
            lines = List.copyOf(lines);
        }

        public boolean nothing() {
            return lines.isEmpty();
        }
    }

    public static DesignPricing from(Props p) {
        return new DesignPricing(
                p.number("design.addLanePer100m"),
                p.number("design.removeLanePer100m"),
                p.number("design.leftBay"),
                p.number("design.leftBayPerMeter"),
                p.number("design.rightBay"),
                p.number("design.rightBayPerMeter"),
                p.number("design.removeBay"),
                p.number("design.slip"),
                p.number("design.removeSlip"),
                p.number("design.leftHead"),
                p.number("design.rightHead"),
                p.number("design.phasing"));
    }

    public static DesignPricing load() {
        return from(Props.load(RiskRules.RESOURCE));
    }

    /**
     * Prices the change from one design to another.
     *
     * @param approachLengthsM length of each approach in {@link Direction} order
     * @param mobilisation     charged once if there is any construction
     */
    public Quote quote(IntersectionDesign from, IntersectionDesign to, double[] approachLengthsM,
                       double mobilisation) {
        IntersectionDesign a = from.normalized();
        IntersectionDesign b = to.normalized();
        List<Line> lines = new ArrayList<>();
        for (Direction d : Direction.values()) {
            ApproachDesign was = a.approach(d);
            ApproachDesign now = b.approach(d);
            double length = approachLengthsM[d.ordinal()];
            int lanes = now.lanes() - was.lanes();
            if (lanes > 0) {
                lines.add(new Line(d + ": ADD " + count(lanes, "LANE") + " (" + Math.round(length) + " m)",
                        lanes * length / 100.0 * addLanePer100m));
            } else if (lanes < 0) {
                lines.add(new Line(d + ": REMOVE " + count(-lanes, "LANE") + " (" + Math.round(length) + " m)",
                        -lanes * length / 100.0 * removeLanePer100m));
            }
            bay(lines, d + ": ", "LEFT-TURN BAY", was.leftBayM(), now.leftBayM(), leftBay, leftBayPerMeter);
            bay(lines, d + ": ", "RIGHT-TURN BAY", was.rightBayM(), now.rightBayM(), rightBay, rightBayPerMeter);
            if (now.slip() && !was.slip()) {
                lines.add(new Line(d + ": SLIP LANE", slip));
            } else if (was.slip() && !now.slip()) {
                lines.add(new Line(d + ": REMOVE SLIP LANE", removeSlip));
            }
            if (now.leftHead() != was.leftHead()) {
                lines.add(new Line(d + ": LEFT-TURN HEAD, " + now.leftHead().label(), leftHead));
            }
            if (now.rightHead() != was.rightHead()) {
                lines.add(new Line(d + ": RIGHT-TURN HEAD, " + now.rightHead().label(), rightHead));
            }
        }
        boolean construction = !lines.isEmpty();
        if (!a.stages().equals(b.stages())) {
            lines.add(new Line("SIGNAL PHASING: " + count(b.stages().size(), "STAGE"), phasing));
        }
        double total = construction ? mobilisation : 0;
        if (construction) {
            lines.add(0, new Line("MOBILISATION, WORK ZONE", mobilisation));
        }
        for (Line l : lines.subList(construction ? 1 : 0, lines.size())) {
            total += l.cost();
        }
        return new Quote(lines, total, construction);
    }

    private void bay(List<Line> lines, String prefix, String what, int was, int now, double base, double perMeter) {
        if (now == was) {
            return;
        }
        if (was == 0) {
            lines.add(new Line(prefix + what + ", " + now + " m", base + now * perMeter));
        } else if (now == 0) {
            lines.add(new Line(prefix + "REMOVE " + what, removeBay));
        } else if (now > was) {
            lines.add(new Line(prefix + "LENGTHEN " + what + " " + was + " TO " + now + " m", (now - was) * perMeter));
        } else {
            lines.add(new Line(prefix + "SHORTEN " + what + " " + was + " TO " + now + " m", removeBay));
        }
    }

    private static String count(int n, String noun) {
        return n + " " + noun + (n == 1 ? "" : "S");
    }
}

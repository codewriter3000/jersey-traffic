package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;
import com.micharski.jerseytraffic.sim.Curve;
import com.micharski.jerseytraffic.sim.DayPeriod;
import com.micharski.jerseytraffic.sim.Direction;
import com.micharski.jerseytraffic.sim.IntersectionDesign;
import com.micharski.jerseytraffic.sim.IntersectionDesign.ApproachDesign;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.util.Props;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A playable scenario (a contract): the corridor, the districts it crosses, the money and the
 * terms for renewal. Loaded from {@code levels/<id>.properties}; nothing about a level is
 * hard-coded. {@code levels/contracts.properties} lists them in order.
 *
 * @param number             contract number shown to the player (1, 2, ...)
 * @param next               id of the contract offered on renewal, or "" for the last one
 * @param safetyModel        crashes are modelled and happen during play
 * @param safetyCalibration  HSM local calibration factor for predicted crashes
 * @param weights            the level's own favorability weights, or null for the defaults
 * @param crashSite          intersection whose predicted crashes are a renewal term, or -1
 * @param maxCrashesPerYear  the most predicted crashes a year at {@code crashSite} for renewal
 * @param incidentSite       intersection where a scripted crash scene plays out early on, or -1
 * @param incidentWithinMinutes  the scripted crash happens within this many clock minutes of the start
 */
public record Level(
        String id,
        String title,
        String subtitle,
        String contract,
        long seed,
        double startHour,
        double durationClockHours,
        double budget,
        double passFavorability,
        double startFavorability,
        int speedLimitMph,
        Set<MeasureType> offeredMeasures,
        List<String> briefing,
        List<District> districts,
        List<String> intersectionDistrictIds,
        List<String> intersectionLongNames,
        CorridorSpec corridor,
        int number,
        String next,
        boolean safetyModel,
        double safetyCalibration,
        Favorability.Weights weights,
        int crashSite,
        double maxCrashesPerYear,
        int incidentSite,
        double incidentWithinMinutes) {

    public static Level load(String id) {
        return from(Props.load("levels/" + id + ".properties"));
    }

    /** Ids of every contract, in the order they are offered. */
    public static List<String> catalog() {
        return Props.load("levels/contracts.properties").list("contracts");
    }

    public static Level from(Props p) {
        Set<MeasureType> offered = EnumSet.noneOf(MeasureType.class);
        for (String m : p.list("measures")) {
            offered.add(MeasureType.valueOf(m));
        }
        List<String> briefing = new ArrayList<>();
        for (int i = 1; p.has("briefing." + i); i++) {
            briefing.add(p.string("briefing." + i));
        }
        List<District> districts = new ArrayList<>();
        for (String d : p.list("districts")) {
            String k = "district." + d + ".";
            districts.add(new District(d, p.string(k + "name"), p.string(k + "note", ""),
                    p.integer(k + "population"),
                    new Demographics(p.number(k + "medianIncome"), p.number(k + "homeownership"),
                            p.number(k + "carOwnership"))));
        }

        Map<DayPeriod, Curve> curves = new EnumMap<>(DayPeriod.class);
        for (DayPeriod period : DayPeriod.values()) {
            curves.put(period, Curve.parse(p.list("curve." + period.key())));
        }

        boolean flushMedian = p.bool("route.flushMedian", false);
        int count = p.integer("intersections");
        List<IntersectionSpec> specs = new ArrayList<>();
        List<String> districtIds = new ArrayList<>();
        List<String> longNames = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String k = "intersection." + i + ".";
            double[] plan = p.numbers(k + "plan");
            if (plan.length != 3) {
                throw new IllegalStateException(p.source() + ": " + k + "plan needs cycle, split, offset");
            }
            String name = p.string(k + "name");
            specs.add(new IntersectionSpec(
                    name,
                    p.integer(k + "mainLanes"),
                    p.integer(k + "crossLanes"),
                    new SignalPlan((int) plan[0], plan[1], (int) plan[2]),
                    p.number(k + "share.right"),
                    p.number(k + "share.jughandle"),
                    p.number(k + "share.crossToEast"),
                    p.number(k + "share.crossToWest"),
                    p.numbers(k + "cross.northbound"),
                    p.numbers(k + "cross.southbound"),
                    p.number(k + "skewDeg", 0),
                    flushMedian ? design(p, k) : null));
            String districtId = p.string(k + "district");
            if (districts.stream().noneMatch(d -> d.id().equals(districtId))) {
                throw new IllegalStateException(p.source() + ": unknown district '" + districtId + "'");
            }
            districtIds.add(districtId);
            longNames.add(p.string(k + "longName", name));
        }

        CorridorSpec corridor = new CorridorSpec(
                p.string("route.name"),
                p.number("route.speedMps"),
                p.number("route.entryLengthM"),
                p.number("route.crossLengthM"),
                p.numbers("segments"),
                specs,
                curves,
                p.numbers("demand.eastbound"),
                p.numbers("demand.westbound"),
                p.bool("route.divided", !flushMedian),
                p.bool("route.jughandles", !flushMedian),
                flushMedian);

        Favorability.Weights weights = null;
        if (p.has("favorability.weight.congestion")) {
            weights = new Favorability.Weights(
                    p.number("favorability.weight.congestion"),
                    p.number("favorability.weight.spend"),
                    p.number("favorability.weight.demographics"),
                    p.number("favorability.weight.tickets"),
                    p.number("favorability.weight.safety", 0));
        }
        int crashSite = p.integer("renewal.crashSite", 0) - 1;
        if (crashSite >= count) {
            throw new IllegalStateException(p.source() + ": renewal.crashSite is not an intersection");
        }
        int incidentSite = p.integer("incident.site", 0) - 1;
        if (incidentSite >= count) {
            throw new IllegalStateException(p.source() + ": incident.site is not an intersection");
        }

        return new Level(
                p.string("id"),
                p.string("title"),
                p.string("subtitle", ""),
                p.string("contract", ""),
                p.longInt("seed"),
                p.number("startHour"),
                p.number("durationClockHours"),
                p.number("budget"),
                p.number("passFavorability"),
                p.number("startFavorability"),
                p.integer("route.speedLimitMph"),
                Set.copyOf(offered),
                List.copyOf(briefing),
                List.copyOf(districts),
                List.copyOf(districtIds),
                List.copyOf(longNames),
                corridor,
                p.integer("number", 1),
                p.string("next", ""),
                p.bool("safety.enabled", false),
                p.number("safety.calibration", 1.0),
                weights,
                crashSite,
                p.number("renewal.maxCrashesPerYear", Double.MAX_VALUE),
                incidentSite,
                p.number("incident.withinMinutes", 60));
    }

    /**
     * The layout an intersection starts with on a route the player can rebuild: the plain one
     * ({@link IntersectionDesign#standard}) unless the level file says otherwise, approach by
     * approach, e.g. {@code intersection.3.eb.lanes = 1} or {@code intersection.2.wb.leftBay = 20}.
     */
    private static IntersectionDesign design(Props p, String k) {
        IntersectionDesign design = IntersectionDesign.standard(p.integer(k + "mainLanes"), p.integer(k + "crossLanes"));
        for (Direction d : Direction.values()) {
            String a = k + d.name().toLowerCase(java.util.Locale.ROOT) + ".";
            ApproachDesign was = design.approach(d);
            ApproachDesign now = new ApproachDesign(
                    p.integer(a + "lanes", was.lanes()),
                    p.integer(a + "leftBay", was.leftBayM()),
                    p.integer(a + "rightBay", was.rightBayM()),
                    p.bool(a + "slip", was.slip()),
                    IntersectionDesign.LeftHead.valueOf(p.string(a + "leftHead", was.leftHead().name())),
                    IntersectionDesign.RightHead.valueOf(p.string(a + "rightHead", was.rightHead().name())));
            design = design.with(d, now);
        }
        return design;
    }

    /** True if the player can redraw this contract's intersections (Contract 3 on). */
    public boolean editing() {
        return corridor.designed() && offeredMeasures.contains(MeasureType.REBUILD);
    }

    /** "CONTRACT 2  DOT-74-1188" */
    public String contractLabel() {
        return "CONTRACT " + number + "  " + contract;
    }

    public District districtOf(int intersection) {
        String id = intersectionDistrictIds.get(intersection);
        for (District d : districts) {
            if (d.id().equals(id)) {
                return d;
            }
        }
        throw new IllegalStateException("no district " + id);
    }

    public int intersectionCount() {
        return corridor.size();
    }

    /** "RTE 61 & CR 613" */
    public String intersectionTitle(int intersection) {
        return corridor.routeName() + " & " + corridor.intersections().get(intersection).name();
    }
}

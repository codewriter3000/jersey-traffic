package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.CorridorSpec;
import com.micharski.jerseytraffic.sim.CorridorSpec.IntersectionSpec;
import com.micharski.jerseytraffic.sim.Curve;
import com.micharski.jerseytraffic.sim.DayPeriod;
import com.micharski.jerseytraffic.sim.SignalPlan;
import com.micharski.jerseytraffic.util.Props;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A playable scenario: the corridor, the districts it crosses, the money and the pass mark.
 * Loaded from {@code levels/<id>.properties}; nothing about a level is hard-coded.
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
        CorridorSpec corridor) {

    public static Level load(String id) {
        return from(Props.load("levels/" + id + ".properties"));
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
                    p.numbers(k + "cross.southbound")));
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
                p.numbers("demand.westbound"));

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
                corridor);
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

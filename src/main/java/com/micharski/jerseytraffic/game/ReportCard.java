package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Bucket;
import com.micharski.jerseytraffic.sim.CongestionMetric;
import com.micharski.jerseytraffic.sim.DayPeriod;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * End-of-level summary: whether the contract was renewed, the favorability score and other
 * renewal terms behind that, and the before/after figures. "Before" is the baseline day;
 * "after" is the final 24 hours. Crash figures are predicted crashes a year at the level's crash
 * site (the whole corridor when it has none), at the start and at the close.
 *
 * @param verdict PASS when the contract is renewed
 */
public record ReportCard(
        WinCheck.Verdict verdict,
        int favorability,
        int passMark,
        Favorability.Scores scores,
        double congestionBefore,
        double congestionAfter,
        double delayBefore,
        double delayAfter,
        double hitRateBefore,
        double hitRateAfter,
        Map<DayPeriod, Double> delayByPeriodBefore,
        Map<DayPeriod, Double> delayByPeriodAfter,
        double budget,
        double expenses,
        double revenue,
        double ticketsIssued,
        List<Revision> revisions,
        Renewal renewal,
        Favorability.Config weights,
        boolean safetyModel,
        double crashesBefore,
        double crashesAfter,
        int crashCount,
        int injuryCrashes) {

    static ReportCard build(GameSession s) {
        CongestionMetric metric = s.config().congestion();
        List<Bucket> before = s.baselineHistory();
        List<Bucket> after = s.trailingDayHistory();
        Bucket.Aggregate b = Bucket.Aggregate.of(before);
        Bucket.Aggregate a = Bucket.Aggregate.of(after);
        Renewal renewal = s.renewal();
        int site = s.level().crashSite();
        double crashesBefore = 0;
        double crashesAfter = 0;
        for (int i = 0; i < s.level().intersectionCount(); i++) {
            if (site < 0 || site == i) {
                crashesBefore += s.startCrashes(i);
                crashesAfter += s.predictedCrashes(i);
            }
        }
        int injuries = (int) s.crashes().stream().filter(Safety.Crash::injury).count();
        return new ReportCard(
                renewal.renewed() ? WinCheck.Verdict.PASS : WinCheck.Verdict.FAIL,
                WinCheck.displayed(s.favorability()),
                (int) Math.round(s.level().passFavorability()),
                s.scores(),
                metric.index(b),
                metric.index(a),
                b.avgDelay(),
                a.avgDelay(),
                b.hitRate(),
                a.hitRate(),
                delayByPeriod(before),
                delayByPeriod(after),
                s.ledger().budget(),
                s.ledger().expenses(),
                s.ledger().revenue(),
                s.ticketsIssued(),
                List.copyOf(s.revisions()),
                renewal,
                s.favorabilityConfig(),
                s.level().safetyModel(),
                crashesBefore,
                crashesAfter,
                s.crashes().size(),
                injuries);
    }

    private static Map<DayPeriod, Double> delayByPeriod(List<Bucket> buckets) {
        Map<DayPeriod, Double> out = new EnumMap<>(DayPeriod.class);
        for (DayPeriod p : DayPeriod.values()) {
            List<Bucket> in = new ArrayList<>();
            for (Bucket b : buckets) {
                if (b.period() == p) {
                    in.add(b);
                }
            }
            out.put(p, Bucket.Aggregate.of(in).avgDelay());
        }
        return out;
    }

    /** True when the contract was renewed. */
    public boolean passed() {
        return verdict == WinCheck.Verdict.PASS;
    }
}

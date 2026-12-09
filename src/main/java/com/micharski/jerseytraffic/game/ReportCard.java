package com.micharski.jerseytraffic.game;

import com.micharski.jerseytraffic.sim.Bucket;
import com.micharski.jerseytraffic.sim.CongestionMetric;
import com.micharski.jerseytraffic.sim.DayPeriod;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * End-of-level summary: the verdict, the favorability score it was stamped on, and the
 * before/after figures behind it. "Before" is the baseline day; "after" is the final 24 hours.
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
        List<Revision> revisions) {

    static ReportCard build(GameSession s) {
        CongestionMetric metric = s.config().congestion();
        List<Bucket> before = s.baselineHistory();
        List<Bucket> after = s.trailingDayHistory();
        Bucket.Aggregate b = Bucket.Aggregate.of(before);
        Bucket.Aggregate a = Bucket.Aggregate.of(after);
        return new ReportCard(
                WinCheck.evaluate(s.favorability(), s.level().passFavorability()),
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
                List.copyOf(s.revisions()));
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

    public boolean passed() {
        return verdict == WinCheck.Verdict.PASS;
    }
}

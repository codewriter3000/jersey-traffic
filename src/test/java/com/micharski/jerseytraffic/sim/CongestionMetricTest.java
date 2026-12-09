package com.micharski.jerseytraffic.sim;

import com.micharski.jerseytraffic.util.Props;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CongestionMetricTest {

    private final CongestionMetric metric = CongestionMetric.load();

    @Test
    void freeFlowScoresZeroAndGridlockScoresOneHundred() {
        assertEquals(0.0, metric.index(0, 0, 1.0), 1e-9);
        assertEquals(100.0, metric.index(500, 1.0, 0.0), 1e-9);
    }

    @Test
    void shippedWeightsSumToOne() {
        double sum = metric.constant("w_delay") + metric.constant("w_queue") + metric.constant("w_wave");
        assertEquals(1.0, sum, 1e-12);
    }

    @Test
    void combinesDelayQueueAndGreenWaveByTheConfiguredWeights() {
        double delayRef = metric.constant("delay_ref");
        double queueRef = metric.constant("queue_ref");
        double wd = metric.constant("w_delay");
        double wq = metric.constant("w_queue");
        double ww = metric.constant("w_wave");

        assertEquals(100 * wd * 0.5, metric.index(delayRef / 2, 0, 1.0), 1e-9);
        assertEquals(100 * wq * 0.5, metric.index(0, queueRef / 2, 1.0), 1e-9);
        assertEquals(100 * ww * 0.25, metric.index(0, 0, 0.75), 1e-9);
        assertEquals(100 * (wd * 0.5 + wq * 0.5 + ww * 0.5), metric.index(delayRef / 2, queueRef / 2, 0.5), 1e-9);
    }

    @Test
    void eachInputMovesTheIndexTheRightWay() {
        double base = metric.index(15, 0.05, 0.5);
        assertTrue(metric.index(25, 0.05, 0.5) > base, "more delay is worse");
        assertTrue(metric.index(15, 0.10, 0.5) > base, "longer queues are worse");
        assertTrue(metric.index(15, 0.05, 0.8) < base, "a better green wave is better");
    }

    @Test
    void delayAndQueueTermsSaturateAtTheirReferenceValues() {
        double atRef = metric.index(metric.constant("delay_ref"), 0, 1.0);
        assertEquals(atRef, metric.index(metric.constant("delay_ref") * 10, 0, 1.0), 1e-9);
    }

    @Test
    void formulaAndWeightsComeFromTheConfigFile() {
        Props shipped = Props.load(CongestionMetric.RESOURCE);
        CongestionMetric delayOnly = CongestionMetric.from(shipped
                .with("w_delay", "1.0").with("w_queue", "0").with("w_wave", "0"));
        assertEquals(50.0, delayOnly.index(metric.constant("delay_ref") / 2, 0.9, 0.0), 1e-9);

        CongestionMetric custom = CongestionMetric.from(shipped.with("formula", "delay + 10 * queue - wave"));
        assertEquals(12 + 5 - 0.5, custom.index(12, 0.5, 0.5), 1e-9);
    }

    @Test
    void aFormulaNamingAnUndefinedConstantIsRejectedAtLoad() {
        Props broken = Props.load(CongestionMetric.RESOURCE).with("formula", "delay * w_typo");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> CongestionMetric.from(broken));
        assertTrue(e.getMessage().contains("w_typo"));
    }

    @Test
    void bucketsAggregateByVolume() {
        Bucket quiet = bucket(100, 100, 0.0, 10, 10);
        Bucket busy = bucket(9000, 300, 0.4, 90, 30);
        Bucket.Aggregate a = Bucket.Aggregate.of(List.of(quiet, busy));
        assertEquals(9100.0 / 400.0, a.avgDelay(), 1e-9);
        assertEquals(0.4 * 300 / 400, a.queueRatio(), 1e-9);
        assertEquals(40.0 / 100.0, a.hitRate(), 1e-9);
        assertEquals(metric.index(a.avgDelay(), a.queueRatio(), a.hitRate()), metric.index(List.of(quiet, busy)), 1e-9);
        assertEquals(0.0, metric.index(List.of()), 1e-9);
    }

    @Test
    void anEmptyRoadCountsAsAPerfectGreenWave() {
        assertEquals(1.0, bucket(0, 0, 0, 0, 0).hitRate(), 1e-12);
    }

    private static Bucket bucket(double delay, double served, double queueRatio, double arrivals, double hits) {
        return new Bucket(0, 10, DayPeriod.MIDDAY, delay, served, queueRatio * 10, arrivals, hits, served,
                new double[1], new double[1], new double[1]);
    }

    @Test
    void levelOfServiceFollowsTheHighwayCapacityManualBands() {
        assertEquals('A', StatsCollector.levelOfService(5));
        assertEquals('B', StatsCollector.levelOfService(15));
        assertEquals('C', StatsCollector.levelOfService(30));
        assertEquals('D', StatsCollector.levelOfService(50));
        assertEquals('E', StatsCollector.levelOfService(70));
        assertEquals('F', StatsCollector.levelOfService(90));
    }

    // ---- the little expression language the formula is written in

    private static double eval(String source, Map<String, Double> vars) {
        return Expression.compile(source).evaluate(vars);
    }

    @Test
    void expressionsRespectPrecedenceParenthesesAndUnaryMinus() {
        assertEquals(14.0, eval("2 + 3 * 4", Map.of()), 1e-12);
        assertEquals(20.0, eval("(2 + 3) * 4", Map.of()), 1e-12);
        assertEquals(-1.5, eval("-3 / 2", Map.of()), 1e-12);
        assertEquals(5.0, eval("10 - 3 - 2", Map.of()), 1e-12);
        assertEquals(7.0, eval("a + b * -c", Map.of("a", 10.0, "b", 3.0, "c", 1.0)), 1e-12);
    }

    @Test
    void expressionsSupportClampMinMaxAbs() {
        assertEquals(1.0, eval("clamp(5, 0, 1)", Map.of()), 1e-12);
        assertEquals(0.0, eval("clamp(-5, 0, 1)", Map.of()), 1e-12);
        assertEquals(0.3, eval("clamp(x, 0, 1)", Map.of("x", 0.3)), 1e-12);
        assertEquals(2.0, eval("min(2, 9)", Map.of()), 1e-12);
        assertEquals(9.0, eval("max(2, 9)", Map.of()), 1e-12);
        assertEquals(4.0, eval("abs(1 - 5)", Map.of()), 1e-12);
    }

    @Test
    void malformedExpressionsFailWhenCompiled() {
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("2 +"));
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("(2 + 3"));
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("sqrt(4)"));
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("clamp(1, 2)"));
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("2 $ 3"));
        assertThrows(IllegalArgumentException.class, () -> Expression.compile("x + 1").evaluate(Map.of()));
        assertEquals(List.of("delay", "w"), Expression.compile("delay * w + delay").variables());
    }
}
